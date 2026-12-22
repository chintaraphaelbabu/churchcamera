package com.raphael.androidwebcambridge.bridge

import android.content.Context
import android.content.SharedPreferences
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class RelayManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onDiscoveryStatus: (String) -> Unit = {},
) {
    var onTallyUpdate: ((TallyState) -> Unit)? = null
    var onRelayAudio: ((ByteArray) -> Unit)? = null

    private val prefs: SharedPreferences = context.getSharedPreferences("bridge_prefs", Context.MODE_PRIVATE)
    private var relayHeartbeatJob: Job? = null
    private var tallyWs: WebSocket? = null
    private var tallyWsReconnectJob: Job? = null

    @Volatile
    private var tallyWsReconnectEnabled = true
    private val discovery =
        RelayDiscovery(context) { relayUrl ->
            if (getRelayHost().isNullOrBlank()) {
                onDiscoveryStatus("Found: $relayUrl")
                setRelayHost(relayUrl)
            }
        }

    fun startDiscovery() = discovery.start()

    fun stopDiscovery() = discovery.stop()

    fun setRelayHost(host: String) {
        val trimmedHost = normalizeRelayHost(host) ?: return
        val oldHost = getRelayHost()
        prefs.edit().putString("relay_host", trimmedHost).apply()
        discovery.stop()
        onDiscoveryStatus("Connecting: $trimmedHost")
        if (trimmedHost != oldHost) disconnectTallyWebSocket()
        scope.launch { registerWithRelay(trimmedHost, getRelaySourceName()) }
        startRelayHeartbeat()
    }

    fun setRelayAuthToken(token: String) {
        val normalized = normalizeRelayToken(token)
        val previous = getRelayAuthToken()
        if (normalized != previous) disconnectTallyWebSocket()
        if (normalized == null) prefs.edit().remove("relay_auth_token").apply()
        else prefs.edit().putString("relay_auth_token", normalized).apply()
        scope.launch { registerWithRelay(getRelayHost(), getRelaySourceName()) }
        startRelayHeartbeat()
    }

    fun setRelaySourceName(sourceName: String) {
        val trimmedSourceName = sourceName.trim()
        prefs.edit().putString("relay_source_name", trimmedSourceName).apply()
        scope.launch { registerWithRelay(getRelayHost(), trimmedSourceName) }
        startRelayHeartbeat()
    }

    fun refreshRelayRegistration() {
        scope.launch { registerWithRelay(getRelayHost(), getRelaySourceName()) }
        startRelayHeartbeat()
    }

    fun pauseRelayHeartbeat() {
        relayHeartbeatJob?.cancel()
        relayHeartbeatJob = null
        disconnectTallyWebSocket()
    }

    fun pingRelayNow() {
        scope.launch { sendRelayPing() }
    }

    fun startRelayHeartbeat() {
        if (relayHeartbeatJob?.isActive == true) return
        val host = normalizeRelayHost(getRelayHost()) ?: return

        relayHeartbeatJob =
            scope.launch {
                sendRelayPing()
                while (true) {
                    delay(10_000L)
                    sendRelayPing()
                }
            }
    }

    fun getRelayHost(): String? = prefs.getString("relay_host", null)

    private fun getRelaySourceName(): String? = prefs.getString("relay_source_name", null)

    private fun getRelayAuthToken(): String? = normalizeRelayToken(prefs.getString("relay_auth_token", null))

    private fun getRelayDeviceId(): String? = prefs.getString("relay_device_id", null)

    private fun saveRelayDeviceId(id: String?) = prefs.edit().putString("relay_device_id", id).apply()

    private fun getBatteryLevel(): Int =
        runCatching {
            (context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
                ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        }.getOrDefault(-1)

    private fun getCurrentSsid(): String =
        runCatching {
            val wifi = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@runCatching ""
            wifi.connectionInfo.ssid?.trim('"') ?: ""
        }.getOrDefault("")

    private fun getNetworkFingerprint(): String {
        val ssid = getCurrentSsid()
        if (ssid.isNotBlank() && ssid != "<unknown ssid>") {
            return "ssid_$ssid"
        }
        // Fallback when location permission is not granted on Android 10+: fingerprint via gateway/subnet IP
        return runCatching {
            val wifi = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val dhcp = wifi?.dhcpInfo
            val gateway = dhcp?.gateway ?: 0
            if (gateway != 0) {
                val gwIp = String.format(
                    "%d.%d.%d.%d",
                    gateway and 0xff,
                    gateway shr 8 and 0xff,
                    gateway shr 16 and 0xff,
                    gateway shr 24 and 0xff,
                )
                "gw_$gwIp"
            } else {
                val localIp = findLocalIpv4Address()
                if (localIp != "127.0.0.1" && localIp.contains('.')) {
                    val subnet = localIp.substringBeforeLast('.')
                    "subnet_$subnet"
                } else {
                    ""
                }
            }
        }.getOrDefault("")
    }

    private fun cacheRelayHost(
        networkKey: String,
        host: String,
    ) {
        if (networkKey.isBlank()) return
        prefs.edit().putString("relay_host_$networkKey", host).apply()
    }

    private fun getCachedRelayHost(networkKey: String): String? {
        if (networkKey.isBlank()) return null
        return prefs.getString("relay_host_$networkKey", null)?.takeIf { it.isNotBlank() }
    }

    fun trySsidCache(): Boolean {
        val key = getNetworkFingerprint()
        if (key.isBlank()) return false
        val cachedHost = getCachedRelayHost(key) ?: return false
        setRelayHost(cachedHost)
        return true
    }

    fun connectTallyWebSocket() {
        tallyWsReconnectEnabled = true
        val host = normalizeRelayHost(getRelayHost()) ?: return
        val deviceId = getRelayDeviceId() ?: return
        if (tallyWs != null) return
        val wsUrl = host.replace("http://", "ws://").replace("https://", "wss://").trimEnd('/') + "/tally"
        val token = getRelayAuthToken() ?: return
        val client =
            OkHttpClient.Builder()
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .build()
        val request = Request.Builder().url(wsUrl).build()
        tallyWs =
            client.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(
                        ws: WebSocket,
                        response: Response,
                    ) {
                        // A successful connection ends the old backoff loop. Leaving the
                        // completed Job referenced caused reconnect state to look active
                        // after a later network loss.
                        tallyWsReconnectJob?.cancel()
                        tallyWsReconnectJob = null
                        ws.send(JSONObject().put("type", "auth").put("deviceId", deviceId).put("token", token).toString())
                    }

                    override fun onMessage(
                        ws: WebSocket,
                        text: String,
                    ) {
                        try {
                            val json = JSONObject(text)
                            if (json.optString("type") == "tally") {
                                val tallyStr = json.optString("tallyState")
                                val tally = runCatching { TallyState.valueOf(tallyStr) }.getOrDefault(TallyState.IDLE)
                                onTallyUpdate?.invoke(tally)
                            } else if (json.optString("type") == "audio") {
                                val audio = Base64.decode(json.optString("data"), Base64.DEFAULT)
                                onRelayAudio?.invoke(audio)
                            }
                        } catch (e: Exception) {
                            android.util.Log.w("RelayMgr", "tally WS onMessage: ${e.message}")
                        }
                    }

                    override fun onClosed(
                        ws: WebSocket,
                        code: Int,
                        reason: String,
                    ) {
                        tallyWs = null
                        if (code == 1008 || code == 4001) {
                            tallyWsReconnectEnabled = false
                            onDiscoveryStatus("Relay WebSocket authentication failed")
                        } else {
                            scheduleWsReconnect()
                        }
                    }

                    override fun onFailure(
                        ws: WebSocket,
                        t: Throwable,
                        response: Response?,
                    ) {
                        tallyWs = null
                        scheduleWsReconnect()
                    }
                },
            )
    }

    fun disconnectTallyWebSocket() {
        tallyWsReconnectEnabled = false
        tallyWsReconnectJob?.cancel()
        tallyWsReconnectJob = null
        tallyWs?.close(1000, "shutdown")
        tallyWs = null
    }

    private fun scheduleWsReconnect() {
        if (!tallyWsReconnectEnabled) return
        if (tallyWsReconnectJob?.isActive == true) return
        val baseDelay = 1000L
        tallyWsReconnectJob =
            scope.launch {
                var attempt = 0
                while (isActive && getRelayDeviceId() != null) {
                    delay(baseDelay shl attempt.coerceAtMost(5)) // exponential backoff 1s→32s
                    if (tallyWs == null) connectTallyWebSocket()
                    attempt++
                }
            }
    }

    private fun normalizeRelayHost(host: String?): String? {
        val trimmed = host?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return when {
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> "http://$trimmed"
        }
    }

    suspend fun registerWithRelay(
        hostOverride: String? = null,
        sourceNameOverride: String? = null,
    ) {
        val host = normalizeRelayHost(hostOverride) ?: normalizeRelayHost(getRelayHost()) ?: return
        val token = getRelayAuthToken()
        if (token == null) {
            onDiscoveryStatus("Register failed: relay token required")
            return
        }
        val ip = findLocalIpv4Address()
        val callbackBase = "http://$ip:8787"
        val name = android.os.Build.MODEL ?: "Android Phone"
        val sourceName = sourceNameOverride?.trim()?.takeIf { it.isNotBlank() } ?: getRelaySourceName()?.takeIf { it.isNotBlank() } ?: name
        val existingId = getRelayDeviceId()
        val batteryLevel = getBatteryLevel()

        val payload =
            JSONObject().apply {
                put("name", name)
                put("sourceName", sourceName)
                put("url", callbackBase)
                put("batteryLevel", batteryLevel)
                if (!existingId.isNullOrBlank()) put("id", existingId)
            }.toString()

        var lastError: String? = null
        for (attempt in 0 until 3) {
            var ok = false
            try {
                withContext(Dispatchers.IO) {
                    val url = URL(host.trimEnd('/') + "/api/register")
                    val conn =
                        (url.openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            doOutput = true
                            setRequestProperty("Content-Type", "application/json; charset=utf-8")
                            setRequestProperty("Authorization", relayAuthorizationHeader(token)!!)
                            connectTimeout = 10000
                            readTimeout = 10000
                        }
                    val t0 = System.currentTimeMillis()
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    lastPingRtt = System.currentTimeMillis() - t0 // ponytail: seed RTT from registration
                    if (code in 200..299) {
                        val responseText = conn.inputStream.bufferedReader().use { it.readText() }
                        val idMatch = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").find(responseText)
                        saveRelayDeviceId(idMatch?.groupValues?.getOrNull(1) ?: existingId)
                        startRelayHeartbeat()
                        connectTallyWebSocket()
                        conn.disconnect()
                        ok = true
                        return@withContext
                    }
                    lastError = "HTTP $code"
                    conn.disconnect()
                }
            } catch (e: Exception) {
                lastError = e.message ?: "Unknown error"
                if (attempt < 2) delay(1500L)
            }
            if (ok) break
        }
        lastError?.let {
            if (hostOverride == null) {
                val networkKey = getNetworkFingerprint()
                val cachedHost = getCachedRelayHost(networkKey)
                if (cachedHost != null && normalizeRelayHost(cachedHost) != host) {
                    setRelayHost(cachedHost)
                    return
                }
            }
            onDiscoveryStatus("Register failed: $it")
        }
    }

    private var lastPingErrorAt = 0L
    // ponytail: rtt from previous ping, relay divides by 2 for one-way latency (no clock sync needed)
    private var lastPingRtt = 0L

    private suspend fun sendRelayPing() {
        val relayHost = normalizeRelayHost(getRelayHost()) ?: return
        val token = getRelayAuthToken() ?: return
        val deviceId = getRelayDeviceId()
        val ip = findLocalIpv4Address()
        val callbackBase = "http://$ip:8787"
        val name = android.os.Build.MODEL ?: "Android Phone"
        val sourceName = getRelaySourceName()?.takeIf { it.isNotBlank() } ?: name

        try {
            val responseCode = withContext(Dispatchers.IO) {
                val url = URL(relayHost.trimEnd('/') + "/api/ping")
                val conn =
                    (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        setRequestProperty("Authorization", relayAuthorizationHeader(token)!!)
                        connectTimeout = 10000
                        readTimeout = 10000
                    }
                val batteryLevel = getBatteryLevel()
                val payload =
                    JSONObject().apply {
                        put("name", name)
                        put("sourceName", sourceName)
                        put("url", callbackBase)
                        put("batteryLevel", batteryLevel)
                        put("rtt", lastPingRtt) // ponytail: previous cycle's RTT, first ping shows 0
                        if (!deviceId.isNullOrBlank()) put("id", deviceId)
                    }.toString()
                val t0 = System.currentTimeMillis()
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val responseCode = conn.responseCode
                conn.disconnect()
                lastPingRtt = System.currentTimeMillis() - t0
                responseCode
            }
            if (responseCode !in 200..299) {
                throw IOException(if (responseCode == 401 || responseCode == 403) "Relay token rejected" else "Relay HTTP $responseCode")
            }
            cacheRelayHost(getNetworkFingerprint(), relayHost)
            lastPingErrorAt = 0
        } catch (e: Exception) {
            val now = System.currentTimeMillis()
            if (now - lastPingErrorAt > 30_000L) {
                lastPingErrorAt = now
                onDiscoveryStatus("Ping failed: ${e.message}")
            }
        }
    }
}

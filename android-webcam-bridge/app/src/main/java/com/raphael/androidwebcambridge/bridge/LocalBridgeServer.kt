package com.raphael.androidwebcambridge.bridge

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ServerSocketFactory
import javax.net.ssl.SSLContext

internal object LocalBridgeRequestLimits {
    const val READ_TIMEOUT_MS = 5_000
    const val MAX_REQUEST_LINE_BYTES = 32 * 1024 + 32
    const val MAX_REQUEST_TARGET_BYTES = 32 * 1024
    const val MAX_HEADER_LINE_BYTES = 8 * 1024
    const val MAX_HEADER_BYTES = 16 * 1024
    const val MAX_HEADER_COUNT = 64
    const val MAX_AUDIO_BYTES = 16 * 1024
    const val MAX_AUDIO_BASE64_LENGTH = 21_848
    const val MAX_ACTIVE_CONNECTIONS = 64
}

internal fun parseQuery(query: String, maxBytes: Int): Map<String, String?>? {
    if (query.isBlank()) return emptyMap()
    if (query.toByteArray(StandardCharsets.UTF_8).size > maxBytes) return null
    return try {
        query.split("&")
            .mapNotNull { part ->
                val index = part.indexOf('=')
                if (index < 0) return@mapNotNull null
                val key = URLDecoder.decode(part.substring(0, index), StandardCharsets.UTF_8.name())
                val value = URLDecoder.decode(part.substring(index + 1), StandardCharsets.UTF_8.name())
                key to value
            }
            .toMap()
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** Reads a CRLF/LF terminated line without allowing the input to grow without bound. */
internal fun readBoundedLine(input: InputStream, maxBytes: Int): String? {
    val bytes = ByteArrayOutputStream(minOf(maxBytes, 256))
    var sawAny = false
    while (true) {
        val value = input.read()
        if (value < 0) return if (sawAny) String(bytes.toByteArray(), StandardCharsets.UTF_8) else null
        sawAny = true
        if (value == '\n'.code) break
        if (value == '\r'.code) continue
        if (bytes.size() >= maxBytes) {
            // Stop immediately on an oversized line. The caller rejects it without draining attacker data.
            return " ".repeat(maxBytes + 1)
        }
        bytes.write(value)
    }
    return String(bytes.toByteArray(), StandardCharsets.UTF_8)
}

class LocalBridgeServer(
    private val port: Int = 8787,
    private val securePort: Int = 8788,
    sslContext: SSLContext? = null,
    private val accessToken: String,
    private val onRemoteUpdate: (Map<String, String?>) -> Unit,
    private val onConnectionStatusChanged: (total: Int) -> Unit,
    private val onServerError: (message: String?) -> Unit,
) {
    init {
        require(accessToken.isNotBlank()) { "Server access token must not be blank" }
    }

    companion object {
        private const val TAG = "LocalBridge"
        private val mjpegPartPrefix = "--frame\r\nContent-Type: image/jpeg\r\n".toByteArray()
        private val mjpegPartSuffix = "\r\n".toByteArray()
    }

    // ponytail: self-signed cert factory, user clicks through one-time browser warning
    private val listenerFactory = ServerSocketFactory.getDefault()
    private val secureListenerFactory = sslContext?.serverSocketFactory
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val latestFrame = AtomicReference(ByteArray(0))
    private val activeConnections = AtomicInteger(0)

    // ponytail: bumped on every submitFrame so clients only resend when a new frame lands
    private val frameSequence = AtomicLong(0L)
    private val currentState = AtomicReference(BridgeState())
    private val activeClients = AtomicInteger(0)

    private var serverSocket: ServerSocket? = null
    private var secureServerSocket: ServerSocket? = null
    private var serverJob: Job? = null

    private val audioClients = mutableListOf<BufferedOutputStream>()
    private var phoneAudioCallback: ((ByteArray) -> Unit)? = null

    fun setPhoneAudioCallback(cb: (ByteArray) -> Unit) {
        phoneAudioCallback = cb
    }

    // ponytail: shared audio bus, synchronized broadcast to all SSE clients
    fun broadcastPhoneAudio(data: ByteArray) {
        synchronized(audioClients) {
            if (audioClients.isEmpty()) return
            val b64 = Base64.encodeToString(data, Base64.NO_WRAP)
            val event = "data:$b64\n\n".toByteArray()
            val itr = audioClients.iterator()
            while (itr.hasNext()) {
                try {
                    itr.next().let { c ->
                        c.write(event)
                        c.flush()
                    }
                } catch (_: Exception) {
                    itr.remove()
                }
            }
        }
    }

    fun updateState(state: BridgeState) {
        currentState.set(state)
    }

    fun submitFrame(frame: ByteArray) {
        latestFrame.set(frame)
        frameSequence.incrementAndGet()
    }

    fun start() {
        if (serverJob?.isActive == true) return
        serverJob =
            scope.launch {
                try {
                    serverSocket = listenerFactory.createServerSocket(port) as ServerSocket
                    launch { acceptClients(serverSocket) }
                    try {
                        secureServerSocket = secureListenerFactory?.createServerSocket(securePort) as? ServerSocket
                        acceptClients(secureServerSocket)
                    } catch (error: Exception) {
                        Log.w(TAG, "secure server socket: ${error.message}")
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "server socket: ${error.message}")
                    onServerError(error.message)
                }
            }
    }

    fun stop() {
        runCatching { serverSocket?.close() }.onFailure { Log.w(TAG, "stop: ${it.message}") }
        runCatching { secureServerSocket?.close() }.onFailure { Log.w(TAG, "secure stop: ${it.message}") }
        serverSocket = null
        secureServerSocket = null
        serverJob?.cancel()
        serverJob = null
        scope.cancel()
    }

    private suspend fun acceptClients(listener: ServerSocket?) {
        while (scope.isActive && listener != null) {
            val socket =
                try {
                    listener.accept()
                } catch (error: SocketException) {
                    if (listener.isClosed) return
                    throw error
                }
            if (activeConnections.incrementAndGet() > LocalBridgeRequestLimits.MAX_ACTIVE_CONNECTIONS) {
                activeConnections.decrementAndGet()
                socket.use { client ->
                    writeText(
                        BufferedOutputStream(client.getOutputStream()),
                        "Too many connections",
                        "text/plain; charset=utf-8",
                        code = 503,
                    )
                }
            } else {
                scope.launch {
                    try {
                        handleClient(socket)
                    } finally {
                        activeConnections.decrementAndGet()
                    }
                }
            }
        }
    }

    // ponytail: swallow SSL handshake failures from plain-HTTP clients hitting the SSL socket
    private suspend fun handleClient(socket: Socket) {
        try {
            socket.use { client ->
                client.soTimeout = LocalBridgeRequestLimits.READ_TIMEOUT_MS
                val input = BufferedInputStream(client.getInputStream())
                val output = BufferedOutputStream(client.getOutputStream())
                val requestLine = readBoundedLine(input, LocalBridgeRequestLimits.MAX_REQUEST_LINE_BYTES)
                if (requestLine == null) return
                if (requestLine.length > LocalBridgeRequestLimits.MAX_REQUEST_LINE_BYTES) {
                    writeText(output, "Bad request", "text/plain; charset=utf-8", code = 400)
                    return@use
                }
                val requestParts = requestLine.split(Regex("\\s+"))
                if (requestParts.size < 2 || requestParts[1].toByteArray(StandardCharsets.UTF_8).size > LocalBridgeRequestLimits.MAX_REQUEST_TARGET_BYTES) {
                    writeText(output, "Bad request", "text/plain; charset=utf-8", code = 400)
                    return@use
                }

                val pathWithQuery = requestParts[1]
                val uri = pathWithQuery.substringBefore("?")
                val query = parseQuery(pathWithQuery.substringAfter("?", ""), LocalBridgeRequestLimits.MAX_REQUEST_TARGET_BYTES)
                if (query == null) {
                    writeText(output, "Bad request", "text/plain; charset=utf-8", code = 400)
                    return@use
                }
                var headerBytes = 0
                var headerCount = 0
                while (true) {
                    val headerLine = readBoundedLine(input, LocalBridgeRequestLimits.MAX_HEADER_LINE_BYTES)
                    if (headerLine == null || headerLine.length > LocalBridgeRequestLimits.MAX_HEADER_LINE_BYTES) {
                        writeText(output, "Bad request", "text/plain; charset=utf-8", code = 400)
                        return@use
                    }
                    headerBytes += headerLine.toByteArray(StandardCharsets.UTF_8).size + 2
                    if (headerBytes > LocalBridgeRequestLimits.MAX_HEADER_BYTES || ++headerCount > LocalBridgeRequestLimits.MAX_HEADER_COUNT) {
                        writeText(output, "Bad request", "text/plain; charset=utf-8", code = 400)
                        return@use
                    }
                    if (headerLine.isBlank()) break
                }

                if (LocalBridgeAuthorization.requiresAuthorization(uri) &&
                    !LocalBridgeAuthorization.hasValidAccessToken(accessToken, query["token"])
                ) {
                    writeText(output, "Unauthorized", "text/plain; charset=utf-8", code = 401)
                    return@use
                }
                val updateParameters = query - "token"

                when {
                    uri == "/" -> writeText(output, BridgeHtmlAssets.landingPage(accessToken), "text/html; charset=utf-8")
                    uri == "/dashboard" -> writeText(output, BridgeHtmlAssets.dashboardPage(accessToken), "text/html; charset=utf-8")
                    uri == "/obs-bridge" -> writeText(output, BridgeHtmlAssets.obsBridgePage(accessToken), "text/html; charset=utf-8")
                    uri == "/api/state" -> writeText(output, currentState.get().toJson().toString(), "application/json; charset=utf-8")
                    uri == "/api/tally" -> {
                        scope.launch { onRemoteUpdate(updateParameters) }
                        writeText(
                            output,
                            JSONObject().put("ok", true).put("message", "tally updated").toString(),
                            "application/json; charset=utf-8",
                        )
                    }
                    uri == "/api/settings" -> {
                        scope.launch { onRemoteUpdate(updateParameters) }
                        writeText(
                            output,
                            JSONObject().put("ok", true).put("message", "settings updated").toString(),
                            "application/json; charset=utf-8",
                        )
                    }
                    uri == "/api/audio/in" -> {
                        val raw = query["d"]
                        if (raw.isNullOrEmpty()) {
                            writeText(output, "Audio data required", "text/plain; charset=utf-8", code = 400)
                            return@use
                        }
                        if (raw.length > LocalBridgeRequestLimits.MAX_AUDIO_BASE64_LENGTH) {
                            writeText(output, "Audio payload too large", "text/plain; charset=utf-8", code = 413)
                            return@use
                        }
                        val data = try {
                            java.util.Base64.getDecoder().decode(raw)
                        } catch (_: IllegalArgumentException) {
                            writeText(output, "Invalid audio data", "text/plain; charset=utf-8", code = 400)
                            return@use
                        }
                        if (data.size > LocalBridgeRequestLimits.MAX_AUDIO_BYTES) {
                            writeText(output, "Audio payload too large", "text/plain; charset=utf-8", code = 413)
                            return@use
                        }
                        phoneAudioCallback?.invoke(data)
                        writeText(output, "{}", "application/json")
                    }
                    uri == "/api/audio/out" -> {
                        output.write("HTTP/1.1 200 OK\r\n".toByteArray())
                        output.write("Content-Type: text/event-stream\r\n".toByteArray())
                        output.write("Cache-Control: no-cache\r\n\r\n".toByteArray())
                        output.flush()
                        synchronized(audioClients) { audioClients.add(output) }
                        try {
                            // A peer closing an idle SSE stream doesn't clear Socket.isConnected.
                            // Comment frames detect disconnects without generating audio events.
                            while (scope.isActive) {
                                delay(2_000L)
                                synchronized(audioClients) {
                                    if (output !in audioClients) return@use
                                    output.write(": keepalive\n\n".toByteArray())
                                    output.flush()
                                }
                            }
                        } catch (_: java.io.IOException) {
                            // A disconnected browser is normal.
                        } finally {
                            synchronized(audioClients) { audioClients.remove(output) }
                        }
                    }
                    uri == "/stream.mjpg" || uri.startsWith("/stream") -> writeMjpeg(client, output)
                    else -> writeText(output, "Not found", "text/plain; charset=utf-8", code = 404)
                }
                // ponytail: graceful shutdown — FIN + delay so peer reads response before close() sends RST
                if (uri != "/stream.mjpg" && !uri.startsWith("/stream") && uri != "/api/audio/out") {
                    runCatching { client.shutdownOutput() }
                    delay(10)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "handleClient: ${e.message}")
        }
    }

    private suspend fun writeMjpeg(
        socket: Socket,
        output: BufferedOutputStream,
    ) {
        output.write(
            (
                "HTTP/1.1 200 OK\r\n" +
                    "Cache-Control: no-cache, no-store, must-revalidate\r\n" +
                    "Pragma: no-cache\r\n" +
                    "Connection: keep-alive\r\n" +
                    "Content-Type: multipart/x-mixed-replace; boundary=frame\r\n\r\n"
            ).toByteArray(),
        )
        output.flush()

        onConnectionStatusChanged(activeClients.incrementAndGet())

        // ponytail: only send once per new frame, skip repeats, drop frames if client lags
        var lastSentSequence = -1L
        try {
            while (socket.isConnected && !socket.isClosed && scope.isActive) {
                val sequence = frameSequence.get()
                if (sequence == lastSentSequence) {
                    delay(2L)
                    continue
                }
                lastSentSequence = sequence
                val frame = latestFrame.get()
                if (frame.isNotEmpty()) {
                    output.write(mjpegPartPrefix)
                    output.write("Content-Length: ${frame.size}\r\n\r\n".toByteArray())
                    output.write(frame)
                    output.write(mjpegPartSuffix)
                    output.flush()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "mjpeg loop: ${e.message}")
        } finally {
            onConnectionStatusChanged(activeClients.decrementAndGet())
        }
    }

    private fun writeText(
        output: BufferedOutputStream,
        body: String,
        contentType: String,
        code: Int = 200,
    ) {
        val statusText =
            when (code) {
                200 -> "OK"
                401 -> "Unauthorized"
                404 -> "Not Found"
                400 -> "Bad Request"
                413 -> "Payload Too Large"
                503 -> "Service Unavailable"
                else -> "Error"
            }
        val header =
            buildString {
                append("HTTP/1.1 ")
                append(code)
                append(" ")
                append(statusText)
                append("\r\n")
                append("Content-Type: ")
                append(contentType)
                append("\r\n")
                append("Cache-Control: no-store\r\n")
                append("Referrer-Policy: no-referrer\r\n")
                append("Content-Length: ")
                append(body.toByteArray(StandardCharsets.UTF_8).size)
                append("\r\n")
                append("Connection: close\r\n\r\n")
                append(body)
            }
        output.write(header.toByteArray(StandardCharsets.UTF_8))
        output.flush()
    }

    private suspend fun handleWebSocketStream(
        socket: Socket,
        output: BufferedOutputStream,
        client: Socket,
    ) {
        try {
            // Read WebSocket handshake headers to find Sec-WebSocket-Key
            val reader = BufferedReader(InputStreamReader(BufferedInputStream(client.getInputStream()), StandardCharsets.UTF_8))
            var wsKey = ""
            val guid = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) break
                val colonIndex = line.indexOf(':')
                if (colonIndex > 0) {
                    val headerName = line.substring(0, colonIndex).trim()
                    if (headerName.equals("Sec-WebSocket-Key", ignoreCase = true)) {
                        wsKey = line.substring(colonIndex + 1).trim()
                    }
                }

            }
            val acceptHash = java.util.Base64.getEncoder().encodeToString(
                java.security.MessageDigest.getInstance("SHA-1").digest(
                    (wsKey + guid).toByteArray(Charsets.UTF_8)
                )
            )
            val handshakeResponse = (
                    "HTTP/1.1 101 Switching Protocols\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: $acceptHash\r\n" +
                    "\r\n"
                )
            output.write(handshakeResponse.toByteArray(StandardCharsets.UTF_8))
            output.flush()

            onConnectionStatusChanged(activeClients.incrementAndGet())
            try {
                val inputStream = client.getInputStream()
                while (socket.isConnected && !socket.isClosed && scope.isActive) {
                    val frame = latestFrame.get()
                    if (frame.isNotEmpty()) {
                        val payload = frame
                        val len = payload.size
                        val header = ByteArray(2 + if (len < 126) 1 else 2)
                        header[0] = 0x82.toByte()
                        if (len < 126) {
                            header[1] = len.toByte()
                            output.write(header, 0, 2)
                        } else {
                            header[1] = 126.toByte()
                            val extLen = ByteArray(2)
                            extLen[0] = (len shr 8 and 0xFF).toByte()
                            extLen[1] = (len and 0xFF).toByte()
                            output.write(header, 0, 2)
                            output.write(extLen)
                        }
                        output.write(payload)
                        output.flush()
                    } else {
                        delay(100L)
                    }
                    if (inputStream.available() > 0) {
                        val discard = ByteArray(minOf(1024, inputStream.available()))
                        inputStream.read(discard)
                    } else {
                        delay(5L)
                    }
                }
            } finally {
                onConnectionStatusChanged(activeClients.decrementAndGet())
            }
        } catch (e: Exception) {
            Log.w(TAG, "websocket stream: ${e.message}")
        }
    }
}

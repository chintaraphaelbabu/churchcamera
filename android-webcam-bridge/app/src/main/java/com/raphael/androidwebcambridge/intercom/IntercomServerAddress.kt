package com.raphael.androidwebcambridge.intercom

import java.net.URI

/** A manually entered or QR-provided control-server address. */
data class IntercomServerAddress(
    val host: String,
    val port: Int,
    val path: String,
    val secure: Boolean,
) {
    val controlUrl: String
        get() = "${if (secure) "wss" else "ws"}://$authority$path"

    val tokenUrl: String
        get() = "${if (secure) "https" else "http"}://$authority/api/livekit-token"

    private val authority: String
        get() = "${if (host.contains(':')) "[$host]" else host}:$port"

    companion object {
        private const val DEFAULT_CONTROL_PORT = 8765

        /** Accepts a server origin or its control websocket URL, as used by server QR codes. */
        fun parse(value: String): IntercomServerAddress? {
            val input = value.trim().takeIf(String::isNotEmpty) ?: return null
            val normalized = when {
                input.startsWith("ws://", true) || input.startsWith("wss://", true) ||
                    input.startsWith("http://", true) || input.startsWith("https://", true) -> input
                else -> "http://$input"
            }
            val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
            val host = uri.host?.takeIf(String::isNotBlank) ?: return null
            if (uri.userInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
            val secure = uri.scheme.equals("https", true) || uri.scheme.equals("wss", true)
            val port = uri.port.takeIf { it in 1..65535 } ?: if (secure) 443 else DEFAULT_CONTROL_PORT
            val path = uri.path.orEmpty().trimEnd('/').let { path ->
                if (path.isEmpty() || path == "/") "/ws" else path
            }
            return IntercomServerAddress(host, port, path, secure)
        }
    }
}

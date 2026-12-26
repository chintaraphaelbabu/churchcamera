package com.raphael.androidwebcambridge.bridge

import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

class LocalBridgeServerEndpointTest {
    @Test
    fun protectedRoutesRejectMalformedAndOversizedRequests() {
        val port = ServerSocket(0).use { it.localPort }
        var serverError: String? = null
        val server =
            LocalBridgeServer(
                port = port,
                securePort = port + 1,
                accessToken = "endpoint-secret",
                onRemoteUpdate = {},
                onConnectionStatusChanged = {},
                onServerError = { error -> serverError = error },
            )

        server.start()
        try {
            awaitServer(port)
            assertTrue("local bridge reported an error: $serverError", serverError == null)

            assertTrue(httpRequest(port, "/api/state").contains("HTTP/1.1 401 Unauthorized"))
            assertTrue(
                httpRequest(port, "/api/unknown?token=endpoint-secret")
                    .contains("HTTP/1.1 404 Not Found"),
            )
            assertTrue(
                httpRequest(port, "/api/settings?token=endpoint-secret&bad=%zz")
                    .contains("HTTP/1.1 400 Bad Request"),
            )
            assertTrue(
                httpRequest(port, "/api/audio/in?token=endpoint-secret&d=not-base64")
                    .contains("HTTP/1.1 400 Bad Request"),
            )
            assertTrue(
                httpRequest(
                    port,
                    "/api/audio/in?token=endpoint-secret&d=${"A".repeat(LocalBridgeRequestLimits.MAX_AUDIO_BASE64_LENGTH + 1)}",
                ).contains("HTTP/1.1 413 Payload Too Large"),
            )
            assertTrue(
                httpRequest(port, "/${"x".repeat(LocalBridgeRequestLimits.MAX_REQUEST_TARGET_BYTES)}")
                    .contains("HTTP/1.1 400 Bad Request"),
            )
        } finally {
            server.stop()
        }
    }

    @Test
    fun disconnectedAudioStreamsReleaseConnectionSlotsEvenWhenSilent() {
        val port = ServerSocket(0).use { it.localPort }
        val server =
            LocalBridgeServer(
                port = port,
                accessToken = "endpoint-secret",
                onRemoteUpdate = {},
                onConnectionStatusChanged = {},
                onServerError = { throw AssertionError(it) },
            )
        server.start()
        try {
            awaitServer(port)
            val deadline = System.nanoTime() + 10_000_000_000L
            var accepted = 0
            while (accepted <= LocalBridgeRequestLimits.MAX_ACTIVE_CONNECTIONS && System.nanoTime() < deadline) {
                val status =
                    Socket("127.0.0.1", port).use { socket ->
                        socket.soTimeout = 2_000
                        socket.setSoLinger(true, 0)
                        socket.getOutputStream().write(
                            "GET /api/audio/out?token=endpoint-secret HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray(),
                        )
                        socket.getInputStream().bufferedReader().readLine()
                    }
                when (status) {
                    "HTTP/1.1 200 OK" -> accepted++
                    "HTTP/1.1 503 Service Unavailable" -> Thread.sleep(100)
                    else -> throw AssertionError("unexpected audio response: $status")
                }
            }
            assertTrue("silent streams exhausted connection slots", accepted > LocalBridgeRequestLimits.MAX_ACTIVE_CONNECTIONS)
        } finally {
            server.stop()
        }
    }

    private fun awaitServer(port: Int) {
        var started = false
        repeat(40) {
            if (started) return@repeat
            try {
                Socket("127.0.0.1", port).use { }
                started = true
            } catch (_: Exception) {
                Thread.sleep(25)
            }
        }
        if (!started) throw AssertionError("local bridge server did not start")
    }

    private fun httpRequest(
        port: Int,
        target: String,
    ): String {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 2_000
            val output = socket.getOutputStream()
            output.write(
                "GET $target HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray(
                    StandardCharsets.UTF_8,
                ),
            )
            output.flush()
            return String(socket.getInputStream().readBytes(), StandardCharsets.UTF_8)
        }
    }
}

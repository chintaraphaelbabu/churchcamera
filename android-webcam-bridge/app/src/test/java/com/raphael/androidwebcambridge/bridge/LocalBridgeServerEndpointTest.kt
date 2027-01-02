package com.raphael.androidwebcambridge.bridge

import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LocalBridgeServerEndpointTest {
    @Test
    fun stopReleasesIdleMjpegClientWithoutAnotherFrame() {
        val port = ServerSocket(0).use { it.localPort }
        val counts = LinkedBlockingQueue<Int>()
        val server = LocalBridgeServer(
            port = port,
            accessToken = "endpoint-secret",
            onRemoteUpdate = {},
            onConnectionStatusChanged = { counts.add(it) },
            onServerError = {},
        )
        server.start()
        try {
            awaitServer(port)
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 2_000
                socket.getOutputStream().write(
                    "GET /stream.mjpg?token=endpoint-secret HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray(),
                )
                assertTrue(counts.poll(2, TimeUnit.SECONDS) == 1)
                server.stop()
                assertTrue(counts.poll(2, TimeUnit.SECONDS) == 0)
                assertTrue(socket.getInputStream().bufferedReader().readText().endsWith("boundary=frame\r\n\r\n"))
            }
        } finally {
            server.stop()
        }
    }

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

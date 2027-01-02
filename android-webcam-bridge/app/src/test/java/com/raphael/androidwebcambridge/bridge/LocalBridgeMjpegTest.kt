package com.raphael.androidwebcambridge.bridge

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Socket

class LocalBridgeMjpegTest {
    private val counts = mutableListOf<Int>()
    private val server = LocalBridgeServer(
        accessToken = "test",
        onRemoteUpdate = {},
        onConnectionStatusChanged = { counts.add(it) },
        onServerError = {},
    )

    private class ConnectedSocket : Socket() {
        override fun isConnected() = true
    }

    private fun part(value: String) =
        "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: 1\r\n\r\n$value\r\n"

    @After
    fun stop() = server.stop()

    @Test
    fun lateClientGetsLatestAndEachResubmissionOnce() = runBlocking {
        val frame = "A".toByteArray()
        server.submitFrame("X".toByteArray())
        server.submitFrame(frame)
        val sink = ByteArrayOutputStream()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            server.writeMjpeg(ConnectedSocket(), BufferedOutputStream(sink))
        }
        assertEquals(part("A"), sink.toString().substringAfter("\r\n\r\n"))
        server.submitFrame(frame)
        yield()
        server.submitFrame(byteArrayOf())
        yield()
        job.cancelAndJoin()
        server.submitFrame(frame)
        yield()
        assertEquals(part("A").repeat(2), sink.toString().substringAfter("\r\n\r\n"))
        assertEquals(listOf(1, 0), counts)
    }

    @Test
    fun slowWriterSkipsIntermediateFramesAndDisconnectReleasesClient() = runBlocking {
        val sink = object : ByteArrayOutputStream() {
            var flushes = 0

            override fun flush() {
                when (++flushes) {
                    2 -> {
                        // Publish a burst before the first part finishes flushing.
                        repeat(100) { server.submitFrame("B".toByteArray()) }
                        server.submitFrame("C".toByteArray())
                    }
                    3 -> throw IOException("peer dropped")
                }
            }
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                server.writeMjpeg(ConnectedSocket(), BufferedOutputStream(sink))
            } catch (error: IOException) {
                assertEquals("peer dropped", error.message)
            }
        }
        assertEquals("", sink.toString().substringAfter("\r\n\r\n"))
        server.submitFrame("A".toByteArray())
        yield()
        assertTrue(job.isCompleted)
        server.submitFrame("D".toByteArray())
        yield()
        assertEquals(part("A") + part("C"), sink.toString().substringAfter("\r\n\r\n"))
        assertEquals(listOf(1, 0), counts)
    }
}

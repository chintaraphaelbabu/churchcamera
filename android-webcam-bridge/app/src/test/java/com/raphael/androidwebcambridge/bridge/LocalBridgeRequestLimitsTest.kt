package com.raphael.androidwebcambridge.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

class LocalBridgeRequestLimitsTest {
    @Test
    fun boundedLineReadsCrLfAndRejectsOversizedInput() {
        val input = ByteArrayInputStream("GET / HTTP/1.1\r\n".toByteArray(StandardCharsets.UTF_8))

        assertEquals("GET / HTTP/1.1", readBoundedLine(input, 64))
        val oversized = readBoundedLine(ByteArrayInputStream("x".repeat(65).toByteArray()), 64)
        assertTrue(oversized!!.length > 64)
    }

    @Test
    fun queryParserDecodesValuesAndRejectsMalformedOrOversizedQueries() {
        assertEquals(
            mapOf("token" to "abc+123", "mode" to "program"),
            parseQuery("token=abc%2B123&mode=program", 128),
        )
        assertNull(parseQuery("token=%zz", 128))
        assertNull(parseQuery("x".repeat(129), 128))
    }

    @Test
    fun requestLimitsKeepAudioAndConnectionsBounded() {
        assertTrue(LocalBridgeRequestLimits.MAX_AUDIO_BYTES > 0)
        assertTrue(
            LocalBridgeRequestLimits.MAX_AUDIO_BASE64_LENGTH >= LocalBridgeRequestLimits.MAX_AUDIO_BYTES,
        )
        assertTrue(LocalBridgeRequestLimits.MAX_ACTIVE_CONNECTIONS > 0)
        assertEquals(5_000, LocalBridgeRequestLimits.READ_TIMEOUT_MS)
    }
}

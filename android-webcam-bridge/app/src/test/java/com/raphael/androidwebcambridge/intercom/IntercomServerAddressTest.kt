package com.raphael.androidwebcambridge.intercom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IntercomServerAddressTest {
    @Test
    fun parsesAddressAndControlWebSocketUrls() {
        assertEquals(
            "ws://192.168.1.20:8080/ws",
            IntercomServerAddress.parse("192.168.1.20:8080")?.controlUrl,
        )
        assertEquals(
            "ws://192.168.1.20:8765/ws",
            IntercomServerAddress.parse("192.168.1.20")?.controlUrl,
        )
        assertEquals(
            "wss://comms.example:443/custom/ws",
            IntercomServerAddress.parse("wss://comms.example/custom/ws")?.controlUrl,
        )
    }

    @Test
    fun rejectsUrlsWithCredentialsOrQuery() {
        assertNull(IntercomServerAddress.parse("http://user@host:8080"))
        assertNull(IntercomServerAddress.parse("http://host:8080/?token=secret"))
        assertNull(IntercomServerAddress.parse(""))
    }
}

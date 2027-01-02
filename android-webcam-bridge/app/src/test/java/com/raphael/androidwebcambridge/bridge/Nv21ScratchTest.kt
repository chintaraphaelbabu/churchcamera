package com.raphael.androidwebcambridge.bridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import java.nio.ByteBuffer

class Nv21ScratchTest {
    @Test
    fun reusesStorageAndOverwritesBothPlanesWithinTheirLimits() {
        val scratch = Nv21Scratch()
        val first = scratch.pack(ByteBuffer.allocate(4), ByteBuffer.allocate(2))
        val y =
            ByteBuffer.allocateDirect(5).apply {
                put(byteArrayOf(1, 2, 3, 4))
                limit(4)
            }
        val v = ByteBuffer.wrap(byteArrayOf(0, 5, 6, 0), 1, 2)
        val second = scratch.pack(y, v)

        assertSame(first, second)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), second)
    }

    @Test
    fun resizesInBothDirectionsWithNoStaleTail() {
        val scratch = Nv21Scratch()
        for (size in listOf(16, 4, 16)) {
            val y = ByteArray(size) { size.toByte() }
            val v = ByteArray(size / 2 - 1) { 7 }
            assertArrayEquals(y + v, scratch.pack(ByteBuffer.wrap(y), ByteBuffer.wrap(v)))
        }
    }

    @Test
    fun newBindingCannotOverwriteAnInFlightFrame() {
        val first = Nv21Scratch().pack(ByteBuffer.wrap(byteArrayOf(1, 2)), ByteBuffer.allocate(1))
        val second = Nv21Scratch().pack(ByteBuffer.allocate(2), ByteBuffer.allocate(1))

        assertNotSame(first, second)
        assertArrayEquals(byteArrayOf(1, 2, 0), first)
    }
}

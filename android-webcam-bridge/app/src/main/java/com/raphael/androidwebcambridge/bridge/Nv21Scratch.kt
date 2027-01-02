package com.raphael.androidwebcambridge.bridge

import java.nio.ByteBuffer

internal class Nv21Scratch {
    private var bytes = ByteArray(0)

    /** Borrowed until the next pack on this analyzer. Only the encoded JPEG may escape. */
    fun pack(
        y: ByteBuffer,
        v: ByteBuffer,
    ): ByteArray {
        y.rewind() // Focus peaking may have advanced the luma plane.
        val ySize = y.remaining()
        val vSize = v.remaining()
        val size = ySize + vSize
        if (bytes.size != size) bytes = ByteArray(size)
        y.get(bytes, 0, ySize)
        v.get(bytes, ySize, vSize)
        return bytes
    }
}

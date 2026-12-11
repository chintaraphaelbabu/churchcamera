package com.raphael.androidwebcambridge.bridge

/** Public stepping rules shared by hardware and UI exposure controls. */
object ExposureControlPolicy {
    private val shutterSpeedsMs = intArrayOf(0, 1, 2, 4, 8, 15, 30, 60, 120, 250, 500)

    fun nextShutterSpeed(
        currentMs: Int,
        direction: Int,
    ): Int {
        val currentIndex = shutterSpeedsMs.indexOf(currentMs).coerceAtLeast(0)
        val nextIndex = (currentIndex + direction.coerceIn(-1, 1)).coerceIn(shutterSpeedsMs.indices)
        return shutterSpeedsMs[nextIndex]
    }
}

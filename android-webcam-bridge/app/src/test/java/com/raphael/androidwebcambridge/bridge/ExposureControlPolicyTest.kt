package com.raphael.androidwebcambridge.bridge

import org.junit.Assert.assertEquals
import org.junit.Test

class ExposureControlPolicyTest {
    @Test
    fun shutterStepsUpFromAutoToTheShortestManualExposure() {
        assertEquals(1, ExposureControlPolicy.nextShutterSpeed(0, 1))
    }
}

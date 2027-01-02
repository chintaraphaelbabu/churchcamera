package com.raphael.androidwebcambridge.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusPeakingOverlayTest {
    private val overlay = FocusPeakingOverlay<Int>()

    @Test
    fun detachDropsOverlayAndResumeUsesExistingPreference() {
        overlay.enabled = true
        overlay.update { error("No preview yet") }
        overlay.previewBound = true
        overlay.update { 1 }
        assertEquals(1, overlay.bitmap)

        overlay.previewBound = false
        assertNull(overlay.bitmap)
        overlay.update { error("Hidden preview") }
        assertTrue(overlay.enabled)

        overlay.previewBound = true
        assertNull(overlay.bitmap)
        overlay.update { 2 }
        assertEquals(2, overlay.bitmap)
    }

    @Test
    fun disablingClearsOverlayAndStaysOffAcrossResume() {
        overlay.previewBound = true
        overlay.update { error("Disabled by default") }
        overlay.enabled = true
        overlay.update { 1 }
        overlay.enabled = false
        assertNull(overlay.bitmap)
        overlay.previewBound = false
        overlay.previewBound = true
        overlay.update { error("Still disabled") }
    }

    @Test
    fun frameFinishingAfterReattachCannotPublishToNewPreview() {
        overlay.enabled = true
        overlay.previewBound = true
        overlay.update {
            overlay.previewBound = false
            overlay.previewBound = true
            1
        }
        assertNull(overlay.bitmap)
    }
}

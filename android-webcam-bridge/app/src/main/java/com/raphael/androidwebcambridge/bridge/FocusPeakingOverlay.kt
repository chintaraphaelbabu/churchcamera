package com.raphael.androidwebcambridge.bridge

// The main thread controls visibility and preference. The analyzer writes only to
// the session it started with, so an in-flight frame cannot repopulate a new preview.
internal class FocusPeakingOverlay<T> {
    internal class Session<T> {
        @Volatile var bitmap: T? = null
    }

    @Volatile private var session: Session<T>? = null

    var enabled = false
        set(value) {
            field = value
            updateSession()
        }

    var previewBound = false
        set(value) {
            field = value
            updateSession()
        }

    private fun updateSession() {
        if (!enabled || !previewBound) {
            session = null
        } else if (session == null) {
            session = Session()
        }
    }

    val bitmap: T? get() = session?.bitmap

    inline fun update(compute: () -> T?) {
        val current = session ?: return
        current.bitmap = compute()
    }
}

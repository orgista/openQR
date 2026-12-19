package com.orgista.openqr

/** Elapsed realtime only; empty frames do not extend the camera lease. */
class ScanIdleCap {
    private var lastDetectionAtMs = 0L
    fun start(nowMs: Long) { lastDetectionAtMs = nowMs }
    fun detected(nowMs: Long, hasDetection: Boolean) {
        if (hasDetection) lastDetectionAtMs = nowMs
    }
    fun remainingMs(nowMs: Long): Long = (TIMEOUT_MS - (nowMs - lastDetectionAtMs)).coerceAtLeast(0L)
    fun expired(nowMs: Long): Boolean = remainingMs(nowMs) == 0L
    companion object { const val TIMEOUT_MS = 10 * 60 * 1000L }
}

package com.orgista.openqr.camera

internal data class AnalysisSize(val width: Int, val height: Int, val minFrameDurationNs: Long) {
    val area: Long get() = width.toLong() * height
}

/**
 * Largest YUV output advertised for 30 fps, up to 1920 px a side: decoding cost grows with
 * the frame, and a larger output a later OS adds would not read codes any better.
 * Unknown timings use the same bound.
 */
internal fun chooseAnalysisSize(sizes: List<AnalysisSize>): AnalysisSize? {
    val bounded = sizes.filter { it.width <= 1920 && it.height <= 1920 }
    return bounded.filter { it.minFrameDurationNs in 1..33_333_334L }.maxByOrNull { it.area }
        ?: bounded.maxByOrNull { it.area }
        ?: sizes.minByOrNull { it.area }
}

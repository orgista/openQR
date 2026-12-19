package com.orgista.openqr.camera

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import com.google.zxing.BarcodeFormat
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.qrcode.QRCodeWriter
import com.orgista.openqr.selection.DecodedQr

/**
 * Debug builds only: a still camera view of real QR images, run through the real
 * decoder, so Meta Spatial Simulator (no passthrough camera) can show scanning UI.
 */
class SimulatedScene(
    payloads: List<String>,
    private val onPreviewFrame: (Bitmap) -> Unit,
    private val onQrDetected: (List<DecodedQr>) -> Unit,
) {
    private val frame: Bitmap = drawFrame(payloads)
    private val codes: List<DecodedQr> = QrCodeDecoder().decodeSource(luminance(frame))
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    var previewWanted = false
    var decodeEnabled = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            if (previewWanted) onPreviewFrame(frame)
            if (decodeEnabled) onQrDetected(codes)
            handler.postDelayed(this, FRAME_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.post(tick)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
    }

    private companion object {
        const val FRAME_MS = 100L
        const val WIDTH = 1280
        const val HEIGHT = 960
        const val CODE_SIZE = 300

        fun drawFrame(payloads: List<String>): Bitmap {
            val pixels = IntArray(WIDTH * HEIGHT) { Color.rgb(120, 120, 120) }
            val step = WIDTH / (payloads.size + 1)
            payloads.forEachIndexed { index, raw ->
                val matrix = QRCodeWriter().encode(raw, BarcodeFormat.QR_CODE, CODE_SIZE, CODE_SIZE)
                val left = step * (index + 1) - CODE_SIZE / 2
                val top = (HEIGHT - CODE_SIZE) / 2 + if (index % 2 == 0) -120 else 120
                for (y in 0 until CODE_SIZE) for (x in 0 until CODE_SIZE) {
                    pixels[(top + y) * WIDTH + left + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            return Bitmap.createBitmap(pixels, WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        }

        fun luminance(bitmap: Bitmap): RGBLuminanceSource {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
        }
    }
}

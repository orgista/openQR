package com.orgista.openqr.camera

import android.media.Image
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.ResultPoint
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.orgista.openqr.selection.DecodedQr
import com.orgista.openqr.selection.QrBounds
import java.nio.ByteBuffer
import java.util.EnumMap

class QrCodeDecoder {
    private val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
        put(DecodeHintType.POSSIBLE_FORMATS, listOf(com.google.zxing.BarcodeFormat.QR_CODE))
        put(DecodeHintType.TRY_HARDER, true)
    }
    private val multiReader = QRCodeMultiReader()
    private val reader = MultiFormatReader().apply { setHints(hints) }

    fun decode(image: Image): List<DecodedQr> {
        if (image.format != android.graphics.ImageFormat.YUV_420_888) {
            return emptyList()
        }

        val plane = image.planes.firstOrNull() ?: return emptyList()
        val width = image.width
        val height = image.height
        val data = plane.toLumaByteArray(width, height)
        val source = RotatableLuminanceSource(data, width, height)

        return decodeSource(source)
    }

    private fun Image.Plane.toLumaByteArray(width: Int, height: Int): ByteArray {
        val rowStride = rowStride
        val pixelStride = pixelStride
        val buffer = buffer.duplicate()
        val out = ByteArray(width * height)
        copyPlane(buffer, width, height, rowStride, pixelStride, out)
        return out
    }

    private fun copyPlane(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        out: ByteArray
    ) {
        val rowData = ByteArray(rowStride)
        var outputOffset = 0
        for (row in 0 until height) {
            val rowStart = row * rowStride
            buffer.position(rowStart)
            if (pixelStride == 1) {
                buffer.get(out, outputOffset, width)
                outputOffset += width
            } else {
                // The last row may end without padding: read what is there.
                buffer.get(rowData, 0, minOf(rowStride, buffer.remaining()))
                for (col in 0 until width) {
                    out[outputOffset++] = rowData[col * pixelStride]
                }
            }
        }
    }

    private var emptyFrames = 0

    internal fun decodeSource(source: com.google.zxing.LuminanceSource): List<DecodedQr> {
        val full = decodeSingleSource(source)
        if (full.isNotEmpty()) {
            emptyFrames = 0
            return full
        }
        emptyFrames = (emptyFrames + 1) % 3
        if (emptyFrames != 0 || !source.isCropSupported || source.width < 2 || source.height < 2) return full
        return decodeRegions(source, full)
    }

    internal fun decodeRegions(source: com.google.zxing.LuminanceSource, full: List<DecodedQr>): List<DecodedQr> {
        val combined = full.toMutableList()
        val halfWidth = source.width / 2
        val halfHeight = source.height / 2
        val regions = listOf(
            intArrayOf(0, 0, halfWidth, source.height),
            intArrayOf(halfWidth, 0, source.width - halfWidth, source.height),
            intArrayOf(0, 0, source.width, halfHeight),
            intArrayOf(0, halfHeight, source.width, source.height - halfHeight),
        )
        for ((left, top, width, height) in regions) {
            for (code in decodeSingleSource(source.crop(left, top, width, height))) {
                val bounds = code.bounds?.let {
                    QrBounds(
                        (left + it.left * width) / source.width,
                        (top + it.top * height) / source.height,
                        (left + it.right * width) / source.width,
                        (top + it.bottom * height) / source.height,
                    )
                }
                // The full frame and multiple regions can rediscover the same physical code.
                // Preserve separate physical codes with the same payload at different positions.
                if (combined.none { it.raw == code.raw && sameArea(it.bounds, bounds) }) {
                    combined += code.copy(bounds = bounds)
                }
            }
        }
        return combined
    }

    private fun sameArea(a: QrBounds?, b: QrBounds?): Boolean = a == null || b == null ||
        (a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom)

    private fun decodeSingleSource(source: com.google.zxing.LuminanceSource): List<DecodedQr> {
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        return try {
            val results = try {
                multiReader.decodeMultiple(bitmap, hints)
            } catch (_: NotFoundException) {
                emptyArray()
            }
            val candidates = if (results.isNotEmpty()) results else arrayOf(reader.decodeWithState(bitmap))
            candidates.map { result ->
                DecodedQr(result.text, qrBounds(result.resultPoints ?: emptyArray(), source.width, source.height))
            }
        } catch (_: NotFoundException) {
            emptyList()
        } finally {
            reader.reset()
            multiReader.reset()
        }
    }
}

/** Finder centres approximate the code area; infer the fourth corner and pad to the edges. */
internal fun qrBounds(points: Array<ResultPoint>, width: Int, height: Int): QrBounds? {
    if (width <= 0 || height <= 0 || points.isEmpty() || points.any { !it.x.isFinite() || !it.y.isFinite() }) return null
    val corners = points.toMutableList()
    if (points.size >= 3) {
        corners += ResultPoint(points[0].x + points[2].x - points[1].x, points[0].y + points[2].y - points[1].y)
    }
    val left = corners.minOf { it.x } / width
    val right = corners.maxOf { it.x } / width
    val top = corners.minOf { it.y } / height
    val bottom = corners.maxOf { it.y } / height
    val padX = (right - left) * 0.25f
    val padY = (bottom - top) * 0.25f
    return QrBounds((left - padX).coerceIn(0f, 1f), (top - padY).coerceIn(0f, 1f),
        (right + padX).coerceIn(0f, 1f), (bottom + padY).coerceIn(0f, 1f))
}

internal class RotatableLuminanceSource(
    private val luminanceData: ByteArray,
    private val dataWidth: Int,
    private val dataHeight: Int
) : com.google.zxing.LuminanceSource(dataWidth, dataHeight) {
    override fun getRow(y: Int, row: ByteArray?): ByteArray {
        require(y in 0 until height)
        val start = y * width
        val target = row?.takeIf { it.size >= width } ?: ByteArray(width)
        System.arraycopy(luminanceData, start, target, 0, width)
        return target
    }

    override fun getMatrix(): ByteArray = luminanceData

    override fun isCropSupported(): Boolean = true

    override fun crop(left: Int, top: Int, width: Int, height: Int): com.google.zxing.LuminanceSource {
        require(left >= 0 && top >= 0 && width > 0 && height > 0 &&
            left + width <= dataWidth && top + height <= dataHeight)
        val cropped = ByteArray(width * height)
        for (row in 0 until height) {
            System.arraycopy(luminanceData, (top + row) * dataWidth + left, cropped, row * width, width)
        }
        return RotatableLuminanceSource(cropped, width, height)
    }

    override fun isRotateSupported(): Boolean = true

    override fun rotateCounterClockwise(): com.google.zxing.LuminanceSource {
        val rotated = ByteArray(luminanceData.size)
        var offset = 0
        for (x in dataWidth - 1 downTo 0) {
            for (y in 0 until dataHeight) {
                rotated[offset++] = luminanceData[y * dataWidth + x]
            }
        }
        return RotatableLuminanceSource(rotated, dataHeight, dataWidth)
    }
}

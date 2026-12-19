package com.orgista.openqr.camera

import com.google.zxing.ResultPoint
import com.google.zxing.BarcodeFormat
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.qrcode.QRCodeWriter
import com.orgista.openqr.selection.ChipKind
import com.orgista.openqr.selection.DecodedQr
import com.orgista.openqr.selection.AutoOpenGuard
import com.orgista.openqr.selection.ScannedList
import com.orgista.openqr.selection.buildCodeChips
import org.junit.Assert.*
import org.junit.Test

class QrSelectionTest {
    private fun code(raw: String) = DecodedQr(raw)

    @Test fun chipsDedupePayloadsButNotDestinations() {
        val chips = buildCodeChips(listOf(code("https://www.example.com/a"), code("https://www.example.com/a"), code("https://example.com/b")))
        assertEquals(2, chips.size)
        assertEquals(listOf("example.com", "example.com"), chips.map { it.label })
        assertTrue(chips.all { it.enabled })
    }
    @Test fun chipsCapAtSixInDetectionOrder() {
        val chips = buildCodeChips((1..9).map { code("https://example.com/$it") })
        assertEquals(6, chips.size)
        assertEquals("https://example.com/6", chips.last().raw)
    }
    @Test fun labelsUsePlainDestinations() {
        val raws = listOf("https://youtu.be/123", "https://oculus.com/experiences/quest/123/", "WIFI:T:WPA;S:Test Network;P:test-password;;", "BT:N:Test Device;A:AA:BB:CC:DD:EE:FF;;", "demo://item/1")
        val chips = buildCodeChips(raws.map(::code)) { "Demo App" }
        assertEquals(listOf("YouTube", "Meta Horizon Store", "Join Test Network", "Pair Test Device", "Demo App"), chips.map { it.label })
        assertTrue(chips.all { it.enabled })
    }
    @Test fun chipKindsPickCompactIcons() {
        val raws = listOf("https://youtu.be/123", "https://oculus.com/experiences/quest/123/", "WIFI:T:WPA;S:Test Network;P:test-password;;", "BT:N:Test Device;A:AA:BB:CC:DD:EE:FF;;", "demo://item/1", "https://example.com/")
        val chips = buildCodeChips(raws.map(::code))
        assertEquals(listOf(ChipKind.YouTube, ChipKind.Store, ChipKind.Wifi, ChipKind.Bluetooth, ChipKind.App, ChipKind.Web), chips.map { it.kind })
        assertEquals(ChipKind.App, buildCodeChips(listOf(code("https://example.com/"))) { "Demo App" }.single().kind)
        assertEquals(ChipKind.Unsupported, buildCodeChips(listOf(code("plain text"))).single().kind)
    }
    @Test fun unsupportedChipsAreDisabled() {
        val chips = buildCodeChips(listOf(code("plain text"), code("javascript://bad"), code("WIFI:T:WEP;S:Test;;")))
        assertTrue(chips.all { it.label == "Can't open" && !it.enabled })
    }
    // Package visibility hides most app handlers' names (ovrweb://, instagram:// on Quest),
    // so an unresolved app link must stay tappable; a missing handler shows "No app" after the tap.
    @Test fun unresolvedAppLinksStayTappable() {
        val chip = buildCodeChips(listOf(code("unknown://item"))).single()
        assertEquals("Open app", chip.label)
        assertTrue(chip.enabled)
    }
    @Test fun unnamedBluetoothHasPlainLabel() {
        assertEquals("Pair device", buildCodeChips(listOf(code("AA:BB:CC:DD:EE:FF"))).single().label)
    }
    @Test fun chipAndDetectionToStringAreRedacted() {
        val code = code("https://private.example.com/path")
        assertFalse(code.toString().contains("private"))
        assertFalse(buildCodeChips(listOf(code)).single().toString().contains("private"))
    }
    @Test fun boundsIncludeEdgesAndRejectMissingOrNonFinitePoints() {
        assertNotNull(qrBounds(arrayOf(ResultPoint(1f, 1f), ResultPoint(10f, 10f)), 100, 100))
        assertNull(qrBounds(emptyArray(), 100, 100))
        assertNull(qrBounds(arrayOf(ResultPoint(Float.NaN, 1f)), 100, 100))
        assertNull(qrBounds(arrayOf(ResultPoint(1f, 1f)), 0, 100))
    }
    @Test fun rotatedDecodeCoordinatesReturnToOriginalFrame() {
        val bounds = qrBounds(arrayOf(ResultPoint(20f, 30f), ResultPoint(40f, 50f)), 100, 200)!!
        val original = bounds.fromCounterClockwise()
        assertEquals(1f - bounds.bottom, original.left, 0.0001f)
        assertEquals(bounds.left, original.top, 0.0001f)
        val clockwise = bounds.rotateClockwise(90)
        assertEquals(1f - bounds.bottom, clockwise.left, 0.0001f)
        assertEquals(bounds.left, clockwise.top, 0.0001f)
        assertEquals(bounds, bounds.rotateClockwise(360))
    }
    private fun frame(raws: List<String>): RGBLuminanceSource {
        val width = 700
        val height = 300
        val pixels = IntArray(width * height) { -1 }
        raws.forEachIndexed { index, raw ->
            val qr = QRCodeWriter().encode(raw, BarcodeFormat.QR_CODE, 120, 120)
            // The first code is near the edge, outside the previous centre gate.
            val xOffset = 5 + index * 250
            for (y in 0 until qr.height) for (x in 0 until qr.width) {
                if (qr[x, y]) pixels[(y + 10) * width + x + xOffset] = -0x1000000
            }
        }
        return RGBLuminanceSource(width, height, pixels)
    }
    @Test fun decoderKeepsSingleEdgeCode() {
        val codes = QrCodeDecoder().decodeSource(frame(listOf("https://example.com/one")))
        assertEquals(1, codes.size)
        assertNotNull(codes.single().bounds)
    }
    @Test fun decoderKeepsAllCodesInsteadOfChoosingCentre() {
        val raws = listOf("https://example.com/one", "https://example.com/two", "https://example.com/three")
        val codes = QrCodeDecoder().decodeSource(frame(raws))
        assertEquals(raws.toSet(), codes.map { it.raw }.toSet())
        assertTrue(codes.all { it.bounds != null })
    }
    @Test fun duplicatePhysicalCodesRemainMultipleBeforeChipDedupe() {
        val raw = "https://example.com/same"
        val codes = QrCodeDecoder().decodeSource(frame(listOf(raw, raw)))
        assertEquals(2, codes.size)
        assertEquals(1, buildCodeChips(codes).size)
    }

    @Test fun luminanceRotationReallyIsCounterClockwise() {
        val source = RotatableLuminanceSource(byteArrayOf(1, 2, 3, 4, 5, 6), 3, 2)
        val rotated = source.rotateCounterClockwise()
        assertEquals(2, rotated.width)
        assertEquals(3, rotated.height)
        assertArrayEquals(byteArrayOf(3, 6, 2, 5, 1, 4), rotated.matrix)
    }
    @Test fun claimedWebAppUsesResolvedAppName() {
        assertEquals("Demo App", buildCodeChips(listOf(code("https://example.com/item"))) { "Demo App" }.single().label)
    }

    @Test fun repeatedPayloadInOneFrameIsNotTwoSightings() {
        val list = ScannedList()
        val entry = list.update(listOf(code("a"), code("a")), 0).single()
        assertEquals(1, entry.streakSightings)
        assertNull(list.autoOpenCandidate(701))
    }
    @Test fun croppedLuminanceKeepsPixelsAndDimensions() {
        val source = RotatableLuminanceSource(byteArrayOf(1, 2, 3, 4, 5, 6), 3, 2)
        val crop = source.crop(1, 0, 2, 2)
        assertEquals(2, crop.width)
        assertEquals(2, crop.height)
        assertArrayEquals(byteArrayOf(2, 3, 5, 6), crop.matrix)
    }

    @Test fun halfFrameFallbackRecoversSecondCodeAndOriginalBounds() {
        val decoder = QrCodeDecoder()
        val pixels = frame(listOf("https://example.com/one", "https://example.com/two"))
        val horizontal = RotatableLuminanceSource(pixels.matrix, pixels.width, pixels.height)
        for (source in listOf(horizontal, horizontal.rotateCounterClockwise())) {
            val all = decoder.decodeSource(source)
            assertEquals(2, all.size)
            // Simulate the full-frame reader finding only the first physical code.
            val recovered = decoder.decodeRegions(source, all.take(1))
            assertEquals(all.map { it.raw }.toSet(), recovered.map { it.raw }.toSet())
            assertEquals(2, recovered.size)
            for (code in all) {
                val expected = code.bounds!!
                val actual = recovered.single { it.raw == code.raw }.bounds!!
                assertEquals(expected.left, actual.left, 0.0001f)
                assertEquals(expected.top, actual.top, 0.0001f)
                assertEquals(expected.right, actual.right, 0.0001f)
                assertEquals(expected.bottom, actual.bottom, 0.0001f)
            }
        }
    }

    @Test fun emptyFramesOnlySearchRegionsEveryThirdFrame() {
        var crops = 0
        val blank = RotatableLuminanceSource(ByteArray(32 * 32) { 255.toByte() }, 32, 32)
        val source = object : com.google.zxing.LuminanceSource(32, 32) {
            override fun getRow(y: Int, row: ByteArray?) = blank.getRow(y, row)
            override fun getMatrix() = blank.matrix
            override fun isCropSupported() = true
            override fun crop(left: Int, top: Int, width: Int, height: Int): com.google.zxing.LuminanceSource {
                crops++
                return blank.crop(left, top, width, height)
            }
        }
        val decoder = QrCodeDecoder()
        for (frame in 1..6) {
            assertTrue(decoder.decodeSource(source).isEmpty())
            assertEquals((frame / 3) * 4, crops)
        }
    }


    @Test fun oneCodeOpensAfterSettlingInView() {
        val list = ScannedList()
        (0L..600L step 100).forEach {
            list.update(listOf(code("a")), it)
            assertNull(list.autoOpenCandidate(it))
        }
        list.update(listOf(code("a")), 700)
        assertEquals("a", list.autoOpenCandidate(700)?.raw)
    }
    @Test fun twoCodesInViewNeverAutoOpen() {
        val list = ScannedList()
        (0L..1400L step 100).forEach { list.update(listOf(code(if (it % 200 == 0L) "a" else "b")), it) }
        assertNull(list.autoOpenCandidate(1400))
        assertEquals(listOf("a", "b"), list.update(emptyList(), 1500).map { it.code.raw })
    }
    @Test fun listKeepsFirstSeenOrderAndLingers() {
        val list = ScannedList(lingerMs = 8_000)
        list.update(listOf(code("b"), code("a")), 0)
        list.update(listOf(code("a"), code("b")), 100)
        val entries = list.update(emptyList(), 5_000)
        assertEquals(listOf("b", "a"), entries.map { it.code.raw })
        assertFalse(list.inView(entries.first(), 5_000))
        assertTrue(list.update(emptyList(), 8_200).isEmpty())
    }
    @Test fun lingeringCodeDoesNotBlockANewOne() {
        val list = ScannedList()
        list.update(listOf(code("old")), 0)
        (2_000L..2_700L step 100).forEach { list.update(listOf(code("new")), it) }
        assertEquals("new", list.autoOpenCandidate(2_700)?.raw)
        assertEquals(2, list.update(emptyList(), 2_700).size)
    }
    @Test fun aCodeThatComesBackMustSettleAgain() {
        val list = ScannedList()
        (0L..700L step 100).forEach { list.update(listOf(code("a")), it) }
        list.update(listOf(code("a")), 3_000)
        assertNull(list.autoOpenCandidate(3_000))
        (3_100L..3_700L step 100).forEach { list.update(listOf(code("a")), it) }
        assertEquals("a", list.autoOpenCandidate(3_700)?.raw)
    }
    @Test fun listCapsAtSix() {
        val list = ScannedList()
        assertEquals(6, list.update((1..9).map { code("c$it") }, 0).size)
    }
    @Test fun openedCodeWaitsUntilItHasBeenAway() {
        val guard = AutoOpenGuard(quietMs = 30_000)
        guard.opened("a", 0)
        assertFalse(guard.allows("a"))
        (500L..20_000L step 500).forEach { guard.seen(listOf(code("a")), it) }
        (20_500L..45_000L step 500).forEach { guard.seen(emptyList(), it) }
        assertFalse(guard.allows("a"))
        (45_500L..50_500L step 500).forEach { guard.seen(emptyList(), it) }
        assertTrue(guard.allows("a"))
        assertTrue(guard.allows("b"))
    }
}

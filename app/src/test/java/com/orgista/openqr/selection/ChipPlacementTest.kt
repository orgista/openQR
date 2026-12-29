package com.orgista.openqr.selection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChipPlacementTest {
    private val icon = 48f
    private val gap = 4f

    private fun place(width: Float, height: Float, codes: List<ViewBox>, labels: List<Pair<Float, Float>?>) =
        placeChips(width, height, codes, labels, icon, gap)

    private fun boxOf(spot: ChipSpot, label: Pair<Float, Float>?): ViewBox? = when (spot.form) {
        ChipForm.Label -> ViewBox(spot.x, spot.y, spot.x + label!!.first, spot.y + label.second)
        ChipForm.Icon -> ViewBox(spot.x, spot.y, spot.x + icon, spot.y + icon)
        ChipForm.None -> null
    }

    /** No button leaves the view, covers another code, or touches another button. */
    private fun assertClean(width: Float, height: Float, codes: List<ViewBox>, labels: List<Pair<Float, Float>?>) {
        val spots = place(width, height, codes, labels)
        val boxes = spots.mapIndexed { index, spot -> boxOf(spot, labels[index]) }
        boxes.forEachIndexed { index, box ->
            box ?: return@forEachIndexed
            assertTrue("button $index inside the view", box.left >= 0f && box.top >= 0f && box.right <= width && box.bottom <= height)
            codes.forEachIndexed { other, code ->
                if (other != index) assertFalse("button $index covers code $other", box.crowds(code, 0f))
            }
            boxes.forEachIndexed { other, otherBox ->
                if (other > index && otherBox != null) assertFalse("buttons $index and $other overlap", box.crowds(otherBox, 0f))
            }
        }
    }

    @Test fun `one code gets its label centred under it`() {
        val spot = place(400f, 400f, listOf(ViewBox(150f, 100f, 250f, 200f)), listOf(120f to 48f)).single()
        assertEquals(ChipSpot(ChipForm.Label, 140f, 204f), spot)
    }

    @Test fun `a code near the bottom edge gets its label above`() {
        val spot = place(400f, 400f, listOf(ViewBox(150f, 280f, 250f, 380f)), listOf(120f to 48f)).single()
        assertEquals(ChipSpot(ChipForm.Label, 140f, 228f), spot)
    }

    @Test fun `a label near the side edge stays inside the view`() {
        val spot = place(400f, 400f, listOf(ViewBox(0f, 100f, 80f, 180f)), listOf(200f to 48f)).single()
        assertEquals(ChipSpot(ChipForm.Label, 0f, 184f), spot)
    }

    @Test fun `stacked codes keep their buttons off each other`() {
        // The pair that produced a button over the lower code on the emulator.
        val codes = listOf(ViewBox(150f, 60f, 250f, 160f), ViewBox(150f, 180f, 250f, 280f))
        val labels = listOf<Pair<Float, Float>?>(160f to 48f, 160f to 48f)
        val spots = place(400f, 400f, codes, labels)
        assertEquals(ChipForm.Label, spots[0].form)
        assertTrue("first label moves above its code", spots[0].y < codes[0].top)
        assertEquals(ChipForm.Label, spots[1].form)
        assertClean(400f, 400f, codes, labels)
    }

    @Test fun `side by side codes with wide labels fall back to icons instead of overlapping`() {
        val codes = listOf(ViewBox(60f, 60f, 160f, 160f), ViewBox(180f, 60f, 280f, 160f), ViewBox(120f, 190f, 220f, 290f))
        val labels = listOf<Pair<Float, Float>?>(170f to 48f, 170f to 48f, 150f to 48f)
        val spots = place(340f, 340f, codes, labels)
        assertTrue(spots.any { it.form == ChipForm.Icon })
        assertClean(340f, 340f, codes, labels)
    }

    @Test fun `the default panel view never shows overlapping buttons`() {
        // 168dp camera view at the default 384x500dp panel, two small codes and wide labels.
        val codes = listOf(ViewBox(84f, 30f, 126f, 72f), ViewBox(84f, 96f, 126f, 138f))
        val labels = listOf<Pair<Float, Float>?>(150f to 48f, 135f to 48f)
        assertClean(168f, 168f, codes, labels)
    }

    @Test fun `a code that fills the view gets a corner icon, never a button outside`() {
        val codes = listOf(ViewBox(4f, 4f, 196f, 196f))
        val labels = listOf<Pair<Float, Float>?>(120f to 48f)
        val spot = place(200f, 200f, codes, labels).single()
        assertEquals(ChipSpot(ChipForm.Icon, 148f, 148f), spot)
    }

    @Test fun `a code that cannot be opened gets no button but still blocks space`() {
        val codes = listOf(ViewBox(150f, 60f, 250f, 160f), ViewBox(150f, 170f, 250f, 270f))
        val labels = listOf<Pair<Float, Float>?>(120f to 48f, null)
        val spots = place(400f, 400f, codes, labels)
        assertEquals(ChipForm.None, spots[1].form)
        assertTrue("the label avoids the blocked code", spots[0].y < codes[0].top)
        assertClean(400f, 400f, codes, labels)
    }

    @Test fun `nothing is placed when there is no room at all`() {
        val codes = listOf(ViewBox(0f, 0f, 40f, 40f))
        assertEquals(ChipForm.None, place(40f, 40f, codes, listOf(120f to 48f)).single().form)
    }

    @Test fun `crowded random scenes stay clean`() {
        var seed = 20261216L
        fun next(bound: Int): Float {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            return ((seed ushr 33) % bound).toFloat()
        }
        repeat(500) {
            val width = 160f + next(500)
            val height = 160f + next(500)
            val count = 1 + next(6).toInt()
            val codes = List(count) {
                val size = 30f + next(120)
                val left = next((width - 20f).toInt().coerceAtLeast(1))
                val top = next((height - 20f).toInt().coerceAtLeast(1))
                ViewBox(left, top, minOf(width, left + size), minOf(height, top + size))
            }
            val labels = List(count) { index -> if (index % 4 == 3) null else (80f + next(140)) to 48f }
            assertClean(width, height, codes, labels)
            // With tap areas: no button sits on another code's tap area, and no two tap areas overlap.
            val areas = codeHitAreas(width, height, codes, icon)
            areas.forEachIndexed { index, area ->
                areas.forEachIndexed { other, otherArea ->
                    if (other > index && area != null && otherArea != null) {
                        assertFalse("tap areas $index and $other overlap", area.crowds(otherArea, 0f))
                    }
                }
            }
            val spots = placeChips(width, height, codes, labels, icon, gap, areas)
            spots.forEachIndexed { index, spot ->
                val box = boxOf(spot, labels[index]) ?: return@forEachIndexed
                areas.forEachIndexed { other, area ->
                    if (other != index && area != null) assertFalse("button $index on tap area $other", box.crowds(area, 0f))
                }
            }
        }
    }

    @Test fun `a button never lands on the tap area of another small code`() {
        // Two small codes: the first one's label fits under it, but only on top of the
        // second code's 48dp tap area. It goes above instead.
        val codes = listOf(ViewBox(100f, 100f, 110f, 110f), ViewBox(120f, 170f, 130f, 180f))
        val labels = listOf<Pair<Float, Float>?>(120f to 48f, null)
        val areas = codeHitAreas(300f, 300f, codes, 48f)
        assertEquals(ViewBox(101f, 151f, 149f, 199f), areas[1])
        assertEquals(ChipSpot(ChipForm.Label, 45f, 114f), placeChips(300f, 300f, codes, labels, icon, gap).first())
        assertEquals(ChipSpot(ChipForm.Label, 45f, 48f), placeChips(300f, 300f, codes, labels, icon, gap, areas).first())
    }

    @Test fun `a small code gets a full size tap area inside the view`() {
        val areas = codeHitAreas(200f, 200f, listOf(ViewBox(2f, 90f, 22f, 110f)), 48f)
        assertEquals(ViewBox(0f, 76f, 48f, 124f), areas.single())
    }

    @Test fun `codes too close for separate tap areas get none`() {
        val codes = listOf(ViewBox(40f, 40f, 62f, 62f), ViewBox(77f, 40f, 99f, 62f), ViewBox(150f, 150f, 190f, 190f))
        val areas = codeHitAreas(200f, 200f, codes, 48f)
        assertNull(areas[0])
        assertNull(areas[1])
        assertEquals(ViewBox(146f, 146f, 194f, 194f), areas[2])
    }

    @Test fun `large codes keep their own outline as the tap area`() {
        val codes = listOf(ViewBox(10f, 10f, 90f, 90f), ViewBox(100f, 10f, 180f, 90f))
        assertEquals(codes, codeHitAreas(200f, 200f, codes, 48f))
    }
}

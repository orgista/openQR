package com.orgista.openqr.selection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoOpenRulesTest {
    private fun code(raw: String) = DecodedQr(raw)

    @Test fun `a code the full list cannot show still counts as a second code in view`() {
        val list = ScannedList()
        list.update((1..6).map { code("c$it") }, 0)
        // Later only c1 is in view, next to a seventh code the capped list has no room for.
        (2_000L..2_900L step 100).forEach { list.update(listOf(code("c1"), code("c7")), it) }
        assertNull(list.autoOpenCandidate(2_900))
        // Without the seventh code the same sightings do open c1.
        val alone = ScannedList()
        alone.update((1..6).map { code("c$it") }, 0)
        (2_000L..2_900L step 100).forEach { alone.update(listOf(code("c1")), it) }
        assertEquals("c1", alone.autoOpenCandidate(2_900)?.raw)
    }

    @Test fun `the unlisted code stops blocking once it has left view`() {
        val list = ScannedList()
        list.update((1..6).map { code("c$it") }, 0)
        list.update(listOf(code("c1"), code("c7")), 2_000)
        (4_000L..4_800L step 100).forEach { list.update(listOf(code("c1")), it) }
        assertEquals("c1", list.autoOpenCandidate(4_800)?.raw)
    }

    @Test fun `time without camera frames is not time out of view`() {
        val guard = AutoOpenGuard(quietMs = 30_000)
        (0L..1_000L step 100).forEach { guard.seen(listOf(code("a")), it) }
        guard.opened("a", 1_000)
        // The opened app is in front for a minute: no frames at all.
        guard.seen(listOf(code("a")), 61_000)
        assertFalse("still looking at the same code: it must not open again", guard.allows("a"))
        // Now the code really leaves view for 30 s of frames.
        (61_100L..91_200L step 100).forEach { guard.seen(emptyList(), it) }
        assertTrue(guard.allows("a"))
    }

    @Test fun `a code that left during the gap still needs observed absence`() {
        val guard = AutoOpenGuard(quietMs = 30_000)
        guard.seen(listOf(code("a")), 0)
        guard.opened("a", 0)
        guard.seen(emptyList(), 120_000)
        assertFalse(guard.allows("a"))
        (120_500L..150_500L step 500).forEach { guard.seen(emptyList(), it) }
        assertTrue(guard.allows("a"))
    }

    @Test fun `handed over choices are listed at once and never open by themselves`() {
        val list = ScannedList()
        list.seed(listOf(code("a"), code("b"), code("a")), 1_000)
        assertEquals(listOf("a", "b"), list.codes().map { it.raw })
        assertNull(list.autoOpenCandidate(1_000))
        // b stays in view alone long after a has gone: still only a tap opens it.
        val held = ScannedList()
        held.seed(listOf(code("a"), code("b")), 1_000)
        (1_100L..2_600L step 100).forEach { held.update(listOf(code("b")), it) }
        assertNull(held.autoOpenCandidate(2_600))
        // A different code, alone in the full window later, opens as usual.
        (11_000L..11_800L step 100).forEach { held.update(listOf(code("c")), it) }
        assertEquals("c", held.autoOpenCandidate(11_800)?.raw)
        // One of them is still in front of the camera: it keeps its place and gets bounds again.
        val entries = list.update(listOf(DecodedQr("b", QrBounds(0.1f, 0.1f, 0.2f, 0.2f))), 1_100)
        assertEquals(listOf("a", "b"), entries.map { it.code.raw })
        assertTrue(entries[1].code.bounds != null)
    }

    @Test fun `a code opened during a gap counts its absence from its own time`() {
        val guard = AutoOpenGuard(quietMs = 30_000, frameGapMs = 2_000)
        guard.seen(listOf(code("a")), 0)
        // Frames stall; the user picks the code from the list seven seconds in.
        guard.opened("a", 7_000)
        // Frames come back a minute later and the code is gone. The stall counts for two
        // seconds at most, so about 28 seconds of frames without it are still needed.
        (60_000L..87_500L step 500).forEach { guard.seen(emptyList(), it) }
        assertFalse("thirty seconds of absence are not over yet", guard.allows("a"))
        (88_000L..88_500L step 500).forEach { guard.seen(emptyList(), it) }
        assertTrue(guard.allows("a"))
    }

    @Test fun `slow frames without the code still add up to thirty seconds`() {
        val guard = AutoOpenGuard(quietMs = 30_000, frameGapMs = 2_000)
        guard.seen(listOf(code("a")), 0)
        guard.opened("a", 0)
        // A hot headset decodes one frame every 2.5 s: each gap counts for 2 s.
        (2_500L..20_000L step 2_500).forEach { guard.seen(emptyList(), it) }
        assertFalse(guard.allows("a"))
        (22_500L..40_000L step 2_500).forEach { guard.seen(emptyList(), it) }
        assertTrue("never blocked forever", guard.allows("a"))
    }

    @Test fun `a code that waited unlisted opens once it has the list to itself`() {
        val list = ScannedList()
        list.update((1..6).map { code("c$it") }, 0)
        // The six leave; only a new code stays in view, unlisted until the six expire at 8 s.
        (100L..8_000L step 100).forEach { list.update(listOf(code("new")), it) }
        assertNull(list.autoOpenCandidate(8_000))
        (8_100L..8_900L step 100).forEach { list.update(listOf(code("new")), it) }
        assertEquals("the stale mark of the code itself does not hold it", "new", list.autoOpenCandidate(8_900)?.raw)
    }

    @Test fun `an unlisted code blocks exactly as long as a listed one would`() {
        val list = ScannedList()
        list.update((1..6).map { code("c$it") }, 0)
        // c1 stays in view; the seventh code was last seen at 3.0 s.
        (2_000L..3_000L step 100).forEach { list.update(listOf(code("c1"), code("c7")), it) }
        (3_100L..4_500L step 100).forEach { list.update(listOf(code("c1")), it) }
        assertNull("1.5 s after the other code: still not alone", list.autoOpenCandidate(4_500, aloneMs = 1_500))
        list.update(listOf(code("c1")), 4_600)
        assertEquals("c1", list.autoOpenCandidate(4_600, aloneMs = 1_500)?.raw)
    }

    @Test fun `after the system ended the app the code in view waits for a tap`() {
        val before = AutoOpenGuard()
        assertFalse(before.isHolding)
        before.opened("a", 0)
        assertTrue(before.isHolding)
        // A new process knows only that some code was opened.
        val guard = AutoOpenGuard(quietMs = 30_000)
        guard.restoreAfterProcessDeath()
        guard.seen(emptyList(), 0)
        assertTrue("a second process death before any code was seen keeps the hold", guard.isHolding)
        guard.seen(listOf(code("a")), 100)
        assertFalse("still looking at the opened code", guard.allows("a"))
        assertTrue("a code that comes into view later is new", guard.allows("b"))
        (200L..30_300L step 100).forEach { guard.seen(emptyList(), it) }
        assertTrue(guard.allows("a"))
    }

    @Test fun `a restored window in the same process holds nothing extra`() {
        val guard = AutoOpenGuard()
        guard.opened("a", 0)
        guard.restoreAfterProcessDeath()
        guard.seen(listOf(code("b")), 100)
        assertTrue(guard.allows("b"))
        assertFalse(guard.allows("a"))
    }

    @Test fun `the guard keeps no code contents`() {
        val guard = AutoOpenGuard()
        val wifi = "WIFI:S:Cafe;T:WPA;P:secret-pass;;"
        guard.opened(wifi, 0)
        guard.seen(listOf(code(wifi)), 100)
        assertFalse(guard.allows(wifi))
        val field = AutoOpenGuard::class.java.getDeclaredField("lastSeen").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val keys = (field.get(guard) as Map<String, Long>).keys
        assertEquals(1, keys.size)
        assertFalse(keys.single().contains("secret") || keys.single().contains("Cafe"))
    }
}

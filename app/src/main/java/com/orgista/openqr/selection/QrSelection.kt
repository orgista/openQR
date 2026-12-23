package com.orgista.openqr.selection

import com.orgista.openqr.browser.LinkRouter
import com.orgista.openqr.payload.ClassifiedPayload
import com.orgista.openqr.payload.PayloadClassifier
import com.orgista.openqr.payload.forDisplay
import com.orgista.openqr.payload.forDisplayOrNull

/** All decoded data is transient and redacted if accidentally formatted. */
data class DecodedQr(val raw: String, val bounds: QrBounds? = null) {
    override fun toString(): String = "DecodedQr(redacted)"
}

/** Normalized coordinates in the upright camera image, before preview cropping. */
data class QrBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun fromCounterClockwise(): QrBounds = QrBounds(1f - bottom, left, 1f - top, right)
    fun rotateClockwise(degrees: Int): QrBounds {
        var result = this
        repeat(((degrees % 360 + 360) % 360) / 90) { result = result.fromCounterClockwise() }
        return result
    }
}

/** Picks the compact icon; the label stays the tooltip and accessibility name. */
enum class ChipKind { Web, YouTube, Store, App, Wifi, Bluetooth, Unsupported }

data class CodeChip(
    val raw: String,
    val label: String,
    val enabled: Boolean,
    val kind: ChipKind = ChipKind.Web,
) {
    override fun toString(): String = "CodeChip(enabled=$enabled)"
}

data class ChipLabels(
    val unsupported: String = "Can't open",
    val youtube: String = "YouTube",
    val store: String = "Meta Horizon Store",
    /** App links whose handler package visibility hides from us; they still open. */
    val app: String = "Open app",
    val join: (String) -> String = { "Join $it" },
    val pair: (String) -> String = { "Pair $it" },
    val unnamedDevice: String = "Pair device",
)

/** Dedupe the exact payload, not the label: different pages can share a host. */
fun buildCodeChips(
    decoded: List<DecodedQr>,
    labels: ChipLabels = ChipLabels(),
    resolveAppName: (String) -> String? = { null },
): List<CodeChip> = decoded.distinctBy { it.raw }.take(6).map { code ->
    var kind = ChipKind.Web
    val label = when (val payload = PayloadClassifier.classify(code.raw)) {
        is ClassifiedPayload.Wifi -> {
            kind = ChipKind.Wifi
            labels.join(payload.network.ssid.forDisplay())
        }
        is ClassifiedPayload.Bluetooth -> {
            kind = ChipKind.Bluetooth
            payload.device.name?.forDisplayOrNull()?.let(labels.pair) ?: labels.unnamedDevice
        }
        is ClassifiedPayload.Link -> when (val link = payload.link) {
            is LinkRouter.ParsedLink.App -> {
                kind = ChipKind.App
                resolveAppName(code.raw) ?: labels.app
            }
            is LinkRouter.ParsedLink.Web -> when {
                LinkRouter.isYouTubeUrl(link.value) -> labels.youtube.also { kind = ChipKind.YouTube }
                LinkRouter.isMetaStoreUrl(LinkRouter.rewrite(link.value)) -> labels.store.also { kind = ChipKind.Store }
                else -> resolveAppName(code.raw)?.also { kind = ChipKind.App }
                    ?: LinkRouter.destinationLabel(code.raw)
            }
        }
        ClassifiedPayload.Unsupported -> null
    }
    CodeChip(code.raw, label ?: labels.unsupported, enabled = label != null,
        kind = if (label == null) ChipKind.Unsupported else kind)
}

/**
 * Everything seen during this scan, in first-seen order. A code stays listed for
 * [lingerMs] after it leaves view, so the list does not jump when a frame misses
 * it. Payloads live only in this transient memory.
 */
class ScannedList(private val lingerMs: Long = 8_000L, private val cap: Int = 6) {
    /** [streakStartMs] and [streakSightings] count only the current unbroken run in view. */
    data class Entry(
        val code: DecodedQr,
        val lastSeenMs: Long,
        val streakStartMs: Long,
        val streakSightings: Int,
        /** Handed over from the compact window: listed, but it opens only with a tap. */
        val heldForTap: Boolean = false,
    ) {
        override fun toString(): String = "Entry(streakSightings=$streakSightings)"
    }

    private val entries = linkedMapOf<String, Entry>()

    /** Codes the full list had no room for, with when each was last seen. */
    private val unlisted = mutableMapOf<String, Long>()

    /** Latest bounds for codes in this frame; older entries keep their place. */
    fun update(decoded: List<DecodedQr>, nowMs: Long): List<Entry> {
        entries.values.removeAll { nowMs - it.lastSeenMs > lingerMs }
        unlisted.values.removeAll { nowMs - it > lingerMs }
        decoded.distinctBy { it.raw }.forEach { code ->
            val old = entries[code.raw]
            if (old == null) {
                // The list is capped for display, but a code it cannot show is still a
                // second code in view: it must keep any listed code from opening alone.
                if (entries.size < cap) {
                    entries[code.raw] = Entry(code, nowMs, nowMs, 1)
                    unlisted.remove(code.raw)
                } else {
                    unlisted[code.raw] = nowMs
                }
            } else if (inView(old, nowMs)) {
                entries[code.raw] = old.copy(code = code, lastSeenMs = nowMs, streakSightings = old.streakSightings + 1)
            } else {
                entries[code.raw] = old.copy(code = code, lastSeenMs = nowMs, streakStartMs = nowMs, streakSightings = 1)
            }
        }
        return entries.values.toList()
    }

    fun inView(entry: Entry, nowMs: Long): Boolean = nowMs - entry.lastSeenMs <= IN_VIEW_MS

    /**
     * The one code to open without a tap: no other code, listed or not, has been seen
     * for [aloneMs], and it has stayed in view for [settleMs] across at least two frames.
     * Older codes that are only lingering in the list do not block it. A code handed over
     * from the compact window never opens by itself.
     */
    fun autoOpenCandidate(nowMs: Long, settleMs: Long = 700L, aloneMs: Long = 1_500L): DecodedQr? {
        val recent = entries.values.filter { nowMs - it.lastSeenMs <= aloneMs }
        val only = recent.singleOrNull() ?: return null
        if (unlisted.any { (raw, seenMs) -> raw != only.code.raw && nowMs - seenMs <= aloneMs }) return null
        return only.code.takeIf {
            !only.heldForTap && nowMs - only.streakStartMs >= settleMs && only.streakSightings >= 2 &&
                inView(only, nowMs)
        }
    }

    /** Codes handed over from the other window: listed at once, opened only by a tap. */
    fun seed(codes: List<DecodedQr>, nowMs: Long) {
        codes.distinctBy { it.raw }.forEach { code ->
            if (code.raw !in entries && entries.size < cap) {
                // No bounds: they came from another camera session.
                entries[code.raw] = Entry(code.copy(bounds = null), nowMs, nowMs, 0, heldForTap = true)
            }
        }
    }

    fun codes(): List<DecodedQr> = entries.values.map { it.code }

    fun reset() {
        entries.clear()
        unlisted.clear()
    }

    private companion object { const val IN_VIEW_MS = 600L }
}

/**
 * Auto scan keeps running after a handoff, so the code that was just opened is
 * usually still in view when OpenQR comes back. It opens again only after it has
 * been out of view for [quietMs]; a tap opens it any time.
 */
class AutoOpenGuard(private val quietMs: Long = 30_000L, private val frameGapMs: Long = 2_000L) {
    // Keyed by a fingerprint, never by the code itself: the guard outlives a scan, and a
    // Wi-Fi code's contents include its password.
    private val lastSeen = mutableMapOf<String, Long>()
    private var lastFrameMs: Long? = null
    private var holdFirstSeen = false

    /** True while an opened code still has to leave view before it may open by itself again. */
    val isHolding: Boolean get() = holdFirstSeen || lastSeen.isNotEmpty()

    /**
     * The system ended the process while an opened code was still held back. Which code it was
     * is gone on purpose, so whatever is in view first is held back in its place.
     */
    fun restoreAfterProcessDeath() { if (!isHolding) holdFirstSeen = true }

    private fun fingerprint(raw: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }

    fun opened(raw: String, nowMs: Long) { lastSeen[fingerprint(raw)] = nowMs }

    fun seen(decoded: List<DecodedQr>, nowMs: Long) {
        // Time without camera frames (the opened app in front, a pause, the other window)
        // is not time out of view: only frames that really missed the code count. Each gap
        // between two frames counts for at most [frameGapMs], so a stop of a minute adds two
        // seconds while slow frames still add up, and a code opened during a gap counts only
        // from its own time.
        val previous = lastFrameMs
        if (previous != null) {
            lastSeen.replaceAll { _, seenAt ->
                seenAt + maxOf(0L, nowMs - maxOf(previous, seenAt) - frameGapMs)
            }
        }
        lastFrameMs = nowMs
        lastSeen.entries.removeAll { nowMs - it.value > quietMs }
        if (holdFirstSeen && decoded.isNotEmpty()) {
            holdFirstSeen = false
            decoded.forEach { opened(it.raw, nowMs) }
        }
        if (lastSeen.isNotEmpty()) decoded.forEach { code ->
            val key = fingerprint(code.raw)
            if (key in lastSeen) lastSeen[key] = nowMs
        }
    }

    fun allows(raw: String): Boolean = fingerprint(raw) !in lastSeen
}

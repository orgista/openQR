package com.orgista.openqr

import com.orgista.openqr.selection.*
import com.orgista.openqr.browser.shouldForceWebHandler
import org.junit.Assert.*
import org.junit.Test

class ScanPolicyTest {
    @Test fun `only verified single handlers can be forced on Android 12 onward`() {
        assertTrue(shouldForceWebHandler(30, 1, false))
        assertFalse(shouldForceWebHandler(31, 1, false))
        assertTrue(shouldForceWebHandler(31, 1, true))
        assertFalse(shouldForceWebHandler(34, 0, true))
        assertFalse(shouldForceWebHandler(34, 2, true))
    }
    @Test fun `scan idle deadline resets only on real detections`() {
        val cap = ScanIdleCap()
        cap.start(100)
        assertFalse(cap.expired(600099))
        assertTrue(cap.expired(600100))
        cap.detected(600000, false)
        assertTrue(cap.expired(600100))
        cap.detected(600000, true)
        assertFalse(cap.expired(600100))
        assertTrue(cap.expired(1200000))
    }
    @Test fun `insecure web links stay warnings even with app and VR destinations`() {
        for (app in listOf(false, true)) for (vr in listOf(false, true)) {
            val content = ScanUiState.Opening("example.com", false, appDestination = app, needsVrTap = vr).content()
            assertEquals(StatusKind.Warning, content.status)
            assertEquals(R.string.detail_opening_insecure, content.bodyRes)
        }
    }
    @Test fun `custom scheme apps do not get a web security warning`() {
        val content = ScanUiState.Opening("app", false, appDestination = true, isWebLink = false).content()
        assertEquals(StatusKind.Positive, content.status)
        assertNull(content.bodyRes)
    }
    @Test fun `saved kinds preserve results but never credentials or destinations`() {
        // A link that was opening cannot be replayed: it comes back idle, with no destination.
        assertEquals(ScanUiState.Ready, restoreScanUiKind(ScanUiState.Opening("example.com", true).savedKind()))
        for (state in listOf(ScanUiState.Paused, ScanUiState.NetworkSaved,
            ScanUiState.Scanning, ScanUiState.CameraBusy)) {
            assertEquals(state, restoreScanUiKind(state.savedKind()))
        }
        for (kind in listOf("JoinWifi", "SavingWifi", "WifiFallback", "PairBluetooth")) {
            assertEquals(ScanUiState.Ready, restoreScanUiKind(kind))
        }
    }
}

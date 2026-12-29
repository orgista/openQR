package com.orgista.openqr.payload

import com.orgista.openqr.ScanUiState
import com.orgista.openqr.content
import com.orgista.openqr.selection.DecodedQr
import com.orgista.openqr.selection.buildCodeChips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayTextTest {
    @Test fun `direction overrides and control characters never reach a label`() {
        assertEquals("Cafe Guest", "Cafe‮ Guest\u0007".forDisplay())
        assertEquals("�", "‮‏".forDisplay())
        assertEquals(" Café 5G ", " Café 5G ".forDisplay())
        assertNull("\u202E\u200F ".forDisplayOrNull())
    }

    @Test fun `the join button shows the cleaned name and keeps the real one for the system`() {
        val raw = "WIFI:T:WPA;S:Net‮work;P:secret-pass;;"
        assertEquals("Join Network", buildCodeChips(listOf(DecodedQr(raw))).single().label)
        assertEquals("Net‮work", (WifiPayload.parse(raw) as WifiPayload.Network).ssid)
    }

    @Test fun `a device name with nothing visible falls back to the address`() {
        val state = ScanUiState.PairBluetooth("\u202E\u2066", "AA:BB:CC:DD:EE:FF")
        assertEquals("AA:BB:CC:DD:EE:FF", state.content().titleArg)
        assertEquals("Pair device", buildCodeChips(listOf(DecodedQr("BT:N:\u202E;A:AA:BB:CC:DD:EE:FF;;"))).single().label)
    }
}

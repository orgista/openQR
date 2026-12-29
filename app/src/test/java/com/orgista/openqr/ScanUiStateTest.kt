package com.orgista.openqr

import com.orgista.openqr.payload.WifiPayload
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanUiStateTest {
    private val secureOpening = ScanUiState.Opening(host = "example.com", secure = true)
    private val insecureOpening = ScanUiState.Opening(host = "example.com", secure = false)

    private val network = WifiPayload.Network("PrivateNetwork", WifiPayload.Security.Wpa2, "PrivatePassword", true)

    // The primary action every state offers.
    private val expectedActions: Map<ScanUiState, PrimaryAction?> = mapOf(
        ScanUiState.NeedsPermission to PrimaryAction.AllowCamera,
        ScanUiState.PermissionBlocked to PrimaryAction.OpenSettings,
        // Ready and Scanning are driven by the auto scan switch, not a button.
        ScanUiState.Ready to null,
        ScanUiState.Scanning to null,
        ScanUiState.Paused to PrimaryAction.Resume,
        ScanUiState.UnsupportedCode to PrimaryAction.ScanAgain,
        secureOpening to PrimaryAction.Cancel,
        insecureOpening to PrimaryAction.Cancel,
        secureOpening.copy(handedOff = true) to null,
        ScanUiState.NoHandler to PrimaryAction.ScanAgain,
        ScanUiState.CameraBusy to PrimaryAction.TryAgain,
        ScanUiState.Unsupported to null,
        ScanUiState.NoCamera to null,
        secureOpening.copy(appDestination = true) to PrimaryAction.Cancel,
        secureOpening.copy(needsVrTap = true) to PrimaryAction.Cancel,
        ScanUiState.JoinWifi(network) to PrimaryAction.JoinNetwork,
        ScanUiState.WifiFallback(network) to PrimaryAction.CopyPassword,
        ScanUiState.WifiFallback(network, copied = true) to PrimaryAction.CopyPassword,
        ScanUiState.WifiFallback(network.copy(password = null)) to PrimaryAction.WifiSettings,
        // The system pop-up may never answer; Cancel is the way back.
        ScanUiState.SavingWifi to PrimaryAction.Cancel,
        ScanUiState.NetworkSaved to PrimaryAction.ScanAgain,
        ScanUiState.WifiFailed to PrimaryAction.TryAgain,
        ScanUiState.PairBluetooth("PrivateDevice", "AA:BB:CC:DD:EE:FF") to PrimaryAction.BluetoothSettings,
        ScanUiState.PairBluetooth(null, "AA:BB:CC:DD:EE:FF") to PrimaryAction.BluetoothSettings,
        ScanUiState.BluetoothFailed to PrimaryAction.TryAgain,
    )

    private val strings: Map<String, String> by lazy {
        val file = File("src/main/res/values/strings.xml")
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        (0 until nodes.length).associate { index ->
            val node = nodes.item(index)
            node.attributes.getNamedItem("name").nodeValue to node.textContent
        }
    }

    private fun text(resId: Int): String {
        val name = R.string::class.java.fields.single { it.getInt(null) == resId }.name
        return requireNotNull(strings[name]) { "Missing string resource $name" }
    }

    @Test
    fun `every state has a short title and optional short body`() {
        for (state in expectedActions.keys) {
            val content = state.content()
            assertTrue("$state title", text(content.titleRes).isNotBlank())
            val title = text(content.titleRes)
            assertTrue("$state title length", title.split(' ').size in (if (state == ScanUiState.Paused) 1 else 2)..5)
            content.bodyRes?.let {
                val body = text(it)
                assertTrue("$state body", body.isNotBlank())
                assertTrue("$state body length", body.split(' ').size <= 9)
                assertFalse("$state body has !", body.contains('!'))
                assertFalse("$state technical body", Regex("(?i)\\b(https?|intent|uri|ovr)\\b").containsMatchIn(body))
            }
            assertFalse("$state title has !", text(content.titleRes).contains('!'))

        }
    }

    @Test
    fun `every state offers the documented primary action`() {
        for ((state, action) in expectedActions) {
            assertEquals("$state", action, state.content().primaryAction)
            action?.let { assertTrue("$action label", text(it.labelRes).isNotBlank()) }
        }
        assertFalse(PrimaryAction.Cancel.prominent)
    }

    @Test
    fun `opening names the host and flags plain http`() {
        val secure = secureOpening.content()
        assertEquals("example.com", secure.titleArg)
        assertEquals("Opening %1\$s", text(secure.titleRes))
        assertNull(secure.bodyRes)
        assertEquals(StatusKind.Positive, secure.status)

        val insecure = insecureOpening.content()
        assertEquals("example.com", insecure.titleArg)
        assertEquals("This site isn\'t secure.", text(requireNotNull(insecure.bodyRes)).replace("\\'", "'"))
        assertEquals(StatusKind.Warning, insecure.status)
    }

    @Test
    fun `opening never exposes the host through toString`() {
        val text = ScanUiState.Opening(host = "private.example.org", secure = true).toString()
        assertFalse(text, text.contains("private.example.org"))
    }

    @Test
    fun `network and device confirmations redact personal data and offer cancel`() {
        val states = listOf(ScanUiState.JoinWifi(network), ScanUiState.WifiFallback(network),
            ScanUiState.PairBluetooth("PrivateDevice", "AA:BB:CC:DD:EE:FF"))
        for (state in states) {
            for (secret in listOf("PrivateNetwork", "PrivatePassword", "PrivateDevice", "AA:BB:CC:DD:EE:FF")) {
                assertFalse(state.toString().contains(secret))
            }
            assertFalse(state.content().showsPreviewToggle)
        }
        assertEquals(PrimaryAction.Cancel, states[0].content().secondaryAction)
        assertEquals(PrimaryAction.WifiSettings, states[1].content().secondaryAction)
        assertEquals(PrimaryAction.Cancel, states[1].content().tertiaryAction)
        assertEquals(PrimaryAction.Cancel, ScanUiState.SavingWifi.content().primaryAction)
        // A device without a name is found in Settings by its address.
        assertEquals("AA:BB:CC:DD:EE:FF", ScanUiState.PairBluetooth(null, "AA:BB:CC:DD:EE:FF").content().titleArg)
        assertEquals(ScanUiState.Ready, restoreScanUiKind("JoinWifi"))
        assertEquals(PrimaryAction.Cancel, states[2].content().secondaryAction)
        assertEquals(StatusKind.Positive, ScanUiState.NetworkSaved.content().status)
        val openFallback = ScanUiState.WifiFallback(network.copy(password = null)).content()
        assertEquals(R.string.detail_wifi_fallback_open, openFallback.bodyRes)
        assertEquals(PrimaryAction.WifiSettings, openFallback.primaryAction)
        assertEquals(PrimaryAction.Cancel, openFallback.secondaryAction)
    }

    @Test
    fun `app destinations and Matterport have distinct opening copy`() {
        assertNull(secureOpening.copy(appDestination = true).content().bodyRes)
        assertEquals(R.string.detail_tap_vr, secureOpening.copy(needsVrTap = true).content().bodyRes)
        assertEquals("Can\'t open this code", text(ScanUiState.UnsupportedCode.content().titleRes).replace("\\'", "'"))
        assertEquals("No app can open this", text(ScanUiState.NoHandler.content().titleRes))
    }

    @Test
    fun `confirmation and completed states omit bodies`() {
        listOf(ScanUiState.UnsupportedCode, ScanUiState.JoinWifi(network),
            ScanUiState.SavingWifi, ScanUiState.NetworkSaved, ScanUiState.BluetoothFailed)
            .forEach { assertNull(it.content().bodyRes) }
    }

    @Test
    fun `preview toggle is offered only while the camera runs`() {
        listOf(
            ScanUiState.NeedsPermission,
            ScanUiState.PermissionBlocked,
            ScanUiState.Unsupported,
            ScanUiState.NoCamera,
            secureOpening,
            ScanUiState.Ready,
            ScanUiState.Paused,
            ScanUiState.NetworkSaved,
            ScanUiState.NoHandler,
            ScanUiState.CameraBusy,
        ).forEach { assertFalse("$it", it.content().showsPreviewToggle) }
        assertTrue(ScanUiState.Scanning.content().showsPreviewToggle)
        assertNull(ScanUiState.Ready.content().status)
    }
    @Test
    fun `selection titles and compact copy stay plain`() {
        listOf("status_scanned", "auto_scan").forEach { name ->
            val title = requireNotNull(strings[name])
            assertTrue(title.split(' ').size in 1..5)
            assertFalse(Regex("(?i)\\b(https?|intent|uri|ovr)\\b").containsMatchIn(title))
        }
        assertEquals("Compact", strings["action_compact"])
        assertEquals("Scanned", strings["status_scanned"])
        assertEquals("Auto scan", strings["auto_scan"])
        assertEquals("YouTube", strings["chip_youtube"])
        assertEquals("Meta Horizon Store", strings["chip_store"])
    }

    @Test fun `supporting lines add information instead of repeating titles`() {
        assertEquals("Turn it on to scan what\\'s in view.", text(ScanUiState.Ready.content().bodyRes!!))
        assertNull(ScanUiState.Unsupported.content().bodyRes)
        for (state in expectedActions.keys) {
            val content = state.content()
            content.bodyRes?.let {
                fun normalized(value: String) = value.lowercase().replace(Regex("[^a-z0-9 ]"), "").trim()
                assertFalse("$state repeated body", normalized(text(content.titleRes)) == normalized(text(it)))
            }
        }
    }

}

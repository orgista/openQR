package com.orgista.openqr.payload

import com.orgista.openqr.browser.LinkRouter
import org.junit.Assert.*
import org.junit.Test

class PayloadTest {
    private fun wifi(raw: String) = WifiPayload.parse(raw) as WifiPayload.Network

    @Test fun openNetworks() {
        assertEquals(WifiPayload.Security.Open, wifi("WIFI:S:Cafe;;").security)
        assertEquals(WifiPayload.Security.Open, wifi("WIFI:T:nopass;S:Cafe;;").security)
    }

    @Test fun securityAndHidden() {
        for (type in listOf("WPA", "WPA2")) {
            assertEquals(WifiPayload.Security.Wpa2, wifi("WIFI:T:$type;S:Cafe;P:password;;").security)
        }
        for (type in listOf("WPA3", "SAE")) {
            assertEquals(WifiPayload.Security.Wpa3, wifi("WIFI:T:$type;S:Cafe;P:password;;").security)
        }
        assertTrue(wifi("wifi:H:true;P:password;X:ignored;S:Cafe;T:WPA;;").hidden)
        assertFalse(wifi("WIFI:S:Cafe;H:false;;").hidden)
    }

    @Test fun escapedFields() {
        val network = wifi("""WIFI:P:pa\\ss\;word\:ok;S:Ca\;fe\:a\\b\,\";T:WPA;;""")
        assertEquals("Ca;fe:a\\b,\"", network.ssid)
        assertEquals("pa\\ss;word:ok", network.password)
    }

    // Real generators end with ";;", ";" or nothing; all three must read the same network.
    @Test fun lenientTerminators() {
        for (raw in listOf("WIFI:S:Cafe;T:WPA;P:password;;", "WIFI:S:Cafe;T:WPA;P:password;", "WIFI:S:Cafe;T:WPA;P:password", "WIFI:S:Cafe;T:WPA;P:password;;\n")) {
            val network = wifi(raw)
            assertEquals("Cafe", network.ssid)
            assertEquals("password", network.password)
        }
        assertEquals("AA:BB:CC:DD:EE:FF", BluetoothPayload.parse("BT:A:AA:BB:CC:DD:EE:FF;")!!.address)
        assertEquals("AA:BB:CC:DD:EE:FF", BluetoothPayload.parse("BT:N:Box;A:AA:BB:CC:DD:EE:FF")!!.address)
    }

    // Only a line break after the payload is dropped. Spaces at the end of an unterminated
    // name or password are data; in the fixed-format fields they are padding.
    @Test fun trailingSpaces() {
        assertEquals("pass word ", wifi("WIFI:S:Cafe;T:WPA;P:pass word ").password)
        assertEquals("pass word ", wifi("WIFI:S:Cafe;T:WPA;P:pass word ;;").password)
        assertEquals("pass word ", wifi("WIFI:S:Cafe;T:WPA;P:pass word \r\n").password)
        assertEquals("Cafe ", wifi("WIFI:T:WPA;P:password;S:Cafe ").ssid)
        assertEquals(WifiPayload.Security.Wpa2, wifi("WIFI:S:Cafe;P:password;T:WPA ").security)
        assertEquals("password", wifi("WIFI:S:Cafe;T:WPA;P:password;; ").password)
        assertEquals("AA:BB:CC:DD:EE:FF", BluetoothPayload.parse("BT:N:Box;A:AA:BB:CC:DD:EE:FF ")!!.address)
    }

    @Test fun invalidAndUnsupportedWifi() {
        for (raw in listOf("garbage", "WIFI:P:secret;;", "WIFI:S:;;", "WIFI:S:Cafe;;trailing", "WIFI:S:Ca\\")) {
            assertNull(WifiPayload.parse(raw))
        }
        for (raw in listOf("WIFI:S:Work;T:WPA;E:PEAP;;", "WIFI:S:Work;I:user;;", "WIFI:S:Work;A:anon;;", "WIFI:S:Old;T:WEP;P:key;;", "WIFI:S:Unknown;T:other;;")) {
            assertTrue(WifiPayload.parse(raw) is WifiPayload.Unsupported)
        }
    }

    @Test fun bluetoothForms() {
        assertEquals("AA:BB:CC:DD:EE:FF", BluetoothPayload.parse("aa-bb-cc-dd-ee-ff")!!.address)
        assertEquals("AA:BB:CC:DD:EE:FF", BluetoothPayload.parse("AA:BB:CC:DD:EE:FF")!!.address)
        val device = BluetoothPayload.parse("""bluetooth:M:aa-bb-cc-dd-ee-ff;N:Head\;set\:one\\two\,\";;""")!!
        assertEquals("Head;set:one\\two,\"", device.name)
        assertEquals("AA:BB:CC:DD:EE:FF", device.address)
        assertNull(BluetoothPayload.parse("BT:A:AA:BB:CC:DD:EE:FF;;")!!.name)
        assertEquals("Device", BluetoothPayload.parse("BT:N:Device;A:aa:bb:cc:dd:ee:ff;;")!!.name)
    }

    @Test fun invalidBluetooth() {
        for (raw in listOf("BT:N:Device;;", "BT:A:GG:BB:CC:DD:EE:FF;;", "AA:BB:CC:DD:EE", "prefix AA:BB:CC:DD:EE:FF", "BT:A:AA:BB:CC:DD:EE:FF;;tail")) {
            assertNull(BluetoothPayload.parse(raw))
        }
    }

    @Test fun classification() {
        assertTrue(PayloadClassifier.classify("https://example.com") is ClassifiedPayload.Link)
        assertTrue(PayloadClassifier.classify("example://open") is ClassifiedPayload.Link)
        assertTrue(PayloadClassifier.classify("WIFI:S:Cafe;;") is ClassifiedPayload.Wifi)
        assertTrue(PayloadClassifier.classify("AA:BB:CC:DD:EE:FF") is ClassifiedPayload.Bluetooth)
        assertEquals(ClassifiedPayload.Unsupported, PayloadClassifier.classify("WIFI:S:Work;E:PEAP;;"))
        assertEquals(ClassifiedPayload.Unsupported, PayloadClassifier.classify("text"))
        assertNull(LinkRouter.parse("WIFI:S:Cafe;;"))
        // Reserved payload prefixes must not accidentally become app links.
        assertEquals(ClassifiedPayload.Unsupported, PayloadClassifier.classify("wifi://credentials"))
        assertEquals(ClassifiedPayload.Unsupported, PayloadClassifier.classify("bt://device"))
    }

    @Test fun payloadsRedactPersonalData() {
        val network = wifi("WIFI:S:PrivateNetwork;P:PrivatePassword;T:WPA;;")
        val device = BluetoothPayload.parse("BT:N:PrivateDevice;A:AA:BB:CC:DD:EE:FF;;")!!
        for (value in listOf(network, ClassifiedPayload.Wifi(network), device, ClassifiedPayload.Bluetooth(device),
            ClassifiedPayload.Link(LinkRouter.parse("https://private.example")!!))) {
            val description = value.toString()
            for (secret in listOf("PrivateNetwork", "PrivatePassword", "PrivateDevice", "AA:BB:CC:DD:EE:FF", "private.example")) {
                assertFalse(description.contains(secret))
            }
        }
    }

    @Test fun openingDestinations() {
        assertEquals("example.com", LinkRouter.destinationLabel("https://example.com"))
        assertEquals("YouTube VR", LinkRouter.destinationLabel("https://youtu.be/video"))
        assertEquals("Meta Horizon Store", LinkRouter.destinationLabel("https://oculus.com/experiences/quest/123/"))
        assertEquals("app", LinkRouter.destinationLabel("sample://open"))
        assertEquals("example.com", LinkRouter.destinationLabel("https://www.example.com"))
        assertEquals("Nice App", LinkRouter.friendlyAppLabel("Nice App", "com.example.app", "sample"))
        assertEquals("Spotify", LinkRouter.friendlyAppLabel("Spotify", "com.spotify.music", "spotify"))
        for (label in listOf("OVR", "sample", "com.example.app", "https", "intent", "URI")) {
            assertNull(LinkRouter.friendlyAppLabel(label, "com.example.app", "sample"))
        }
        assertNull(LinkRouter.destinationLabel("invalid"))
    }
}

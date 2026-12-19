package com.orgista.openqr.payload

import com.orgista.openqr.browser.LinkRouter

sealed interface ClassifiedPayload {
    data class Link(val link: LinkRouter.ParsedLink) : ClassifiedPayload {
        override fun toString(): String = "Link(redacted)"
    }
    data class Wifi(val network: WifiPayload.Network) : ClassifiedPayload {
        override fun toString(): String = "Wifi(redacted)"
    }
    data class Bluetooth(val device: BluetoothPayload) : ClassifiedPayload {
        override fun toString(): String = "Bluetooth(redacted)"
    }
    data object Unsupported : ClassifiedPayload
}

object PayloadClassifier {
    fun classify(raw: String): ClassifiedPayload {
        // Reserve these prefixes even when malformed; never launch credential payloads.
        if (raw.startsWith("WIFI:", true)) {
            return (WifiPayload.parse(raw) as? WifiPayload.Network)?.let(ClassifiedPayload::Wifi)
                ?: ClassifiedPayload.Unsupported
        }
        if (raw.startsWith("BT:", true) || raw.startsWith("BLUETOOTH:", true)) {
            return BluetoothPayload.parse(raw)?.let(ClassifiedPayload::Bluetooth)
                ?: ClassifiedPayload.Unsupported
        }
        BluetoothPayload.parse(raw)?.let { return ClassifiedPayload.Bluetooth(it) }
        return LinkRouter.parse(raw)?.let(ClassifiedPayload::Link) ?: ClassifiedPayload.Unsupported
    }
}

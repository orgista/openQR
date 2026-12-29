package com.orgista.openqr.payload

import java.util.Locale

data class BluetoothPayload(val name: String?, val address: String) {
    override fun toString(): String = "BluetoothPayload(redacted)"

    companion object {
        private val mac = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$")

        fun parse(raw: String): BluetoothPayload? {
            if (mac.matches(raw)) return BluetoothPayload(null, normalize(raw))
            val prefixLength = when {
                raw.startsWith("BT:", ignoreCase = true) -> 3
                raw.startsWith("BLUETOOTH:", ignoreCase = true) -> 10
                else -> return null
            }
            val fields = meCardFields(raw.substring(prefixLength)) ?: return null
            val address = (fields["A"] ?: fields["M"])?.trim() ?: return null
            if (!mac.matches(address)) return null
            return BluetoothPayload(fields["N"]?.takeIf { it.isNotBlank() }, normalize(address))
        }

        private fun normalize(address: String) = address.replace('-', ':').uppercase(Locale.ROOT)
    }
}

package com.orgista.openqr.payload

object WifiPayload {
    enum class Security { Open, Wpa2, Wpa3 }

    sealed interface Result

    data class Network(
        val ssid: String,
        val security: Security,
        val password: String?,
        val hidden: Boolean,
    ) : Result {
        override fun toString(): String = "Network(security=$security, hidden=$hidden)"
    }

    /** WEP and enterprise cannot be represented by the permission-free system flow. */
    data object Unsupported : Result

    fun parse(raw: String): Result? {
        if (!raw.startsWith("WIFI:", ignoreCase = true)) return null
        val fields = meCardFields(raw.substring(5)) ?: return null
        val ssid = fields["S"]?.takeIf { it.isNotEmpty() } ?: return null
        if (fields.keys.any { it in setOf("E", "I", "A") }) return Unsupported
        // Only the name and the password are free text; the other fields may carry padding.
        val security = when (fields["T"]?.trim()?.uppercase()) {
            null, "", "NOPASS" -> Security.Open
            "WPA", "WPA2" -> Security.Wpa2
            "WPA3", "SAE" -> Security.Wpa3
            else -> return Unsupported
        }
        return Network(ssid, security, fields["P"].takeUnless { security == Security.Open },
            fields["H"]?.trim().equals("true", ignoreCase = true))
    }
}

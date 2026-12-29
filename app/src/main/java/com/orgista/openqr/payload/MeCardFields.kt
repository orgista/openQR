package com.orgista.openqr.payload

/**
 * Split on unescaped semicolons, then only the first colon (MACs contain colons).
 * The spec ends a payload with ";;", but real generators also end with one ";" or
 * none, so a missing or short terminator is accepted. Empty fields are skipped.
 * A line break after the payload is dropped, and so is padding after the last ";".
 * Spaces inside a field are kept, also at its end: they can be part of a password.
 */
internal fun meCardFields(body: String): Map<String, String>? {
    val fields = linkedMapOf<String, String>()
    val field = StringBuilder()
    var escaped = false

    fun flush(): Boolean {
        if (field.isEmpty()) return true
        val separator = field.indexOf(":")
        if (separator <= 0) return false
        fields[field.substring(0, separator).trim().uppercase()] = field.substring(separator + 1)
        field.clear()
        return true
    }

    for (char in body.trimEnd('\r', '\n')) {
        if (escaped) {
            field.append(char)
            escaped = false
        } else when (char) {
            '\\' -> escaped = true
            ';' -> if (!flush()) return null
            else -> field.append(char)
        }
    }
    if (escaped) return null
    if (field.isNotBlank() && !flush()) return null
    return fields.takeIf { it.isNotEmpty() }
}

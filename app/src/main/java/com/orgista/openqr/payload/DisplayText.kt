package com.orgista.openqr.payload

private val directionControls = setOf(
    '؜', '‎', '‏', '‪', '‫', '‬', '‭', '‮',
    '⁦', '⁧', '⁨', '⁩',
)

/**
 * A name from a code as shown on screen. Control characters and text-direction overrides
 * are dropped so a network or device name cannot rearrange or hide what the user is asked
 * to confirm. Spaces stay: "Cafe" and "Cafe " are different networks. Only labels use
 * this; the value handed to the system is never changed. Null when nothing visible is left.
 */
fun String.forDisplayOrNull(): String? =
    filterNot { it.isISOControl() || it in directionControls }.takeIf { it.isNotBlank() }

/** As [forDisplayOrNull], with a replacement mark when nothing visible is left. */
fun String.forDisplay(): String = forDisplayOrNull() ?: "\uFFFD"

package com.orgista.openqr

import com.orgista.openqr.selection.AutoOpenGuard
import com.orgista.openqr.selection.DecodedQr

/**
 * Process memory shared by the full and compact windows. Nothing here is saved:
 * it ends with the process, and payloads never reach disk, logs or intents.
 */
object ScanMemory {
    val autoOpenGuard = AutoOpenGuard()

    /** A Wi-Fi or Bluetooth code picked in the compact window, waiting for the full window. */
    private var pendingPick: String? = null

    fun handOver(raw: String) { pendingPick = raw }

    fun takePendingPick(): String? = pendingPick.also { pendingPick = null }

    /** The codes behind +N in the compact window, waiting to be listed in the full one. */
    private var heldChoices: List<DecodedQr> = emptyList()

    fun handOverChoices(codes: List<DecodedQr>) { heldChoices = codes }

    fun takeChoices(): List<DecodedQr> = heldChoices.also { heldChoices = emptyList() }

    /**
     * Camera-permission history, shared by both windows so switching between them never
     * asks again after a denial (Android: accept the denial, retry only on a user action).
     */
    var askedForPermission = false
    var permanentDenial = false
}

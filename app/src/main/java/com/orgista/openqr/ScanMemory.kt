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

    private var explainedPermissions = emptySet<String>()
    private var unansweredBefore = false

    /**
     * Call right before asking. [explained] are the permissions Android wants a reason for, so
     * the user has refused them once; [refusedBefore] is a permanent refusal in an earlier run.
     */
    fun permissionRequested(explained: Set<String>, refusedBefore: Boolean) {
        explainedPermissions = explained
        if (refusedBefore) unansweredBefore = true
    }

    /**
     * Android reports a prompt that was dismissed without an answer exactly like a permanent
     * refusal: denied, and no reason wanted. It is permanent only when the permission had been
     * refused before, or when asking again changed nothing. [missing] maps each permission that
     * is still denied to whether Android now wants a reason for it.
     */
    fun isPermanentDenial(missing: Map<String, Boolean>): Boolean {
        val silent = missing.filterValues { !it }.keys
        val permanent = silent.any { it in explainedPermissions } || (silent.isNotEmpty() && unansweredBefore)
        unansweredBefore = silent.isNotEmpty()
        return permanent
    }
}

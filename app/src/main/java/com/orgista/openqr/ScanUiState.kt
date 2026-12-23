package com.orgista.openqr

import androidx.annotation.StringRes
import com.orgista.openqr.payload.WifiPayload
import com.orgista.openqr.payload.forDisplay
import com.orgista.openqr.payload.forDisplayOrNull

/** Every screen OpenQR can show. The activity owns exactly one of these at a time. */
sealed interface ScanUiState {
    data object NeedsPermission : ScanUiState
    data object PermissionBlocked : ScanUiState
    data object Ready : ScanUiState
    data object Scanning : ScanUiState
    data object Paused : ScanUiState
    data object UnsupportedCode : ScanUiState
    /**
     * A link was read and is about to be handed to another app. [host] is
     * the host or short app label so the user can check the destination; never log it.
     * [handedOff] is true once the destination has been launched.
     */
    data class Opening(
        val host: String,
        val secure: Boolean,
        val handedOff: Boolean = false,
        val appDestination: Boolean = false,
        val needsVrTap: Boolean = false,
        val isWebLink: Boolean = true,
    ) : ScanUiState {
        // Privacy guard: a state that ends up in a log line must not carry the host.
        override fun toString(): String = "Opening(secure=$secure, handedOff=$handedOff)"
    }
    data class JoinWifi(val network: WifiPayload.Network) : ScanUiState {
        override fun toString(): String = "JoinWifi(redacted)"
    }
    data class WifiFallback(val network: WifiPayload.Network, val copied: Boolean = false) : ScanUiState {
        override fun toString(): String = "WifiFallback(copied=$copied)"
    }
    data object SavingWifi : ScanUiState
    data object NetworkSaved : ScanUiState
    data object WifiFailed : ScanUiState
    data class PairBluetooth(val name: String?, val address: String) : ScanUiState {
        override fun toString(): String = "PairBluetooth(redacted)"
    }
    data object BluetoothFailed : ScanUiState
    data object NoHandler : ScanUiState
    data object CameraBusy : ScanUiState
    /** Headset without a passthrough camera API (anything before Quest 3). */
    data object Unsupported : ScanUiState
    /** Phone or tablet without a usable camera. */
    data object NoCamera : ScanUiState
}

/** Actions a state offers. [prominent] picks ButtonStyle.Primary over Secondary. */
enum class PrimaryAction(@param:StringRes val labelRes: Int, val prominent: Boolean = true) {
    AllowCamera(R.string.action_grant_access),
    OpenSettings(R.string.action_open_settings),
    Resume(R.string.action_resume),
    ScanAgain(R.string.action_rescan),
    TryAgain(R.string.action_try_again),
    Cancel(R.string.action_cancel, prominent = false),
    JoinNetwork(R.string.action_join_network),
    CopyPassword(R.string.action_copy_password),
    WifiSettings(R.string.action_wifi_settings),
    BluetoothSettings(R.string.action_bluetooth_settings),
}

/** Maps to the UI Set status color roles. Always shown with an icon and a title, never color alone. */
enum class StatusKind { Positive, Negative, Warning }

data class ScanUiContent(
    @param:StringRes val titleRes: Int,
    @param:StringRes val bodyRes: Int?,
    val primaryAction: PrimaryAction?,
    val status: StatusKind?,
    val showsPreviewToggle: Boolean,
    /** Idle and scanning screens carry the auto scan switch instead of Scan/Stop buttons. */
    val showsAutoScan: Boolean = false,
    /** Format argument for [titleRes], when the title names something (the link host). */
    val titleArg: String? = null,
    val secondaryAction: PrimaryAction? = null,
    /** A third way out, for a state whose two actions both lead somewhere else. */
    val tertiaryAction: PrimaryAction? = null,
) {
    override fun toString(): String = "ScanUiContent(primaryAction=$primaryAction, status=$status)"
}

fun ScanUiState.content(): ScanUiContent = when (this) {
    ScanUiState.NeedsPermission -> ScanUiContent(
        R.string.status_permission_needed, R.string.detail_permission_needed,
        PrimaryAction.AllowCamera, status = null, showsPreviewToggle = false,
    )
    ScanUiState.PermissionBlocked -> ScanUiContent(
        R.string.status_permission_denied, R.string.detail_permission_denied,
        PrimaryAction.OpenSettings, StatusKind.Warning, showsPreviewToggle = false,
    )
    ScanUiState.Ready -> ScanUiContent(
        R.string.status_ready, R.string.detail_ready,
        primaryAction = null, status = null, showsPreviewToggle = false, showsAutoScan = true,
    )
    ScanUiState.Scanning -> ScanUiContent(
        R.string.status_scanning, R.string.detail_scanning,
        primaryAction = null, status = null, showsPreviewToggle = true, showsAutoScan = true,
    )
    ScanUiState.Paused -> ScanUiContent(
        R.string.status_paused, R.string.detail_paused,
        PrimaryAction.Resume, status = null, showsPreviewToggle = false, showsAutoScan = true,
    )
    ScanUiState.UnsupportedCode -> ScanUiContent(
        R.string.status_invalid_code, null,
        PrimaryAction.ScanAgain, StatusKind.Warning, showsPreviewToggle = false,
    )
    is ScanUiState.Opening -> ScanUiContent(
        titleRes = R.string.status_opening,
        bodyRes = when {
            isWebLink && !secure -> R.string.detail_opening_insecure
            needsVrTap -> R.string.detail_tap_vr
            else -> null
        },
        primaryAction = if (handedOff) null else PrimaryAction.Cancel,
        status = if (secure || !isWebLink) StatusKind.Positive else StatusKind.Warning,
        showsPreviewToggle = false,
        titleArg = host,
    )
    is ScanUiState.JoinWifi -> ScanUiContent(
        R.string.status_join_wifi, null,
        PrimaryAction.JoinNetwork, status = null, showsPreviewToggle = false,
        titleArg = network.ssid.forDisplay(), secondaryAction = PrimaryAction.Cancel,
    )
    is ScanUiState.WifiFallback -> ScanUiContent(
        R.string.status_wifi_fallback,
        when {
            copied -> R.string.detail_password_copied
            network.password.isNullOrEmpty() -> R.string.detail_wifi_fallback_open
            else -> R.string.detail_wifi_fallback
        },
        if (network.password.isNullOrEmpty()) PrimaryAction.WifiSettings else PrimaryAction.CopyPassword,
        StatusKind.Warning, showsPreviewToggle = false, titleArg = network.ssid.forDisplay(),
        secondaryAction = if (network.password.isNullOrEmpty()) PrimaryAction.Cancel else PrimaryAction.WifiSettings,
        tertiaryAction = if (network.password.isNullOrEmpty()) null else PrimaryAction.Cancel,
    )
    ScanUiState.SavingWifi -> ScanUiContent(
        R.string.status_saving_wifi, null,
        PrimaryAction.Cancel, status = null, showsPreviewToggle = false,
    )
    ScanUiState.NetworkSaved -> ScanUiContent(
        R.string.status_network_saved, null,
        PrimaryAction.ScanAgain, StatusKind.Positive, showsPreviewToggle = false,
    )
    ScanUiState.WifiFailed -> ScanUiContent(
        R.string.status_wifi_failed, R.string.detail_wifi_failed,
        PrimaryAction.TryAgain, StatusKind.Negative, showsPreviewToggle = false,
    )
    is ScanUiState.PairBluetooth -> ScanUiContent(
        R.string.status_pair_bluetooth, R.string.detail_pair_bluetooth,
        PrimaryAction.BluetoothSettings, status = null, showsPreviewToggle = false,
        // Without a name the address is the only way to find the device in Settings.
        titleArg = name?.forDisplayOrNull() ?: address, secondaryAction = PrimaryAction.Cancel,
    )
    ScanUiState.BluetoothFailed -> ScanUiContent(
        R.string.status_bluetooth_failed, null,
        PrimaryAction.TryAgain, StatusKind.Negative, showsPreviewToggle = false,
    )
    ScanUiState.NoHandler -> ScanUiContent(
        R.string.status_browser_missing, R.string.detail_browser_missing,
        PrimaryAction.ScanAgain, StatusKind.Negative, showsPreviewToggle = false,
    )
    ScanUiState.CameraBusy -> ScanUiContent(
        R.string.status_camera_unavailable, R.string.detail_camera_unavailable,
        PrimaryAction.TryAgain, StatusKind.Negative, showsPreviewToggle = false,
    )
    ScanUiState.Unsupported -> ScanUiContent(
        R.string.status_unsupported_device, null,
        primaryAction = null, StatusKind.Warning, showsPreviewToggle = false,
    )
    ScanUiState.NoCamera -> ScanUiContent(
        R.string.status_no_camera, R.string.detail_no_camera,
        primaryAction = null, StatusKind.Warning, showsPreviewToggle = false,
    )
}

/** Save only the kind: hosts, payloads and credentials never enter saved state. */
fun ScanUiState.savedKind(): String = when (this) {
    ScanUiState.NeedsPermission -> "NeedsPermission"
    ScanUiState.PermissionBlocked -> "PermissionBlocked"
    ScanUiState.Ready -> "Ready"
    ScanUiState.Scanning -> "Scanning"
    ScanUiState.Paused -> "Paused"
    ScanUiState.UnsupportedCode -> "UnsupportedCode"
    is ScanUiState.Opening -> "Opening"
    is ScanUiState.JoinWifi -> "JoinWifi"
    is ScanUiState.WifiFallback -> "WifiFallback"
    ScanUiState.SavingWifi -> "SavingWifi"
    ScanUiState.NetworkSaved -> "NetworkSaved"
    ScanUiState.WifiFailed -> "WifiFailed"
    is ScanUiState.PairBluetooth -> "PairBluetooth"
    ScanUiState.BluetoothFailed -> "BluetoothFailed"
    ScanUiState.NoHandler -> "NoHandler"
    ScanUiState.CameraBusy -> "CameraBusy"
    ScanUiState.Unsupported -> "Unsupported"
    ScanUiState.NoCamera -> "NoCamera"
}

fun restoreScanUiKind(kind: String?): ScanUiState = when (kind) {
    "NeedsPermission" -> ScanUiState.NeedsPermission
    "PermissionBlocked" -> ScanUiState.PermissionBlocked
    "Scanning" -> ScanUiState.Scanning
    "Paused" -> ScanUiState.Paused
    "UnsupportedCode" -> ScanUiState.UnsupportedCode
    "NetworkSaved" -> ScanUiState.NetworkSaved
    "WifiFailed" -> ScanUiState.WifiFailed
    "BluetoothFailed" -> ScanUiState.BluetoothFailed
    "NoHandler" -> ScanUiState.NoHandler
    "CameraBusy" -> ScanUiState.CameraBusy
    "Unsupported" -> ScanUiState.Unsupported
    "NoCamera" -> ScanUiState.NoCamera
    // Credential/device confirmations cannot be resumed without private data, and a link
    // that was opening is gone with its payload: both come back idle, never as a dead screen.
    else -> ScanUiState.Ready
}

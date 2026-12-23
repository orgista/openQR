package com.orgista.openqr

import android.Manifest
import android.content.Intent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.Lifecycle
import com.orgista.openqr.browser.LinkRouter
import com.orgista.openqr.browser.RouteResult
import com.orgista.openqr.payload.ClassifiedPayload
import com.orgista.openqr.payload.PayloadClassifier
import com.orgista.openqr.payload.WifiPayload
import com.orgista.openqr.payload.wifiSaveResult
import com.orgista.openqr.payload.WifiSaveResult
import com.orgista.openqr.selection.CodeChip
import com.orgista.openqr.selection.ChipLabels
import com.orgista.openqr.selection.DecodedQr
import com.orgista.openqr.selection.ScannedList
import com.orgista.openqr.selection.buildCodeChips
import com.orgista.openqr.ui.ScannedCode
import com.orgista.openqr.camera.QuestCameraSession
import com.orgista.openqr.camera.SimulatedScene
import com.orgista.openqr.logging.AppLogger
import com.orgista.openqr.ui.OpenQrScreen
import metavrx.uiset.compose.theme.UiSetTheme

open class MainActivity : ComponentActivity() {
    /** True for [CompactActivity], whose manifest entry declares the small window. */
    protected open val compactWindow = false

    private lateinit var cameraSession: QuestCameraSession

    private val mainHandler = Handler(Looper.getMainLooper())
    private var permanentDenial: Boolean
        get() = ScanMemory.permanentDenial
        set(value) { ScanMemory.permanentDenial = value }
    private var browserHandoffComplete = false
    private var scanRequested = false
    private var pendingBrowserHandoff: Runnable? = null
    private var pendingDebugPayload: String? = null
    private var pendingScanTimeout: Runnable? = null
    // The preview preference in force when a code was read. The camera stops
    // during Opening; this brings the preview back if the handoff does not happen.
    private var previewBeforeOpening = false

    private var uiState by mutableStateOf<ScanUiState>(ScanUiState.NeedsPermission)
    private var compact = false
    // Auto scan is the one on/off control: while on, the camera scans whenever this
    // panel is visible. Saved as a preference, like the camera view.
    private var autoScan by mutableStateOf(true)
    private var askedForPermission: Boolean
        get() = ScanMemory.askedForPermission
        set(value) { ScanMemory.askedForPermission = value }
    // Set when +N in the compact window opened this one: its choices are listed on the
    // first scan and wait for a tap. Other codes behave as usual.
    private var manualSelectionOnly = false
    // System Wi-Fi screens launched and not answered yet, and answers to drop because the
    // user cancelled while one was open. Only one screen is ever open at a time.
    private var wifiScreensOpen = 0
    private var wifiAnswersToDrop = 0
    private val idleCap = ScanIdleCap()
    private var scanned by mutableStateOf<List<ScannedCode>>(emptyList())
    private var outlinedCodes by mutableStateOf<List<Pair<DecodedQr, CodeChip>>>(emptyList())
    private val scannedList = ScannedList()
    private val chipCache = mutableMapOf<String, CodeChip>()
    private var previewEnabled by mutableStateOf(true)
    private var previewFrame by mutableStateOf<ImageBitmap?>(null)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        AppLogger.info("Permission result received: allGranted=${hasAllPermissions()}")
        val missing = requiredPermissions.filterNot(::hasPermission)
        permanentDenial = ScanMemory.isPermanentDenial(
            missing.associateWith(::shouldShowRequestPermissionRationale),
        )
        getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("cameraRefused", permanentDenial).apply()
        if (missing.isEmpty()) {
            renderReadyState()
            startAutoScanIfIdle()
        } else {
            renderPermissionState()
        }
    }

    private val wifiLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        // Only the result code survives the system dialog; credentials are already dropped.
        wifiScreensOpen = (wifiScreensOpen - 1).coerceAtLeast(0)
        if (wifiAnswersToDrop > 0) {
            // The user cancelled while this screen was open; its answer belongs to nothing now.
            wifiAnswersToDrop--
            return@registerForActivityResult
        }
        if (uiState != ScanUiState.SavingWifi) return@registerForActivityResult
        val results = result.data?.getIntegerArrayListExtra(Settings.EXTRA_WIFI_NETWORK_RESULT_LIST)
        uiState = when (wifiSaveResult(result.resultCode, results)) {
            WifiSaveResult.Saved -> ScanUiState.NetworkSaved
            WifiSaveResult.Cancelled -> ScanUiState.Ready.also { mainHandler.post(::startAutoScanIfIdle) }
            WifiSaveResult.Failed -> ScanUiState.WifiFailed
        }
        restorePreviewAfterOpening()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLogger.info("MainActivity created")
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        compact = compactWindow
        autoScan = prefs.getBoolean("autoScan", true)
        previewEnabled = prefs.getBoolean("cameraView", true)
        manualSelectionOnly = intent?.getBooleanExtra(EXTRA_MANUAL_SELECTION, false) == true
        // The launcher always starts the full window; reopen compact if that was last used.
        if (savedInstanceState == null && !compactWindow && onHeadset &&
            prefs.getBoolean("compact", false) && intent?.action == Intent.ACTION_MAIN
        ) {
            switchWindow(toCompact = true)
            return
        }

        cameraSession = QuestCameraSession(
            context = this,
            onQrDetected = { codes -> runOnUiThread { handleDecodedCodes(codes) } },
            onStatusChanged = { messageId -> runOnUiThread { handleCameraStatus(messageId) } },
            onPreviewFrame = ::renderPreviewFrame,
            passthroughOnly = onHeadset,
        )
        if (BuildConfig.DEBUG) intent?.getStringExtra(DEBUG_SCENE_EXTRA)?.let { scene ->
            cameraSession.simulatedScene = SimulatedScene(scene.split('|'), ::renderPreviewFrame) { codes ->
                handleDecodedCodes(codes)
            }
        }

        setContent {
            UiSetTheme {
                OpenQrScreen(
                    state = uiState,
                    previewEnabled = previewEnabled && !compact,
                    compact = compact,
                    autoScan = autoScan,
                    onAutoScanChange = ::changeAutoScan,
                    onExpandChoices = ::expandCompactChoices,
                    scanned = scanned,
                    outlinedCodes = outlinedCodes,
                    onPickCode = ::pickCode,
                    onToggleCompact = ::onToggleCompact,
                    compactAvailable = onHeadset || compactWindow,
                    previewFrame = previewFrame,
                    onPrimaryAction = ::onPrimaryAction,
                    onTogglePreview = ::onTogglePreview,
                )
            }
        }

        // After process death the history comes back from the saved state.
        if (savedInstanceState != null) {
            askedForPermission = askedForPermission || savedInstanceState.getBoolean("askedForPermission")
            permanentDenial = permanentDenial || savedInstanceState.getBoolean("permanentDenial")
            wifiScreensOpen = savedInstanceState.getInt("wifiScreensOpen")
            wifiAnswersToDrop = savedInstanceState.getInt("wifiAnswersToDrop")
            if (savedInstanceState.getBoolean("codeOpened")) ScanMemory.autoOpenGuard.restoreAfterProcessDeath()
        }
        renderPermissionState()
        if (savedInstanceState != null && hasAllPermissions()) {
            uiState = restoreScanUiKind(savedInstanceState.getString("scanUiKind"))
            // A scan is restarted by auto scan in onResume, never restored half-way.
            // The camera view keeps the saved preference, not its temporary off state.
            if (uiState == ScanUiState.Scanning) uiState = ScanUiState.Ready
        }
        if (savedInstanceState == null && hasAllPermissions() && intent?.getBooleanExtra(EXTRA_PAUSED, false) == true) {
            uiState = ScanUiState.Paused
        }
        if (savedInstanceState == null) captureDebugPayload(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("scanUiKind", uiState.savedKind())
        outState.putBoolean("askedForPermission", askedForPermission)
        outState.putBoolean("permanentDenial", permanentDenial)
        outState.putInt("wifiScreensOpen", wifiScreensOpen)
        outState.putInt("wifiAnswersToDrop", wifiAnswersToDrop)
        // Only that a code was opened, never which one.
        outState.putBoolean("codeOpened", ScanMemory.autoOpenGuard.isHolding)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureDebugPayload(intent)
    }

    override fun onResume() {
        super.onResume()
        AppLogger.debug("MainActivity resumed")
        resetAfterHandoff()
        (pendingDebugPayload ?: ScanMemory.takePendingPick())?.let { payload ->
            pendingDebugPayload = null
            handleQrCode(payload, debugInjection = true)
            return
        }
        // Coming back from system Settings with access granted: drop the stale
        // "Camera access is off" screen instead of waiting for a tap.
        if (hasAllPermissions() &&
            (uiState == ScanUiState.NeedsPermission || uiState == ScanUiState.PermissionBlocked)
        ) {
            permanentDenial = false
            renderReadyState()
        }
        // First launch asks for the camera once, so auto scan can start right away.
        if (autoScan && uiState == ScanUiState.NeedsPermission && !askedForPermission) {
            askedForPermission = true
            requestPermissions()
            return
        }
        startAutoScanIfIdle()
    }

    /** Auto scan resumes on every return to an idle screen; result screens wait for a tap. */
    private fun startAutoScanIfIdle() {
        if (!autoScan || uiState != ScanUiState.Ready || browserHandoffComplete || scanRequested) return
        // STARTED, not RESUMED: inside onResume the lifecycle has not reached RESUMED yet.
        if (!hasAllPermissions() || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        scanRequested = true
        startScanner()
    }

    private fun changeAutoScan(on: Boolean) {
        autoScan = on
        getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("autoScan", on).apply()
        if (on) {
            onPrimaryAction(PrimaryAction.Resume)
        } else {
            AppLogger.info("Auto scan turned off")
            clearPendingBrowserHandoff()
            endScanSession()
            renderReadyState()
        }
    }

    override fun onPause() {
        super.onPause()
        AppLogger.debug("MainActivity paused")
        clearPendingBrowserHandoff()
        clearPendingScanTimeout()
        // onResume resets the screen after a handoff; the timer is only for a panel that
        // stays resumed beside the opened app, and must not start the camera while paused.
        mainHandler.removeCallbacks(handoffResetFallback)
        cameraSession.stop()
        clearPreviewFrame()
        clearCodeChoices()
        scanRequested = false
        leaveTransientState()
    }

    override fun onStop() {
        super.onStop()
        AppLogger.debug("MainActivity stopped")
        clearPendingBrowserHandoff()
        clearPendingScanTimeout()
        if (::cameraSession.isInitialized) {
            cameraSession.stop()
        }
        clearPreviewFrame()
        clearCodeChoices()
        scanRequested = false
        leaveTransientState()
    }

    override fun onDestroy() {
        clearPendingBrowserHandoff()
        clearPendingScanTimeout()
        mainHandler.removeCallbacks(handoffResetFallback)
        pendingDebugPayload = null
        clearCodeChoices()
        uiState = ScanUiState.Ready
        if (::cameraSession.isInitialized) {
            cameraSession.release()
        }
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Horizon keeps visible unfocused panels RESUMED. Focus changes must not
        // stop, pause, restart, or time out a running scan.
        if (hasFocus && !mainHandler.hasCallbacks(handoffResetFallback)) {
            resetAfterHandoff()
            startAutoScanIfIdle()
        }
    }

    // Scanning and a not-yet-launched handoff are both cancelled when the
    // activity pauses; do not leave their screens up.
    private fun leaveTransientState() {
        val state = uiState
        if (state == ScanUiState.Scanning) {
            renderReadyState()
        } else if (state is ScanUiState.Opening && !state.handedOff) {
            previewEnabled = previewBeforeOpening
            renderReadyState()
        }
    }

    private fun onPrimaryAction(action: PrimaryAction) {
        when (action) {
            PrimaryAction.Cancel -> cancelBrowserHandoff()
            PrimaryAction.JoinNetwork -> joinWifi()
            PrimaryAction.CopyPassword -> copyWifiPassword()
            PrimaryAction.WifiSettings -> openNetworkSettings(Settings.ACTION_WIFI_SETTINGS)
            PrimaryAction.BluetoothSettings -> openNetworkSettings(Settings.ACTION_BLUETOOTH_SETTINGS)
            PrimaryAction.AllowCamera,
            PrimaryAction.OpenSettings,
            PrimaryAction.Resume,
            PrimaryAction.ScanAgain,
            PrimaryAction.TryAgain -> if (hasAllPermissions()) {
                scanRequested = true
                startScanner()
            } else if (permanentDenial) {
                openAppSettings()
            } else {
                requestPermissions()
            }
        }
    }

    // The camera runs only while a scan is running. The toggle decides whether
    // its frames are shown; it never starts or stops the camera.
    private fun onTogglePreview() {
        previewEnabled = !previewEnabled
        getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("cameraView", previewEnabled).apply()
        cameraSession.setPreviewWanted(previewEnabled && !compact)
        if (!previewEnabled) clearPreviewFrame()
    }

    private fun onToggleCompact() = switchWindow(toCompact = !compact)

    // +N: every choice needs the full window, and none of them opens by itself.
    private fun expandCompactChoices() {
        ScanMemory.handOverChoices(scannedList.codes())
        switchWindow(toCompact = false, manualSelection = true)
    }

    /**
     * Horizon OS sizes a panel from its activity's manifest <layout>, so compact is
     * a second activity with a pill-sized window, opened beside this one.
     */
    private fun switchWindow(toCompact: Boolean, manualSelection: Boolean = false, remember: Boolean = true) {
        // A confirmation that needs the full window borrows it; the next launch is compact again.
        if (remember) getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("compact", toCompact).apply()
        // Paused after the idle limit: only Resume turns the camera on again, not a new size.
        val paused = uiState == ScanUiState.Paused
        clearPendingBrowserHandoff()
        clearPendingScanTimeout()
        scanRequested = false
        clearCodeChoices()
        // Free the camera before the other window asks for it.
        if (::cameraSession.isInitialized) cameraSession.stop()
        val target = if (toCompact) CompactActivity::class.java else MainActivity::class.java
        startActivity(Intent(this, target)
            .putExtra(EXTRA_MANUAL_SELECTION, manualSelection)
            .putExtra(EXTRA_PAUSED, paused)
            .putExtra(DEBUG_SCENE_EXTRA, intent?.getStringExtra(DEBUG_SCENE_EXTRA))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
        finishAndRemoveTask()
    }

    private fun clearCodeChoices() {
        scannedList.reset()
        scanned = emptyList()
        outlinedCodes = emptyList()
        chipCache.clear()
    }

    private fun handleDecodedCodes(codes: List<DecodedQr>) {
        if (!scanRequested || uiState != ScanUiState.Scanning || !canHandOff()) return
        val now = android.os.SystemClock.elapsedRealtime()
        idleCap.detected(now, codes.isNotEmpty())
        ScanMemory.autoOpenGuard.seen(codes, now)
        val entries = scannedList.update(codes, now)
        val labels = ChipLabels(
            unsupported = getString(R.string.chip_unsupported),
            youtube = getString(R.string.chip_youtube),
            store = getString(R.string.chip_store),
            app = getString(R.string.chip_app),
            join = { getString(R.string.chip_join, it) },
            pair = { getString(R.string.chip_pair, it) },
            unnamedDevice = getString(R.string.chip_pair_unnamed),
        )
        // Keep only data needed by the listed codes, in memory.
        chipCache.keys.retainAll(entries.map { it.code.raw }.toSet())
        fun chip(code: DecodedQr): CodeChip = chipCache.getOrPut(code.raw) {
            buildCodeChips(listOf(code), labels) { LinkRouter.chipAppLabel(it, this) }.single()
        }
        scanned = entries.map { ScannedCode(chip(it.code), inView = scannedList.inView(it, now)) }
        outlinedCodes = if (compact || !previewEnabled) emptyList() else {
            entries.filter { scannedList.inView(it, now) }.map { it.code to chip(it.code) }
        }
        // Compact and +N wait for a tap. Otherwise one code alone in view opens by
        // itself, once; it opens again only after leaving view for a while.
        if (compact) return
        val candidate = scannedList.autoOpenCandidate(now) ?: return
        // Web links (including ones a verified app claims) open by themselves. A custom-scheme
        // deep link starts another app's action, so like a phone camera it waits for a tap.
        if (!chip(candidate).enabled || LinkRouter.parse(candidate.raw) is LinkRouter.ParsedLink.App ||
            !ScanMemory.autoOpenGuard.allows(candidate.raw)) return
        ScanMemory.autoOpenGuard.opened(candidate.raw, now)
        handleQrCode(candidate.raw)
    }

    private fun pickCode(raw: String) {
        if (!scanRequested || uiState != ScanUiState.Scanning) return
        // Validate against the listed choices so removed/disabled choices cannot launch.
        val chip = scanned.firstOrNull { it.chip.raw == raw }?.chip
        if (chip?.enabled != true) return
        ScanMemory.autoOpenGuard.opened(raw, android.os.SystemClock.elapsedRealtime())
        handleQrCode(raw)
    }

    private fun renderPermissionState() {
        if (hasAllPermissions()) {
            renderReadyState()
            return
        }
        uiState = if (permanentDenial) ScanUiState.PermissionBlocked else ScanUiState.NeedsPermission
    }

    private fun requestPermissions() {
        AppLogger.info("Requesting camera permissions")
        ScanMemory.permissionRequested(
            explained = requiredPermissions.filter(::shouldShowRequestPermissionRationale).toSet(),
            refusedBefore = getSharedPreferences("ui", MODE_PRIVATE).getBoolean("cameraRefused", false),
        )
        permissionLauncher.launch(requiredPermissions)
    }

    private fun renderReadyState() {
        uiState = ScanUiState.Ready
    }

    private fun renderUnsupportedState() {
        uiState = unsupportedDeviceState()
        clearCodeChoices()
        scanRequested = false
        previewEnabled = false
        clearPreviewFrame()
    }

    private fun startScanner() {
        clearPendingBrowserHandoff()
        clearPendingScanTimeout()
        if (!hasAllPermissions()) {
            AppLogger.debug(
                "Scanner start skipped: allPermissions=${hasAllPermissions()}"
            )
            return
        }

        AppLogger.info("Starting scanner session")
        clearCodeChoices()
        uiState = ScanUiState.Scanning
        val now = android.os.SystemClock.elapsedRealtime()
        // +N in the compact window promised these; they wait for a tap.
        if (manualSelectionOnly) {
            manualSelectionOnly = false
            scannedList.seed(ScanMemory.takeChoices(), now)
        }
        idleCap.start(now)
        cameraSession.setPreviewWanted(previewEnabled && !compact)
        cameraSession.resumeScanning()
        cameraSession.start()
        configureScanTimeout()
    }

    // Auto scan has no short timeout: it pauses after 10 minutes without a code.
    private fun configureScanTimeout() {
        clearPendingScanTimeout()
        if (!scanRequested) return
        pendingScanTimeout = Runnable {
            pendingScanTimeout = null
            if (idleCap.expired(android.os.SystemClock.elapsedRealtime())) {
                AppLogger.info("Scan paused after the idle limit")
                endScanSession()
                uiState = ScanUiState.Paused
            } else configureScanTimeout()
        }
        mainHandler.postDelayed(pendingScanTimeout!!, idleCap.remainingMs(android.os.SystemClock.elapsedRealtime()))
    }

    // Ends the scan and releases the camera: it is on only while OpenQR looks for codes.
    private fun endScanSession() {
        clearPendingScanTimeout()
        clearCodeChoices()
        scanRequested = false
        manualSelectionOnly = false
        cameraSession.pauseScanning()
        cameraSession.stop()
        clearPreviewFrame()
    }

    // Debug builds only: lets tests inject a payload as if it had been scanned.
    private fun captureDebugPayload(intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        val payload = intent?.getStringExtra(DEBUG_PAYLOAD_EXTRA) ?: return
        intent.removeExtra(DEBUG_PAYLOAD_EXTRA)
        AppLogger.debug("Debug payload received")
        pendingDebugPayload = payload
    }

    // The reader stays alive after a handoff; resume or the fallback resets the UI.
    // A destination that opens beside the reader never pauses or refocuses it, so the
    // fallback also brings scanning back.
    private val handoffResetFallback = Runnable {
        resetAfterHandoff()
        startAutoScanIfIdle()
    }

    private fun resetAfterHandoff() {
        mainHandler.removeCallbacks(handoffResetFallback)
        if (!browserHandoffComplete) return
        browserHandoffComplete = false
        renderReadyState()
        previewEnabled = previewBeforeOpening
    }

    // A camera callback can land after onStop; never hand off from the background.
    private fun canHandOff(): Boolean =
        !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun handleQrCode(rawValue: String, debugInjection: Boolean = false) {
        if (!canHandOff() || (!debugInjection && uiState != ScanUiState.Scanning)) return
        clearPendingBrowserHandoff()
        AppLogger.info("QR candidate detected")
        clearCodeChoices()
        manualSelectionOnly = false
        val payload = PayloadClassifier.classify(rawValue)
        if (payload == ClassifiedPayload.Unsupported) {
            endScanSession()
            uiState = ScanUiState.UnsupportedCode
            return
        }

        clearPendingScanTimeout()
        cameraSession.stop()
        scanRequested = false
        previewBeforeOpening = previewEnabled
        previewEnabled = false
        clearPreviewFrame()

        if (compact && (payload is ClassifiedPayload.Wifi || payload is ClassifiedPayload.Bluetooth)) {
            ScanMemory.handOver(rawValue)
            switchWindow(toCompact = false, remember = false)
            return
        }
        when (payload) {
            is ClassifiedPayload.Wifi -> {
                uiState = ScanUiState.JoinWifi(payload.network)
                return
            }
            is ClassifiedPayload.Bluetooth -> {
                uiState = ScanUiState.PairBluetooth(payload.device.name, payload.device.address)
                return
            }
            else -> Unit
        }
        // The classifier keeps non-link data out of LinkRouter.
        val link = LinkRouter.parse(rawValue) ?: run {
            uiState = ScanUiState.UnsupportedCode
            restorePreviewAfterOpening()
            return
        }
        val opening = ScanUiState.Opening(
            host = LinkRouter.destinationLabel(rawValue, this, LinkRouter.TITLE_HOST_MAX).orEmpty(),
            secure = link.value.startsWith("https:", ignoreCase = true),
            appDestination = LinkRouter.hasAppDestination(rawValue, this),
            needsVrTap = LinkRouter.needsVrTap(rawValue),
            isWebLink = link is LinkRouter.ParsedLink.Web,
        )
        uiState = opening

        pendingBrowserHandoff = Runnable {
            if (!canHandOff()) {
                clearPendingBrowserHandoff()
                return@Runnable
            }
            // Clear before startActivity: a synchronous focus/pause callback must
            // not cancel a launch already in progress or restore its credentials.
            pendingBrowserHandoff = null
            val route = runCatching { LinkRouter.open(this, rawValue) }.getOrElse {
                AppLogger.error("Link routing threw")
                RouteResult.NoHandler
            }
            when (route) {
                is RouteResult.Launched -> {
                    browserHandoffComplete = true
                    uiState = opening.copy(
                        handedOff = true,
                        host = route.appLabel
                            ?: LinkRouter.destinationLabel(rawValue, LinkRouter.TITLE_HOST_MAX).orEmpty(),
                        appDestination = route.appLabel != null,
                    )
                    // A browser panel can open beside the reader without taking
                    // focus. WebXR spaces keep the tap-VR hint up long enough to read.
                    mainHandler.postDelayed(
                        handoffResetFallback,
                        if (opening.needsVrTap) VR_TAP_HINT_MS else HANDOFF_RESET_FALLBACK_MS,
                    )
                }
                RouteResult.Invalid -> {
                    uiState = ScanUiState.UnsupportedCode
                    restorePreviewAfterOpening()
                }
                RouteResult.NoHandler -> {
                    uiState = ScanUiState.NoHandler
                    restorePreviewAfterOpening()
                }
            }
        }
        mainHandler.postDelayed(pendingBrowserHandoff!!, BROWSER_HANDOFF_DELAY_MS)
    }

    private fun joinWifi() {
        if (!canHandOff()) return
        val network = (uiState as? ScanUiState.JoinWifi)?.network ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            uiState = ScanUiState.WifiFallback(network)
            return
        }
        val intent = runCatching {
            val builder = WifiNetworkSuggestion.Builder()
                .setSsid(network.ssid).setIsHiddenSsid(network.hidden)
            when (network.security) {
                WifiPayload.Security.Open -> Unit
                WifiPayload.Security.Wpa2 -> builder.setWpa2Passphrase(network.password.orEmpty())
                WifiPayload.Security.Wpa3 -> builder.setWpa3Passphrase(network.password.orEmpty())
            }
            Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(
                Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(builder.build()),
            )
        }.getOrElse {
            // Bad credentials/SSID cannot be handed to Settings. Drop them; retry by scan.
            uiState = ScanUiState.WifiFailed
            restorePreviewAfterOpening()
            return
        }
        // The intent carries the password, so it goes only to a screen that is part of
        // the system image (the manifest's <queries> entry makes it visible). Anything
        // else, or no such screen, takes the copy-and-paste fallback.
        val systemScreen = runCatching {
            packageManager.queryIntentActivities(
                Intent(Settings.ACTION_WIFI_ADD_NETWORKS),
                android.content.pm.PackageManager.ResolveInfoFlags.of(
                    android.content.pm.PackageManager.MATCH_SYSTEM_ONLY.toLong()
                ),
            ).firstOrNull()?.activityInfo
        }.getOrNull()
        // A screen from a join the user cancelled may still be open beside the panel. Its
        // answer could not be told apart from this one's, so this join takes the fallback.
        if (systemScreen == null || wifiScreensOpen > 0) {
            uiState = ScanUiState.WifiFallback(network)
            return
        }
        intent.setClassName(systemScreen.packageName, systemScreen.name)
        uiState = ScanUiState.SavingWifi
        runCatching { wifiLauncher.launch(intent) }
            .onSuccess { wifiScreensOpen++ }
            .onFailure { uiState = ScanUiState.WifiFallback(network) }
    }

    private fun copyWifiPassword() {
        val state = uiState as? ScanUiState.WifiFallback ?: return
        val password = state.network.password ?: return
        val clip = ClipData.newPlainText("Wi-Fi password", password)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = android.os.PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        runCatching { getSystemService(ClipboardManager::class.java).setPrimaryClip(clip) }
            .onSuccess { uiState = state.copy(copied = true) }
            .onFailure { uiState = ScanUiState.WifiFailed }
    }

    private fun openNetworkSettings(action: String) {
        if (!canHandOff()) return
        val bluetooth = action == Settings.ACTION_BLUETOOTH_SETTINGS
        val validState = if (bluetooth) uiState is ScanUiState.PairBluetooth
            else uiState is ScanUiState.WifiFallback
        if (!validState) return
        // Drop credentials before leaving OpenQR; Settings does the pairing/joining.
        renderReadyState()
        previewEnabled = previewBeforeOpening
        runCatching { startActivity(Intent(action)) }.onSuccess {
            // Settings can open beside this panel without pausing it: scanning comes back anyway.
            mainHandler.postDelayed(handoffResetFallback, HANDOFF_RESET_FALLBACK_MS)
        }.onFailure {
            uiState = if (bluetooth) ScanUiState.BluetoothFailed else ScanUiState.WifiFailed
        }
    }

    private fun cancelBrowserHandoff() {
        // Cancel while the system Wi-Fi screen is open: whatever it answers later is dropped.
        if (uiState == ScanUiState.SavingWifi && wifiScreensOpen > 0) wifiAnswersToDrop = wifiScreensOpen
        AppLogger.info("Browser handoff cancelled by user")
        clearPendingBrowserHandoff()
        renderReadyState()
        restorePreviewAfterOpening()
        startAutoScanIfIdle()
    }

    private fun restorePreviewAfterOpening() {
        previewEnabled = previewBeforeOpening
    }

    private fun openAppSettings() {
        AppLogger.info("Opening app settings for manual permission grant")
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        }.onFailure { AppLogger.warn("App settings page is not available") }
    }

    // The headset passthrough permission only exists on Horizon OS. Requiring
    // it unconditionally left every phone/tablet permanently "Camera blocked":
    // platforms auto-deny permissions they don't define, so hasAllPermissions()
    // could never become true off-headset.
    private val requiredPermissions: Array<String> by lazy {
        val permissions = mutableListOf(Manifest.permission.CAMERA)
        val headsetCameraKnown = runCatching {
            packageManager.getPermissionInfo(HEADSET_CAMERA_PERMISSION, 0)
        }.isSuccess
        if (headsetCameraKnown) permissions += HEADSET_CAMERA_PERMISSION
        permissions.toTypedArray()
    }

    private fun hasAllPermissions(): Boolean = requiredPermissions.all(::hasPermission)

    // Horizon OS defines the headset-camera permission; phones and tablets do not. The compact
    // window is a second Horizon OS panel: on a phone the same launch lands in split-screen
    // staging, off screen, so the control is only offered on a headset.
    private val onHeadset: Boolean by lazy { requiredPermissions.contains(HEADSET_CAMERA_PERMISSION) }

    // "Quest 3 or 3S" is real guidance on a headset (Quest 2 lacks the
    // passthrough camera API); on a phone or tablet it is nonsense — there the
    // only unsupported case is hardware with no usable camera at all.
    private fun unsupportedDeviceState(): ScanUiState =
        if (requiredPermissions.contains(HEADSET_CAMERA_PERMISSION)) {
            ScanUiState.Unsupported
        } else {
            ScanUiState.NoCamera
        }

    private fun hasPermission(permission: String): Boolean =
        checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun handleCameraStatus(messageId: Int) {
        when (messageId) {
            R.string.status_camera_unavailable -> {
                // The session has already torn itself down; end the scan so the
                // timeout cannot replace this screen with "No code found".
                clearPendingScanTimeout()
                scanRequested = false
                clearCodeChoices()
                clearPreviewFrame()
                uiState = ScanUiState.CameraBusy
            }

            R.string.status_unsupported_device, R.string.status_no_camera -> {
                clearPendingScanTimeout()
                renderUnsupportedState()
            }
        }
    }

    // Called on the camera executor thread. A frame still in flight when a scan ends must not
    // land after the view was cleared, or a frozen picture stays under "Auto scan is off".
    private fun renderPreviewFrame(bitmap: Bitmap) {
        mainHandler.post {
            if (!compact && previewEnabled && scanRequested && uiState == ScanUiState.Scanning &&
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            ) {
                previewFrame = bitmap.asImageBitmap()
            }
        }
    }

    private fun clearPreviewFrame() {
        previewFrame = null
    }

    private fun clearPendingBrowserHandoff() {
        val cancelled = pendingBrowserHandoff
        cancelled?.let(mainHandler::removeCallbacks)
        pendingBrowserHandoff = null
        if (cancelled != null) {
            // The launch never happened; do not leave Opening on screen.
            previewEnabled = previewBeforeOpening
            renderReadyState()
        }
    }

    private fun clearPendingScanTimeout() {
        pendingScanTimeout?.let(mainHandler::removeCallbacks)
        pendingScanTimeout = null
    }

    private companion object {
        const val BROWSER_HANDOFF_DELAY_MS = 1200L
        const val HANDOFF_RESET_FALLBACK_MS = 3000L
        const val VR_TAP_HINT_MS = 8000L
        const val DEBUG_PAYLOAD_EXTRA = "openqr.debug.payload"
        const val EXTRA_MANUAL_SELECTION = "openqr.manualSelection"
        const val EXTRA_PAUSED = "openqr.paused"
        const val DEBUG_SCENE_EXTRA = "openqr.debug.scene"
        const val HEADSET_CAMERA_PERMISSION = "horizonos.permission.HEADSET_CAMERA"
    }
}

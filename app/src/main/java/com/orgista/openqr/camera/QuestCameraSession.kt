package com.orgista.openqr.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import com.orgista.openqr.selection.DecodedQr
import com.orgista.openqr.R
import com.orgista.openqr.logging.AppLogger
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class QuestCameraSession(
    context: Context,
    private val onQrDetected: (List<DecodedQr>) -> Unit,
    private val onStatusChanged: (Int) -> Unit,
    private val onPreviewFrame: (Bitmap) -> Unit,
    /** On a headset only the passthrough camera will do; never fall back to another one. */
    private val passthroughOnly: Boolean = false,
) {
    private val appContext = context.applicationContext
    private val cameraManager = appContext.getSystemService(CameraManager::class.java)
    private val decoder = QrCodeDecoder()
    private val stateLock = Any()
    private val resultHandler = Handler(Looper.getMainLooper())
    private val decodeEnabled = AtomicBoolean(false)
    @Volatile private var decodeGeneration = 0L

    @Volatile
    private var backgroundThread: HandlerThread? = null
    @Volatile
    private var backgroundHandler: Handler? = null
    @Volatile
    private var imageReader: ImageReader? = null
    @Volatile
    private var cameraDevice: CameraDevice? = null
    @Volatile
    private var captureSession: CameraCaptureSession? = null
    @Volatile
    private var lastPreviewFrameAtMs: Long = 0L
    @Volatile
    private var activeSensorOrientation: Int = 0
    private var sessionGeneration = 0L
    @Volatile
    private var knownConfig: CameraConfig? = null
    private var cameraOpening = false
    private var released = false

    private val previewWanted = AtomicBoolean(false)

    /** Debug builds only; replaces the camera when set. */
    var simulatedScene: SimulatedScene? = null

    fun setPreviewWanted(wanted: Boolean) {
        previewWanted.set(wanted)
        simulatedScene?.previewWanted = wanted
    }

    fun resumeScanning() {
        AppLogger.debug("Scanner resumed")
        decodeGeneration++
        decodeEnabled.set(true)
        simulatedScene?.decodeEnabled = true
    }

    fun pauseScanning() {
        AppLogger.debug("Scanner paused")
        decodeGeneration++
        decodeEnabled.set(false)
        simulatedScene?.decodeEnabled = false
    }

    // Quest passthrough when the Meta camera metadata exists, otherwise the
    // device's ordinary back camera — the rest of the pipeline is plain
    // Camera2 and doesn't care which one feeds it.
    // A camera that was found is remembered for the next start; a failed open forgets it.
    // Throws when the camera service cannot be asked, which is not the same as no camera.
    private fun findCameraConfig(): CameraConfig? = knownConfig
        ?: (findPassthroughConfig() ?: if (passthroughOnly) null else findStandardConfig())
            ?.also { knownConfig = it }

    fun start() {
        simulatedScene?.let { it.start(); return }
        val generation = beginSession() ?: return
        cameraExecutor.execute { open(generation) }
    }

    @SuppressLint("MissingPermission")
    private fun open(generation: Long) {
        val config = try {
            findCameraConfig()
        } catch (e: Exception) {
            // CameraAccessException, or IllegalArgumentException for a camera that vanished.
            handleCameraOpenFailure(generation, e)
            return
        }
        if (config == null) {
            AppLogger.warn("No usable Camera2 configuration found")
            stop(generation)?.let { report(it, R.string.status_unsupported_device) }
            return
        }

        val analysisSize = chooseAnalysisSize(config.analysisOutputSizes)?.let { Size(it.width, it.height) } ?: run {
            AppLogger.error("Unable to select a passthrough camera output size")
            stop(generation)?.let(::reportFailure)
            return
        }
        val handler = startBackgroundThread(generation) ?: return
        AppLogger.info(
            "Opening camera ${config.cameraId} analysis=${analysisSize.width}x${analysisSize.height} " +
                "orientation=${config.sensorOrientation}"
        )

        // One frame at a time, counted per session: a frame of an earlier session that finishes
        // late must not let this one take a second image. The reader holds only two.
        val frameInFlight = AtomicBoolean(false)
        val reader = ImageReader.newInstance(analysisSize.width, analysisSize.height, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ reader ->
                // Throws when the reader is full or was just closed; that frame is simply skipped.
                val image = try {
                    reader.acquireLatestImage()
                } catch (_: IllegalStateException) {
                    null
                } ?: return@setOnImageAvailableListener
                if (!frameInFlight.compareAndSet(false, true)) {
                    image.close()
                    return@setOnImageAvailableListener
                }

                cameraExecutor.execute {
                    try {
                        image.use { latest ->
                            if (!isCurrentSession(generation)) {
                                return@use
                            }
                            maybeDispatchPreviewFrame(latest)
                            if (!decodeEnabled.get()) {
                                return@use
                            }
                            val decodingGeneration = decodeGeneration
                            val results = decoder.decode(latest).map { code ->
                                code.copy(bounds = code.bounds?.rotateClockwise(activeSensorOrientation))
                            }
                            resultHandler.post {
                                if (isCurrentSession(generation) && decodeEnabled.get() &&
                                    decodeGeneration == decodingGeneration
                                ) onQrDetected(results)
                            }
                        }
                    } catch (t: Throwable) {
                        AppLogger.error("QR decode pipeline failed")
                    } finally {
                        frameInFlight.set(false)
                    }
                }
            }, handler)
        }

        val readerInstalled = synchronized(stateLock) {
            if (!isCurrentSessionLocked(generation)) {
                false
            } else {
                imageReader = reader
                activeSensorOrientation = config.sensorOrientation
                true
            }
        }
        if (!readerInstalled) {
            reader.close()
            return
        }

        try {
            cameraManager.openCamera(config.cameraId, cameraExecutor, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    val accepted = synchronized(stateLock) {
                        if (!isCurrentSessionLocked(generation)) {
                            false
                        } else {
                            cameraOpening = false
                            cameraDevice = camera
                            true
                        }
                    }
                    if (!accepted) {
                        camera.close()
                        return
                    }

                    AppLogger.info("Passthrough camera opened")
                    createSession(camera, reader.surface, handler, generation)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    AppLogger.warn("Passthrough camera disconnected")
                    camera.close()
                    stop(generation)?.let(::reportFailure)
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    AppLogger.error("Passthrough camera error code=$error")
                    camera.close()
                    stop(generation)?.let(::reportFailure)
                }
            })
        } catch (e: CameraAccessException) {
            handleCameraOpenFailure(generation, e)
        } catch (e: IllegalArgumentException) {
            handleCameraOpenFailure(generation, e)
        } catch (e: SecurityException) {
            handleCameraOpenFailure(generation, e)
        }
    }

    fun stop() {
        simulatedScene?.stop()
        stopInternal(null)
    }

    fun release() {
        synchronized(stateLock) { released = true }
        stop()
    }

    /** Ends that session if it is still the current one; the result names the state it left. */
    private fun stop(generation: Long): Long? = stopInternal(generation)

    /**
     * The session ends here, at once; the camera itself is closed on the camera thread. That
     * keeps slow camera calls off the main thread, and a frame that is still being read is
     * finished before the reader closes and frees its memory.
     */
    private fun stopInternal(expectedGeneration: Long?): Long? {
        AppLogger.debug("Stopping scanner session")
        synchronized(stateLock) {
            if (expectedGeneration != null && sessionGeneration != expectedGeneration) {
                return null
            }
            sessionGeneration += 1
            cameraOpening = false
            // Reset together with the generation, so that it cannot switch off a later scan.
            decodeEnabled.set(false)
            lastPreviewFrameAtMs = 0L
            val session = captureSession
            val camera = cameraDevice
            val reader = imageReader
            captureSession = null
            cameraDevice = null
            imageReader = null
            backgroundThread?.quitSafely()
            backgroundThread = null
            backgroundHandler = null
            if (session != null || camera != null || reader != null) {
                cameraExecutor.execute {
                    session?.close()
                    camera?.close()
                    reader?.close()
                }
            }
            return sessionGeneration
        }
    }

    private fun createSession(
        camera: CameraDevice,
        imageSurface: android.view.Surface,
        handler: Handler,
        generation: Long
    ) {
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (!isCurrentSession(generation)) {
                    session.close()
                    return
                }
                try {
                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(imageSurface)
                        set(
                            CaptureRequest.CONTROL_AF_MODE,
                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                        )
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    }.build()
                    session.setRepeatingRequest(request, null, handler)
                } catch (e: CameraAccessException) {
                    failSession(session, generation, e)
                    return
                } catch (e: IllegalStateException) {
                    failSession(session, generation, e)
                    return
                }
                // A scan that ended meanwhile has queued the close of this camera, and that
                // closes this session with it.
                synchronized(stateLock) {
                    if (isCurrentSessionLocked(generation)) captureSession = session
                }
                AppLogger.info("Camera capture session configured")
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                AppLogger.error("Camera capture session configuration failed")
                session.close()
                stop(generation)?.let(::reportFailure)
            }
        }

        if (!isCurrentSession(generation)) return
        try {
            camera.createCaptureSession(
                SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(OutputConfiguration(imageSurface)),
                    cameraExecutor,
                    callback
                )
            )
        } catch (e: CameraAccessException) {
            failSession(null, generation, e)
        } catch (e: IllegalStateException) {
            failSession(null, generation, e)
        }
    }

    private fun failSession(session: CameraCaptureSession?, generation: Long, error: Exception) {
        AppLogger.error("Unable to start camera capture session", error)
        session?.close()
        stop(generation)?.let(::reportFailure)
    }

    private fun beginSession(): Long? = synchronized(stateLock) {
        if (released) {
            AppLogger.warn("Ignoring scanner start because the session has been released")
            return@synchronized null
        }
        if (cameraOpening || captureSession != null || cameraDevice != null) {
            AppLogger.debug("Ignoring scanner start because a session is already active")
            return@synchronized null
        }
        sessionGeneration += 1
        cameraOpening = true
        // Every session starts out decoding, whatever an earlier one left behind.
        decodeEnabled.set(true)
        sessionGeneration
    }

    private fun isCurrentSession(generation: Long): Boolean = synchronized(stateLock) {
        isCurrentSessionLocked(generation)
    }

    private fun isCurrentSessionLocked(generation: Long): Boolean =
        !released && sessionGeneration == generation

    private fun startBackgroundThread(generation: Long): Handler? = synchronized(stateLock) {
        if (!isCurrentSessionLocked(generation)) {
            return@synchronized null
        }
        backgroundHandler?.let { return@synchronized it }
        AppLogger.debug("Starting camera background thread")
        val thread = HandlerThread("quest-camera").also { it.start() }
        Handler(thread.looper).also { handler ->
            backgroundThread = thread
            backgroundHandler = handler
        }
    }

    private fun handleCameraOpenFailure(generation: Long, error: Exception) {
        AppLogger.error("Unable to open camera", error)
        knownConfig = null
        stop(generation)?.let(::reportFailure)
    }

    private fun maybeDispatchPreviewFrame(image: android.media.Image) {
        if (!previewWanted.get()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastPreviewFrameAtMs < PREVIEW_FRAME_INTERVAL_MS) {
            return
        }
        if (image.planes.size < 3) {
            return
        }
        val previewBitmap = image.toPreviewBitmap().let { bitmap ->
            // Passthrough cameras feed upright frames; phone sensors are
            // usually mounted rotated and report it via SENSOR_ORIENTATION.
            if (activeSensorOrientation == 0) bitmap
            else Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height,
                android.graphics.Matrix().apply { postRotate(activeSensorOrientation.toFloat()) },
                true
            )
        }
        lastPreviewFrameAtMs = now
        onPreviewFrame(previewBitmap)
    }

    private fun android.media.Image.toPreviewBitmap(): Bitmap {
        val sample = PREVIEW_SAMPLE_STEP
        val width = width
        val height = height
        val outWidth = width / sample
        val outHeight = height / sample
        val pixels = IntArray(outWidth * outHeight)
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuffer = yPlane.buffer.duplicate()
        val uBuffer = uPlane.buffer.duplicate()
        val vBuffer = vPlane.buffer.duplicate()
        val yRowData = ByteArray(yPlane.rowStride)
        val uvRowDataU = ByteArray(uPlane.rowStride)
        val uvRowDataV = ByteArray(vPlane.rowStride)
        var index = 0

        for (row in 0 until outHeight) {
            val sourceRow = row * sample
            val uvSourceRow = sourceRow / 2
            // The last row of a plane may end without padding: read what is there.
            yBuffer.position(sourceRow * yPlane.rowStride)
            yBuffer.get(yRowData, 0, minOf(yPlane.rowStride, yBuffer.remaining()))
            uBuffer.position(uvSourceRow * uPlane.rowStride)
            uBuffer.get(uvRowDataU, 0, minOf(uPlane.rowStride, uBuffer.remaining()))
            vBuffer.position(uvSourceRow * vPlane.rowStride)
            vBuffer.get(uvRowDataV, 0, minOf(vPlane.rowStride, vBuffer.remaining()))

            for (col in 0 until outWidth) {
                val sourceCol = col * sample
                val uvCol = sourceCol / 2
                val y = yRowData[sourceCol * yPlane.pixelStride].toInt() and 0xFF
                val u = (uvRowDataU[uvCol * uPlane.pixelStride].toInt() and 0xFF) - 128
                val v = (uvRowDataV[uvCol * vPlane.pixelStride].toInt() and 0xFF) - 128

                val r = (y + 1.402f * v).toInt().coerceIn(0, 255)
                val g = (y - 0.344136f * u - 0.714136f * v).toInt().coerceIn(0, 255)
                val b = (y + 1.772f * u).toInt().coerceIn(0, 255)
                pixels[index++] = -0x1000000 or (r shl 16) or (g shl 8) or b
            }
        }

        return Bitmap.createBitmap(pixels, outWidth, outHeight, Bitmap.Config.ARGB_8888)
    }

    private fun findPassthroughConfig(): CameraConfig? {
        val sourceKey = CameraCharacteristics.Key<Int>(META_CAMERA_SOURCE, Int::class.javaObjectType)
        val positionKey = CameraCharacteristics.Key<Int>(META_CAMERA_POSITION, Int::class.javaObjectType)

        return cameraManager.cameraIdList
            .mapNotNull { cameraId ->
                val characteristics = runCatching { cameraManager.getCameraCharacteristics(cameraId) }
                    .getOrNull() ?: return@mapNotNull null
                // Non-Meta platforms THROW IllegalArgumentException for unknown
                // vendor keys instead of returning null — treat that as "not a
                // passthrough camera" so the standard-camera fallback can run.
                val source = runCatching { characteristics.get(sourceKey) }.getOrNull()
                if (source != PASSTHROUGH_SOURCE) {
                    return@mapNotNull null
                }

                val scalerMap = characteristics
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?: return@mapNotNull null

                val analysisOutputSizes = scalerMap.getOutputSizes(ImageFormat.YUV_420_888)
                    ?: return@mapNotNull null

                CameraConfig(
                    cameraId = cameraId,
                    position = runCatching { characteristics.get(positionKey) }.getOrNull(),
                    analysisOutputSizes = analysisOutputSizes.map { size ->
                        AnalysisSize(size.width, size.height, scalerMap.getOutputMinFrameDuration(ImageFormat.YUV_420_888, size))
                    }
                )
            }
            .sortedWith(compareBy<CameraConfig> { it.position ?: Int.MAX_VALUE }.thenBy { it.cameraId })
            .firstOrNull()
    }

    /** Ordinary device camera for non-headset hardware: back-facing preferred. */
    private fun findStandardConfig(): CameraConfig? {
        val candidates = cameraManager.cameraIdList.mapNotNull { cameraId ->
            val characteristics = runCatching { cameraManager.getCameraCharacteristics(cameraId) }
                .getOrNull() ?: return@mapNotNull null
            val scalerMap = characteristics
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: return@mapNotNull null
            val analysisOutputSizes = scalerMap.getOutputSizes(ImageFormat.YUV_420_888)
                ?: return@mapNotNull null
            Triple(
                CameraConfig(
                    cameraId = cameraId,
                    position = null,
                    analysisOutputSizes = analysisOutputSizes.map { size ->
                        AnalysisSize(size.width, size.height, scalerMap.getOutputMinFrameDuration(ImageFormat.YUV_420_888, size))
                    },
                    sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
                ),
                characteristics.get(CameraCharacteristics.LENS_FACING),
                cameraId
            )
        }
        return (candidates.firstOrNull { it.second == CameraCharacteristics.LENS_FACING_BACK }
            ?: candidates.minByOrNull { it.third })?.first
    }

    private fun reportFailure(endedAt: Long) = report(endedAt, R.string.status_camera_unavailable)

    /**
     * Reports why the session which ended at [endedAt] failed. It is delivered on the main
     * thread, and only if no newer session has started or stopped since: an old camera error
     * must not replace the screen of a scan that began after it.
     */
    private fun report(endedAt: Long, messageId: Int) {
        resultHandler.post {
            val current = synchronized(stateLock) { !released && sessionGeneration == endedAt }
            if (current) onStatusChanged(messageId)
            else AppLogger.debug("Dropped a camera error from an earlier session")
        }
    }

    private data class CameraConfig(
        val cameraId: String,
        val position: Int?,
        val analysisOutputSizes: List<AnalysisSize>,
        val sensorOrientation: Int = 0
    )

    private companion object {
        const val META_CAMERA_SOURCE = "com.meta.extra_metadata.camera_source"
        const val META_CAMERA_POSITION = "com.meta.extra_metadata.position"
        const val PASSTHROUGH_SOURCE = 0
        const val PREVIEW_FRAME_INTERVAL_MS = 120L
        const val PREVIEW_SAMPLE_STEP = 4

        /**
         * The one thread that opens, reads and closes the camera, in order, for every window
         * of the app: the full and the compact window hand the camera over without overlap.
         */
        val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor { task -> Thread(task, "camera") }
    }
}

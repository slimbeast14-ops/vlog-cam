package com.vlogcam.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.SurfaceTexture
import android.graphics.drawable.Icon
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.provider.Settings
import android.util.Range
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.WindowManager
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records video + audio from a foreground service, so recording keeps going
 * while you use other apps (or with the screen off).
 */
class RecordService : Service() {

    companion object {
        const val ACTION_START = "com.vlogcam.app.START"
        const val ACTION_STOP = "com.vlogcam.app.STOP"
        const val ACTION_TOGGLE_PREVIEW = "com.vlogcam.app.TOGGLE_PREVIEW"
        const val EXTRA_FRONT = "front"
        const val EXTRA_HEIGHT = "height"
        const val EXTRA_LANDSCAPE = "landscape"
        const val EXTRA_WIDE = "wide" // true = 4:3 full sensor, false = 16:9
        const val EXTRA_MIC_ID = "mic_id"
        const val EXTRA_PREVIEW = "preview"
        private const val CHANNEL = "recording"
        private const val NOTIF_ID = 1
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var audioManager: AudioManager
    private lateinit var wm: WindowManager

    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var recorder: MediaRecorder? = null
    private var videoUri: Uri? = null
    private var pfd: ParcelFileDescriptor? = null
    private var overlay: PreviewOverlay? = null
    private var previewSurface: Surface? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var starting = false
    private var recording = false
    private var stopped = false
    private var cameraOpening = false

    // chosen settings
    private var front = false
    private var landscape = false
    private var wide = false
    private var height = 1080
    private var wantPreview = true
    private var micDevice: AudioDeviceInfo? = null

    // camera info
    private var cameraId = ""
    private var chars: CameraCharacteristics? = null
    private lateinit var videoSize: Size
    private lateinit var previewSize: Size
    private var orientationHint = 90

    // status
    private var startTime = 0L
    private var wallStart = 0L
    private var micLabelNow = "Phone mic"
    private var startWarning: String? = null
    private var micLost = false
    private var warningNow: String? = null
    private var lastWarning: String? = null
    private var heldSideways: Boolean? = null
    private var lastSoundAt = 0L
    private var silent = false
    private var lastSilenceBuzz = 0L
    private var orientationListener: OrientationEventListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording(intent)
            ACTION_STOP -> if (starting || recording) finish("Recording stopped") else stopSelf()
            ACTION_TOGGLE_PREVIEW -> if (recording) {
                if (overlay == null) showPreview() else hidePreview()
            }
            else -> if (!starting && !recording) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (!stopped && (starting || recording)) finish("Recording stopped")
        super.onDestroy()
    }

    // ---------------------------------------------------------------- start

    private fun startRecording(i: Intent) {
        if (starting || recording) return
        stopped = false
        cameraOpening = false
        micLost = false
        startWarning = null
        warningNow = null
        lastWarning = null
        starting = true

        front = i.getBooleanExtra(EXTRA_FRONT, false)
        height = i.getIntExtra(EXTRA_HEIGHT, 1080)
        landscape = i.getBooleanExtra(EXTRA_LANDSCAPE, false)
        wide = i.getBooleanExtra(EXTRA_WIDE, false)
        heldSideways = null
        silent = false
        lastSilenceBuzz = 0L
        wantPreview = i.getBooleanExtra(EXTRA_PREVIEW, true)
        val micId = i.getIntExtra(EXTRA_MIC_ID, -1)

        createChannel()
        try {
            startForeground(
                NOTIF_ID, buildNotification("Starting…"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } catch (e: Exception) {
            finish("Could not start recording: ${e.message}")
            return
        }

        try {
            prepareCameraInfo()
        } catch (e: Exception) {
            finish("Camera problem: ${e.message}")
            return
        }

        micDevice = resolveMic(micId)
        micLabelNow = micDevice?.let { Mics.label(it) } ?: "Phone mic"
        audioManager.registerAudioDeviceCallback(devCallback, main)

        if (wantPreview && Settings.canDrawOverlays(this)) {
            showPreview() // the camera opens once the preview is ready
        } else {
            wantPreview = false
            openCamera()
        }
    }

    private fun resolveMic(id: Int): AudioDeviceInfo? {
        val inputs = Mics.inputs(audioManager)
        if (id != -1) {
            inputs.firstOrNull { it.id == id }?.let { return it }
            startWarning = "Chosen mic not found – using phone mic"
            return inputs.firstOrNull { Mics.isBuiltIn(it) }
        }
        val best = Mics.best(inputs)
        if (best == null || Mics.isBuiltIn(best)) startWarning = "No external mic detected – using phone mic"
        return best
    }

    private fun prepareCameraInfo() {
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val want = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == want
        } ?: throw IllegalStateException("No ${if (front) "front" else "back"} camera found")
        cameraId = id
        val c = cm.getCameraCharacteristics(id)
        chars = c
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: throw IllegalStateException("Camera has no video modes")
        videoSize = pickVideoSize(map, height, if (wide) 4 else 16, if (wide) 3 else 9)
        previewSize = pickPreviewSize(map, videoSize)
        val sensor = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val deg = if (landscape) 90 else 0
        orientationHint = if (front) (sensor + deg) % 360 else (sensor - deg + 360) % 360
    }

    /** Picks a recording size with the wanted shape (rw:rh, e.g. 4:3) whose short side is close to h. */
    private fun pickVideoSize(map: StreamConfigurationMap, h: Int, rw: Int, rh: Int): Size {
        val sizes = map.getOutputSizes(MediaRecorder::class.java).toList()
        val sameShape = sizes.filter { it.width * rh == it.height * rw }
        sameShape.firstOrNull { it.height == h }?.let { return it }
        sameShape.filter { it.height <= h }.maxByOrNull { it.height }?.let { return it }
        sameShape.minByOrNull { it.height }?.let { return it }
        return sizes.filter { it.height <= h }.maxByOrNull { it.width * it.height } ?: sizes.first()
    }

    private fun pickPreviewSize(map: StreamConfigurationMap, video: Size): Size {
        val sizes = map.getOutputSizes(SurfaceTexture::class.java).toList()
        sizes.filter { it.width * video.height == it.height * video.width && it.height <= 720 }
            .maxByOrNull { it.height }?.let { return it }
        return video
    }

    private fun shapeLabel(): String =
        (if (landscape) "LANDSCAPE " else "PORTRAIT ") + if (wide) "4:3" else "16:9"

    /** Recorded size as it will play back, e.g. 1080x1440 for portrait. */
    private fun sizeLabel(): String =
        if (landscape) "${videoSize.width}x${videoSize.height}" else "${videoSize.height}x${videoSize.width}"

    private fun holdOk(): Boolean = heldSideways?.let { it == landscape } ?: true

    // --------------------------------------------------------------- camera

    private fun openCamera() {
        if (cameraOpening || stopped) return
        cameraOpening = true
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            cm.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (stopped) {
                        device.close()
                        return
                    }
                    camera = device
                    try {
                        setupRecorder()
                        createSession()
                    } catch (e: Exception) {
                        finish("Could not set up recording: ${e.message}")
                    }
                }

                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    if (camera === device) camera = null
                    if (!stopped) {
                        finish(
                            if (recording) "Camera was taken by another app – recording saved"
                            else "Camera is in use by another app"
                        )
                    }
                }

                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    if (camera === device) camera = null
                    if (!stopped) {
                        finish(
                            if (recording) "Camera error ($error) – recording saved"
                            else "Camera error ($error)"
                        )
                    }
                }
            }, main)
        } catch (e: SecurityException) {
            finish("Camera permission is missing")
        } catch (e: CameraAccessException) {
            finish("Cannot open camera: ${e.message}")
        }
    }

    private fun setupRecorder() {
        val name = "VlogCam_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/VlogCam")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Cannot create the video file")
        videoUri = uri
        val fd = contentResolver.openFileDescriptor(uri, "rw")
            ?: throw IllegalStateException("Cannot open the video file")
        pfd = fd

        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setOutputFile(fd.fileDescriptor)
        r.setVideoEncodingBitRate(if (videoSize.height >= 1080) 14_000_000 else 7_000_000)
        r.setVideoFrameRate(30)
        r.setVideoSize(videoSize.width, videoSize.height)
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioEncodingBitRate(128_000)
        r.setAudioSamplingRate(48_000)
        r.setAudioChannels(1)
        r.setOrientationHint(orientationHint)
        r.prepare()
        micDevice?.let {
            if (!r.setPreferredDevice(it)) startWarning = "Could not select that mic – using default"
        }
        recorder = r
    }

    private fun createSession() {
        val cam = camera ?: return
        val rec = recorder ?: return
        session?.let {
            try { it.stopRepeating() } catch (_: Exception) {}
            try { it.close() } catch (_: Exception) {}
        }
        session = null

        val recSurface = rec.surface
        val ps = previewSurface?.takeIf { it.isValid }
        val outputs = mutableListOf(OutputConfiguration(recSurface))
        if (ps != null) outputs.add(OutputConfiguration(ps))

        val cfg = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR, outputs,
            ContextCompat.getMainExecutor(this),
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (stopped || camera == null) {
                        s.close()
                        return
                    }
                    session = s
                    try {
                        val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                        req.addTarget(recSurface)
                        if (ps != null) req.addTarget(ps)
                        req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                        pickFpsRange()?.let { req.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                        // No digital stabilisation: it crops the picture and makes it narrower.
                        req.set(
                            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                        )
                        s.setRepeatingRequest(req.build(), null, main)
                        if (!recording) startRecorder()
                    } catch (e: Exception) {
                        finish("Camera problem: ${e.message}")
                    }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    finish("Camera setup failed")
                }
            }
        )
        cam.createCaptureSession(cfg)
    }

    private fun pickFpsRange(): Range<Int>? {
        val ranges = chars?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return null
        return ranges.firstOrNull { it.lower == 30 && it.upper == 30 }
            ?: ranges.filter { it.upper == 30 }.maxByOrNull { it.lower }
    }

    // ------------------------------------------------------------ recording

    private fun startRecorder() {
        val r = recorder ?: return
        try {
            r.start()
        } catch (e: Exception) {
            finish("Could not start recording: ${e.message}")
            return
        }
        recording = true
        starting = false
        startTime = SystemClock.elapsedRealtime()
        lastSoundAt = startTime
        wallStart = System.currentTimeMillis()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vlogcam:rec").apply {
            acquire(6 * 60 * 60 * 1000L)
        }
        startOrientationWatch()
        updateRouting(r)
        updateNotification()
        main.post(ticker)
    }

    private val ticker = object : Runnable {
        var count = 0
        override fun run() {
            if (!recording || stopped) return
            val r = recorder ?: return
            val amp = try { r.maxAmplitude } catch (_: Exception) { 0 }
            val level = Mics.levelFromPeak(amp)
            val now = SystemClock.elapsedRealtime()
            if (amp > 40) lastSoundAt = now
            val silentNow = now - lastSoundAt > 10_000
            if (silentNow != silent) {
                silent = silentNow
                updateRouting(r)
            }
            if (silent && now - lastSilenceBuzz > 30_000) {
                lastSilenceBuzz = now
                Buzz.play(this@RecordService, Buzz.SILENCE)
            }
            val secs = ((SystemClock.elapsedRealtime() - startTime) / 1000).toInt()
            if (count % 7 == 0) updateRouting(r)
            count++
            val time = "%02d:%02d".format(secs / 60, secs % 60)
            val label = micLabelNow
            val warn = warningNow
            val shown = overlay != null
            val shape = shapeLabel()
            val size = sizeLabel()
            val hold = holdOk()
            RecState.update {
                it.copy(
                    recording = true, seconds = secs, level = level, micLabel = label,
                    warning = warn, previewShown = shown, shape = shape, size = size,
                    holdOk = hold, message = null
                )
            }
            overlay?.setStatus(time, label, level, warn != null, shape, hold, landscape, silent)
            main.postDelayed(this, 150)
        }
    }

    /** Checks which mic is really feeding the recording, and raises a warning if it isn't the one you wanted. */
    private fun updateRouting(r: MediaRecorder) {
        val routed = try { r.routedDevice } catch (_: Exception) { null }
        micLabelNow = routed?.let { Mics.label(it) } ?: micDevice?.let { Mics.label(it) } ?: "Phone mic"
        val wantedExternal = micDevice?.let { !Mics.isBuiltIn(it) } ?: false
        warningNow = when {
            silent -> "NO SOUND coming in – check the mic is on and paired!"
            micLost -> "Mic disconnected – recording with phone mic!"
            wantedExternal && routed != null && Mics.isBuiltIn(routed) ->
                "Wireless mic is NOT being used – phone mic is active!"
            else -> startWarning
        }
        if (warningNow != lastWarning) {
            lastWarning = warningNow
            if (warningNow != null && !silent) Buzz.play(this, Buzz.WARNING)
            updateNotification()
        }
    }

    private val devCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val m = micDevice ?: return
            if (!Mics.isBuiltIn(m) && removedDevices.any { it.id == m.id }) {
                micLost = true
                if (recording) recorder?.let { updateRouting(it) }
            }
        }

        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            val m = micDevice ?: return
            if (micLost && recording) {
                val back = Mics.inputs(audioManager).firstOrNull {
                    !Mics.isBuiltIn(it) && it.type == m.type && it.productName == m.productName
                }
                if (back != null) {
                    micDevice = back
                    micLost = false
                    recorder?.setPreferredDevice(back)
                }
            }
        }
    }

    /** Watches how the phone is physically held (works with auto-rotate off). */
    private fun startOrientationWatch() {
        val l = object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return // lying flat: keep the last reading
                if (o in 60..120 || o in 240..300) heldSideways = true
                else if (o <= 30 || o >= 330 || o in 150..210) heldSideways = false
            }
        }
        if (l.canDetectOrientation()) {
            l.enable()
            orientationListener = l
        }
    }

    // -------------------------------------------------------------- preview

    private fun showPreview() {
        if (overlay != null || stopped) return
        if (!Settings.canDrawOverlays(this)) return
        val o = PreviewOverlay(
            this, wm, front, previewSize.width, previewSize.height, shapeLabel(),
            onStop = { finish("Recording stopped") },
            onHide = { hidePreview() },
            onTexture = { onPreviewTexture(it) }
        )
        overlay = o
        try {
            o.show()
        } catch (e: Exception) {
            overlay = null
            if (!cameraOpening) openCamera()
        }
    }

    private fun hidePreview() {
        val o = overlay ?: return
        overlay = null
        val old = previewSurface
        previewSurface = null
        if (recording) createSession() // carry on recording without the preview
        o.remove()
        old?.release()
    }

    private fun onPreviewTexture(st: SurfaceTexture?) {
        if (stopped) return
        if (st == null) {
            previewSurface?.release()
            previewSurface = null
            return
        }
        st.setDefaultBufferSize(previewSize.width, previewSize.height)
        previewSurface = Surface(st)
        if (!cameraOpening) openCamera() else if (recording) createSession()
    }

    // ----------------------------------------------------------------- stop

    private fun finish(message: String) {
        if (stopped) return
        stopped = true
        main.removeCallbacks(ticker)
        orientationListener?.disable()
        orientationListener = null
        var saved = false

        try { session?.stopRepeating() } catch (_: Exception) {}
        try { session?.close() } catch (_: Exception) {}
        session = null

        recorder?.let { r ->
            if (recording) {
                try { r.stop(); saved = true } catch (_: RuntimeException) {}
            }
            try { r.reset() } catch (_: Exception) {}
            try { r.release() } catch (_: Exception) {}
        }
        recorder = null
        try { camera?.close() } catch (_: Exception) {}
        camera = null
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null

        videoUri?.let { uri ->
            try {
                if (saved) {
                    contentResolver.update(uri, ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                    }, null, null)
                } else {
                    contentResolver.delete(uri, null, null)
                }
            } catch (_: Exception) {}
        }
        videoUri = null

        overlay?.remove()
        overlay = null
        previewSurface?.release()
        previewSurface = null
        try { audioManager.unregisterAudioDeviceCallback(devCallback) } catch (_: Exception) {}
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null

        val wasRecording = recording
        recording = false
        starting = false
        val text = when {
            saved -> "$message\nSaved to Movies/VlogCam (${shapeLabel()}, ${sizeLabel()})"
            wasRecording -> "$message\n(Recording was too short to save)"
            else -> message
        }
        RecState.update { RecSnapshot(message = text) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // --------------------------------------------------------- notification

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val text = warningNow?.let { "⚠ $it" } ?: "Recording – $micLabelNow"
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecordService::class.java).setAction(ACTION_STOP), flags
        )
        val toggle = PendingIntent.getService(
            this, 2, Intent(this, RecordService::class.java).setAction(ACTION_TOGGLE_PREVIEW), flags
        )
        val icon = Icon.createWithResource(this, R.drawable.ic_rec)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_rec)
            .setContentTitle("Vlog Cam")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(icon, "Stop", stop).build())
            .addAction(Notification.Action.Builder(icon, "Preview on/off", toggle).build())
        if (recording) {
            b.setUsesChronometer(true).setWhen(wallStart)
        }
        return b.build()
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        try {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(600, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }
}

package com.vlogcam.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var am: AudioManager
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var statusText: TextView
    private lateinit var micText: TextView
    private lateinit var warnText: TextView
    private lateinit var liveText: TextView
    private lateinit var msgText: TextView
    private lateinit var levelBar: ProgressBar
    private lateinit var camSpinner: Spinner
    private lateinit var qualSpinner: Spinner
    private lateinit var orientSpinner: Spinner
    private lateinit var aspectSpinner: Spinner
    private lateinit var shapeText: TextView
    private lateinit var micSpinner: Spinner
    private lateinit var previewCheck: CheckBox
    private lateinit var permBtn: Button
    private lateinit var overlayBtn: Button
    private lateinit var batteryBtn: Button
    private lateinit var testBtn: Button
    private lateinit var startBtn: Button

    private var micDevices: List<AudioDeviceInfo> = emptyList()
    private var recording = false
    private var visible = false

    // "Mic live" check: the app listens while this screen is open
    private var liveConfirmed = false
    private var wrongMic = false
    private var lastRouted: AudioDeviceInfo? = null

    private val tester = MicTester { level, routed ->
        ui.post { onTesterLevel(level, routed) }
    }

    private val snapListener: (RecSnapshot) -> Unit = { render(it) }

    private val devCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refreshMics()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refreshMics()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val prefs by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private var savedMicKey: String? = null
    private var micRestored = false

    // ------------------------------------------------------------------ UI

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        am = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }
        fun heading(t: String) = TextView(this).apply {
            text = t
            textSize = 13f
            setTextColor(Color.parseColor("#9AA0A6"))
            setPadding(0, dp(18), 0, dp(4))
        }
        fun spinner(items: List<String>) = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
        }

        col.addView(TextView(this).apply { text = "Vlog Cam"; textSize = 28f; setTextColor(Color.WHITE) })
        col.addView(TextView(this).apply {
            text = "Tap Start, press Home, then use any app. Recording keeps going."
            textSize = 14f
            setTextColor(Color.parseColor("#9AA0A6"))
        })

        statusText = TextView(this).apply { textSize = 22f; setTextColor(Color.WHITE); setPadding(0, dp(18), 0, 0) }
        shapeText = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.parseColor("#FFD54F"))
            setPadding(0, dp(4), 0, dp(4))
        }
        micText = TextView(this).apply { textSize = 14f; setTextColor(Color.WHITE) }
        warnText = TextView(this).apply { textSize = 14f; setTextColor(Color.rgb(255, 120, 120)) }
        levelBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        liveText = TextView(this).apply {
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        col.addView(statusText)
        col.addView(liveText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(6) })
        col.addView(shapeText)
        col.addView(micText)
        col.addView(levelBar, LinearLayout.LayoutParams(-1, dp(14)).apply { topMargin = dp(6) })
        col.addView(warnText)

        startBtn = Button(this).apply { textSize = 18f; setOnClickListener { onStartStop() } }
        col.addView(startBtn, LinearLayout.LayoutParams(-1, dp(64)).apply { topMargin = dp(14) })
        msgText = TextView(this).apply { textSize = 14f; setTextColor(Color.parseColor("#81C784")); setPadding(0, dp(8), 0, 0) }
        col.addView(msgText)

        col.addView(heading("CAMERA"))
        camSpinner = spinner(listOf("Back camera", "Front camera"))
        col.addView(camSpinner)
        col.addView(heading("QUALITY"))
        qualSpinner = spinner(listOf("1080p (Full HD)", "720p"))
        col.addView(qualSpinner)
        col.addView(heading("HOW YOU'LL HOLD THE PHONE"))
        orientSpinner = spinner(listOf("Portrait – hold upright", "Landscape – hold sideways"))
        col.addView(orientSpinner)
        col.addView(heading("FRAME"))
        aspectSpinner = spinner(listOf("Wide angle 4:3 (full sensor, like photo mode)", "Standard 16:9"))
        col.addView(aspectSpinner)
        col.addView(heading("MICROPHONE"))
        micSpinner = spinner(listOf("Auto"))
        col.addView(micSpinner)
        testBtn = Button(this).apply { setOnClickListener { onTestMic() } }
        col.addView(testBtn)

        previewCheck = CheckBox(this).apply {
            text = "Floating preview over other apps"
            setTextColor(Color.WHITE)
            isChecked = true
        }
        col.addView(previewCheck, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        col.addView(heading("ONE-TIME SETUP"))
        permBtn = Button(this).apply { setOnClickListener { requestRuntimePerms() } }
        overlayBtn = Button(this).apply { setOnClickListener { openOverlaySettings() } }
        batteryBtn = Button(this).apply { setOnClickListener { openBatterySettings() } }
        col.addView(permBtn)
        col.addView(overlayBtn)
        col.addView(batteryBtn)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
            addView(col)
        })

        // Bring back the settings used last time.
        camSpinner.setSelection(prefs.getInt("cam", 0))
        qualSpinner.setSelection(prefs.getInt("quality", 0))
        orientSpinner.setSelection(prefs.getInt("orient", 0))
        aspectSpinner.setSelection(prefs.getInt("aspect", 0))
        previewCheck.isChecked = prefs.getBoolean("preview", true)
        savedMicKey = prefs.getString("mic", null)

        val onChange = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = updateShapeText()
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        orientSpinner.onItemSelectedListener = onChange
        aspectSpinner.onItemSelectedListener = onChange
        updateShapeText()

        micSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = startListening()
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun isLandscape() = orientSpinner.selectedItemPosition == 1
    private fun isWide() = aspectSpinner.selectedItemPosition == 0

    private fun updateShapeText() {
        if (recording) return
        val frame = if (isWide()) "4:3 wide angle" else "16:9"
        shapeText.text = if (isLandscape()) "LANDSCAPE · $frame\nHold the phone sideways"
        else "PORTRAIT · $frame\nHold the phone upright"
    }

    private fun micKey(d: AudioDeviceInfo) = "${d.type}|${d.productName}"

    private fun saveSettings() {
        val mic = selectedMicId().let { id -> micDevices.firstOrNull { it.id == id } }
        prefs.edit()
            .putInt("cam", camSpinner.selectedItemPosition)
            .putInt("quality", qualSpinner.selectedItemPosition)
            .putInt("orient", orientSpinner.selectedItemPosition)
            .putInt("aspect", aspectSpinner.selectedItemPosition)
            .putBoolean("preview", previewCheck.isChecked)
            .putString("mic", mic?.let { micKey(it) })
            .apply()
        savedMicKey = mic?.let { micKey(it) }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        am.registerAudioDeviceCallback(devCallback, ui)
        RecState.listeners.add(snapListener)
        render(RecState.snap)
        refreshMics()
        startListening()
    }

    override fun onResume() {
        super.onResume()
        refreshSetupButtons()
    }

    override fun onStop() {
        visible = false
        tester.stop()
        updateTestButton()
        RecState.listeners.remove(snapListener)
        try { am.unregisterAudioDeviceCallback(devCallback) } catch (_: Exception) {}
        super.onStop()
    }

    private fun render(s: RecSnapshot) {
        val wasRecording = recording
        recording = s.recording
        val settings = listOf(camSpinner, qualSpinner, orientSpinner, aspectSpinner, micSpinner, previewCheck)
        settings.forEach { it.isEnabled = !s.recording }
        testBtn.isEnabled = !s.recording
        if (s.recording) {
            tester.stop()
            statusText.text = "● Recording  %02d:%02d".format(s.seconds / 60, s.seconds % 60)
            statusText.setTextColor(Color.rgb(255, 90, 90))
            micText.text = "Recording from: ${s.micLabel}"
            shapeText.text = "${s.shape}  ·  ${s.size}" +
                if (s.holdOk) "" else "\n⚠ " + (if (isLandscape()) "Hold the phone sideways" else "Hold the phone upright")
            levelBar.progress = s.level
            startBtn.text = "■  Stop recording"
            if (s.warning?.startsWith("NO SOUND") == true) {
                setLive("⚠ NO SOUND – check the mic", "#C62828")
            } else {
                setLive("● Recording sound", "#2E7D32")
            }
        } else {
            statusText.text = "Ready"
            statusText.setTextColor(Color.WHITE)
            if (!tester.isRunning) {
                levelBar.progress = 0
                micText.text = "Mic check paused"
            }
            startBtn.text = "●  Start recording"
            updateShapeText()
            if (wasRecording && visible) startListening() else renderLive()
        }
        warnText.text = s.warning?.let { "⚠ $it" } ?: ""
        msgText.text = s.message ?: ""
        updateTestButton()
    }

    // ---------------------------------------------------------------- mics

    private fun refreshMics() {
        val keep = selectedMicId()
        micDevices = Mics.inputs(am)
        val names = mutableListOf("Auto (USB / wireless mic if plugged in)")
        names.addAll(micDevices.map { Mics.label(it) })
        micSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        var idx = micDevices.indexOfFirst { it.id == keep }
        if (!micRestored && keep == -1) {
            // first time: use the mic picked last time, if it's plugged in
            savedMicKey?.let { key -> idx = micDevices.indexOfFirst { micKey(it) == key } }
            if (idx >= 0) micRestored = true
        }
        micSpinner.setSelection(if (idx >= 0) idx + 1 else 0)
        if (!recording) {
            warnText.text = ""
            startListening()
        }
    }

    // ------------------------------------------------------------ mic live

    private fun targetIsExternal(): Boolean = selectedMicDevice()?.let { !Mics.isBuiltIn(it) } ?: false

    /** Starts (or restarts) listening to the chosen mic; it has to be heard again before it counts as live. */
    private fun startListening() {
        if (recording || !visible) return
        liveConfirmed = false
        wrongMic = false
        lastRouted = null
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            tester.start(selectedMicDevice())
        }
        updateTestButton()
        renderLive()
    }

    private fun onTesterLevel(level: Int, routed: AudioDeviceInfo?) {
        if (recording) return
        levelBar.progress = level
        if (routed != null) {
            lastRouted = routed
            micText.text = "Listening to: ${Mics.label(routed)}"
        }
        // wireless chosen, but Android is feeding the phone's own mic
        wrongMic = targetIsExternal() && routed != null && Mics.isBuiltIn(routed)
        if (!wrongMic && !liveConfirmed && level >= Mics.LIVE_LEVEL) {
            liveConfirmed = true
            Buzz.play(this, Buzz.LIVE)
        }
        renderLive()
    }

    private fun setLive(text: String, color: String) {
        liveText.text = text
        liveText.setBackgroundColor(Color.parseColor(color))
    }

    private fun renderLive() {
        if (recording) return
        val external = micDevices.any { !Mics.isBuiltIn(it) }
        val target = selectedMicDevice()
        when {
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                setLive("Allow the microphone (setup button below)", "#5D4037")
            !tester.isRunning && !liveConfirmed ->
                setLive("Mic check paused – tap \"Listen to mic\"", "#424242")
            target != null && Mics.isBuiltIn(target) && !external ->
                setLive("⚠ Receiver not plugged in – phone mic only", "#E65100")
            wrongMic ->
                setLive("⚠ Phone mic is being used, not the wireless", "#C62828")
            liveConfirmed && target != null && Mics.isBuiltIn(target) ->
                setLive("✓ Phone mic working", "#2E7D32")
            liveConfirmed ->
                setLive("✓ Wireless mic LIVE", "#2E7D32")
            target != null && Mics.isBuiltIn(target) ->
                setLive("Phone mic – say something to check it", "#424242")
            else ->
                setLive("Receiver plugged in – waiting for sound…\nTurn the mic on, then say something", "#424242")
        }
    }

    private fun selectedMicId(): Int {
        val p = micSpinner.selectedItemPosition
        return if (p <= 0 || p - 1 >= micDevices.size) -1 else micDevices[p - 1].id
    }

    private fun selectedMicDevice(): AudioDeviceInfo? {
        val id = selectedMicId()
        return if (id == -1) Mics.best(micDevices) else micDevices.firstOrNull { it.id == id }
    }

    private fun updateTestButton() {
        testBtn.text = if (tester.isRunning) "Pause mic check" else "Listen to mic"
    }

    private fun onTestMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestRuntimePerms()
            return
        }
        if (tester.isRunning) {
            tester.stop()
            levelBar.progress = 0
            updateTestButton()
            renderLive()
        } else {
            startListening()
        }
    }

    // ------------------------------------------------------------ start/stop

    private fun onStartStop() {
        if (recording) {
            startService(Intent(this, RecordService::class.java).setAction(RecordService.ACTION_STOP))
            return
        }
        if (!hasCamMic()) {
            requestRuntimePerms()
            return
        }
        if (!liveConfirmed) {
            val external = micDevices.any { !Mics.isBuiltIn(it) }
            val target = selectedMicDevice()
            val phoneChosen = target != null && Mics.isBuiltIn(target) && external
            if (!phoneChosen) {
                val msg = when {
                    !external -> "The wireless receiver isn't plugged in, so the phone's own mic will be used."
                    wrongMic -> "Android is using the phone's own mic, not the wireless one."
                    else -> "No sound has come through the wireless mic yet.\n\n" +
                        "Make sure the transmitter is on and paired (hold its button), then say something. " +
                        "You'll feel one buzz when it's live."
                }
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Mic not confirmed")
                    .setMessage(msg)
                    .setPositiveButton("Record anyway") { _, _ -> beginRecording() }
                    .setNegativeButton("Wait", null)
                    .show()
                return
            }
        }
        beginRecording()
    }

    private fun beginRecording() {
        if (recording) return
        tester.stop()
        saveSettings()
        val i = Intent(this, RecordService::class.java)
            .setAction(RecordService.ACTION_START)
            .putExtra(RecordService.EXTRA_FRONT, camSpinner.selectedItemPosition == 1)
            .putExtra(RecordService.EXTRA_HEIGHT, if (qualSpinner.selectedItemPosition == 0) 1080 else 720)
            .putExtra(RecordService.EXTRA_LANDSCAPE, isLandscape())
            .putExtra(RecordService.EXTRA_WIDE, isWide())
            .putExtra(RecordService.EXTRA_MIC_ID, selectedMicId())
            .putExtra(RecordService.EXTRA_PREVIEW, previewCheck.isChecked)
        RecState.update { it.copy(message = null) }
        startForegroundService(i)
    }

    // ------------------------------------------------------------ permissions

    private fun hasCamMic() =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hasNotif() = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun requestRuntimePerms() {
        val list = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(list.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshSetupButtons()
        startListening()
    }

    private fun openOverlaySettings() {
        startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        )
    }

    private fun isBatteryUnrestricted() =
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    private fun openBatterySettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun refreshSetupButtons() {
        val ok = hasCamMic() && hasNotif()
        permBtn.text = if (ok) "✓ Camera, mic and notifications allowed" else "1. Allow camera, mic and notifications"
        val overlayOk = Settings.canDrawOverlays(this)
        overlayBtn.text = if (overlayOk) "✓ Floating preview allowed" else "2. Allow floating preview (display over other apps)"
        val batOk = isBatteryUnrestricted()
        batteryBtn.text = if (batOk) "✓ Battery: unrestricted" else "3. Set battery to unrestricted (stops the phone killing the recording)"
        permBtn.visibility = View.VISIBLE
    }
}

package com.vlogcam.app

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

/** Vibration patterns you can tell apart without looking at the phone. */
object Buzz {
    /** One firm buzz: the wireless mic is live. */
    val LIVE = longArrayOf(0, 350)
    /** Three quick buzzes: no sound is coming in. */
    val SILENCE = longArrayOf(0, 180, 120, 180, 120, 180)
    /** One long buzz: something else is wrong (mic changed or unplugged). */
    val WARNING = longArrayOf(0, 600)

    @Suppress("DEPRECATION")
    fun play(ctx: Context, pattern: LongArray) {
        try {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (_: Exception) {}
    }
}

object Mics {
    /** Meter reading (0..100) that counts as "the mic is hearing something real". */
    const val LIVE_LEVEL = 35
    private val allowed = setOf(
        AudioDeviceInfo.TYPE_BUILTIN_MIC,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        26 // TYPE_BLE_HEADSET
    )

    fun isBuiltIn(d: AudioDeviceInfo) = d.type == AudioDeviceInfo.TYPE_BUILTIN_MIC

    fun inputs(am: AudioManager): List<AudioDeviceInfo> {
        val all = am.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type in allowed }
        val builtIn = all.firstOrNull { isBuiltIn(it) }
        return all.filter { !isBuiltIn(it) } + listOfNotNull(builtIn)
    }

    /** Auto choice: USB mic first, then wired, otherwise the phone's own mic. */
    fun best(list: List<AudioDeviceInfo>): AudioDeviceInfo? =
        list.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
            ?: list.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
            ?: list.firstOrNull { isBuiltIn(it) }

    fun typeName(d: AudioDeviceInfo): String = when (d.type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Phone mic"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26 -> "Bluetooth"
        else -> "Other"
    }

    fun label(d: AudioDeviceInfo): String {
        val name = d.productName?.toString().orEmpty()
        return if (isBuiltIn(d)) "Phone mic" else if (name.isBlank()) typeName(d) + " mic" else "${typeName(d)}: $name"
    }

    /** Peak sample (0..32767) to a 0..100 meter reading. */
    fun levelFromPeak(peak: Int): Int {
        if (peak <= 0) return 0
        val db = 20.0 * log10(peak / 32767.0)
        return (((db + 60.0) / 60.0) * 100.0).toInt().coerceIn(0, 100)
    }
}

/** Listens to the chosen mic without recording anything, so you can check it works. */
class MicTester(private val onLevel: (level: Int, routed: AudioDeviceInfo?) -> Unit) {
    @Volatile
    private var running = false
    private var thread: Thread? = null

    val isRunning get() = running

    @SuppressLint("MissingPermission")
    fun start(device: AudioDeviceInfo?) {
        stop()
        running = true
        thread = Thread {
            val rate = 48000
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) {
                running = false
                return@Thread
            }
            val rec = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2
                )
            } catch (e: Exception) {
                running = false
                return@Thread
            }
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                running = false
                return@Thread
            }
            if (device != null) rec.preferredDevice = device
            try {
                rec.startRecording()
                val buf = ShortArray(2048)
                var routed: AudioDeviceInfo? = null
                var loops = 0
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) {
                        var peak = 0
                        for (i in 0 until n) peak = max(peak, abs(buf[i].toInt()))
                        if (loops % 10 == 0) routed = rec.routedDevice
                        loops++
                        onLevel(Mics.levelFromPeak(peak), routed)
                    } else if (n < 0) break
                }
                rec.stop()
            } catch (_: Exception) {
            } finally {
                rec.release()
                running = false
            }
        }.also { it.start() }
    }

    fun stop() {
        running = false
        thread?.let { try { it.join(600) } catch (_: Exception) {} }
        thread = null
    }
}

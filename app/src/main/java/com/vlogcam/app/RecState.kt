package com.vlogcam.app

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/** What the recording service is doing right now, shared with the screen. */
data class RecSnapshot(
    val recording: Boolean = false,
    val seconds: Int = 0,
    val level: Int = 0,            // 0..100
    val micLabel: String = "",     // the mic that is really being recorded
    val warning: String? = null,
    val previewShown: Boolean = false,
    val shape: String = "",        // e.g. "PORTRAIT 4:3"
    val size: String = "",         // e.g. "1080x1440"
    val holdOk: Boolean = true,    // phone held the way the shape expects
    val message: String? = null
)

object RecState {
    @Volatile
    var snap = RecSnapshot()
    val listeners = CopyOnWriteArrayList<(RecSnapshot) -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun update(change: (RecSnapshot) -> RecSnapshot) {
        main.post {
            snap = change(snap)
            listeners.forEach { it(snap) }
        }
    }
}

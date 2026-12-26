package com.example.util

import android.content.Context
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

/**
 * Plays a short, non-blocking notification chime whenever a new unread expense
 * notification arrives in real time for Manager Ghassan.
 */
object NotificationAlertPlayer {

    fun playNewExpenseSound(context: Context?) {
        if (context == null) return
        val appContext = context.applicationContext ?: context
        val playedRingtone = runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: return@runCatching false
            val ringtone = RingtoneManager.getRingtone(appContext, uri) ?: return@runCatching false
            ringtone.play()
            true
        }.getOrDefault(false)

        if (!playedRingtone) {
            runCatching {
                val generator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
                generator.startTone(ToneGenerator.TONE_PROP_BEEP2, 260)
                Handler(Looper.getMainLooper()).postDelayed(
                    { runCatching { generator.release() } },
                    400L,
                )
            }
        }
    }
}

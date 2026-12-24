package com.example.util

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build

class DoorbellRingtonePlayer(context: Context) {

    private val appContext = context.applicationContext
    private var ringtone: Ringtone? = null

    fun startRinging() {
        val current = ringtone
        if (current != null && current.isPlaying) return

        stopRinging()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: return
            val player = RingtoneManager.getRingtone(appContext, uri) ?: return
            player.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                player.isLooping = true
            }
            ringtone = player
            player.play()
        } catch (_: Exception) {
            // Gracefully ignore if device audio/ringtone is unavailable
        }
    }

    fun stopRinging() {
        try {
            ringtone?.let { player ->
                if (player.isPlaying) {
                    player.stop()
                }
            }
        } catch (_: Exception) {
            // Ignore cleanup errors
        } finally {
            ringtone = null
        }
    }
}

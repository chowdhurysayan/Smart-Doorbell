package com.example.util

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.DoorCall
import com.example.data.DoorMessage
import com.example.service.DoorbellMonitorService

object DoorbellNotifier {

    const val CHANNEL_MESSAGES = "doorbell_visitor_messages"
    const val CHANNEL_CALLS = "doorbell_incoming_calls_silent"
    const val CHANNEL_BACKGROUND_CALLS = "doorbell_background_calls"
    const val CHANNEL_MONITOR = "doorbell_background_monitor"

    const val EXTRA_TARGET_TAB = "extra_target_tab"
    const val EXTRA_MESSAGE_ID = "extra_message_id"
    const val EXTRA_CALL_ID = "extra_call_id"
    const val TAB_MESSAGES = "messages_alerts"
    const val TAB_INTERCOM = "live_intercom"

    const val MONITOR_NOTIFICATION_ID = 4100
    private const val LEGACY_CHANNEL_CALLS = "doorbell_incoming_calls"
    private const val INCOMING_CALL_NOTIFICATION_ID = 4101
    private const val BACKGROUND_CALL_NOTIFICATION_ID = 4102

    private val activeMessageNotificationIds =
        java.util.Collections.synchronizedSet(mutableSetOf<Int>())

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        // Remove legacy call channel that previously played a second overlapping ringtone
        manager.deleteNotificationChannel(LEGACY_CHANNEL_CALLS)

        val messageSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val messageAudioAttr = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val messageChannel = NotificationChannel(
            CHANNEL_MESSAGES,
            context.getString(R.string.notif_channel_messages_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_messages_desc)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 220, 120, 220)
            setSound(messageSound, messageAudioAttr)
        }

        // Foreground call notification channel stays silent because DoorbellRingtonePlayer rings once
        val callChannel = NotificationChannel(
            CHANNEL_CALLS,
            context.getString(R.string.notif_channel_calls_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_calls_desc)
            enableVibration(false)
            setSound(null, null)
        }

        // Background call channel uses the phone's default ringtone so calls ring when app is closed
        val ringtoneSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val ringtoneAudioAttr = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val bgCallChannel = NotificationChannel(
            CHANNEL_BACKGROUND_CALLS,
            context.getString(R.string.notif_channel_bg_calls_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_bg_calls_desc)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 500, 300, 500, 300, 500)
            setSound(ringtoneSound, ringtoneAudioAttr)
        }

        // Low-priority silent ongoing channel for the background listener service
        val monitorChannel = NotificationChannel(
            CHANNEL_MONITOR,
            context.getString(R.string.notif_channel_monitor_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notif_channel_monitor_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }

        manager.createNotificationChannel(messageChannel)
        manager.createNotificationChannel(callChannel)
        manager.createNotificationChannel(bgCallChannel)
        manager.createNotificationChannel(monitorChannel)
    }

    fun canPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun buildMonitorNotification(context: Context, doorId: String): Notification {
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            MONITOR_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val keepRunningIntent = Intent(context, DoorbellMonitorService::class.java).apply {
            action = DoorbellMonitorService.ACTION_KEEP_RUNNING_HIDDEN
        }
        val keepRunningPendingIntent = PendingIntent.getService(
            context,
            MONITOR_NOTIFICATION_ID + 1,
            keepRunningIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopServiceIntent = Intent(context, DoorbellMonitorService::class.java).apply {
            action = DoorbellMonitorService.ACTION_STOP
        }
        val stopServicePendingIntent = PendingIntent.getService(
            context,
            MONITOR_NOTIFICATION_ID + 2,
            stopServiceIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val expandedText = context.getString(R.string.notif_monitor_expanded_text, doorId)

        return NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText("Listening for visitors at $doorId")
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .addAction(
                0,
                context.getString(R.string.notif_action_keep_background),
                keepRunningPendingIntent
            )
            .addAction(
                0,
                context.getString(R.string.notif_action_stop_service),
                stopServicePendingIntent
            )
            .build()
    }

    fun cancelMonitorNotification(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(MONITOR_NOTIFICATION_ID)
        } catch (_: Exception) {
            // Ignored
        }
    }

    fun notifyVisitorMessage(context: Context, doorId: String, message: DoorMessage) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_TARGET_TAB, TAB_MESSAGES)
            putExtra(EXTRA_MESSAGE_ID, message.id)
        }
        val notificationId = ("msg_" + message.id).hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("${message.visitorName} (${message.reason}) • $doorId")
            .setContentText(message.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setSound(soundUri)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(context)
                .notify(notificationId, notification)
            activeMessageNotificationIds.add(notificationId)
        } catch (_: SecurityException) {
            // Ignored if notification permission was revoked concurrently
        }
    }

    fun clearMessageNotifications(context: Context) {
        val compat = NotificationManagerCompat.from(context)
        val trackedIds = synchronized(activeMessageNotificationIds) {
            val copy = activeMessageNotificationIds.toList()
            activeMessageNotificationIds.clear()
            copy
        }
        trackedIds.forEach { id ->
            try {
                compat.cancel(id)
            } catch (_: Exception) {
                // Ignored
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            try {
                manager?.activeNotifications?.forEach { sbn ->
                    if (sbn.notification.channelId == CHANNEL_MESSAGES) {
                        manager.cancel(sbn.tag, sbn.id)
                    }
                }
            } catch (_: Exception) {
                // Ignored
            }
        }
    }

    fun notifyIncomingCall(
        context: Context,
        doorId: String,
        call: DoorCall,
        playSound: Boolean = false
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val notificationId = if (playSound) BACKGROUND_CALL_NOTIFICATION_ID else INCOMING_CALL_NOTIFICATION_ID
        val channelId = if (playSound) CHANNEL_BACKGROUND_CALLS else CHANNEL_CALLS

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_TARGET_TAB, TAB_INTERCOM)
            if (call.id.isNotBlank()) {
                putExtra(EXTRA_CALL_ID, call.id)
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Doorbell Ringing: ${call.visitorName}")
            .setContentText("${call.reason} at $doorId • Tap to Answer or Decline")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (playSound) {
            val ringtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            builder
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setSound(ringtoneUri)
                .setVibrate(longArrayOf(0, 500, 300, 500, 300, 500))
                .setFullScreenIntent(pendingIntent, true)
                .setOngoing(true)
        } else {
            // Silent visual banner when app is open so only DoorbellRingtonePlayer plays once
            builder
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setSilent(true)
                .setOnlyAlertOnce(true)
        }

        try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        } catch (_: SecurityException) {
            // Ignored if notification permission was revoked concurrently
        }
    }

    fun cancelIncomingCallNotification(context: Context) {
        val compat = NotificationManagerCompat.from(context)
        try {
            compat.cancel(INCOMING_CALL_NOTIFICATION_ID)
            compat.cancel(BACKGROUND_CALL_NOTIFICATION_ID)
        } catch (_: Exception) {
            // Ignored
        }
    }

    fun parseDeepLink(intent: Intent?): NotificationDeepLink? {
        val targetTab = intent?.getStringExtra(EXTRA_TARGET_TAB) ?: return null
        val messageId = intent.getStringExtra(EXTRA_MESSAGE_ID)?.takeIf { it.isNotBlank() }
        val callId = intent.getStringExtra(EXTRA_CALL_ID)?.takeIf { it.isNotBlank() }
        return NotificationDeepLink(
            targetTab = targetTab,
            messageId = messageId,
            callId = callId
        )
    }

    fun clearDeepLinkExtras(intent: Intent?) {
        intent?.removeExtra(EXTRA_TARGET_TAB)
        intent?.removeExtra(EXTRA_MESSAGE_ID)
        intent?.removeExtra(EXTRA_CALL_ID)
    }
}

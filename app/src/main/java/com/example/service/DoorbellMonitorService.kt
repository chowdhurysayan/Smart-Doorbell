package com.example.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.DoorCall
import com.example.data.DoorMessage
import com.example.data.DoorbellSettings
import com.example.data.SettingsDataStore
import com.example.util.AppVisibilityTracker
import com.example.util.DoorbellNotifier
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps Cloud Firestore message and call listeners alive when the app UI is closed or
 * backgrounded, posting deep-linked notifications without duplicating foreground alerts.
 */
class DoorbellMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var messagesRegistration: ListenerRegistration? = null
    private var callsRegistration: ListenerRegistration? = null
    private var listeningDoorId: String? = null

    private var initialMessagesLoaded = false
    private val seenMessageIds = mutableSetOf<String>()
    private var initialCallsLoaded = false
    private val seenRingingCallIds = mutableSetOf<String>()
    private var isNotificationHiddenByUser = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isNotificationHiddenByUser = false
                detachListeners()
                removeMonitorNotification()
                // Persist OFF so background listening stays stopped until re-enabled in the app
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        SettingsDataStore(applicationContext).setBackgroundAlertsEnabled(false)
                    } finally {
                        stopSelf(startId)
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_KEEP_RUNNING_HIDDEN -> {
                isNotificationHiddenByUser = true
                removeMonitorNotification()
                return START_STICKY
            }
        }

        val user = Firebase.auth.currentUser
        if (user == null) {
            removeMonitorNotification()
            stopSelf()
            return START_NOT_STICKY
        }

        val explicitDoorId = intent?.getStringExtra(EXTRA_DOOR_ID)
            ?.trim()
            ?.takeIf { DoorbellSettings.isValidDoorId(it) }

        val initialLabel = explicitDoorId ?: listeningDoorId ?: DoorbellSettings.DEFAULT_DOOR_ID
        startAsForeground(initialLabel)

        serviceScope.launch {
            val dataStore = SettingsDataStore(applicationContext)
            val enabled = dataStore.backgroundAlertsEnabledFlow.first()
            if (!enabled) {
                removeMonitorNotification()
                stopSelf()
                return@launch
            }
            val resolvedDoorId = explicitDoorId ?: dataStore.settingsFlow.first().doorId
            if (!DoorbellSettings.isValidDoorId(resolvedDoorId)) {
                removeMonitorNotification()
                stopSelf()
                return@launch
            }
            attachListenersIfNeeded(resolvedDoorId)
        }

        return START_STICKY
    }

    private fun removeMonitorNotification() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {
            // Ignored
        }
        DoorbellNotifier.cancelMonitorNotification(applicationContext)
    }

    private fun startAsForeground(doorId: String) {
        val notification = DoorbellNotifier.buildMonitorNotification(this, doorId)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    DoorbellNotifier.MONITOR_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(DoorbellNotifier.MONITOR_NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to enter foreground monitor mode", e)
        }
    }

    private fun attachListenersIfNeeded(doorId: String) {
        if (listeningDoorId == doorId && messagesRegistration != null && callsRegistration != null) {
            return
        }
        detachListeners()
        listeningDoorId = doorId
        initialMessagesLoaded = false
        seenMessageIds.clear()
        initialCallsLoaded = false
        seenRingingCallIds.clear()

        if (!isNotificationHiddenByUser) {
            startAsForeground(doorId)
        }

        val dbId = getString(R.string.firestore_database_id)
        val db = FirebaseFirestore.getInstance(dbId)

        messagesRegistration = db.collection("doors")
            .document(doorId)
            .collection("messages")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) {
                    if (error != null) Log.w(TAG, "Background messages listener error", error)
                    return@addSnapshotListener
                }
                if (!initialMessagesLoaded) {
                    initialMessagesLoaded = true
                    snapshot.documents.forEach { seenMessageIds.add(it.id) }
                    return@addSnapshotListener
                }
                for (doc in snapshot.documents) {
                    if (seenMessageIds.add(doc.id)) {
                        val sender = doc.getString("sender")?.trim().orEmpty()
                        if (sender.equals("owner", ignoreCase = true)) continue
                        val msg = DoorMessage(
                            id = doc.id,
                            visitorName = doc.getString("visitorName")?.takeIf { it.isNotBlank() } ?: "Visitor",
                            reason = doc.getString("reason")?.takeIf { it.isNotBlank() } ?: "Other",
                            text = doc.getString("text") ?: doc.getString("message") ?: "",
                            sender = sender.ifBlank { "visitor" }
                        )
                        val viewingMessages = AppVisibilityTracker.isAppInForeground &&
                            AppVisibilityTracker.currentTabRoute == DoorbellNotifier.TAB_MESSAGES
                        if (!viewingMessages && !AppVisibilityTracker.isAppInForeground) {
                            DoorbellNotifier.notifyVisitorMessage(applicationContext, doorId, msg)
                        }
                    }
                }
            }

        callsRegistration = db.collection("doors")
            .document(doorId)
            .collection("calls")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) {
                    if (error != null) Log.w(TAG, "Background calls listener error", error)
                    return@addSnapshotListener
                }
                val ringingDocs = snapshot.documents.filter {
                    it.getString("status").equals(DoorCall.STATUS_RINGING, ignoreCase = true)
                }
                if (!initialCallsLoaded) {
                    initialCallsLoaded = true
                    ringingDocs.forEach { seenRingingCallIds.add(it.id) }
                    return@addSnapshotListener
                }
                if (ringingDocs.isEmpty() && !AppVisibilityTracker.isAppInForeground) {
                    DoorbellNotifier.cancelIncomingCallNotification(applicationContext)
                }
                for (doc in ringingDocs) {
                    if (seenRingingCallIds.add(doc.id)) {
                        if (!AppVisibilityTracker.isAppInForeground) {
                            val call = DoorCall(
                                id = doc.id,
                                visitorName = doc.getString("visitorName")?.takeIf { it.isNotBlank() } ?: "Visitor",
                                reason = doc.getString("reason")?.takeIf { it.isNotBlank() } ?: "Other",
                                status = DoorCall.STATUS_RINGING
                            )
                            DoorbellNotifier.notifyIncomingCall(
                                context = applicationContext,
                                doorId = doorId,
                                call = call,
                                playSound = true
                            )
                        }
                    }
                }
            }
    }

    private fun detachListeners() {
        messagesRegistration?.remove()
        messagesRegistration = null
        callsRegistration?.remove()
        callsRegistration = null
        listeningDoorId = null
    }

    override fun onDestroy() {
        detachListeners()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DoorbellMonitorSvc"
        const val EXTRA_DOOR_ID = "extra_door_id"
        const val ACTION_STOP = "com.example.action.STOP_MONITOR"
        const val ACTION_KEEP_RUNNING_HIDDEN = "com.example.action.KEEP_RUNNING_HIDDEN"

        fun start(context: Context, doorId: String) {
            if (!DoorbellNotifier.canPostNotifications(context)) return
            val intent = Intent(context, DoorbellMonitorService::class.java).apply {
                putExtra(EXTRA_DOOR_ID, doorId)
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to start DoorbellMonitorService", e)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, DoorbellMonitorService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.stopService(intent)
            } catch (_: Exception) {
                // Ignored
            }
        }
    }
}

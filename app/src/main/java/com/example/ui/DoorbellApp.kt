package com.example.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.data.DoorCall
import com.example.data.DoorbellRepository
import com.example.data.SettingsDataStore
import com.example.data.UiState
import com.example.service.DoorbellMonitorService
import com.example.util.AppVisibilityTracker
import com.example.util.DoorbellNotifier
import com.example.util.DoorbellRingtonePlayer
import com.example.util.NotificationDeepLink
import com.example.viewmodel.DoorbellViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private enum class DoorbellTab(
    val routeId: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    SETUP("setup_qr", R.string.tab_setup, Icons.Filled.QrCode2, Icons.Outlined.QrCode2),
    MESSAGES("messages_alerts", R.string.tab_messages, Icons.AutoMirrored.Filled.Chat, Icons.AutoMirrored.Outlined.Chat),
    INTERCOM("live_intercom", R.string.tab_intercom, Icons.Filled.Call, Icons.Outlined.Call)
}

@Composable
fun DoorbellApp(
    isDarkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    notificationDeepLink: NotificationDeepLink? = null,
    onDeepLinkConsumed: () -> Unit = {},
    auth: FirebaseAuth = Firebase.auth
) {
    val currentUser by auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = auth.currentUser)

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            AuthenticatedDoorbellShell(
                user = user,
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                notificationDeepLink = notificationDeepLink,
                onDeepLinkConsumed = onDeepLinkConsumed
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatedDoorbellShell(
    user: FirebaseUser,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    notificationDeepLink: NotificationDeepLink?,
    onDeepLinkConsumed: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val snackbarHostState = remember { SnackbarHostState() }

    val viewModel: DoorbellViewModel = viewModel(
        key = user.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val repo = DoorbellRepository(db)
                val dataStore = SettingsDataStore(app)
                DoorbellViewModel(
                    repository = repo,
                    settingsDataStore = dataStore,
                    currentUserId = user.uid,
                    ownerDisplayName = user.displayName ?: "Resident",
                    onNotifyVisitorMessage = { doorId, msg ->
                        DoorbellNotifier.notifyVisitorMessage(app, doorId, msg)
                    },
                    onNotifyIncomingCall = { doorId, call ->
                        DoorbellNotifier.notifyIncomingCall(app, doorId, call)
                    }
                )
            }
        }
    )

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val backgroundAlertsEnabled by viewModel.backgroundAlertsEnabled.collectAsStateWithLifecycle()
    val isDoorSynced by viewModel.isDoorSynced.collectAsStateWithLifecycle()
    val doorSyncError by viewModel.doorSyncError.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val unreadVisitorMessageCount by viewModel.unreadVisitorMessageCount.collectAsStateWithLifecycle()
    val callsState by viewModel.callsState.collectAsStateWithLifecycle()
    val ringingCall by viewModel.activeRingingCall.collectAsStateWithLifecycle()
    val connectedCall by viewModel.activeConnectedCall.collectAsStateWithLifecycle()
    val peerBridgeState by viewModel.peerBridgeState.collectAsStateWithLifecycle()
    val isMuted by viewModel.isMuted.collectAsStateWithLifecycle()
    val isSendingReply by viewModel.isSendingReply.collectAsStateWithLifecycle()
    val transientMessage by viewModel.transientMessage.collectAsStateWithLifecycle()
    val remoteCallEndedSignal by viewModel.remoteCallEndedSignal.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableStateOf(DoorbellTab.SETUP) }
    var highlightedMessageId by rememberSaveable { mutableStateOf<String?>(null) }
    val webViewController = remember(user.uid) { IntercomWebViewController() }
    val ringtonePlayer = remember(context) { DoorbellRingtonePlayer(context) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    LaunchedEffect(remoteCallEndedSignal) {
        if (remoteCallEndedSignal > 0) {
            ringtonePlayer.stopRinging()
            DoorbellNotifier.cancelIncomingCallNotification(context)
            webViewController.endCall()
        }
    }

    val isRinging = ringingCall != null
    LaunchedEffect(isRinging) {
        if (isRinging) {
            ringtonePlayer.startRinging()
        } else {
            ringtonePlayer.stopRinging()
            DoorbellNotifier.cancelIncomingCallNotification(context)
        }
    }

    // Configure Android audio routing cleanly for every WebRTC call and reset after call ends
    LaunchedEffect(connectedCall) {
        audioManager?.let { am ->
            try {
                if (connectedCall != null) {
                    am.mode = AudioManager.MODE_IN_COMMUNICATION
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = true
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = false
                    am.mode = AudioManager.MODE_NORMAL
                }
            } catch (_: Exception) {
                // Ignore if device restricts audio mode changes
            }
        }
    }

    DisposableEffect(lifecycleOwner, settings.doorId, selectedTab) {
        AppVisibilityTracker.setActiveTab(selectedTab.routeId)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    AppVisibilityTracker.setForeground(true)
                    DoorbellNotifier.cancelIncomingCallNotification(context)
                }
                Lifecycle.Event.ON_RESUME -> {
                    AppVisibilityTracker.setForeground(true)
                    webViewController.ensureConnected(settings.doorId)
                    if (selectedTab == DoorbellTab.MESSAGES) {
                        DoorbellNotifier.clearMessageNotifications(context)
                        viewModel.markAllMessagesRead()
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    AppVisibilityTracker.setForeground(false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(ringtonePlayer) {
        onDispose {
            ringtonePlayer.stopRinging()
            DoorbellNotifier.cancelIncomingCallNotification(context)
            try {
                audioManager?.mode = AudioManager.MODE_NORMAL
            } catch (_: Exception) {
            }
        }
    }

    // Runtime permissions: RECORD_AUDIO + POST_NOTIFICATIONS (Android 13+)
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var notificationsGranted by remember {
        mutableStateOf(DoorbellNotifier.canPostNotifications(context))
    }

    var pendingCallToAnswerAfterMic by remember { mutableStateOf<DoorCall?>(null) }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micNow = results[Manifest.permission.RECORD_AUDIO]
            ?: (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED)
        micGranted = micNow

        notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            results[Manifest.permission.POST_NOTIFICATIONS]
                ?: DoorbellNotifier.canPostNotifications(context)
        } else {
            true
        }

        val deferredCall = pendingCallToAnswerAfterMic
        if (deferredCall != null) {
            pendingCallToAnswerAfterMic = null
            if (micNow) {
                ringtonePlayer.stopRinging()
                viewModel.answerCall(deferredCall)
                webViewController.answerCall()
            } else {
                viewModel.showMessage("Microphone permission is required for live audio calls")
            }
        }
    }

    val requestAllRuntimePermissions: () -> Unit = {
        val toRequest = buildList {
            if (!micGranted) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsGranted) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (toRequest.isNotEmpty()) {
            permissionsLauncher.launch(toRequest.toTypedArray())
        }
    }

    LaunchedEffect(Unit) {
        DoorbellNotifier.ensureChannels(context)
        requestAllRuntimePermissions()
    }

    // Keep the silent background Firestore monitor in sync with the active door and toggle
    LaunchedEffect(backgroundAlertsEnabled, notificationsGranted, settings.doorId) {
        if (backgroundAlertsEnabled && notificationsGranted) {
            DoorbellMonitorService.start(context, settings.doorId)
        } else {
            DoorbellMonitorService.stop(context)
        }
    }

    // Route taps on message or call notifications directly to the right tab and item
    LaunchedEffect(notificationDeepLink?.eventId) {
        val link = notificationDeepLink ?: return@LaunchedEffect
        when (link.targetTab) {
            DoorbellNotifier.TAB_MESSAGES -> {
                selectedTab = DoorbellTab.MESSAGES
                highlightedMessageId = link.messageId
                DoorbellNotifier.clearMessageNotifications(context)
                viewModel.markAllMessagesRead()
            }
            DoorbellNotifier.TAB_INTERCOM -> {
                selectedTab = DoorbellTab.INTERCOM
                DoorbellNotifier.cancelIncomingCallNotification(context)
            }
        }
        onDeepLinkConsumed()
    }

    LaunchedEffect(transientMessage) {
        val msg = transientMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearTransientMessage()
    }

    if (selectedTab != DoorbellTab.SETUP) {
        BackHandler {
            selectedTab = DoorbellTab.SETUP
        }
    }

    val totalMessageCount = (messagesState as? UiState.Success)?.data?.size ?: 0
    val hasActiveCall = ringingCall != null || connectedCall != null

    LaunchedEffect(selectedTab, totalMessageCount) {
        val viewingMessages = selectedTab == DoorbellTab.MESSAGES
        AppVisibilityTracker.setActiveTab(selectedTab.routeId)
        viewModel.setMessagesTabVisible(viewingMessages)
        if (viewingMessages) {
            DoorbellNotifier.clearMessageNotifications(context)
        }
    }

    val handleAnswerCall: (DoorCall) -> Unit = { call ->
        ringtonePlayer.stopRinging()
        DoorbellNotifier.cancelIncomingCallNotification(context)
        if (micGranted) {
            viewModel.answerCall(call)
            webViewController.answerCall()
        } else {
            pendingCallToAnswerAfterMic = call
            permissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }

    val handleDeclineCall: (DoorCall) -> Unit = { call ->
        ringtonePlayer.stopRinging()
        DoorbellNotifier.cancelIncomingCallNotification(context)
        webViewController.declineCall()
        viewModel.declineCall(call)
    }

    val handleEndCall: (DoorCall) -> Unit = { call ->
        ringtonePlayer.stopRinging()
        DoorbellNotifier.cancelIncomingCallNotification(context)
        webViewController.endCall()
        viewModel.endCall(call)
    }

    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge
                            )
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = settings.doorId,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onToggleTheme,
                            modifier = Modifier.testTag("theme_toggle_button")
                        ) {
                            Icon(
                                imageVector = if (isDarkTheme) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                                contentDescription = stringResource(
                                    if (isDarkTheme) R.string.action_switch_to_daylight else R.string.action_switch_to_night
                                )
                            )
                        }
                        IconButton(
                            onClick = {
                                ringtonePlayer.stopRinging()
                                webViewController.endCall()
                                DoorbellMonitorService.stop(context)
                                signOut(credentialManager, scope)
                            },
                            modifier = Modifier.testTag("sign_out_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Logout,
                                contentDescription = stringResource(R.string.auth_sign_out)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
            },
            bottomBar = {
                if (!useNavRail && !isImeVisible) {
                    NavigationBar {
                        DoorbellTab.entries.forEach { tab ->
                            val isSelected = selectedTab == tab
                            NavigationBarItem(
                                selected = isSelected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    TabIconWithBadge(
                                        tab = tab,
                                        selected = isSelected,
                                        messageCount = unreadVisitorMessageCount,
                                        hasActiveCall = hasActiveCall
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag("nav_${tab.routeId}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(modifier = Modifier.fillMaxHeight()) {
                        DoorbellTab.entries.forEach { tab ->
                            val isSelected = selectedTab == tab
                            NavigationRailItem(
                                selected = isSelected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    TabIconWithBadge(
                                        tab = tab,
                                        selected = isSelected,
                                        messageCount = unreadVisitorMessageCount,
                                        hasActiveCall = hasActiveCall
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag("nav_${tab.routeId}")
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    // Persistent PeerJS WebView stays alive across tabs to receive incoming WebRTC calls & messages
                    PersistentPeerWebView(
                        doorId = settings.doorId,
                        controller = webViewController,
                        onIncomingCall = viewModel::onWebViewIncomingCall,
                        onStatusChanged = viewModel::onWebViewStatusChanged,
                        onIncomingMessage = viewModel::onWebViewIncomingMessage,
                        modifier = Modifier
                            .size(1.dp)
                            .alpha(0f)
                    )

                    // Incoming / Active Call Banner visible on every tab
                    IncomingCallBannerOverlay(
                        ringingCall = ringingCall,
                        connectedCall = connectedCall,
                        doorId = settings.doorId,
                        peerBridgeState = peerBridgeState,
                        isMuted = isMuted,
                        onAnswer = handleAnswerCall,
                        onDecline = handleDeclineCall,
                        onToggleMute = {
                            val nextMuted = viewModel.toggleMute()
                            webViewController.setMuted(nextMuted)
                        },
                        onEndCall = handleEndCall
                    )

                    Box(modifier = Modifier.weight(1f)) {
                        when (selectedTab) {
                            DoorbellTab.SETUP -> SetupQrTab(
                                settings = settings,
                                isDoorSynced = isDoorSynced,
                                doorSyncError = doorSyncError,
                                backgroundAlertsEnabled = backgroundAlertsEnabled,
                                onToggleBackgroundAlerts = viewModel::setBackgroundAlertsEnabled,
                                onSaveSettings = viewModel::saveSettings,
                                onFeedbackMessage = viewModel::showMessage
                            )

                            DoorbellTab.MESSAGES -> MessagesAlertsTab(
                                doorId = settings.doorId,
                                messagesState = messagesState,
                                isSendingReply = isSendingReply,
                                micGranted = micGranted,
                                notificationsGranted = notificationsGranted,
                                highlightedMessageId = highlightedMessageId,
                                isKeyboardOpen = isImeVisible,
                                onHighlightConsumed = { highlightedMessageId = null },
                                onRequestPermissions = requestAllRuntimePermissions,
                                onRetrySync = viewModel::retryFirestoreSync,
                                onSendReply = { text, clear ->
                                    viewModel.sendOwnerReply(text) {
                                        webViewController.sendOwnerMessage(
                                            ownerName = user.displayName ?: "Resident",
                                            text = text
                                        )
                                        clear()
                                    }
                                },
                                onDeleteMessage = viewModel::deleteMessage
                            )

                            DoorbellTab.INTERCOM -> IntercomTab(
                                doorId = settings.doorId,
                                peerBridgeState = peerBridgeState,
                                callsState = callsState,
                                micGranted = micGranted,
                                onRequestMicPermission = {
                                    permissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                                },
                                onReconnectBridge = {
                                    webViewController.forceReconnect(settings.doorId)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIconWithBadge(
    tab: DoorbellTab,
    selected: Boolean,
    messageCount: Int,
    hasActiveCall: Boolean
) {
    val icon = if (selected) tab.selectedIcon else tab.unselectedIcon
    when (tab) {
        DoorbellTab.MESSAGES -> {
            BadgedBox(
                badge = {
                    if (messageCount > 0) {
                        Badge {
                            Text(if (messageCount > 99) "99+" else messageCount.toString())
                        }
                    }
                }
            ) {
                Icon(imageVector = icon, contentDescription = null)
            }
        }

        DoorbellTab.INTERCOM -> {
            BadgedBox(
                badge = {
                    if (hasActiveCall) {
                        Badge()
                    }
                }
            ) {
                Icon(imageVector = icon, contentDescription = null)
            }
        }

        DoorbellTab.SETUP -> {
            Icon(imageVector = icon, contentDescription = null)
        }
    }
}

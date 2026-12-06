package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Call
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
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
import com.example.util.DoorbellNotifier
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
fun DoorbellApp(auth: FirebaseAuth = Firebase.auth) {
    val currentUser by auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = auth.currentUser)

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            AuthenticatedDoorbellShell(user = user)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatedDoorbellShell(user: FirebaseUser) {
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
    val isDoorSynced by viewModel.isDoorSynced.collectAsStateWithLifecycle()
    val doorSyncError by viewModel.doorSyncError.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val callsState by viewModel.callsState.collectAsStateWithLifecycle()
    val ringingCall by viewModel.activeRingingCall.collectAsStateWithLifecycle()
    val connectedCall by viewModel.activeConnectedCall.collectAsStateWithLifecycle()
    val peerBridgeState by viewModel.peerBridgeState.collectAsStateWithLifecycle()
    val isMuted by viewModel.isMuted.collectAsStateWithLifecycle()
    val isSendingReply by viewModel.isSendingReply.collectAsStateWithLifecycle()
    val transientMessage by viewModel.transientMessage.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableStateOf(DoorbellTab.SETUP) }
    val webViewController = remember(user.uid) { IntercomWebViewController() }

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
                viewModel.answerCall(deferredCall)
                webViewController.answerIncomingCall()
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

    val visitorMessageCount = (messagesState as? UiState.Success)?.data?.count { !it.isFromOwner } ?: 0
    val hasActiveCall = ringingCall != null || connectedCall != null

    val handleAnswerCall: (DoorCall) -> Unit = { call ->
        if (micGranted) {
            viewModel.answerCall(call)
            webViewController.answerIncomingCall()
        } else {
            pendingCallToAnswerAfterMic = call
            permissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }

    val handleDeclineCall: (DoorCall) -> Unit = { call ->
        webViewController.declineIncomingCall()
        viewModel.declineCall(call)
    }

    val handleEndCall: (DoorCall) -> Unit = { call ->
        webViewController.hangUpCall()
        viewModel.endCall(call)
    }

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
                            onClick = {
                                webViewController.hangUpCall()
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
                if (!useNavRail) {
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
                                        messageCount = visitorMessageCount,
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
                                        messageCount = visitorMessageCount,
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
                    // Persistent PeerJS WebView stays alive across tabs to receive incoming WebRTC calls
                    PersistentPeerWebView(
                        doorId = settings.doorId,
                        micGranted = micGranted,
                        controller = webViewController,
                        onPeerStatus = viewModel::onPeerStatusChanged,
                        onIncomingPeerCall = viewModel::onIncomingPeerCall,
                        onRequestMicPermission = {
                            permissionsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                        },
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
                                onSaveSettings = viewModel::saveSettings,
                                onFeedbackMessage = viewModel::showMessage
                            )

                            DoorbellTab.MESSAGES -> MessagesAlertsTab(
                                doorId = settings.doorId,
                                messagesState = messagesState,
                                isSendingReply = isSendingReply,
                                micGranted = micGranted,
                                notificationsGranted = notificationsGranted,
                                onRequestPermissions = requestAllRuntimePermissions,
                                onSendReply = { text, clear ->
                                    viewModel.sendOwnerReply(text, onSuccess = clear)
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
                                    webViewController.connectPeer(settings.doorId)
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

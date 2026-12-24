package com.example.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.PhoneCallback
import androidx.compose.material.icons.filled.PhoneMissed
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.DoorCall
import com.example.data.PeerBridgeState
import com.example.data.UiState
import com.example.ui.theme.AmberBright
import com.example.ui.theme.CoralBright
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TealBright
import org.json.JSONObject

class IntercomWebViewController {
    private var webView: WebView? = null
    private var isPageLoaded: Boolean = false
    private var activeDoorId: String? = null
    private val pendingScripts = mutableListOf<String>()

    fun attach(view: WebView) {
        webView = view
    }

    fun markPageLoaded(initialDoorId: String) {
        isPageLoaded = true
        val safeDoor = sanitizeDoorId(initialDoorId)
        activeDoorId = safeDoor
        webView?.evaluateJavascript("initDoorbell('$safeDoor')", null)
        val toRun = pendingScripts.toList()
        pendingScripts.clear()
        toRun.forEach { script ->
            webView?.evaluateJavascript(script, null)
        }
    }

    fun onDoorIdUpdated(doorId: String) {
        val safeDoor = sanitizeDoorId(doorId)
        if (!isPageLoaded || activeDoorId == safeDoor) return
        activeDoorId = safeDoor
        runJs("initDoorbell('$safeDoor', false)")
    }

    fun forceReconnect(doorId: String) {
        val safeDoor = sanitizeDoorId(doorId)
        activeDoorId = safeDoor
        runJs("initDoorbell('$safeDoor', true)")
    }

    fun ensureConnected(doorId: String) {
        if (!isPageLoaded) return
        val safeDoor = sanitizeDoorId(doorId)
        activeDoorId = safeDoor
        runJs("window.ensureConnected && window.ensureConnected('$safeDoor')")
    }

    fun answerCall() {
        runJs("answerCall()")
    }

    fun endCall() {
        runJs("endCall('ended')")
    }

    fun declineCall() {
        runJs("window.declineCall ? window.declineCall() : endCall('declined')")
    }

    fun setMuted(muted: Boolean) {
        runJs("setMuted($muted)")
    }

    fun sendOwnerMessage(ownerName: String, text: String) {
        val safeName = JSONObject.quote(ownerName.trim().ifBlank { "Resident" }.take(80))
        val safeText = JSONObject.quote(text.trim().take(1000))
        runJs("window.sendOwnerMessage && window.sendOwnerMessage($safeName, $safeText)")
    }

    private fun sanitizeDoorId(doorId: String): String {
        return doorId.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "").ifEmpty { "front-door" }
    }

    private fun runJs(script: String) {
        val view = webView
        if (view != null && isPageLoaded) {
            view.post { view.evaluateJavascript(script, null) }
        } else {
            pendingScripts.add(script)
        }
    }

    fun detachAndDestroy() {
        pendingScripts.clear()
        isPageLoaded = false
        activeDoorId = null
        webView?.let { view ->
            view.stopLoading()
            view.removeJavascriptInterface("AndroidBridge")
            view.destroy()
        }
        webView = null
    }
}

class DoorbellJsBridge(
    private val mainHandler: Handler,
    private val onIncomingCallCallback: (visitorName: String, reason: String) -> Unit,
    private val onStatusChangedCallback: (status: String) -> Unit,
    private val onIncomingMessageCallback: (visitorName: String, reason: String, text: String) -> Unit
) {
    @JavascriptInterface
    fun onIncomingCall(visitorName: String, reason: String) {
        mainHandler.post {
            onIncomingCallCallback(visitorName, reason)
        }
    }

    @JavascriptInterface
    fun onStatusChanged(status: String) {
        mainHandler.post {
            onStatusChangedCallback(status)
        }
    }

    @JavascriptInterface
    fun onIncomingMessage(visitorName: String, reason: String, text: String) {
        mainHandler.post {
            onIncomingMessageCallback(visitorName, reason, text)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PersistentPeerWebView(
    doorId: String,
    controller: IntercomWebViewController,
    onIncomingCall: (visitorName: String, reason: String) -> Unit,
    onStatusChanged: (status: String) -> Unit,
    onIncomingMessage: (visitorName: String, reason: String, text: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val latestDoorId = androidx.compose.runtime.rememberUpdatedState(doorId)

    LaunchedEffect(doorId) {
        controller.onDoorIdUpdated(doorId)
    }

    DisposableEffect(controller) {
        onDispose {
            controller.detachAndDestroy()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val bridge = DoorbellJsBridge(
                mainHandler = mainHandler,
                onIncomingCallCallback = onIncomingCall,
                onStatusChangedCallback = onStatusChanged,
                onIncomingMessageCallback = onIncomingMessage
            )
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false

                addJavascriptInterface(bridge, "AndroidBridge")

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        controller.markPageLoaded(latestDoorId.value)
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onPermissionRequest(request: PermissionRequest) {
                        mainHandler.post {
                            request.grant(request.resources)
                        }
                    }
                }

                controller.attach(this)
                loadUrl("file:///android_asset/call.html")
            }
        }
    )
}

@Composable
fun IntercomTab(
    doorId: String,
    peerBridgeState: PeerBridgeState,
    callsState: UiState<List<DoorCall>>,
    micGranted: Boolean,
    onRequestMicPermission: () -> Unit,
    onReconnectBridge: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dotColor = when (peerBridgeState.status) {
        "ready" -> TealBright
        "connected" -> EmeraldBright
        "ringing" -> AmberBright
        "error" -> CoralBright
        else -> AmberBright
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.intercom_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.intercom_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                Text(
                                    text = "PeerJS Audio Bridge",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = peerBridgeState.status.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Peer ID: doorbell-$doorId",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = peerBridgeState.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilledTonalButton(
                                onClick = onReconnectBridge,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("reconnect_bridge_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.intercom_reconnect))
                            }

                            if (!micGranted) {
                                FilledTonalButton(
                                    onClick = onRequestMicPermission,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("intercom_request_mic_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.HeadsetMic,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Enable Mic")
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.intercom_recent_calls),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            when (callsState) {
                is UiState.Loading -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }

                is UiState.Error -> {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Text(
                                text = callsState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                }

                is UiState.Success -> {
                    if (callsState.data.isEmpty()) {
                        item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Call,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(30.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.intercom_no_calls),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        items(callsState.data, key = { it.id }) { call ->
                            CallHistoryRow(call = call)
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun CallHistoryRow(call: DoorCall) {
    val icon = when (call.status.lowercase()) {
        DoorCall.STATUS_RINGING -> Icons.Filled.PhoneCallback
        DoorCall.STATUS_ANSWERED -> Icons.Filled.Call
        DoorCall.STATUS_DECLINED -> Icons.Filled.PhoneMissed
        else -> Icons.Filled.CallEnd
    }
    val tint = when (call.status.lowercase()) {
        DoorCall.STATUS_RINGING -> AmberBright
        DoorCall.STATUS_ANSWERED -> EmeraldBright
        DoorCall.STATUS_DECLINED -> CoralBright
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = call.visitorName.ifBlank { "Visitor" },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    ReasonBadge(reason = call.parsedReason)
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${call.status.replaceFirstChar { it.uppercase() }} • ${formatTimestamp(call.createdAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

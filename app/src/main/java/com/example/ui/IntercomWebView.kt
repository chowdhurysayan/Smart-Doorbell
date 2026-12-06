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
    private val pendingScripts = mutableListOf<String>()
    private var pendingAudioPermissionRequest: PermissionRequest? = null

    fun attach(view: WebView) {
        webView = view
    }

    fun markPageLoaded() {
        isPageLoaded = true
        val toRun = pendingScripts.toList()
        pendingScripts.clear()
        toRun.forEach { script ->
            webView?.evaluateJavascript(script, null)
        }
    }

    fun setPendingAudioPermissionRequest(request: PermissionRequest?) {
        pendingAudioPermissionRequest = request
    }

    fun resolvePendingAudioPermission(granted: Boolean) {
        val req = pendingAudioPermissionRequest ?: return
        pendingAudioPermissionRequest = null
        try {
            if (granted) {
                val audioResources = req.resources.filter {
                    it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                }.toTypedArray()
                if (audioResources.isNotEmpty()) {
                    req.grant(audioResources)
                } else {
                    req.deny()
                }
            } else {
                req.deny()
            }
        } catch (_: Exception) {
            // PermissionRequest may already have expired
        }
    }

    fun connectPeer(doorId: String) {
        val safeDoor = doorId.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "").ifEmpty { "front-door" }
        val quoted = JSONObject.quote(safeDoor)
        runJs("window.connectDoorbellPeer && window.connectDoorbellPeer($quoted);")
    }

    fun answerIncomingCall() {
        runJs("window.answerIncomingCall && window.answerIncomingCall();")
    }

    fun declineIncomingCall() {
        runJs("window.declineIncomingCall && window.declineIncomingCall();")
    }

    fun hangUpCall() {
        runJs("window.hangUpCall && window.hangUpCall();")
    }

    fun setMuted(muted: Boolean) {
        runJs("window.setMuted && window.setMuted($muted);")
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
        pendingAudioPermissionRequest = null
        pendingScripts.clear()
        isPageLoaded = false
        webView?.let { view ->
            view.stopLoading()
            view.removeJavascriptInterface("AndroidBridge")
            view.destroy()
        }
        webView = null
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PersistentPeerWebView(
    doorId: String,
    micGranted: Boolean,
    controller: IntercomWebViewController,
    onPeerStatus: (status: String, detail: String) -> Unit,
    onIncomingPeerCall: (peerId: String) -> Unit,
    onRequestMicPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val initialUrl = remember {
        val safeDoor = doorId.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "").ifEmpty { "front-door" }
        "file:///android_asset/call.html?doorId=${Uri.encode(safeDoor)}"
    }

    LaunchedEffect(doorId) {
        controller.connectPeer(doorId)
    }

    LaunchedEffect(micGranted) {
        if (micGranted) {
            controller.resolvePendingAudioPermission(granted = true)
        }
    }

    DisposableEffect(controller) {
        onDispose {
            controller.detachAndDestroy()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false

                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onPeerStatus(status: String, detail: String) {
                            mainHandler.post {
                                onPeerStatus(status, detail)
                            }
                        }

                        @JavascriptInterface
                        fun onIncomingPeerCall(peerId: String) {
                            mainHandler.post {
                                onIncomingPeerCall(peerId)
                            }
                        }
                    },
                    "AndroidBridge"
                )

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        controller.markPageLoaded()
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onPermissionRequest(request: PermissionRequest) {
                        mainHandler.post {
                            val wantsAudio = request.resources.contains(
                                PermissionRequest.RESOURCE_AUDIO_CAPTURE
                            )
                            if (!wantsAudio) {
                                request.deny()
                                return@post
                            }
                            val hasMic = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) {
                                request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                            } else {
                                controller.setPendingAudioPermissionRequest(request)
                                onRequestMicPermission()
                            }
                        }
                    }
                }

                controller.attach(this)
                loadUrl(initialUrl)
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

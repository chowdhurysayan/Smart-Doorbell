package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DoorbellSettings
import com.example.ui.theme.MonoFontFamily
import com.example.util.QrCodeGenerator
import com.example.util.WebVisitorPageTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupQrTab(
    settings: DoorbellSettings,
    isDoorSynced: Boolean,
    doorSyncError: String?,
    backgroundAlertsEnabled: Boolean,
    onToggleBackgroundAlerts: (Boolean) -> Unit,
    onSaveSettings: (baseUrl: String, doorId: String) -> Unit,
    onFeedbackMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var baseUrlInput by rememberSaveable { mutableStateOf(settings.baseUrl) }
    var doorIdInput by rememberSaveable { mutableStateOf(settings.doorId) }
    var showSharePrintSheet by remember { mutableStateOf(false) }

    LaunchedEffect(settings.baseUrl, settings.doorId) {
        baseUrlInput = settings.baseUrl
        doorIdInput = settings.doorId
    }

    val liveEncodedUrl = remember(baseUrlInput, doorIdInput) {
        DoorbellSettings.buildDoorbellUrl(baseUrlInput, doorIdInput)
    }
    val liveDoorId = remember(doorIdInput) {
        doorIdInput.trim().ifEmpty { DoorbellSettings.DEFAULT_DOOR_ID }
    }
    val livePeerId = remember(liveDoorId) { "doorbell-$liveDoorId" }

    val qrBitmap = remember(liveEncodedUrl) {
        QrCodeGenerator.generateQrBitmap(liveEncodedUrl, sizePx = 760)
    }

    val isUrlValid = remember(baseUrlInput) { DoorbellSettings.isValidBaseUrl(baseUrlInput) }
    val isDoorValid = remember(doorIdInput) { DoorbellSettings.isValidDoorId(doorIdInput) }
    val hasUnsavedChanges = baseUrlInput.trim() != settings.baseUrl || doorIdInput.trim() != settings.doorId

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Header & Sync Status Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.setup_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.setup_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isDoorSynced) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isDoorSynced) Icons.Filled.CheckCircle else Icons.Filled.Sync,
                            contentDescription = null,
                            tint = if (isDoorSynced) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isDoorSynced) {
                                stringResource(R.string.door_status_connected)
                            } else {
                                stringResource(R.string.door_status_syncing)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isDoorSynced) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            }
                        )
                    }
                }
            }

            if (doorSyncError != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Text(
                        text = doorSyncError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            // Configuration Card (DataStore)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    OutlinedTextField(
                        value = baseUrlInput,
                        onValueChange = { baseUrlInput = it },
                        label = { Text(stringResource(R.string.label_base_url)) },
                        placeholder = { Text(stringResource(R.string.placeholder_base_url)) },
                        leadingIcon = {
                            Icon(Icons.Filled.Link, contentDescription = null)
                        },
                        isError = baseUrlInput.isNotBlank() && !isUrlValid,
                        supportingText = if (baseUrlInput.isNotBlank() && !isUrlValid) {
                            { Text(stringResource(R.string.qr_invalid_url)) }
                        } else null,
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("base_url_input")
                    )

                    OutlinedTextField(
                        value = doorIdInput,
                        onValueChange = { doorIdInput = it },
                        label = { Text(stringResource(R.string.label_door_id)) },
                        placeholder = { Text(stringResource(R.string.placeholder_door_id)) },
                        leadingIcon = {
                            Icon(Icons.Filled.MeetingRoom, contentDescription = null)
                        },
                        isError = doorIdInput.isNotBlank() && !isDoorValid,
                        supportingText = {
                            Text(
                                text = if (doorIdInput.isNotBlank() && !isDoorValid) {
                                    stringResource(R.string.qr_invalid_door_id)
                                } else {
                                    stringResource(R.string.helper_door_id)
                                }
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("door_id_input")
                    )

                    Button(
                        onClick = { onSaveSettings(baseUrlInput, doorIdInput) },
                        enabled = isUrlValid && isDoorValid && hasUnsavedChanges,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("save_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Save,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (hasUnsavedChanges) {
                                stringResource(R.string.action_save_settings)
                            } else {
                                stringResource(R.string.qr_settings_saved)
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            // Architectural QR Plaque Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp,
                shadowElevation = 4.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                            Text(
                                text = stringResource(R.string.qr_scan_prompt),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = liveDoorId,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // High-contrast scannable white plate
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.78f)
                            .aspectRatio(1f),
                        shape = RoundedCornerShape(20.dp),
                        color = Color.White,
                        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        shadowElevation = 2.dp
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = "Doorbell QR code for $liveDoorId",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("qr_code_image")
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.QrCode2,
                                    contentDescription = null,
                                    tint = Color.DarkGray,
                                    modifier = Modifier.size(64.dp)
                                )
                            }
                        }
                    }

                    // Encoded URL & Peer ID technical metadata block
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.qr_encoded_url_label),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = liveEncodedUrl,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(liveEncodedUrl))
                                        onFeedbackMessage("Doorbell URL copied")
                                    },
                                    modifier = Modifier.testTag("copy_url_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ContentCopy,
                                        contentDescription = "Copy doorbell URL",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.qr_peer_id_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = livePeerId,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    // Primary QR Export Actions: Share / Print QR + Save to Gallery
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { showSharePrintSheet = true },
                            enabled = qrBitmap != null,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("share_print_qr_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_share_print_qr),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                val bmp = qrBitmap ?: return@OutlinedButton
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        val signBmp = QrCodeGenerator.createPrintableQrSignBitmap(
                                            qrBitmap = bmp,
                                            doorId = liveDoorId,
                                            encodedUrl = liveEncodedUrl
                                        )
                                        QrCodeGenerator.saveQrToGallery(context, signBmp, liveDoorId)
                                    }
                                    result.fold(
                                        onSuccess = {
                                            onFeedbackMessage(context.getString(R.string.qr_saved_to_gallery))
                                        },
                                        onFailure = {
                                            onFeedbackMessage(context.getString(R.string.qr_save_failed))
                                        }
                                    )
                                }
                            },
                            enabled = qrBitmap != null,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("save_gallery_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_save_gallery),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // GitHub Pages Website Sync Card
            val webConfig = remember(context) {
                runCatching { WebVisitorPageTemplate.readCurrentConfig(context) }.getOrNull()
            }
            if (webConfig != null) {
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
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Code,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "GitHub Pages Website Sync",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Text(
                            text = "Your visitor webpage must connect to this app's Firestore database so messages and pre-pickup call hangup sync in real time.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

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
                                    text = "Project: ${webConfig.projectId}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Database: ${webConfig.databaseId}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val snippet = WebVisitorPageTemplate.buildFirebaseSnippet(context)
                                    clipboard.setText(AnnotatedString(snippet))
                                    onFeedbackMessage("Firebase Web config copied")
                                },
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("copy_firebase_config_button")
                            ) {
                                Text("Copy Config", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }

                            FilledTonalButton(
                                onClick = {
                                    val html = WebVisitorPageTemplate.buildCompleteIndexHtml(context, liveDoorId)
                                    clipboard.setText(AnnotatedString(html))
                                    onFeedbackMessage("Complete index.html copied for GitHub Pages")
                                },
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("copy_index_html_button")
                            ) {
                                Text("Copy index.html", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            // Background Alerts Listener Toggle Card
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.background_alerts_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Text(
                        text = stringResource(R.string.background_alerts_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(
                                        if (backgroundAlertsEnabled) {
                                            R.string.background_alerts_status_on
                                        } else {
                                            R.string.background_alerts_status_off
                                        }
                                    ),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                    color = if (backgroundAlertsEnabled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Switch(
                                checked = backgroundAlertsEnabled,
                                onCheckedChange = onToggleBackgroundAlerts,
                                modifier = Modifier.testTag("background_alerts_switch")
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.background_alerts_battery_tip),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (showSharePrintSheet && qrBitmap != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSharePrintSheet = false },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.action_share_print_qr),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 4.dp)
                )

                Surface(
                    onClick = {
                        showSharePrintSheet = false
                        scope.launch {
                            val signBmp = withContext(Dispatchers.Default) {
                                QrCodeGenerator.createPrintableQrSignBitmap(
                                    qrBitmap = qrBitmap,
                                    doorId = liveDoorId,
                                    encodedUrl = liveEncodedUrl
                                )
                            }
                            QrCodeGenerator.shareQrCode(
                                context = context,
                                bitmap = signBmp,
                                doorId = liveDoorId,
                                encodedUrl = liveEncodedUrl,
                                chooserTitle = context.getString(R.string.qr_share_chooser)
                            ).onFailure {
                                onFeedbackMessage("Could not share QR code")
                            }
                        }
                    },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.testTag("sheet_share_qr_option")
                ) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.action_share_qr_image)) },
                        supportingContent = { Text("Send printable QR card via Messages, Email, or Drive") },
                        leadingContent = {
                            Icon(Icons.Filled.Share, contentDescription = null)
                        }
                    )
                }

                Surface(
                    onClick = {
                        showSharePrintSheet = false
                        scope.launch {
                            val signBmp = withContext(Dispatchers.Default) {
                                QrCodeGenerator.createPrintableQrSignBitmap(
                                    qrBitmap = qrBitmap,
                                    doorId = liveDoorId,
                                    encodedUrl = liveEncodedUrl
                                )
                            }
                            QrCodeGenerator.printQrSign(
                                context = context,
                                bitmap = signBmp,
                                doorId = liveDoorId
                            ).onFailure {
                                onFeedbackMessage("Could not open print dialog")
                            }
                        }
                    },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.testTag("sheet_print_qr_option")
                ) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.action_print_qr_sign)) },
                        supportingContent = { Text("Print a formatted front-door QR plaque PDF") },
                        leadingContent = {
                            Icon(Icons.Filled.Print, contentDescription = null)
                        }
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

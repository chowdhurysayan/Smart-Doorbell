package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.DoorCall
import com.example.data.DoorMessage
import com.example.data.DoorbellRepository
import com.example.data.DoorbellSettings
import com.example.data.PeerBridgeState
import com.example.data.SettingsDataStore
import com.example.data.UiState
import com.example.data.VisitorReason
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class DoorbellViewModel(
    private val repository: DoorbellRepository,
    private val settingsDataStore: SettingsDataStore,
    private val currentUserId: String,
    private val ownerDisplayName: String,
    private val onNotifyVisitorMessage: (doorId: String, message: DoorMessage) -> Unit,
    private val onNotifyIncomingCall: (doorId: String, call: DoorCall) -> Unit
) : ViewModel() {

    val settings: StateFlow<DoorbellSettings> = settingsDataStore.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = DoorbellSettings()
        )

    val backgroundAlertsEnabled: StateFlow<Boolean> = settingsDataStore.backgroundAlertsEnabledFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = true
        )

    private val _isViewingMessagesTab = MutableStateFlow(false)

    private val _doorSyncError = MutableStateFlow<String?>(null)
    val doorSyncError: StateFlow<String?> = _doorSyncError.asStateFlow()

    private val _isDoorSynced = MutableStateFlow(false)
    val isDoorSynced: StateFlow<Boolean> = _isDoorSynced.asStateFlow()

    private val _peerBridgeState = MutableStateFlow(PeerBridgeState())
    val peerBridgeState: StateFlow<PeerBridgeState> = _peerBridgeState.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _isSendingReply = MutableStateFlow(false)
    val isSendingReply: StateFlow<Boolean> = _isSendingReply.asStateFlow()

    private val _transientMessage = MutableStateFlow<String?>(null)
    val transientMessage: StateFlow<String?> = _transientMessage.asStateFlow()

    private val seenMessageIdsByDoor = mutableMapOf<String, MutableSet<String>>()
    private val seenRingingCallIdsByDoor = mutableMapOf<String, MutableSet<String>>()
    private val activeFirestoreCallIdsByDoor = mutableMapOf<String, MutableSet<String>>()
    private val recentPeerMessageFingerprints = mutableMapOf<String, Long>()

    private val _remoteCallEndedSignal = MutableStateFlow(0)
    val remoteCallEndedSignal: StateFlow<Int> = _remoteCallEndedSignal.asStateFlow()

    private val _readyDoorId = MutableStateFlow<String?>(null)
    private val _retryTrigger = MutableStateFlow(0)

    private val syncedDoorTrigger = kotlinx.coroutines.flow.combine(
        _readyDoorId,
        _retryTrigger
    ) { readyDoor, trigger -> readyDoor to trigger }

    val messagesState: StateFlow<UiState<List<DoorMessage>>> = syncedDoorTrigger
        .flatMapLatest { (doorId, _) ->
            if (doorId.isNullOrBlank()) {
                val syncErr = _doorSyncError.value
                kotlinx.coroutines.flow.flowOf(
                    if (syncErr != null) UiState.Error(syncErr) else UiState.Loading
                )
            } else {
                repository.observeMessages(doorId, currentUserId)
                    .onEach { messages ->
                        handleIncomingMessageNotifications(doorId, messages)
                    }
                    .map<List<DoorMessage>, UiState<List<DoorMessage>>> { UiState.Success(it) }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        Log.w(TAG, "Error observing messages for $doorId", rootError)
                        emit(UiState.Error(rootError.localizedMessage ?: "Failed to load visitor messages"))
                    }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    private val readMessageIdsForCurrentDoor: StateFlow<Set<String>> = settings
        .map { it.doorId }
        .distinctUntilChanged()
        .flatMapLatest { doorId -> settingsDataStore.readMessageIdsFlow(doorId) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = emptySet()
        )

    val unreadVisitorMessageCount: StateFlow<Int> = kotlinx.coroutines.flow.combine(
        messagesState,
        readMessageIdsForCurrentDoor,
        _isViewingMessagesTab
    ) { state, readIds, viewingMessages ->
        if (viewingMessages) {
            0
        } else {
            val list = (state as? UiState.Success)?.data.orEmpty()
            list.count { msg -> !msg.isFromOwner && msg.id.isNotBlank() && msg.id !in readIds }
        }
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = 0
        )

    val callsState: StateFlow<UiState<List<DoorCall>>> = syncedDoorTrigger
        .flatMapLatest { (doorId, _) ->
            if (doorId.isNullOrBlank()) {
                val syncErr = _doorSyncError.value
                kotlinx.coroutines.flow.flowOf(
                    if (syncErr != null) UiState.Error(syncErr) else UiState.Loading
                )
            } else {
                repository.observeCalls(doorId, currentUserId)
                    .onEach { calls ->
                        handleIncomingCallNotifications(doorId, calls)
                    }
                    .map<List<DoorCall>, UiState<List<DoorCall>>> { UiState.Success(it) }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        val rootError = firestoreError ?: error
                        Log.w(TAG, "Error observing calls for $doorId", rootError)
                        emit(UiState.Error(rootError.localizedMessage ?: "Failed to monitor doorbell calls"))
                    }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    private val _peerIncomingCall = MutableStateFlow<DoorCall?>(null)
    private val _peerConnectedCall = MutableStateFlow<DoorCall?>(null)

    val activeRingingCall: StateFlow<DoorCall?> = kotlinx.coroutines.flow.combine(
        callsState,
        _peerIncomingCall
    ) { state, peerRinging ->
        val firestoreRinging = (state as? UiState.Success)?.data?.firstOrNull {
            it.status.equals(DoorCall.STATUS_RINGING, ignoreCase = true)
        }
        firestoreRinging ?: peerRinging
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null
        )

    val activeConnectedCall: StateFlow<DoorCall?> = kotlinx.coroutines.flow.combine(
        callsState,
        _peerConnectedCall
    ) { state, peerConnected ->
        val firestoreConnected = (state as? UiState.Success)?.data?.firstOrNull {
            it.status.equals(DoorCall.STATUS_ANSWERED, ignoreCase = true)
        }
        firestoreConnected ?: peerConnected
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null
        )

    init {
        viewModelScope.launch {
            settings.collect { current ->
                registerDoorStation(current.doorId, current.baseUrl)
            }
        }
    }

    fun retryFirestoreSync() {
        val current = settings.value
        viewModelScope.launch {
            registerDoorStation(current.doorId, current.baseUrl)
            _retryTrigger.value += 1
        }
    }

    private suspend fun registerDoorStation(doorId: String, baseUrl: String) {
        if (!DoorbellSettings.isValidDoorId(doorId)) return
        _isDoorSynced.value = false
        val result = repository.ensureDoorRegistered(doorId, baseUrl)
        result.fold(
            onSuccess = {
                _isDoorSynced.value = true
                _doorSyncError.value = null
                _readyDoorId.value = doorId
                _retryTrigger.value += 1
            },
            onFailure = { error ->
                _isDoorSynced.value = false
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                _doorSyncError.value = if (firestoreError?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    "Door ID \"$doorId\" belongs to another account. Pick a unique Door ID in Setup."
                } else {
                    error.localizedMessage ?: "Unable to sync door station"
                }
                _readyDoorId.value = null
                _retryTrigger.value += 1
            }
        )
    }

    private fun handleIncomingMessageNotifications(doorId: String, messages: List<DoorMessage>) {
        val seen = seenMessageIdsByDoor[doorId]
        if (seen == null) {
            seenMessageIdsByDoor[doorId] = messages.map { it.id }.toMutableSet()
            return
        }
        val newVisitorMessages = messages.filter { msg ->
            msg.id.isNotBlank() && !msg.isFromOwner && seen.add(msg.id)
        }
        messages.forEach { if (it.id.isNotBlank()) seen.add(it.id) }
        if (_isViewingMessagesTab.value) {
            markAllMessagesRead()
            return
        }
        newVisitorMessages.forEach { msg ->
            onNotifyVisitorMessage(doorId, msg)
        }
    }

    fun setMessagesTabVisible(visible: Boolean) {
        _isViewingMessagesTab.value = visible
        if (visible) {
            markAllMessagesRead()
        }
    }

    fun markAllMessagesRead() {
        val doorId = settings.value.doorId
        val ids = (messagesState.value as? UiState.Success)?.data
            ?.map { it.id }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        if (ids.isEmpty()) return
        val alreadyRead = readMessageIdsForCurrentDoor.value
        val unreadIds = ids.filter { it !in alreadyRead }
        if (unreadIds.isEmpty()) return
        viewModelScope.launch {
            settingsDataStore.markMessagesRead(doorId, unreadIds)
        }
    }

    fun setBackgroundAlertsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setBackgroundAlertsEnabled(enabled)
        }
    }

    private fun handleIncomingCallNotifications(doorId: String, calls: List<DoorCall>) {
        val seen = seenRingingCallIdsByDoor[doorId]
        val ringingCalls = calls.filter {
            it.status.equals(DoorCall.STATUS_RINGING, ignoreCase = true) && it.id.isNotBlank()
        }
        val currentActiveIds = calls
            .filter {
                it.id.isNotBlank() && (
                    it.status.equals(DoorCall.STATUS_RINGING, ignoreCase = true) ||
                        it.status.equals(DoorCall.STATUS_ANSWERED, ignoreCase = true)
                    )
            }
            .map { it.id }
            .toSet()

        val previouslyActive = activeFirestoreCallIdsByDoor[doorId]
        if (previouslyActive != null && previouslyActive.isNotEmpty() && currentActiveIds.isEmpty()) {
            // Remote webpage ended or declined the active call in Firestore; cut local PeerJS call immediately
            if (_peerIncomingCall.value != null || _peerConnectedCall.value != null) {
                _peerIncomingCall.value = null
                _peerConnectedCall.value = null
                _isMuted.value = false
                _remoteCallEndedSignal.value += 1
            }
        }
        activeFirestoreCallIdsByDoor[doorId] = currentActiveIds.toMutableSet()

        if (seen == null) {
            val initialSet = ringingCalls.map { it.id }.toMutableSet()
            seenRingingCallIdsByDoor[doorId] = initialSet
            ringingCalls.firstOrNull()?.let { onNotifyIncomingCall(doorId, it) }
            return
        }
        val newCalls = ringingCalls.filter { seen.add(it.id) }
        newCalls.forEach { call ->
            onNotifyIncomingCall(doorId, call)
        }
    }

    fun saveSettings(baseUrl: String, doorId: String) {
        val cleanUrl = baseUrl.trim()
        val cleanDoorId = doorId.trim()
        if (!DoorbellSettings.isValidBaseUrl(cleanUrl)) {
            _transientMessage.value = "Enter a valid http:// or https:// Base URL"
            return
        }
        if (!DoorbellSettings.isValidDoorId(cleanDoorId)) {
            _transientMessage.value = "Door ID may only contain letters, numbers, dashes, or underscores"
            return
        }
        viewModelScope.launch {
            settingsDataStore.saveSettings(cleanUrl, cleanDoorId)
            _transientMessage.value = "Doorbell settings saved for $cleanDoorId"
        }
    }

    fun sendOwnerReply(messageText: String, onSuccess: () -> Unit = {}) {
        val trimmed = messageText.trim()
        if (trimmed.isEmpty() || _isSendingReply.value) return
        val doorId = settings.value.doorId
        val latestVisitorSessionId = (messagesState.value as? UiState.Success)?.data
            ?.lastOrNull { !it.isFromOwner && !it.sessionId.isNullOrBlank() }
            ?.sessionId
        viewModelScope.launch {
            _isSendingReply.value = true
            val result = repository.sendOwnerReply(
                doorId = doorId,
                messageText = trimmed,
                ownerDisplayName = ownerDisplayName,
                reason = VisitorReason.OTHER,
                sessionId = latestVisitorSessionId
            )
            _isSendingReply.value = false
            result.fold(
                onSuccess = {
                    onSuccess()
                },
                onFailure = { error ->
                    _transientMessage.value = error.localizedMessage ?: "Failed to send reply"
                }
            )
        }
    }

    fun deleteMessage(messageId: String) {
        val doorId = settings.value.doorId
        viewModelScope.launch {
            repository.deleteMessage(doorId, messageId).onFailure { error ->
                _transientMessage.value = error.localizedMessage ?: "Failed to delete message"
            }
        }
    }

    fun answerCall(call: DoorCall) {
        val doorId = settings.value.doorId
        _isMuted.value = false
        _peerIncomingCall.value = null
        val targetIds = resolveActiveCallIds(call, includeAnswered = false)
        if (targetIds.isEmpty()) {
            _peerConnectedCall.value = call.copy(status = DoorCall.STATUS_ANSWERED)
            return
        }
        viewModelScope.launch {
            targetIds.forEach { callId ->
                repository.updateCallStatus(doorId, callId, DoorCall.STATUS_ANSWERED)
                    .onFailure { error ->
                        _transientMessage.value = error.localizedMessage ?: "Could not answer call"
                    }
            }
        }
    }

    fun declineCall(call: DoorCall) {
        val doorId = settings.value.doorId
        _isMuted.value = false
        _peerIncomingCall.value = null
        _peerConnectedCall.value = null
        val targetIds = resolveActiveCallIds(call, includeAnswered = true)
        if (targetIds.isEmpty()) return
        viewModelScope.launch {
            targetIds.forEach { callId ->
                repository.updateCallStatus(doorId, callId, DoorCall.STATUS_DECLINED)
                    .onFailure { error ->
                        _transientMessage.value = error.localizedMessage ?: "Could not decline call"
                    }
            }
        }
    }

    fun endCall(call: DoorCall) {
        val doorId = settings.value.doorId
        _isMuted.value = false
        _peerIncomingCall.value = null
        _peerConnectedCall.value = null
        val targetIds = resolveActiveCallIds(call, includeAnswered = true)
        if (targetIds.isEmpty()) return
        viewModelScope.launch {
            targetIds.forEach { callId ->
                repository.updateCallStatus(doorId, callId, DoorCall.STATUS_ENDED)
                    .onFailure { error ->
                        _transientMessage.value = error.localizedMessage ?: "Could not end call"
                    }
            }
        }
    }

    private fun resolveActiveCallIds(call: DoorCall, includeAnswered: Boolean): Set<String> {
        val ids = linkedSetOf<String>()
        if (call.id.isNotBlank()) {
            ids.add(call.id)
        }
        val firestoreCalls = (callsState.value as? UiState.Success)?.data.orEmpty()
        firestoreCalls.forEach { doc ->
            if (doc.id.isNotBlank()) {
                val isRinging = doc.status.equals(DoorCall.STATUS_RINGING, ignoreCase = true)
                val isAnswered = includeAnswered && doc.status.equals(DoorCall.STATUS_ANSWERED, ignoreCase = true)
                if (isRinging || isAnswered) {
                    ids.add(doc.id)
                }
            }
        }
        return ids
    }

    fun toggleMute(): Boolean {
        val next = !_isMuted.value
        _isMuted.value = next
        return next
    }

    fun onWebViewStatusChanged(status: String) {
        val normalized = status.trim().ifEmpty { "connecting" }
        val detailText = when (normalized.lowercase()) {
            "ready" -> "Listening on doorbell-${settings.value.doorId}"
            "connecting" -> "Connecting PeerJS bridge…"
            "ringing" -> "Incoming visitor audio call"
            "connected" -> "Two-way audio connected"
            "ended" -> "Call ended. Listening on doorbell-${settings.value.doorId}"
            else -> normalized
        }
        _peerBridgeState.value = _peerBridgeState.value.copy(
            status = normalized,
            detail = detailText
        )
        if (normalized.equals("ended", ignoreCase = true)) {
            _peerIncomingCall.value = null
            _peerConnectedCall.value = null
        }
    }

    fun onWebViewIncomingCall(visitorName: String, reason: String) {
        val cleanName = visitorName.trim().ifBlank { "Visitor" }
        val cleanReason = reason.trim().ifBlank { VisitorReason.OTHER.label }
        val peerCall = DoorCall(
            id = "",
            visitorName = cleanName,
            reason = cleanReason,
            status = DoorCall.STATUS_RINGING
        )
        _peerIncomingCall.value = peerCall
        _peerBridgeState.value = _peerBridgeState.value.copy(
            status = "ringing",
            detail = "Incoming call from $cleanName ($cleanReason)"
        )
        onNotifyIncomingCall(settings.value.doorId, peerCall)
    }

    fun onWebViewIncomingMessage(visitorName: String, reason: String, text: String) {
        val cleanText = text.trim().take(1000)
        if (cleanText.isEmpty()) return
        val cleanName = visitorName.trim().ifBlank { "Visitor" }.take(80)
        val cleanReason = reason.trim().ifBlank { VisitorReason.OTHER.label }.take(64)
        val doorId = settings.value.doorId

        val now = System.currentTimeMillis()
        recentPeerMessageFingerprints.entries.removeAll { now - it.value > PEER_MSG_DEDUPE_WINDOW_MS }
        val fingerprint = "$doorId|$cleanName|$cleanText"
        if (recentPeerMessageFingerprints.containsKey(fingerprint)) return

        // Avoid duplicating if the website also wrote the identical message to Firestore seconds ago
        val recentFirestoreMatch = (messagesState.value as? UiState.Success)?.data?.any { msg ->
            !msg.isFromOwner &&
                msg.text.trim() == cleanText &&
                msg.visitorName.equals(cleanName, ignoreCase = true) &&
                (msg.createdAt == null || (now - msg.createdAt.toDate().time) < PEER_MSG_DEDUPE_WINDOW_MS)
        } == true
        if (recentFirestoreMatch) return

        recentPeerMessageFingerprints[fingerprint] = now

        viewModelScope.launch {
            val result = repository.saveVisitorMessage(
                doorId = doorId,
                visitorName = cleanName,
                reason = cleanReason,
                text = cleanText
            )
            if (result.isFailure) {
                // Ensure the resident still gets an immediate local alert even if offline
                onNotifyVisitorMessage(
                    doorId,
                    DoorMessage(
                        id = "peer_$now",
                        visitorName = cleanName,
                        reason = cleanReason,
                        text = cleanText,
                        sender = "visitor"
                    )
                )
            }
        }
    }

    fun showMessage(message: String) {
        _transientMessage.value = message
    }

    fun clearTransientMessage() {
        _transientMessage.value = null
    }

    private companion object {
        const val TAG = "DoorbellVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
        const val PEER_MSG_DEDUPE_WINDOW_MS = 10_000L
    }
}

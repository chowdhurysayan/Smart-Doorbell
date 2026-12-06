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

    private val activeDoorFlow = settings
        .map { it.doorId }
        .distinctUntilChanged()

    val messagesState: StateFlow<UiState<List<DoorMessage>>> = activeDoorFlow
        .flatMapLatest { doorId ->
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
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val callsState: StateFlow<UiState<List<DoorCall>>> = activeDoorFlow
        .flatMapLatest { doorId ->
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
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val activeRingingCall: StateFlow<DoorCall?> = callsState
        .map { state ->
            (state as? UiState.Success)?.data?.firstOrNull {
                it.status.equals(DoorCall.STATUS_RINGING, ignoreCase = true)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null
        )

    val activeConnectedCall: StateFlow<DoorCall?> = callsState
        .map { state ->
            (state as? UiState.Success)?.data?.firstOrNull {
                it.status.equals(DoorCall.STATUS_ANSWERED, ignoreCase = true)
            }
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

    private suspend fun registerDoorStation(doorId: String, baseUrl: String) {
        if (!DoorbellSettings.isValidDoorId(doorId)) return
        _isDoorSynced.value = false
        val result = repository.ensureDoorRegistered(doorId, baseUrl)
        result.fold(
            onSuccess = {
                _isDoorSynced.value = true
                _doorSyncError.value = null
            },
            onFailure = { error ->
                _isDoorSynced.value = false
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                _doorSyncError.value = if (firestoreError?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    "Door ID \"$doorId\" belongs to another account. Pick a unique Door ID."
                } else {
                    error.localizedMessage ?: "Unable to sync door station"
                }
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
        // Track owner messages too so they never duplicate
        messages.forEach { if (it.id.isNotBlank()) seen.add(it.id) }
        newVisitorMessages.forEach { msg ->
            onNotifyVisitorMessage(doorId, msg)
        }
    }

    private fun handleIncomingCallNotifications(doorId: String, calls: List<DoorCall>) {
        val seen = seenRingingCallIdsByDoor[doorId]
        val ringingCalls = calls.filter {
            it.status.equals(DoorCall.STATUS_RINGING, ignoreCase = true) && it.id.isNotBlank()
        }
        if (seen == null) {
            // On initial load, notify immediately if a call is actively ringing right now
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
        viewModelScope.launch {
            _isSendingReply.value = true
            val result = repository.sendOwnerReply(
                doorId = doorId,
                messageText = trimmed,
                ownerDisplayName = ownerDisplayName,
                reason = VisitorReason.OTHER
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
        viewModelScope.launch {
            repository.updateCallStatus(doorId, call.id, DoorCall.STATUS_ANSWERED)
                .onFailure { error ->
                    _transientMessage.value = error.localizedMessage ?: "Could not answer call"
                }
        }
    }

    fun declineCall(call: DoorCall) {
        val doorId = settings.value.doorId
        _isMuted.value = false
        viewModelScope.launch {
            repository.updateCallStatus(doorId, call.id, DoorCall.STATUS_DECLINED)
                .onFailure { error ->
                    _transientMessage.value = error.localizedMessage ?: "Could not decline call"
                }
        }
    }

    fun endCall(call: DoorCall) {
        val doorId = settings.value.doorId
        _isMuted.value = false
        viewModelScope.launch {
            repository.updateCallStatus(doorId, call.id, DoorCall.STATUS_ENDED)
                .onFailure { error ->
                    _transientMessage.value = error.localizedMessage ?: "Could not end call"
                }
        }
    }

    fun toggleMute(): Boolean {
        val next = !_isMuted.value
        _isMuted.value = next
        return next
    }

    fun onPeerStatusChanged(status: String, detail: String) {
        _peerBridgeState.value = _peerBridgeState.value.copy(
            status = status,
            detail = detail
        )
    }

    fun onIncomingPeerCall(peerId: String) {
        _peerBridgeState.value = _peerBridgeState.value.copy(
            status = "ringing",
            incomingPeerId = peerId
        )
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
    }
}

package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.net.URI

enum class VisitorReason(val label: String) {
    DELIVERY("Delivery"),
    GUEST("Guest"),
    SERVICE("Service"),
    OTHER("Other");

    companion object {
        fun fromRaw(raw: String?): VisitorReason {
            return entries.firstOrNull { it.label.equals(raw?.trim(), ignoreCase = true) } ?: OTHER
        }
    }
}

@Keep
@IgnoreExtraProperties
data class Door(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val doorId: String = "",
    val label: String = "",
    val baseUrl: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DoorMessage(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val visitorName: String = "",
    val reason: String = VisitorReason.OTHER.label,
    val message: String = "",
    val sender: String = "visitor",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    @get:Exclude
    val isFromOwner: Boolean
        get() = sender.equals("owner", ignoreCase = true)

    @get:Exclude
    val parsedReason: VisitorReason
        get() = VisitorReason.fromRaw(reason)
}

@Keep
@IgnoreExtraProperties
data class DoorCall(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val visitorName: String = "",
    val reason: String = VisitorReason.OTHER.label,
    val status: String = STATUS_RINGING,
    val peerId: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    @get:Exclude
    val parsedReason: VisitorReason
        get() = VisitorReason.fromRaw(reason)

    companion object {
        const val STATUS_RINGING = "ringing"
        const val STATUS_ANSWERED = "answered"
        const val STATUS_DECLINED = "declined"
        const val STATUS_ENDED = "ended"
    }
}

data class DoorbellSettings(
    val baseUrl: String = DEFAULT_BASE_URL,
    val doorId: String = DEFAULT_DOOR_ID
) {
    val encodedQrUrl: String
        get() = buildDoorbellUrl(baseUrl, doorId)

    val peerId: String
        get() = "doorbell-$doorId"

    companion object {
        const val DEFAULT_BASE_URL = "https://username.github.io/smart-doorbell/"
        const val DEFAULT_DOOR_ID = "front-door"
        private val DOOR_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{1,64}$")

        fun isValidDoorId(doorId: String): Boolean = DOOR_ID_REGEX.matches(doorId.trim())

        fun isValidBaseUrl(url: String): Boolean {
            val trimmed = url.trim()
            if (trimmed.isEmpty() || trimmed.length > 300) return false
            return try {
                val uri = URI(trimmed)
                val scheme = uri.scheme?.lowercase()
                (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
            } catch (_: Exception) {
                false
            }
        }

        fun buildDoorbellUrl(baseUrl: String, doorId: String): String {
            val cleanBase = baseUrl.trim().ifEmpty { DEFAULT_BASE_URL }
            val cleanDoor = doorId.trim().ifEmpty { DEFAULT_DOOR_ID }
            val separator = if (cleanBase.contains("?")) "&" else "?"
            return "${cleanBase}${separator}door=${cleanDoor}"
        }
    }
}

data class PeerBridgeState(
    val status: String = "connecting",
    val detail: String = "Initializing PeerJS bridge…",
    val incomingPeerId: String? = null
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

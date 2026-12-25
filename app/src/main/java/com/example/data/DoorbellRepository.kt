package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class DoorbellRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    suspend fun ensureDoorRegistered(doorId: String, baseUrl: String?): Result<Unit> {
        val cleanDoorId = doorId.trim()
        val path = "doors/$cleanDoorId"
        return try {
            val uid = requireUserId()
            require(DoorbellSettings.isValidDoorId(cleanDoorId)) {
                "Invalid Door ID format."
            }
            val cleanBaseUrl = baseUrl?.trim()?.takeIf { it.isNotEmpty() && it.length <= 300 }
            val doorRef = db.collection("doors").document(cleanDoorId)

            val existingDoc = try {
                doorRef.get().await()
            } catch (e: FirebaseFirestoreException) {
                if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    // Document may already exist under another resident's ownership; try creating
                    // only if absent, otherwise surface the clear ownership error.
                    null
                } else {
                    throw e
                }
            }

            if (existingDoc != null && existingDoc.exists()) {
                val updates = mutableMapOf<String, Any>(
                    "label" to formatDoorLabel(cleanDoorId),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (cleanBaseUrl != null) {
                    updates["baseUrl"] = cleanBaseUrl
                }
                doorRef.update(updates).await()
            } else {
                val createPayload = mutableMapOf<String, Any>(
                    "ownerId" to uid,
                    "doorId" to cleanDoorId,
                    "label" to formatDoorLabel(cleanDoorId),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (cleanBaseUrl != null) {
                    createPayload["baseUrl"] = cleanBaseUrl
                }
                doorRef.set(createPayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeMessages(doorId: String, ownerId: String): Flow<List<DoorMessage>> = flow {
        val cleanDoorId = doorId.trim()
        require(ownerId.isNotBlank()) { "Authenticated user ID required." }
        require(DoorbellSettings.isValidDoorId(cleanDoorId)) { "Invalid Door ID." }
        val path = "doors/$cleanDoorId/messages"

        emitAll(
            db.collection("doors")
                .document(cleanDoorId)
                .collection("messages")
                .snapshots()
                .map { snapshot ->
                    val parsedWithMeta = snapshot.documents.map { doc ->
                        val unresolvedServerTs =
                            doc.get("createdAt", DocumentSnapshot.ServerTimestampBehavior.NONE) == null &&
                                doc.get("timestamp", DocumentSnapshot.ServerTimestampBehavior.NONE) == null
                        val isPending = doc.metadata.hasPendingWrites() && unresolvedServerTs
                        Triple(parseDoorMessage(doc), isPending, doc.id)
                    }
                    val maxConfirmedMillis = parsedWithMeta
                        .filter { !it.second }
                        .mapNotNull { it.first.createdAt?.toEpochMillis() }
                        .maxOrNull() ?: 0L

                    parsedWithMeta
                        .sortedWith(
                            compareBy<Triple<DoorMessage, Boolean, String>>(
                                { (msg, isPending, _) ->
                                    if (isPending) {
                                        maxOf(System.currentTimeMillis(), maxConfirmedMillis + 1L)
                                    } else {
                                        msg.createdAt?.toEpochMillis() ?: 0L
                                    }
                                },
                                { (_, _, id) -> id }
                            )
                        )
                        .map { it.first }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == ownerId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeCalls(doorId: String, ownerId: String): Flow<List<DoorCall>> = flow {
        val cleanDoorId = doorId.trim()
        require(ownerId.isNotBlank()) { "Authenticated user ID required." }
        require(DoorbellSettings.isValidDoorId(cleanDoorId)) { "Invalid Door ID." }
        val path = "doors/$cleanDoorId/calls"

        emitAll(
            db.collection("doors")
                .document(cleanDoorId)
                .collection("calls")
                .snapshots()
                .map { snapshot ->
                    snapshot.documents
                        .map { doc -> parseDoorCall(doc) }
                        .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == ownerId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    private fun parseDoorMessage(doc: DocumentSnapshot): DoorMessage {
        val visitorName = doc.getString("visitorName")?.takeIf { it.isNotBlank() } ?: "Visitor"
        val reason = doc.getString("reason")?.takeIf { it.isNotBlank() } ?: VisitorReason.OTHER.label
        val text = doc.getString("text") ?: doc.getString("message") ?: ""
        val sender = doc.getString("sender")?.takeIf { it.isNotBlank() } ?: "visitor"
        val sessionId = doc.getString("sessionId")?.takeIf { it.isNotBlank() }
        val createdAt = extractTimestamp(doc, "createdAt") ?: extractTimestamp(doc, "timestamp")
        return DoorMessage(
            id = doc.id,
            visitorName = visitorName,
            reason = reason,
            text = text,
            sender = sender,
            sessionId = sessionId,
            createdAt = createdAt
        )
    }

    private fun parseDoorCall(doc: DocumentSnapshot): DoorCall {
        val visitorName = doc.getString("visitorName")?.takeIf { it.isNotBlank() } ?: "Visitor"
        val reason = doc.getString("reason")?.takeIf { it.isNotBlank() } ?: VisitorReason.OTHER.label
        val status = doc.getString("status")?.takeIf { it.isNotBlank() } ?: DoorCall.STATUS_RINGING
        val createdAt = extractTimestamp(doc, "createdAt")
        val updatedAt = extractTimestamp(doc, "updatedAt")
        return DoorCall(
            id = doc.id,
            visitorName = visitorName,
            reason = reason,
            status = status,
            createdAt = createdAt,
            updatedAt = updatedAt
        )
    }

    private fun Timestamp.toEpochMillis(): Long =
        seconds * 1000L + nanoseconds / 1_000_000L

    private fun extractTimestamp(doc: DocumentSnapshot, field: String): Timestamp? {
        val raw = doc.get(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        return when (raw) {
            is Timestamp -> raw
            is java.util.Date -> Timestamp(raw)
            is Number -> {
                val value = raw.toLong()
                when {
                    value <= 0L -> null
                    value < 10_000_000_000L -> Timestamp(value, 0)
                    else -> Timestamp(java.util.Date(value))
                }
            }
            is String -> parseIsoTimestamp(raw)
            else -> null
        }
    }

    private fun parseIsoTimestamp(raw: String): Timestamp? {
        val trimmed = raw.trim()
        trimmed.toLongOrNull()?.takeIf { it > 0L }?.let { num ->
            return if (num < 10_000_000_000L) Timestamp(num, 0) else Timestamp(java.util.Date(num))
        }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSX",
            "yyyy-MM-dd'T'HH:mm:ssX"
        )
        for (pattern in patterns) {
            try {
                val fmt = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
                val parsed = fmt.parse(trimmed)
                if (parsed != null) return Timestamp(parsed)
            } catch (_: Exception) {
                // Try next ISO pattern
            }
        }
        return try {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
            fmt.timeZone = java.util.TimeZone.getDefault()
            fmt.parse(trimmed.take(19))?.let { Timestamp(it) }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun sendOwnerReply(
        doorId: String,
        messageText: String,
        ownerDisplayName: String,
        reason: VisitorReason = VisitorReason.OTHER,
        sessionId: String? = null
    ): Result<Unit> {
        val cleanDoorId = doorId.trim()
        val cleanText = messageText.trim()
        val safeName = ownerDisplayName.trim().ifBlank { "Resident" }.take(80)
        val cleanSessionId = sessionId?.trim()?.takeIf { it.isNotEmpty() && it.length <= 128 }
        var docPath = "doors/$cleanDoorId/messages"
        return try {
            requireUserId()
            require(DoorbellSettings.isValidDoorId(cleanDoorId)) { "Invalid Door ID." }
            require(cleanText.isNotEmpty() && cleanText.length <= 1000) {
                "Reply must be between 1 and 1000 characters."
            }

            ensureDoorRegistered(cleanDoorId, null).getOrThrow()

            val docRef = db.collection("doors")
                .document(cleanDoorId)
                .collection("messages")
                .document()
            docPath = docRef.path

            val payload = mutableMapOf<String, Any>(
                "visitorName" to safeName,
                "reason" to reason.label,
                "text" to cleanText,
                "sender" to "owner",
                "createdAt" to FieldValue.serverTimestamp()
            )
            if (cleanSessionId != null) {
                payload["sessionId"] = cleanSessionId
            }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveVisitorMessage(
        doorId: String,
        visitorName: String,
        reason: String,
        text: String
    ): Result<Unit> {
        val cleanDoorId = doorId.trim()
        val cleanText = text.trim().take(1000)
        val safeName = visitorName.trim().ifBlank { "Visitor" }.take(80)
        val safeReason = reason.trim().ifBlank { VisitorReason.OTHER.label }.take(64)
        var docPath = "doors/$cleanDoorId/messages"
        return try {
            requireUserId()
            require(DoorbellSettings.isValidDoorId(cleanDoorId)) { "Invalid Door ID." }
            require(cleanText.isNotEmpty()) { "Visitor message cannot be empty." }

            ensureDoorRegistered(cleanDoorId, null).getOrThrow()

            val docRef = db.collection("doors")
                .document(cleanDoorId)
                .collection("messages")
                .document()
            docPath = docRef.path

            val payload = mapOf(
                "visitorName" to safeName,
                "reason" to safeReason,
                "text" to cleanText,
                "sender" to "visitor",
                "createdAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMessage(doorId: String, messageId: String): Result<Unit> {
        val cleanDoorId = doorId.trim()
        val docPath = "doors/$cleanDoorId/messages/$messageId"
        return try {
            requireUserId()
            require(DoorbellSettings.isValidDoorId(cleanDoorId)) { "Invalid Door ID." }
            require(messageId.isNotBlank()) { "Message ID required." }
            db.collection("doors")
                .document(cleanDoorId)
                .collection("messages")
                .document(messageId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateCallStatus(
        doorId: String,
        callId: String,
        newStatus: String
    ): Result<Unit> {
        val cleanDoorId = doorId.trim()
        val docPath = "doors/$cleanDoorId/calls/$callId"
        return try {
            requireUserId()
            require(DoorbellSettings.isValidDoorId(cleanDoorId)) { "Invalid Door ID." }
            require(callId.isNotBlank()) { "Call ID required." }
            require(
                newStatus in setOf(
                    DoorCall.STATUS_ANSWERED,
                    DoorCall.STATUS_DECLINED,
                    DoorCall.STATUS_ENDED
                )
            ) { "Invalid call status transition." }

            db.collection("doors")
                .document(cleanDoorId)
                .collection("calls")
                .document(callId)
                .update(
                    mapOf(
                        "status" to newStatus,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    private fun formatDoorLabel(doorId: String): String {
        return doorId.split('-', '_')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                part.replaceFirstChar { ch -> ch.uppercase() }
            }
            .ifBlank { "Front Door" }
            .take(80)
    }
}

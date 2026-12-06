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
                .whereEqualTo("ownerId", ownerId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        DoorMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.createdAt ?: Timestamp(0, 0) }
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
                .whereEqualTo("ownerId", ownerId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        DoorCall::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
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

    suspend fun sendOwnerReply(
        doorId: String,
        messageText: String,
        ownerDisplayName: String,
        reason: VisitorReason = VisitorReason.OTHER
    ): Result<Unit> {
        val cleanDoorId = doorId.trim()
        val cleanText = messageText.trim()
        val safeName = ownerDisplayName.trim().ifBlank { "Resident" }.take(80)
        var docPath = "doors/$cleanDoorId/messages"
        return try {
            val uid = requireUserId()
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

            val payload = mapOf(
                "ownerId" to uid,
                "visitorName" to safeName,
                "reason" to reason.label,
                "message" to cleanText,
                "sender" to "owner",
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

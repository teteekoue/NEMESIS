package com.nemesis.apk

import android.content.Context
import com.google.firebase.Firebase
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
import org.json.JSONArray
import org.json.JSONObject

internal data class CloudRestoreSummary(
    val profileRestored: Boolean,
    val sessionsCount: Int,
    val messagesCount: Int,
    val memoriesCount: Int,
    val projectsCount: Int,
    val automationsCount: Int,
    val payloadJson: String
) {
    val totalRestored: Int
        get() = sessionsCount + messagesCount + memoriesCount + projectsCount + automationsCount
}

internal data class CloudBackupSummary(
    val sessionsCount: Int,
    val messagesCount: Int,
    val memoriesCount: Int,
    val projectsCount: Int,
    val automationsCount: Int,
    val providersCount: Int = 0
)

/**
 * Authenticated Firestore repository bound strictly to R.string.firestore_database_id.
 * Never self-authenticates; enforces requireUserId() on every operation.
 */
internal class NemesisCloudRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(FirestoreDb.instance(context))

    private val auth = Firebase.auth

    private fun requireUserId(expectedUid: String? = null): String {
        val uid = auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Utilisateur non connecté avec Google.")
        if (!expectedUid.isNullOrBlank() && uid != expectedUid) {
            throw CancellationException("Le compte Google actif a changé.")
        }
        return uid
    }

    private fun safeDocId(raw: String): String =
        raw.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120).ifBlank { "item" }

    private fun safeNonNegDouble(raw: Double): Double =
        if (raw.isFinite() && raw >= 0.0) raw else 0.0

    private fun validStyle(raw: String): String = when (raw.trim().lowercase()) {
        "concise", "detailed", "technical" -> raw.trim().lowercase()
        else -> "balanced"
    }

    private fun validMode(raw: String): String = when (raw.trim().lowercase()) {
        "code", "chat" -> raw.trim().lowercase()
        else -> "work"
    }

    private fun validRepeat(raw: String): String = when (raw.trim().lowercase()) {
        "daily", "weekly", "monthly" -> raw.trim().lowercase()
        else -> "none"
    }

    private fun validStatus(raw: String): String = when (raw.trim().lowercase()) {
        "scheduled", "running", "completed", "failed", "cancelled", "paused" -> raw.trim().lowercase()
        else -> "paused"
    }

    private fun validRole(raw: String): String = when (raw.trim().lowercase()) {
        "user", "assistant", "tool", "error" -> raw.trim().lowercase()
        else -> "assistant"
    }

    fun observeProfile(): Flow<CloudUserProfile?> = flow {
        val uid = requireUserId()
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snap -> snap.toObject(CloudUserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureUserProfile(context: Context, customInstructions: String = "", memoryEnabled: Boolean = true): Result<CloudUserProfile> {
        var path = "users/unauthenticated"
        return try {
            val uid = requireUserId()
            val user = auth.currentUser ?: throw IllegalStateException("Session Google absente.")
            val docRef = db.collection("users").document(uid)
            path = docRef.path
            val snap = docRef.get().awaitResult()
            if (!snap.exists()) {
                val displayName = (user.displayName ?: StudioDesign.userName).trim().take(80).ifBlank { "Utilisateur NEMESIS" }
                val email = user.email.orEmpty().trim().take(254)
                val payload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "displayName" to displayName,
                    "email" to email,
                    "photoUrl" to user.photoUrl?.toString()?.take(512),
                    "role" to StudioDesign.userRole.take(80),
                    "bio" to StudioDesign.userBio.take(2000),
                    "responseStyle" to validStyle(StudioDesign.responseStyle),
                    "darkMode" to StudioDesign.isDark,
                    "serifResponses" to StudioDesign.serifResponses,
                    "memoryEnabled" to memoryEnabled,
                    "customInstructions" to customInstructions.take(4000),
                    "lastSyncedAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(payload).awaitResult()
                val created = docRef.get().awaitResult()
                    .toObject(CloudUserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: CloudUserProfile(id = uid, userId = uid, displayName = displayName, email = email)
                Result.success(created)
            } else {
                val existing = snap.toObject(CloudUserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: CloudUserProfile(id = uid, userId = uid, displayName = user.displayName.orEmpty(), email = user.email.orEmpty())
                Result.success(existing)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveProfileAndPreferences(
        displayName: String,
        role: String,
        bio: String,
        responseStyle: String,
        darkMode: Boolean,
        serifResponses: Boolean,
        memoryEnabled: Boolean,
        customInstructions: String,
        expectedUid: String? = null
    ): Result<Unit> {
        var path = "users/unauthenticated"
        return try {
            val uid = requireUserId(expectedUid)
            val user = auth.currentUser
            val docRef = db.collection("users").document(uid)
            path = docRef.path
            val snap = docRef.get().awaitResult()
            val cleanName = displayName.trim().take(80).ifBlank { user?.displayName?.take(80) ?: "Utilisateur NEMESIS" }
            val cleanEmail = user?.email.orEmpty().trim().take(254)
            if (!snap.exists()) {
                val createPayload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "displayName" to cleanName,
                    "email" to cleanEmail,
                    "photoUrl" to user?.photoUrl?.toString()?.take(512),
                    "role" to role.trim().take(80),
                    "bio" to bio.trim().take(2000),
                    "responseStyle" to validStyle(responseStyle),
                    "darkMode" to darkMode,
                    "serifResponses" to serifResponses,
                    "memoryEnabled" to memoryEnabled,
                    "customInstructions" to customInstructions.take(4000),
                    "lastSyncedAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.set(createPayload).awaitResult()
            } else {
                val updatePayload = mutableMapOf<String, Any?>(
                    "displayName" to cleanName,
                    "email" to cleanEmail,
                    "photoUrl" to user?.photoUrl?.toString()?.take(512),
                    "role" to role.trim().take(80),
                    "bio" to bio.trim().take(2000),
                    "responseStyle" to validStyle(responseStyle),
                    "darkMode" to darkMode,
                    "serifResponses" to serifResponses,
                    "memoryEnabled" to memoryEnabled,
                    "customInstructions" to customInstructions.take(4000),
                    "lastSyncedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                docRef.update(updatePayload).awaitResult()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun backupSingleSession(sessionJson: JSONObject, expectedUid: String? = null): Result<Unit> {
        var path = "users/unauthenticated/conversations"
        return try {
            val uid = requireUserId(expectedUid)
            val rawSid = sessionJson.optString("id")
            if (rawSid.isBlank()) return Result.success(Unit)
            val sid = safeDocId(rawSid)
            val userRef = db.collection("users").document(uid)
            val convRef = userRef.collection("conversations").document(sid)
            path = convRef.path

            val messages = sessionJson.optJSONArray("messages") ?: JSONArray()
            val existingConv = convRef.get().awaitResult()
            val convBase = mutableMapOf<String, Any?>(
                "title" to sessionJson.optString("title", "Nouvelle discussion").take(160),
                "mode" to validMode(sessionJson.optString("mode", "work")),
                "pinned" to sessionJson.optBoolean("pinned", false),
                "projectId" to sessionJson.optString("project_id").takeIf { it.isNotBlank() }?.take(128),
                "workspaceName" to sessionJson.optString("workspace_name").take(120),
                "conversationUrl" to sessionJson.optString("conversation_url").takeIf { it.isNotBlank() }?.take(1024),
                "messageCount" to messages.length().toLong().coerceIn(0L, 100000L),
                "localCreated" to safeNonNegDouble(sessionJson.optDouble("created", 0.0)),
                "localUpdated" to safeNonNegDouble(sessionJson.optDouble("updated", 0.0)),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }.toMutableMap()

            if (!existingConv.exists()) {
                convBase["userId"] = uid
                convBase["createdAt"] = FieldValue.serverTimestamp()
                convRef.set(convBase).awaitResult()
            } else {
                convRef.update(convBase).awaitResult()
            }

            // Read existing messages so updates never overwrite immutable fields (createdAt, userId, sessionId).
            val messagesCol = convRef.collection("messages")
            path = messagesCol.path
            val existingMsgsById = if (existingConv.exists()) {
                messagesCol.get().awaitResult().documents.associateBy { it.id }
            } else {
                emptyMap()
            }

            // Deduplicate by docId (last entry wins) to avoid conflicting writes in the same batch.
            val dedupedMessages = LinkedHashMap<String, Pair<Int, JSONObject>>(messages.length())
            for (i in 0 until messages.length()) {
                val m = messages.optJSONObject(i) ?: continue
                val localId = m.optLong("id", i.toLong()).coerceAtLeast(0L)
                dedupedMessages["msg_$localId"] = i to m
            }

            // Write messages in safe chunks (Firestore batch limit is 500 ops)
            var batch = db.batch()
            var ops = 0
            for ((msgId, indexedMsg) in dedupedMessages) {
                val (i, m) = indexedMsg
                val localId = m.optLong("id", i.toLong()).coerceAtLeast(0L)
                val msgRef = messagesCol.document(msgId)
                val role = validRole(m.optString("role", "assistant"))
                val text = m.optString("text", "").take(490000)
                val phase = m.optString("phase", "").take(64)
                val durationVal = if (m.isNull("duration_ms")) null else m.optLong("duration_ms", 0L).coerceAtLeast(0L)
                val rating = m.optLong("rating", 0L).coerceIn(-1L, 1L)
                val localCreated = safeNonNegDouble(m.optDouble("created", 0.0))

                val existingMsg = existingMsgsById[msgId]
                if (existingMsg != null) {
                    val unchanged =
                        existingMsg.getLong("localId") == localId &&
                            existingMsg.getString("role") == role &&
                            existingMsg.getString("text") == text &&
                            existingMsg.getString("phase") == phase &&
                            existingMsg.getLong("rating") == rating &&
                            ((existingMsg.get("localCreated") as? Number)?.toDouble() ?: -1.0) == localCreated &&
                            (durationVal == null || existingMsg.getLong("durationMs") == durationVal)
                    if (unchanged) continue

                    val updatePayload = mutableMapOf<String, Any?>(
                        "localId" to localId,
                        "role" to role,
                        "text" to text,
                        "phase" to phase,
                        "durationMs" to durationVal,
                        "rating" to rating,
                        "localCreated" to localCreated,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ).filterValues { it != null }
                    batch.update(msgRef, updatePayload)
                } else {
                    val createPayload = mutableMapOf<String, Any?>(
                        "userId" to uid,
                        "sessionId" to sid,
                        "localId" to localId,
                        "role" to role,
                        "text" to text,
                        "phase" to phase,
                        "durationMs" to durationVal,
                        "rating" to rating,
                        "localCreated" to localCreated,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    ).filterValues { it != null }
                    batch.set(msgRef, createPayload)
                }
                ops++
                if (ops >= 300) {
                    batch.commit().awaitResult()
                    batch = db.batch()
                    ops = 0
                }
            }
            if (ops > 0) batch.commit().awaitResult()
            path = userRef.path
            try {
                userRef.update(mapOf("lastSyncedAt" to FieldValue.serverTimestamp(), "updatedAt" to FieldValue.serverTimestamp()))
                    .awaitResult()
            } catch (e: FirebaseFirestoreException) {
                if (e.code != FirebaseFirestoreException.Code.NOT_FOUND) throw e
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(sessionId: String): Result<Unit> {
        var path = "users/unauthenticated/conversations"
        return try {
            val uid = requireUserId()
            val sid = safeDocId(sessionId)
            val convRef = db.collection("users").document(uid).collection("conversations").document(sid)
            path = convRef.path
            val msgs = convRef.collection("messages").get().awaitResult()
            var batch = db.batch()
            var ops = 0
            for (doc in msgs.documents) {
                batch.delete(doc.reference)
                ops++
                if (ops >= 400) {
                    batch.commit().awaitResult()
                    batch = db.batch()
                    ops = 0
                }
            }
            batch.delete(convRef)
            batch.commit().awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun backupMemory(memoryId: String, content: String, localCreated: Double): Result<Unit> {
        var path = "users/unauthenticated/memories"
        return try {
            val uid = requireUserId()
            val clean = content.trim().take(1000)
            if (clean.isEmpty()) return Result.success(Unit)
            val mid = safeDocId(memoryId)
            val docRef = db.collection("users").document(uid).collection("memories").document(mid)
            path = docRef.path
            val existing = docRef.get().awaitResult()
            if (!existing.exists()) {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "content" to clean,
                        "localCreated" to safeNonNegDouble(localCreated),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).awaitResult()
            } else {
                docRef.update(
                    mapOf(
                        "content" to clean,
                        "localCreated" to safeNonNegDouble(localCreated),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).awaitResult()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteMemory(memoryId: String): Result<Unit> {
        var path = "users/unauthenticated/memories"
        return try {
            val uid = requireUserId()
            val mid = safeDocId(memoryId)
            val docRef = db.collection("users").document(uid).collection("memories").document(mid)
            path = docRef.path
            docRef.delete().awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun backupAllFromLocal(context: Context, bundleJsonStr: String, expectedUid: String? = null): Result<CloudBackupSummary> {
        var path = "users/unauthenticated"
        return try {
            val uid = requireUserId(expectedUid)
            path = "users/$uid"
            val bundle = JSONObject(bundleJsonStr)
            val prefs = bundle.optJSONObject("preferences") ?: JSONObject()

            // 1. Profile & preferences
            ensureUserProfile(
                context,
                customInstructions = prefs.optString("custom_instructions", ""),
                memoryEnabled = prefs.optBoolean("memory_enabled", true)
            ).getOrThrow()

            saveProfileAndPreferences(
                displayName = StudioDesign.userName.ifBlank { auth.currentUser?.displayName.orEmpty() },
                role = StudioDesign.userRole,
                bio = StudioDesign.userBio,
                responseStyle = StudioDesign.responseStyle,
                darkMode = StudioDesign.isDark,
                serifResponses = StudioDesign.serifResponses,
                memoryEnabled = prefs.optBoolean("memory_enabled", true),
                customInstructions = prefs.optString("custom_instructions", "")
            ).getOrThrow()

            val userRef = db.collection("users").document(uid)

            // 2. Projects
            val projects = bundle.optJSONArray("projects") ?: JSONArray()
            for (i in 0 until projects.length()) {
                val p = projects.optJSONObject(i) ?: continue
                val pid = safeDocId(p.optString("id"))
                val name = p.optString("name").trim().take(120)
                if (name.isEmpty()) continue
                val ref = userRef.collection("projects").document(pid)
                path = ref.path
                val exists = ref.get().awaitResult().exists()
                val base = mutableMapOf<String, Any>(
                    "name" to name,
                    "mode" to if (p.optString("mode") == "work") "work" else "code",
                    "instructions" to p.optString("instructions").take(8000),
                    "localCreated" to safeNonNegDouble(p.optDouble("created", 0.0)),
                    "localUpdated" to safeNonNegDouble(p.optDouble("updated", 0.0)),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!exists) {
                    base["userId"] = uid
                    base["createdAt"] = FieldValue.serverTimestamp()
                    ref.set(base).awaitResult()
                } else {
                    ref.update(base).awaitResult()
                }
            }

            // 3. Memories
            val memories = bundle.optJSONArray("memories") ?: JSONArray()
            for (i in 0 until memories.length()) {
                val m = memories.optJSONObject(i) ?: continue
                val content = m.optString("content").trim().take(1000)
                if (content.isEmpty()) continue
                backupMemory(m.optString("id"), content, m.optDouble("created", 0.0)).getOrThrow()
            }

            // 4. Conversations & Messages
            val sessions = bundle.optJSONArray("sessions") ?: JSONArray()
            var totalMessages = 0
            for (i in 0 until sessions.length()) {
                val s = sessions.optJSONObject(i) ?: continue
                backupSingleSession(s).getOrThrow()
                totalMessages += (s.optJSONArray("messages")?.length() ?: 0)
            }

            // 5. Automations
            val autos = bundle.optJSONArray("automations") ?: JSONArray()
            for (i in 0 until autos.length()) {
                val a = autos.optJSONObject(i) ?: continue
                val aid = safeDocId(a.optString("id"))
                val title = a.optString("title").trim().take(160)
                if (title.isEmpty()) continue
                val ref = userRef.collection("automations").document(aid)
                path = ref.path
                val exists = ref.get().awaitResult().exists()
                val base = mutableMapOf<String, Any>(
                    "sessionId" to a.optString("session_id").take(128),
                    "title" to title,
                    "prompt" to a.optString("prompt").take(16000),
                    "runAt" to safeNonNegDouble(a.optDouble("run_at", 0.0)),
                    "repeat" to validRepeat(a.optString("repeat", "none")),
                    "status" to validStatus(a.optString("status", "paused")),
                    "runCount" to a.optLong("run_count", 0L).coerceAtLeast(0L),
                    "lastError" to a.optString("last_error").take(1000),
                    "localCreated" to safeNonNegDouble(a.optDouble("created", 0.0)),
                    "localUpdated" to safeNonNegDouble(a.optDouble("updated", 0.0)),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (!exists) {
                    base["userId"] = uid
                    base["createdAt"] = FieldValue.serverTimestamp()
                    ref.set(base).awaitResult()
                } else {
                    ref.update(base).awaitResult()
                }
            }

            // 6. Provider configurations & API keys (owner-only isolation)
            var providersCount = 0
            try {
                val exportedProviders = InferenceStore.exportForCloud(context)
                val provRes = syncProvidersToCloud(exportedProviders)
                if (provRes.isSuccess) {
                    providersCount = exportedProviders.optJSONArray("custom_providers")?.length() ?: 0
                    if (exportedProviders.optString("tokenharbor_key").isNotBlank()) providersCount++
                }
            } catch (_: Throwable) {
                // Keep main backup successful even if keystore fails
            }

            userRef.update(mapOf("lastSyncedAt" to FieldValue.serverTimestamp(), "updatedAt" to FieldValue.serverTimestamp()))
                .awaitResult()

            Result.success(
                CloudBackupSummary(
                    sessionsCount = sessions.length(),
                    messagesCount = totalMessages,
                    memoriesCount = memories.length(),
                    projectsCount = projects.length(),
                    automationsCount = autos.length(),
                    providersCount = providersCount
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun fetchRestoreBundle(context: Context, expectedUid: String? = null): Result<CloudRestoreSummary> {
        var path = "users/unauthenticated"
        return try {
            val uid = requireUserId(expectedUid)
            val userRef = db.collection("users").document(uid)
            path = userRef.path

            val profileSnap = userRef.get().awaitResult()
            val profile = profileSnap.toObject(CloudUserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            var profileRestored = false
            val prefsJson = JSONObject()
            if (profile != null) {
                requireUserId(uid)
                profileRestored = true
                StudioDesign.saveProfile(
                    context = context,
                    name = profile.displayName.ifBlank { auth.currentUser?.displayName.orEmpty() },
                    role = profile.role,
                    bio = profile.bio,
                    style = profile.responseStyle
                )
                StudioDesign.setDarkMode(context, profile.darkMode)
                StudioDesign.setSerifResponses(context, profile.serifResponses)
                prefsJson.put("custom_instructions", profile.customInstructions)
                prefsJson.put("memory_enabled", profile.memoryEnabled)
            }

            path = "$userRef/projects"
            val projectsSnap = userRef.collection("projects").get().awaitResult()
            val projectsArr = JSONArray()
            for (doc in projectsSnap.documents) {
                val p = doc.toObject(CloudProjectItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: continue
                projectsArr.put(
                    JSONObject()
                        .put("id", doc.id)
                        .put("name", p.name)
                        .put("mode", p.mode)
                        .put("instructions", p.instructions)
                        .put("created", p.localCreated)
                        .put("updated", p.localUpdated)
                )
            }

            path = "$userRef/memories"
            val memoriesSnap = userRef.collection("memories").get().awaitResult()
            val memoriesArr = JSONArray()
            for (doc in memoriesSnap.documents) {
                val m = doc.toObject(CloudMemoryItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: continue
                memoriesArr.put(
                    JSONObject()
                        .put("id", doc.id)
                        .put("content", m.content)
                        .put("created", m.localCreated)
                )
            }

            path = "$userRef/conversations"
            val convSnap = userRef.collection("conversations").get().awaitResult()
            val sessionsArr = JSONArray()
            var totalMsgs = 0
            for (convDoc in convSnap.documents) {
                val c = convDoc.toObject(CloudConversation::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: continue
                val msgsSnap = convDoc.reference.collection("messages").get().awaitResult()
                val msgsArr = JSONArray()
                for (mDoc in msgsSnap.documents) {
                    val m = mDoc.toObject(CloudChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: continue
                    val obj = JSONObject()
                        .put("id", m.localId)
                        .put("local_id", m.localId)
                        .put("role", m.role)
                        .put("text", m.text)
                        .put("phase", m.phase)
                        .put("rating", m.rating)
                        .put("created", m.localCreated)
                    if (m.durationMs != null) obj.put("duration_ms", m.durationMs)
                    msgsArr.put(obj)
                    totalMsgs++
                }
                sessionsArr.put(
                    JSONObject()
                        .put("id", convDoc.id)
                        .put("title", c.title)
                        .put("mode", c.mode)
                        .put("pinned", c.pinned)
                        .put("project_id", c.projectId.orEmpty())
                        .put("workspace_name", c.workspaceName)
                        .put("conversation_url", c.conversationUrl.orEmpty())
                        .put("created", c.localCreated)
                        .put("updated", c.localUpdated)
                        .put("messages", msgsArr)
                )
            }

            path = "$userRef/automations"
            val autoSnap = userRef.collection("automations").get().awaitResult()
            val autosArr = JSONArray()
            for (doc in autoSnap.documents) {
                val a = doc.toObject(CloudAutomationItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: continue
                autosArr.put(
                    JSONObject()
                        .put("id", doc.id)
                        .put("session_id", a.sessionId)
                        .put("title", a.title)
                        .put("prompt", a.prompt)
                        .put("run_at", a.runAt)
                        .put("repeat", a.repeat)
                        .put("status", a.status)
                        .put("run_count", a.runCount)
                        .put("last_error", a.lastError)
                        .put("created", a.localCreated)
                        .put("updated", a.localUpdated)
                )
            }

            val rootPayload = JSONObject()
                .put("preferences", prefsJson)
                .put("projects", projectsArr)
                .put("memories", memoriesArr)
                .put("sessions", sessionsArr)
                .put("automations", autosArr)

            requireUserId(uid)
            Result.success(
                CloudRestoreSummary(
                    profileRestored = profileRestored,
                    sessionsCount = sessionsArr.length(),
                    messagesCount = totalMsgs,
                    memoriesCount = memoriesArr.length(),
                    projectsCount = projectsArr.length(),
                    automationsCount = autosArr.length(),
                    payloadJson = rootPayload.toString()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    // --- CONNECTED DEVICES & REMOTE REVOCATION ---

    private fun providerDocId(rawId: String): String =
        safeDocId(rawId.replace(":", "_"))

    suspend fun registerOrTouchCurrentDevice(context: Context): Result<Unit> {
        var path = "users/unauthenticated/devices"
        return try {
            val uid = requireUserId()
            val devId = DeviceIdentity.id(context)
            val docRef = db.collection("users").document(uid).collection("devices").document(devId)
            path = docRef.path
            val snap = docRef.get().awaitResult()
            val name = DeviceIdentity.label()
            val mfg = DeviceIdentity.manufacturer()
            val mdl = DeviceIdentity.model()
            val osVer = DeviceIdentity.androidVersion()
            val appVer = DeviceIdentity.appVersion(context)
            if (!snap.exists()) {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "deviceId" to devId,
                        "deviceName" to name,
                        "manufacturer" to mfg,
                        "model" to mdl,
                        "androidVersion" to osVer,
                        "appVersion" to appVer,
                        "status" to "active",
                        "lastActiveAt" to FieldValue.serverTimestamp(),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).awaitResult()
            } else {
                docRef.update(
                    mapOf(
                        "deviceName" to name,
                        "manufacturer" to mfg,
                        "model" to mdl,
                        "androidVersion" to osVer,
                        "appVersion" to appVer,
                        "status" to "active",
                        "lastActiveAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).awaitResult()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeDevices(): Flow<List<CloudDeviceSession>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/devices"
        emitAll(
            db.collection("users").document(uid).collection("devices")
                .snapshots()
                .map { snap ->
                    snap.documents.mapNotNull { doc ->
                        doc.toObject(CloudDeviceSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    }.sortedByDescending { it.lastActiveAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeCurrentDevice(context: Context): Flow<CloudDeviceSession?> = flow {
        val uid = requireUserId()
        val devId = DeviceIdentity.id(context)
        val path = "users/$uid/devices/$devId"
        emitAll(
            db.collection("users").document(uid).collection("devices").document(devId)
                .snapshots()
                .map { snap ->
                    if (!snap.exists()) null
                    else snap.toObject(CloudDeviceSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == uid) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun fetchDevices(): Result<List<CloudDeviceSession>> {
        var path = "users/unauthenticated/devices"
        return try {
            val uid = requireUserId()
            val col = db.collection("users").document(uid).collection("devices")
            path = col.path
            val snap = col.get().awaitResult()
            val items = snap.documents.mapNotNull {
                it.toObject(CloudDeviceSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }.sortedByDescending { it.lastActiveAt?.toDate()?.time ?: 0L }
            Result.success(items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun revokeDevice(deviceId: String): Result<Unit> {
        var path = "users/unauthenticated/devices"
        return try {
            val uid = requireUserId()
            val safeId = safeDocId(deviceId)
            val docRef = db.collection("users").document(uid).collection("devices").document(safeId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "status" to "revoked",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun revokeAllDevices(context: Context, exceptCurrent: Boolean): Result<Int> {
        var path = "users/unauthenticated/devices"
        return try {
            val uid = requireUserId()
            val currentId = DeviceIdentity.id(context)
            val col = db.collection("users").document(uid).collection("devices")
            path = col.path
            val snap = col.get().awaitResult()
            val batch = db.batch()
            var count = 0
            for (doc in snap.documents) {
                if (exceptCurrent && doc.id == currentId) continue
                if (doc.getString("status") == "revoked") continue
                batch.update(
                    doc.reference,
                    mapOf(
                        "status" to "revoked",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                count++
            }
            if (count > 0) batch.commit().awaitResult()
            Result.success(count)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- PROVIDER CONFIGURATIONS & API KEYS SYNC (NEVER LOGGED) ---

    private suspend fun upsertProviderDoc(
        uid: String,
        docId: String,
        providerId: String,
        kind: String,
        name: String,
        baseUrl: String,
        model: String,
        apiKey: String?,
        temperature: Double,
        maxTokens: Int,
        contextLength: Int,
        topP: Double,
        toolsEnabled: Boolean,
        reasoningEffort: String,
        selectedEngine: String?
    ) {
        val docRef = db.collection("users").document(uid).collection("providers").document(docId)
        val exists = docRef.get().awaitResult().exists()
        val data = mutableMapOf<String, Any>(
            "kind" to kind,
            "name" to name.take(80),
            "baseUrl" to baseUrl.take(512),
            "model" to model.take(200),
            "temperature" to temperature.coerceIn(0.0, 2.0),
            "maxTokens" to maxTokens.coerceIn(0, 131072),
            "contextLength" to contextLength.coerceIn(0, 2_000_000),
            "topP" to topP.coerceIn(0.0, 1.0),
            "toolsEnabled" to toolsEnabled,
            "reasoningEffort" to reasoningEffort.take(40),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (!apiKey.isNullOrBlank()) data["apiKey"] = apiKey.take(512)
        if (!selectedEngine.isNullOrBlank()) data["selectedEngine"] = selectedEngine.take(128)
        if (!exists) {
            data["userId"] = uid
            data["providerId"] = providerId.take(128)
            data["createdAt"] = FieldValue.serverTimestamp()
            docRef.set(data).awaitResult()
        } else {
            docRef.update(data).awaitResult()
        }
    }

    suspend fun syncProvidersToCloud(exportJson: JSONObject): Result<Unit> {
        var path = "users/unauthenticated/providers"
        return try {
            val uid = requireUserId()
            path = "users/$uid/providers"

            val engine = exportJson.optString("engine").trim()
            if (engine.isNotEmpty()) {
                upsertProviderDoc(
                    uid = uid,
                    docId = "engine_pref",
                    providerId = "engine_pref",
                    kind = "engine_pref",
                    name = "Moteur actif",
                    baseUrl = "",
                    model = "",
                    apiKey = null,
                    temperature = 0.2,
                    maxTokens = 16384,
                    contextLength = 128000,
                    topP = 0.9,
                    toolsEnabled = true,
                    reasoningEffort = "",
                    selectedEngine = engine
                )
            }

            val thKey = exportJson.optString("tokenharbor_key").trim()
            val thModel = exportJson.optString("tokenharbor_model").trim()
            if (thKey.isNotEmpty() || thModel.isNotEmpty()) {
                upsertProviderDoc(
                    uid = uid,
                    docId = "tokenharbor",
                    providerId = "tokenharbor",
                    kind = "tokenharbor",
                    name = "TokenHarbor",
                    baseUrl = "",
                    model = thModel,
                    apiKey = thKey.takeIf { it.isNotEmpty() },
                    temperature = 0.2,
                    maxTokens = 16384,
                    contextLength = 128000,
                    topP = 0.9,
                    toolsEnabled = true,
                    reasoningEffort = "",
                    selectedEngine = null
                )
            }

            val customArr = exportJson.optJSONArray("custom_providers") ?: JSONArray()
            for (i in 0 until customArr.length()) {
                val p = customArr.optJSONObject(i) ?: continue
                val origId = p.optString("id").trim()
                if (!origId.startsWith(InferenceStore.CUSTOM_PREFIX)) continue
                upsertProviderDoc(
                    uid = uid,
                    docId = providerDocId(origId),
                    providerId = origId,
                    kind = "custom",
                    name = p.optString("name", "Provider"),
                    baseUrl = p.optString("base_url", ""),
                    model = p.optString("model", ""),
                    apiKey = p.optString("api_key").trim().takeIf { it.isNotEmpty() },
                    temperature = p.optDouble("temperature", 0.2),
                    maxTokens = p.optInt("max_tokens", 16384),
                    contextLength = p.optInt("context_length", 128000),
                    topP = p.optDouble("top_p", 0.9),
                    toolsEnabled = p.optBoolean("tools_enabled", true),
                    reasoningEffort = p.optString("reasoning_effort", ""),
                    selectedEngine = null
                )
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteProviderFromCloud(providerId: String): Result<Unit> {
        var path = "users/unauthenticated/providers"
        return try {
            val uid = requireUserId()
            val docId = providerDocId(providerId)
            val docRef = db.collection("users").document(uid).collection("providers").document(docId)
            path = docRef.path
            docRef.delete().awaitResult()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun fetchProvidersFromCloud(expectedUid: String? = null): Result<JSONObject> {
        var path = "users/unauthenticated/providers"
        return try {
            val uid = requireUserId(expectedUid)
            val col = db.collection("users").document(uid).collection("providers")
            path = col.path
            val snap = col.get().awaitResult()
            val root = JSONObject()
            val customArr = JSONArray()
            for (doc in snap.documents) {
                val p = doc.toObject(CloudProviderConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: continue
                when (p.kind) {
                    "engine_pref" -> {
                        if (!p.selectedEngine.isNullOrBlank()) root.put("engine", p.selectedEngine)
                    }
                    "tokenharbor" -> {
                        if (!p.apiKey.isNullOrBlank()) root.put("tokenharbor_key", p.apiKey)
                        if (p.model.isNotBlank()) root.put("tokenharbor_model", p.model)
                    }
                    "custom" -> {
                        val obj = JSONObject()
                            .put("id", p.providerId)
                            .put("name", p.name)
                            .put("base_url", p.baseUrl)
                            .put("model", p.model)
                            .put("temperature", p.temperature)
                            .put("max_tokens", p.maxTokens.toInt())
                            .put("context_length", p.contextLength.toInt())
                            .put("top_p", p.topP)
                            .put("tools_enabled", p.toolsEnabled)
                            .put("reasoning_effort", p.reasoningEffort)
                        if (!p.apiKey.isNullOrBlank()) obj.put("api_key", p.apiKey)
                        customArr.put(obj)
                    }
                }
            }
            root.put("custom_providers", customArr)
            Result.success(root)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }
}

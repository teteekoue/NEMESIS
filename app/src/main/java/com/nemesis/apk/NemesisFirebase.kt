package com.nemesis.apk

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.util.Log
import java.util.UUID
import androidx.annotation.Keep
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialProviderException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

internal fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val currentUser = try { Firebase.auth.currentUser } catch (_: Throwable) { null }
    val providerInfoList = currentUser?.providerData?.map { provider ->
        JSONObject().apply {
            put("providerId", provider.providerId)
            put("email", provider.email)
        }
    } ?: emptyList()

    val authInfoJson = JSONObject().apply {
        put("userId", currentUser?.uid)
        put("email", currentUser?.email)
        put("emailVerified", currentUser?.isEmailVerified)
        put("tenantId", currentUser?.tenantId)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    Log.e("FirestoreError", "Firestore Error: $jsonString")
    return jsonString
}

internal suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { exc ->
        if (cont.isActive) cont.resumeWithException(exc)
    }
    addOnCanceledListener {
        if (cont.isActive) cont.cancel()
    }
}

internal object FirestoreDb {
    fun instance(context: Context): FirebaseFirestore =
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
}

@Keep
@IgnoreExtraProperties
internal data class CloudUserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String? = null,
    val role: String = "",
    val bio: String = "",
    val responseStyle: String = "balanced",
    val darkMode: Boolean = false,
    val serifResponses: Boolean = true,
    val memoryEnabled: Boolean = true,
    val customInstructions: String = "",
    @ServerTimestamp val lastSyncedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
internal data class CloudConversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val mode: String = "work",
    val pinned: Boolean = false,
    val projectId: String? = null,
    val workspaceName: String = "",
    val conversationUrl: String? = null,
    val messageCount: Long = 0L,
    val localCreated: Double = 0.0,
    val localUpdated: Double = 0.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
internal data class CloudChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val sessionId: String = "",
    val localId: Long = 0L,
    val role: String = "assistant",
    val text: String = "",
    val phase: String = "",
    val durationMs: Long? = null,
    val rating: Long = 0L,
    val localCreated: Double = 0.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
internal data class CloudMemoryItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val content: String = "",
    val localCreated: Double = 0.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
internal data class CloudProjectItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val mode: String = "code",
    val instructions: String = "",
    val localCreated: Double = 0.0,
    val localUpdated: Double = 0.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
internal data class CloudAutomationItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val sessionId: String = "",
    val title: String = "",
    val prompt: String = "",
    val runAt: Double = 0.0,
    val repeat: String = "none",
    val status: String = "paused",
    val runCount: Long = 0L,
    val lastError: String = "",
    val localCreated: Double = 0.0,
    val localUpdated: Double = 0.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
internal data class CloudDeviceSession(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val androidVersion: String = "",
    val appVersion: String = "1.0.0",
    val status: String = "active",
    @ServerTimestamp val lastActiveAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
internal data class CloudProviderConfig(
    @DocumentId val id: String = "",
    val userId: String = "",
    val providerId: String = "",
    val kind: String = "custom",
    val name: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String? = null,
    val temperature: Double = 0.2,
    val maxTokens: Long = 4096L,
    val contextLength: Long = 128000L,
    val topP: Double = 0.9,
    val toolsEnabled: Boolean = true,
    val reasoningEffort: String = "",
    val selectedEngine: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

internal object DeviceIdentity {
    private const val PREFS = "nemesis_device_prefs"
    private const val KEY_ID = "device_id"

    fun id(context: Context): String {
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = sp.getString(KEY_ID, null)?.trim()
        if (!existing.isNullOrBlank() && Regex("^[a-zA-Z0-9_\\-]{8,64}$").matches(existing)) {
            return existing
        }
        val created = "dev_${UUID.randomUUID().toString().replace("-", "").take(20)}"
        sp.edit().putString(KEY_ID, created).apply()
        return created
    }

    fun manufacturer(): String = (Build.MANUFACTURER ?: "Android").trim().take(80).ifBlank { "Android" }

    fun model(): String = (Build.MODEL ?: "Appareil").trim().take(80).ifBlank { "Appareil" }

    fun label(): String {
        val brand = manufacturer().replaceFirstChar { it.uppercaseChar() }
        val mdl = model()
        return if (mdl.startsWith(brand, ignoreCase = true)) mdl.take(120) else "$brand $mdl".take(120)
    }

    fun androidVersion(): String = (Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString()).trim().take(40)

    fun appVersion(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName?.take(40).orEmpty().ifBlank { "1.0.0" }
    } catch (_: Throwable) {
        "1.0.0"
    }
}

internal tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Google Sign-In powered exclusively by Jetpack Credential Manager (GetSignInWithGoogleOption
 * for interactive sign-in and GetGoogleIdOption for silent startup checks).
 */
internal object NemesisAuthManager {
    val auth: FirebaseAuth get() = Firebase.auth

    fun currentUser() = try { auth.currentUser } catch (_: Throwable) { null }

    fun attemptAutoSignIn(
        context: Context,
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onAuthSuccess: () -> Unit,
        onUnauthenticated: () -> Unit
    ) {
        if (currentUser() != null) {
            onAuthSuccess()
            return
        }
        val activity = context.findActivity() ?: run {
            onUnauthenticated()
            return
        }
        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            onUnauthenticated()
            return
        }
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(clientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()
        scope.launch {
            try {
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).awaitResult()
                    onAuthSuccess()
                } else {
                    onUnauthenticated()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onUnauthenticated()
            }
        }
    }

    fun signInWithGoogle(
        context: Context,
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onAuthSuccess: () -> Unit,
        onAuthError: (String) -> Unit,
        onAuthCancelled: () -> Unit
    ) {
        val activity = context.findActivity() ?: run {
            onAuthError("Impossible de lancer Google Sign-In sans contexte d’activité.")
            return
        }
        val clientId = try {
            context.getString(R.string.default_web_client_id)
        } catch (_: Exception) {
            onAuthError("Configuration Google Sign-In manquante (default_web_client_id introuvable).")
            return
        }
        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()
        scope.launch {
            try {
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).awaitResult()
                    onAuthSuccess()
                } else {
                    onAuthError("Type d’identifiant Google inattendu.")
                }
            } catch (e: GetCredentialCancellationException) {
                Log.w("Auth", "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
                onAuthCancelled()
            } catch (e: CancellationException) {
                throw e
            } catch (e: NoCredentialException) {
                Log.e("Auth", "Google Sign-In: no credential available", e)
                onAuthError("Aucun compte Google disponible sur cet appareil.")
            } catch (e: GetCredentialProviderException) {
                Log.e("Auth", "Google Sign-In provider failed", e)
                onAuthError(googleSignInErrorMessage(e))
            } catch (e: GetCredentialUnknownException) {
                Log.e("Auth", "Google Sign-In unknown failure", e)
                onAuthError(googleSignInErrorMessage(e))
            } catch (e: Exception) {
                Log.e("Auth", "Google Sign-In failed", e)
                onAuthError(googleSignInErrorMessage(e))
            }
        }
    }

    private fun googleSignInErrorMessage(e: Throwable): String {
        val details = generateSequence<Throwable>(e) { it.cause }
            .joinToString(" ") { "${it.javaClass.name}: ${it.message.orEmpty()}" }
        val developerError = details.contains("DEVELOPER_ERROR", ignoreCase = true) ||
            details.contains("ApiException: 10", ignoreCase = true) ||
            details.contains("statusCode=10", ignoreCase = true) ||
            details.contains("statusCode: 10", ignoreCase = true)
        return when {
            developerError ->
                "Configuration OAuth incomplète : ajoutez les empreintes SHA-1/SHA-256 de la clé de signature de com.nemesis.apk dans Firebase (nemesis-e0be2)."
            details.contains("NoCredential", ignoreCase = true) ->
                "Aucun compte Google disponible sur cet appareil."
            else -> e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Échec de la connexion Google. Vérifiez votre connexion internet."
        }
    }

    fun signOut(
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onComplete: () -> Unit
    ) {
        scope.launch {
            withContext(NonCancellable) {
                try {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.w("Auth", "Failed to clear credential state: ${e.message}")
                } finally {
                    try { auth.signOut() } catch (_: Throwable) {}
                    onComplete()
                }
            }
        }
    }
}

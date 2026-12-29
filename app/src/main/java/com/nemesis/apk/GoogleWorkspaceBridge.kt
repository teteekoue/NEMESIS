package com.nemesis.apk

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Google Workspace connector state & OAuth2 helper scoped per active AccountScope.
 * Automatically links with the user's Google Sign-In account and requests Drive/Docs/Sheets
 * scopes silently or via a single Google Play Services AuthorizationClient consent screen.
 */
object GoogleWorkspaceBridge {
    private const val LEGACY_PREFS = "connector_google_workspace"
    private const val KEY_EMAIL = "email"
    private const val KEY_AUTHORIZED = "authorized"
    private const val KEY_MANUAL_DISCONNECT = "manually_disconnected"
    private const val TOKEN_CACHE_TTL_MS = 45L * 60L * 1000L

    const val REQ_GOOGLE_AUTH_SCOPES = 309

    val WORKSPACE_SCOPES: List<String> = listOf(
        "https://www.googleapis.com/auth/drive",
        "https://www.googleapis.com/auth/documents",
        "https://www.googleapis.com/auth/spreadsheets",
        "https://www.googleapis.com/auth/gmail.modify",
        "https://www.googleapis.com/auth/gmail.send",
        "https://www.googleapis.com/auth/script.projects",
        "https://www.googleapis.com/auth/script.deployments"
    )

    private lateinit var app: Context

    @Volatile private var cachedToken: String = ""
    @Volatile private var cachedTokenEmail: String = ""
    @Volatile private var cachedTokenScope: String = ""
    @Volatile private var cachedTokenExpiresAtMs: Long = 0L
    @Volatile private var pendingEmailHint: String = ""

    fun init(context: Context) {
        app = context.applicationContext
    }

    private fun currentScope(): String =
        if (::app.isInitialized) AccountScope.currentScope(app) else AccountScope.currentScope()

    private fun prefs() = app.getSharedPreferences(
        AccountScope.prefsName(LEGACY_PREFS, AccountScope.currentScope(app)),
        Context.MODE_PRIVATE
    )

    fun migrateForScope(scope: String) {
        if (!::app.isInitialized) return
        AccountScope.migrateLegacyPrefsOnce(app, LEGACY_PREFS, scope)
        if (cachedTokenScope != scope) invalidateAccessToken()
    }

    private fun cacheAccessToken(token: String?, email: String) {
        val clean = token?.trim().orEmpty()
        if (clean.isBlank()) return
        cachedToken = clean
        cachedTokenEmail = email.trim().lowercase()
        cachedTokenScope = currentScope()
        cachedTokenExpiresAtMs = System.currentTimeMillis() + TOKEN_CACHE_TTL_MS
    }

    @JvmStatic
    fun invalidateAccessToken() {
        cachedToken = ""
        cachedTokenEmail = ""
        cachedTokenScope = ""
        cachedTokenExpiresAtMs = 0L
    }

    private fun readCachedToken(account: String): String? {
        val tok = cachedToken
        if (tok.isBlank()) return null
        if (System.currentTimeMillis() >= cachedTokenExpiresAtMs) {
            invalidateAccessToken()
            return null
        }
        if (cachedTokenScope != currentScope()) return null
        if (account.isNotBlank() && cachedTokenEmail.isNotBlank() &&
            !cachedTokenEmail.equals(account.trim(), ignoreCase = true)
        ) return null
        return tok
    }

    @JvmStatic
    fun saveAccount(email: String, authorized: Boolean? = null) {
        require(email.contains("@") && email.length <= 254) { "Compte Google invalide" }
        val clean = email.trim()
        val prev = email()
        if (!prev.equals(clean, ignoreCase = true)) {
            invalidateAccessToken()
        }
        val ed = prefs().edit()
            .putString(KEY_EMAIL, clean)
            .putBoolean(KEY_MANUAL_DISCONNECT, false)
        if (authorized != null) {
            ed.putBoolean(KEY_AUTHORIZED, authorized)
            if (!authorized) invalidateAccessToken()
        }
        check(ed.commit())
    }

    /** Auto-links the signed-in Google account unless the user explicitly disconnected the connector. */
    @JvmStatic
    fun autoLinkAccount(email: String): Boolean {
        if (!::app.isInitialized) return false
        val clean = email.trim()
        if (!clean.contains("@") || clean.length > 254) return false
        val p = prefs()
        if (p.getBoolean(KEY_MANUAL_DISCONNECT, false)) return false
        val existing = p.getString(KEY_EMAIL, "").orEmpty()
        if (existing.equals(clean, ignoreCase = true)) return true
        invalidateAccessToken()
        val ed = p.edit()
            .putString(KEY_EMAIL, clean)
            .putBoolean(KEY_MANUAL_DISCONNECT, false)
        if (!p.contains(KEY_AUTHORIZED)) {
            ed.putBoolean(KEY_AUTHORIZED, false)
        }
        return ed.commit()
    }

    @JvmStatic
    fun resetManualDisconnect() {
        if (!::app.isInitialized) return
        prefs().edit().putBoolean(KEY_MANUAL_DISCONNECT, false).commit()
    }

    @JvmStatic
    fun setAuthorized(ok: Boolean) {
        if (!::app.isInitialized) return
        if (!ok) invalidateAccessToken()
        prefs().edit().putBoolean(KEY_AUTHORIZED, ok).commit()
    }

    @JvmStatic
    fun isAuthorized(): Boolean {
        if (!::app.isInitialized) return false
        val p = prefs()
        if (email().isBlank()) return false
        if (readCachedToken(email()) != null) return true
        // Legacy accounts linked via GoogleSignIn before KEY_AUTHORIZED existed default to true until verified.
        return if (p.contains(KEY_AUTHORIZED)) p.getBoolean(KEY_AUTHORIZED, false) else true
    }

    @JvmStatic
    fun email(): String = if (::app.isInitialized) prefs().getString(KEY_EMAIL, "") ?: "" else ""

    @JvmStatic
    fun configured(): Boolean = email().isNotBlank()

    @JvmStatic
    fun status(): String = JSONObject()
        .put("configured", configured())
        .put("authorized", isAuthorized())
        .put("email", email())
        .put("account", email())
        .toString()

    private fun buildAuthRequest(targetEmail: String, bindAccount: Boolean): AuthorizationRequest {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(WORKSPACE_SCOPES.map { Scope(it) })
        if (bindAccount && targetEmail.contains("@")) {
            try {
                builder.setAccount(Account(targetEmail, "com.google"))
            } catch (_: Throwable) {
            }
        }
        return builder.build()
    }

    /**
     * Checks or requests OAuth2 access for Drive/Docs/Sheets via Google Play Services
     * AuthorizationClient. When already granted, succeeds silently with zero UI.
     */
    fun ensureWorkspaceAuthorization(
        activity: Activity,
        interactive: Boolean,
        emailHint: String = "",
        onDone: (authorized: Boolean, error: String?) -> Unit
    ) {
        val targetEmail = emailHint.trim().ifBlank { email() }
        pendingEmailHint = targetEmail

        fun runAttempt(bindAccount: Boolean) {
            val request = buildAuthRequest(targetEmail, bindAccount)
            try {
                Identity.getAuthorizationClient(activity)
                    .authorize(request)
                    .addOnSuccessListener { result ->
                        if (result.hasResolution()) {
                            if (interactive) {
                                val pi = result.pendingIntent
                                if (pi != null) {
                                    try {
                                        activity.startIntentSenderForResult(
                                            pi.intentSender,
                                            REQ_GOOGLE_AUTH_SCOPES,
                                            null, 0, 0, 0
                                        )
                                    } catch (e: Exception) {
                                        setAuthorized(false)
                                        onDone(false, e.localizedMessage ?: "Autorisation Google impossible.")
                                    }
                                } else {
                                    setAuthorized(false)
                                    onDone(false, "Écran d’autorisation Google indisponible.")
                                }
                            } else {
                                setAuthorized(false)
                                onDone(false, null)
                            }
                        } else {
                            if (targetEmail.contains("@")) saveAccount(targetEmail, authorized = true)
                            else setAuthorized(true)
                            cacheAccessToken(result.accessToken, targetEmail.ifBlank { email() })
                            onDone(true, null)
                        }
                    }
                    .addOnFailureListener { exc ->
                        if (bindAccount && targetEmail.contains("@")) {
                            runAttempt(bindAccount = false)
                        } else {
                            setAuthorized(false)
                            onDone(false, exc.localizedMessage ?: exc.javaClass.simpleName)
                        }
                    }
            } catch (e: Throwable) {
                if (bindAccount && targetEmail.contains("@")) {
                    runAttempt(bindAccount = false)
                } else {
                    setAuthorized(false)
                    onDone(false, e.localizedMessage ?: e.javaClass.simpleName)
                }
            }
        }

        runAttempt(bindAccount = targetEmail.contains("@"))
    }

    /** Handles the result of REQ_GOOGLE_AUTH_SCOPES launched by ensureWorkspaceAuthorization. */
    fun handleAuthorizationResult(
        activity: Activity,
        resultCode: Int,
        data: Intent?,
        fallbackEmail: String = ""
    ): Pair<Boolean, String?> {
        if (resultCode != Activity.RESULT_OK || data == null) {
            setAuthorized(false)
            return false to "Autorisation Google annulée."
        }
        return try {
            val res = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
            val token = res.accessToken
            val ok = !token.isNullOrBlank()
            val acct = email().ifBlank { pendingEmailHint }.ifBlank { fallbackEmail }.trim()
            if (ok && acct.contains("@")) {
                saveAccount(acct, authorized = true)
            } else {
                setAuthorized(ok)
            }
            if (ok) cacheAccessToken(token, acct)
            pendingEmailHint = ""
            ok to if (ok) null else "Jeton d’accès Google non reçu."
        } catch (e: Exception) {
            setAuthorized(false)
            false to (e.localizedMessage ?: "Autorisation Google échouée.")
        }
    }

    /** Called from the agent worker thread only; never log or return the token in model-facing output. */
    @JvmStatic
    fun accessToken(): String {
        val account = email()
        require(account.isNotBlank()) { "Connecte d'abord Google Workspace dans Connecteurs." }
        readCachedToken(account)?.let { return it }

        val scopes = WORKSPACE_SCOPES.joinToString(" ")
        var authUtilError: Throwable? = null
        try {
            val tok = GoogleAuthUtil.getToken(app, Account(account, "com.google"), "oauth2:$scopes")
            if (tok.isNotBlank()) {
                cacheAccessToken(tok, account)
                setAuthorized(true)
                return tok
            }
        } catch (e: UserRecoverableAuthException) {
            authUtilError = e
        } catch (e: Throwable) {
            authUtilError = e
        }

        // Fallback: ask Play Services AuthorizationClient silently on the worker thread.
        for (bind in booleanArrayOf(true, false)) {
            try {
                val res = Tasks.await(
                    Identity.getAuthorizationClient(app).authorize(buildAuthRequest(account, bind)),
                    12,
                    TimeUnit.SECONDS
                )
                val tok = res.accessToken
                if (!res.hasResolution() && !tok.isNullOrBlank()) {
                    cacheAccessToken(tok, account)
                    setAuthorized(true)
                    return tok
                }
            } catch (_: Throwable) {
            }
        }

        setAuthorized(false)
        if (authUtilError != null) throw authUtilError
        throw IllegalStateException("Autorisation Google Drive requise. Ouvre Connecteurs → Google Workspace.")
    }

    @JvmStatic
    fun clear() {
        invalidateAccessToken()
        pendingEmailHint = ""
        if (::app.isInitialized) {
            prefs().edit()
                .remove(KEY_EMAIL)
                .putBoolean(KEY_AUTHORIZED, false)
                .putBoolean(KEY_MANUAL_DISCONNECT, true)
                .commit()
        }
    }
}

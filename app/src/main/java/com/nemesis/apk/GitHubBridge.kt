package com.nemesis.apk

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Native GitHub connector metadata & Android Keystore AES-GCM encrypted PAT.
 * Raw tokens are never exposed in status() or logs; only worker-thread REST calls read token().
 */
object GitHubBridge {
    private const val ALIAS = "nemesis.github.pat.aes.v1"
    private const val PREFS = "connector_github_v1"
    private lateinit var app: Context

    fun init(context: Context) {
        app = context.applicationContext
    }

    private fun ready(): Boolean = ::app.isInitialized
    private fun prefs() = app.getSharedPreferences(
        AccountScope.prefsName(PREFS, AccountScope.currentScope(app)),
        Context.MODE_PRIVATE
    )
    fun migrateForScope(scope: String) {
        if (!ready()) return
        AccountScope.migrateLegacyPrefsOnce(app, PREFS, scope)
    }

    private fun aes(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }

    private fun seal(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, aes())
        }
        val payload = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun unseal(encoded: String): String {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        require(raw.size > 12) { "Jeton GitHub chiffré corrompu." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, aes(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        return String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
    }

    @JvmStatic
    fun saveToken(rawToken: String, login: String = "", name: String = "", avatarUrl: String = "") {
        check(ready()) { "GitHubBridge non initialisé." }
        val clean = rawToken.trim()
        require(Regex("[!-~]{12,512}").matches(clean)) {
            "Jeton GitHub invalide : vérifiez le collage (ghp_… ou github_pat_…)."
        }
        val sealed = seal(clean)
        val ed = prefs().edit()
            .putString("sealed_token", sealed)
            .putString("login", login.trim().take(120))
            .putString("name", name.trim().take(120))
            .putString("avatar_url", avatarUrl.trim().take(400))
            .putLong("updated_at", System.currentTimeMillis())
        check(ed.commit())
    }

    @JvmStatic
    fun updateProfile(login: String, name: String = "", avatarUrl: String = "") {
        if (!ready() || !configured()) return
        prefs().edit()
            .putString("login", login.trim().take(120))
            .putString("name", name.trim().take(120))
            .putString("avatar_url", avatarUrl.trim().take(400))
            .putLong("verified_at", System.currentTimeMillis())
            .commit()
    }

    @JvmStatic
    fun login(): String = if (ready()) prefs().getString("login", "").orEmpty() else ""

    @JvmStatic
    fun configured(): Boolean = ready() && prefs().contains("sealed_token")

    @JvmStatic
    fun status(): String {
        if (!ready()) {
            return JSONObject().put("configured", false).put("account", "").put("login", "").toString()
        }
        val p = prefs()
        val ok = p.contains("sealed_token")
        val login = if (ok) p.getString("login", "").orEmpty() else ""
        val name = if (ok) p.getString("name", "").orEmpty() else ""
        val avatar = if (ok) p.getString("avatar_url", "").orEmpty() else ""
        val verifiedAt = if (ok) p.getLong("verified_at", 0L) else 0L
        return JSONObject()
            .put("configured", ok)
            .put("login", login)
            .put("name", name)
            .put("account", if (login.isNotBlank()) "@$login" else if (ok) "Jeton enregistré" else "")
            .put("avatar_url", avatar)
            .put("verified_at", verifiedAt)
            .toString()
    }

    /** Called from the agent worker thread only; never log or return the token in model output. */
    @JvmStatic
    fun token(): String {
        check(ready()) { "GitHubBridge non initialisé." }
        val sealed = prefs().getString("sealed_token", null)
            ?: throw IllegalStateException("Configure d'abord GitHub dans Connecteurs.")
        return unseal(sealed)
    }

    @JvmStatic
    fun clear() {
        if (!ready()) return
        prefs().edit().clear().commit()
    }
}

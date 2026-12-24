package com.nemesis.apk

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Only encrypted key material is persisted; optional TOKEN_HABOR secret is read from BuildConfig.
 * Supports built-in NemApi, TokenHarbor, and unlimited user-defined OpenAI-compatible custom providers.
 */
internal object InferenceStore {
    const val NEM = "nemapi"
    const val TH = "tokenharbor"
    const val OFF = "off"
    const val CUSTOM_PREFIX = "custom:"
    const val KEY_NONE = "none"
    const val KEY_ENV = "env"
    const val KEY_CUSTOM = "custom"

    private const val ALIAS = "nemesis.tokenharbor.aes.v1"
    private const val PLACEHOLDER = "TOKEN_HABOR_DEFAULT_VALUE"
    private const val CUSTOM_LIST_KEY = "custom_providers_v1"

    private fun prefs(c: Context) = c.getSharedPreferences("inference_v1", Context.MODE_PRIVATE)

    fun isCustom(id: String): Boolean = id.startsWith(CUSTOM_PREFIX)
    fun supportsSubagents(id: String): Boolean = id == TH || isCustom(id)

    fun bundledKey(): String {
        val raw = try { BuildConfig.TOKEN_HABOR.trim() } catch (_: Throwable) { "" }
        return if (raw.isNotEmpty() && raw != PLACEHOLDER && Regex("[!-~]{8,512}").matches(raw)) raw else ""
    }

    fun hasBundledKey(): Boolean = bundledKey().isNotEmpty()

    fun keySource(c: Context): String = when {
        prefs(c).contains("sealed") -> KEY_CUSTOM
        hasBundledKey() -> KEY_ENV
        else -> KEY_NONE
    }

    fun engine(c: Context) = prefs(c).getString("engine", NEM) ?: NEM

    fun title(c: Context): String {
        val id = engine(c)
        return when {
            id == NEM -> "NemApi"
            id == TH -> "TokenHarbor"
            isCustom(id) -> customProvider(c, id)?.optString("name")?.ifBlank { "Provider personnalisé" } ?: "Provider personnalisé"
            else -> "Aucun moteur"
        }
    }

    fun hasKey(c: Context) = prefs(c).contains("sealed") || hasBundledKey()
    fun selected(c: Context) = prefs(c).getString("model", "").orEmpty()

    fun activeModelLabel(c: Context): String {
        val id = engine(c)
        return when {
            id == TH -> shortModelName(selected(c))
            isCustom(id) -> {
                val p = customProvider(c, id)
                val m = p?.optString("model").orEmpty()
                if (m.isNotBlank()) "${p?.optString("name").orEmpty().take(12)} · ${shortModelName(m)}" else title(c)
            }
            else -> title(c)
        }
    }

    fun shortModelName(id: String): String {
        val raw = id.trim()
        if (raw.isBlank()) return "Choisir un modèle"
        val isFree = raw.endsWith(":free", ignoreCase = true)
        val afterSlash = raw.substringAfterLast('/')
        val base = if (isFree) afterSlash.removeSuffix(":free").removeSuffix(":FREE") else afterSlash
        val compact = base.take(22).trimEnd('-', '_', '.')
        return if (isFree) "$compact · free" else compact
    }

    fun pickDefaultFreeModel(a: JSONArray): String? {
        val all = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id")?.takeIf(String::isNotBlank) }
        if (all.isEmpty()) return null
        val free = all.filter { it.endsWith(":free", ignoreCase = true) }
        if (free.isNotEmpty()) {
            val preferred = listOf("deepseek", "qwen", "gemini", "llama", "mistral", "gemma", "gpt")
            for (hint in preferred) {
                free.firstOrNull { it.contains(hint, ignoreCase = true) }?.let { return it }
            }
            return free.first()
        }
        return all.first()
    }

    fun revision(c: Context) = prefs(c).getLong("revision", 0L)
    fun models(c: Context) = JSONArray(prefs(c).getString("catalog", "[]") ?: "[]")

    fun model(c: Context, id: String = selected(c)): JSONObject? {
        val a = models(c)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("id") == id }
    }

    fun tuning(c: Context, id: String = selected(c)) = JSONObject(prefs(c).getString("cfg:$id", "{}") ?: "{}")

    private fun aes(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }

    private fun seal(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, aes()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun unseal(encoded: String): String {
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, aes(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        return String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
    }

    @Synchronized fun saveKey(c: Context, value: String) {
        val v = value.trim()
        require(Regex("[!-~]{8,512}").matches(v)) { "Clé invalide : vérifiez le collage." }
        val sealed = seal(v)
        val keep = if (engine(c) == TH) OFF else engine(c)
        val rev = revision(c) + 1
        val savedCustom = prefs(c).getString(CUSTOM_LIST_KEY, "[]") ?: "[]"
        val customKeys = prefs(c).all.filterKeys { it.startsWith("custom_key:") }
        val ed = prefs(c).edit().clear()
            .putString("sealed", sealed)
            .putString("engine", keep)
            .putLong("revision", rev)
            .putString(CUSTOM_LIST_KEY, savedCustom)
        customKeys.forEach { (k, vAny) -> if (vAny is String) ed.putString(k, vAny) }
        check(ed.commit())
    }

    @Synchronized fun forget(c: Context) {
        val keep = if (engine(c) == TH && !hasBundledKey()) OFF else engine(c)
        val rev = revision(c) + 1
        val savedCustom = prefs(c).getString(CUSTOM_LIST_KEY, "[]") ?: "[]"
        val customKeys = prefs(c).all.filterKeys { it.startsWith("custom_key:") }
        val ed = prefs(c).edit().clear()
            .putString("engine", keep)
            .putLong("revision", rev)
            .putString(CUSTOM_LIST_KEY, savedCustom)
        customKeys.forEach { (k, vAny) -> if (vAny is String) ed.putString(k, vAny) }
        check(ed.commit())
    }

    @Synchronized fun readKey(c: Context, expected: Long): String {
        val cur = engine(c)
        if (isCustom(cur)) {
            return readCustomKey(c, cur)
        }
        check(expected == revision(c)) { "La clé a changé." }
        val encoded = prefs(c).getString("sealed", null)
        if (encoded != null) return unseal(encoded)
        val env = bundledKey()
        if (env.isNotEmpty()) return env
        error("Clé non configurée.")
    }

    // --- Custom OpenAI-compatible Providers ---

    fun customProviders(c: Context): List<JSONObject> {
        val arr = try { JSONArray(prefs(c).getString(CUSTOM_LIST_KEY, "[]") ?: "[]") } catch (_: Throwable) { JSONArray() }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    fun customProvider(c: Context, id: String): JSONObject? =
        customProviders(c).firstOrNull { it.optString("id") == id }

    fun hasCustomKey(c: Context, id: String): Boolean =
        prefs(c).contains("custom_key:$id")

    @Synchronized fun saveCustomProvider(
        c: Context,
        existingId: String? = null,
        name: String,
        baseUrl: String,
        model: String,
        apiKey: String?,
        temperature: Double = 0.2,
        maxTokens: Int = 4096,
        contextLength: Int = 128000,
        topP: Double = 0.9,
        toolsEnabled: Boolean = true,
        reasoningEffort: String = ""
    ): String {
        val cleanName = name.trim().take(40)
        require(cleanName.isNotEmpty()) { "Indiquez un nom pour le provider." }
        val cleanUrl = baseUrl.trim().trimEnd('/')
        require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) {
            "L’URL de base doit commencer par https:// ou http://"
        }
        val cleanModel = model.trim().take(180)
        require(cleanModel.isNotEmpty()) { "Indiquez un identifiant de modèle." }

        val id = existingId?.takeIf { isCustom(it) } ?: (CUSTOM_PREFIX + UUID.randomUUID().toString().take(8))
        val keyTrim = apiKey?.trim().orEmpty()
        if (keyTrim.isNotEmpty()) {
            require(Regex("[!-~]{4,512}").matches(keyTrim)) { "Clé API invalide : vérifiez les caractères." }
        } else if (existingId == null && !cleanUrl.startsWith("http://127.0.0.1") && !cleanUrl.startsWith("http://localhost")) {
            require(hasCustomKey(c, id)) { "Indiquez une clé API (ou utilisez http://localhost pour un serveur sans clé)." }
        }

        val entry = JSONObject()
            .put("id", id)
            .put("name", cleanName)
            .put("base_url", cleanUrl)
            .put("model", cleanModel)
            .put("temperature", temperature.coerceIn(0.0, 2.0))
            .put("max_tokens", maxTokens.coerceIn(64, 131072))
            .put("context_length", contextLength.coerceIn(2048, 2_000_000))
            .put("top_p", topP.coerceIn(0.05, 1.0))
            .put("tools_enabled", toolsEnabled)
            .put("reasoning_effort", reasoningEffort.trim())

        val list = customProviders(c).filter { it.optString("id") != id }.toMutableList()
        list.add(entry)
        val arr = JSONArray()
        list.forEach { arr.put(it) }

        val ed = prefs(c).edit()
            .putString(CUSTOM_LIST_KEY, arr.toString())
            .putLong("revision", revision(c) + 1)
        if (keyTrim.isNotEmpty()) {
            ed.putString("custom_key:$id", seal(keyTrim))
        }
        check(ed.commit())
        return id
    }

    @Synchronized fun deleteCustomProvider(c: Context, id: String) {
        val list = customProviders(c).filter { it.optString("id") != id }
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        val ed = prefs(c).edit()
            .putString(CUSTOM_LIST_KEY, arr.toString())
            .remove("custom_key:$id")
            .putLong("revision", revision(c) + 1)
        if (engine(c) == id) ed.putString("engine", NEM)
        check(ed.commit())
        RuntimeUse.selectionChanged(c.applicationContext)
    }

    @Synchronized fun readCustomKey(c: Context, id: String): String {
        val encoded = prefs(c).getString("custom_key:$id", null)
        if (encoded != null) return unseal(encoded)
        val url = customProvider(c, id)?.optString("base_url").orEmpty()
        if (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) return "local-no-key"
        error("Clé API manquante pour ce provider.")
    }

    @Synchronized fun cache(c: Context, rev: Long, a: JSONArray): Boolean {
        if (rev != revision(c) || !hasKey(c)) return false
        val e = prefs(c).edit().putString("catalog", a.toString())
        val id = selected(c)
        val validExisting = id.isNotBlank() && (0 until a.length()).any { a.getJSONObject(it).optString("id") == id }
        if (!validExisting) {
            val fallback = pickDefaultFreeModel(a)
            if (fallback != null) {
                e.putString("model", fallback)
            } else {
                e.remove("model")
                if (engine(c) == TH) e.putString("engine", OFF)
            }
        }
        return e.commit()
    }

    @Synchronized fun choose(c: Context, id: String) {
        check(model(c, id) != null)
        prefs(c).edit().putString("model", id).apply()
    }

    @Synchronized fun update(c: Context, id: String, cfg: JSONObject) {
        require(id == selected(c) && model(c, id) != null)
        prefs(c).edit().putString("cfg:$id", cfg.toString()).apply()
    }

    @Synchronized fun select(c: Context, id: String): Boolean {
        if (id == TH && hasKey(c) && model(c) == null) {
            pickDefaultFreeModel(models(c))?.let { prefs(c).edit().putString("model", it).commit() }
        }
        val valid = when {
            id == NEM || id == OFF -> true
            id == TH -> hasKey(c) && model(c) != null
            isCustom(id) -> customProvider(c, id) != null
            else -> false
        }
        if (!valid) return false
        prefs(c).edit().putString("engine", id).apply()
        RuntimeUse.selectionChanged(c.applicationContext)
        return true
    }

    data class Route(val engine: String, val settings: String, val rev: Long)

    @Synchronized fun route(c: Context): Route {
        val id = engine(c)
        val opts = when {
            id == TH -> tuning(c)
                .put("model", model(c) ?: JSONObject())
                .put("provider_id", TH)
                .put("allow_subagents", true)
                .toString()
            isCustom(id) -> {
                val p = customProvider(c, id) ?: JSONObject()
                val modelObj = JSONObject()
                    .put("id", p.optString("model"))
                    .put("context", p.optInt("context_length", 128000))
                JSONObject()
                    .put("model", modelObj)
                    .put("provider_id", id)
                    .put("base_url", p.optString("base_url"))
                    .put("temperature", p.optDouble("temperature", 0.2))
                    .put("output", p.optInt("max_tokens", 4096))
                    .put("context", p.optInt("context_length", 128000))
                    .put("top_p", p.optDouble("top_p", 0.9))
                    .put("tools_enabled", p.optBoolean("tools_enabled", true))
                    .put("effort", p.optString("reasoning_effort", ""))
                    .put("allow_subagents", p.optBoolean("tools_enabled", true))
                    .put("images", true)
                    .put("media", true)
                    .toString()
            }
            else -> "{}"
        }
        return Route(id, opts, revision(c))
    }
}

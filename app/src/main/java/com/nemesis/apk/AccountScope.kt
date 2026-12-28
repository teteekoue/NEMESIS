package com.nemesis.apk

import android.content.Context

/**
 * Single source of truth for strict account data isolation across:
 * - Google accounts (each UID gets its own isolated SQLite DB, profile, providers & connectors)
 * - Local mode (strictly device-local scope "local", never synced to or mixed with Google accounts)
 */
internal object AccountScope {
    const val MODE_NONE = ""
    const val MODE_GOOGLE = "google"
    const val MODE_LOCAL = "local"
    const val SCOPE_LOCAL = "local"

    private const val PREFS = "nemesis_account_scope"
    private const val KEY_MODE = "auth_mode"
    private const val KEY_ACTIVE_SCOPE = "active_scope"
    private const val KEY_LEGACY_MIGRATED_PREFIX = "legacy_migrated_"

    @Volatile
    private var cachedScope: String = SCOPE_LOCAL

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun authMode(context: Context): String =
        prefs(context).getString(KEY_MODE, MODE_NONE).orEmpty()

    fun setAuthMode(context: Context, mode: String) {
        val clean = when (mode) {
            MODE_GOOGLE, MODE_LOCAL -> mode
            else -> MODE_NONE
        }
        prefs(context).edit().putString(KEY_MODE, clean).commit()
    }

    fun isLocalMode(context: Context): Boolean =
        authMode(context) == MODE_LOCAL

    fun scopeForUser(uid: String?): String {
        val clean = uid?.trim().orEmpty().replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(80)
        return if (clean.isNotEmpty()) "user_$clean" else SCOPE_LOCAL
    }

    fun currentScope(): String = cachedScope

    fun currentScope(context: Context): String {
        val stored = prefs(context).getString(KEY_ACTIVE_SCOPE, SCOPE_LOCAL).orEmpty().ifBlank { SCOPE_LOCAL }
        cachedScope = stored
        return stored
    }

    fun setActiveScope(context: Context, scope: String): String {
        val clean = scope.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(96).ifBlank { SCOPE_LOCAL }
        cachedScope = clean
        prefs(context).edit().putString(KEY_ACTIVE_SCOPE, clean).commit()
        return clean
    }

    fun prefsName(base: String, scope: String = cachedScope): String {
        val clean = scope.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(96).ifBlank { SCOPE_LOCAL }
        return "${base}__${clean}"
    }

    /**
     * One-time copy of a legacy unscoped SharedPreferences file into the first active scope.
     * Prevents losing user settings on upgrade while guaranteeing future accounts start clean.
     */
    fun migrateLegacyPrefsOnce(context: Context, legacyName: String, targetScope: String) {
        val p = prefs(context)
        val flag = "$KEY_LEGACY_MIGRATED_PREFIX$legacyName"
        if (p.getBoolean(flag, false)) return
        val app = context.applicationContext
        val legacy = app.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
        val all = legacy.all
        if (all.isNotEmpty()) {
            val dest = app.getSharedPreferences(prefsName(legacyName, targetScope), Context.MODE_PRIVATE)
            if (dest.all.isEmpty()) {
                val ed = dest.edit()
                for ((k, v) in all) {
                    when (v) {
                        is String -> ed.putString(k, v)
                        is Boolean -> ed.putBoolean(k, v)
                        is Int -> ed.putInt(k, v)
                        is Long -> ed.putLong(k, v)
                        is Float -> ed.putFloat(k, v)
                        is Set<*> -> @Suppress("UNCHECKED_CAST") ed.putStringSet(k, v as Set<String>)
                    }
                }
                ed.commit()
            }
        }
        p.edit().putBoolean(flag, true).commit()
    }
}

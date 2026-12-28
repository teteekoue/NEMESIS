package com.nemesis.apk

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fast Android-native computer-use bridge.
 * Optimizations:
 * - 60s in-memory launcher app cache (eliminates repeated PackageManager IPC stalls)
 * - launch_app accepts either a package name or a human app label (e.g. "Chrome", "Paramètres")
 * - batch action chains multiple UI operations in one round-trip
 * - optional compact screen snapshot returned directly after UI actions (cuts LLM turns in half)
 */
object AndroidComputerBridge {
    @Volatile private var app: Context? = null
    @Volatile private var appsCache: List<AppEntry> = emptyList()
    @Volatile private var appsCacheAt: Long = 0L
    private const val APPS_CACHE_TTL_MS = 60_000L

    private data class AppEntry(val label: String, val pkg: String, val activity: String)

    @JvmStatic fun init(context: Context) { app = context.applicationContext }

    @JvmStatic fun accessibilityEnabled(): Boolean {
        val context = app ?: return false
        return try {
            val enabled = Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
            if (!enabled) return false
            val services = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            services.split(':').any { it.equals(ComponentName(context, NemesisAccessibilityService::class.java).flattenToString(), true) }
        } catch (_: Exception) { false }
    }

    @JvmStatic fun openAccessibilitySettings(): String {
        val context = app ?: return JSONObject().put("success", false).put("error", "Application non initialisée").toString()
        return try {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            JSONObject().put("success", true).put("opened", "accessibility_settings").toString()
        } catch (_: Exception) { JSONObject().put("success", false).put("error", "Réglages Accessibilité indisponibles").toString() }
    }

    @JvmStatic fun canDrawOverlay(): Boolean = app?.let { ComputerUseOverlay.canDraw(it) } ?: false

    @JvmStatic fun openOverlaySettings(): String {
        val context = app ?: return error("Application non initialisée")
        return if (ComputerUseOverlay.openPermissionSettings(context)) {
            JSONObject().put("success", true).put("opened", "overlay_settings").toString()
        } else {
            error("Réglages de superposition indisponibles")
        }
    }

    /** JSON-only API called by the Python agent. */
    @JvmStatic fun execute(action: String, argumentsJson: String): String {
        val args = try { JSONObject(argumentsJson) } catch (_: Exception) { JSONObject() }
        val context = app ?: return error("Pont Android non initialisé")
        val leavesApp = action in setOf("launch_app", "open_url", "share_text", "home", "recents", "notifications")
        if (action !in setOf("list_apps", "accessibility_status")) {
            val label = when (action) {
                "launch_app" -> "Ouverture : ${args.optString("package").ifBlank { args.optString("query") }.ifBlank { args.optString("text") }.substringAfterLast('.').take(20)}"
                "open_url" -> "Ouverture du lien…"
                "share_text" -> "Partage en cours…"
                "click_text", "long_click_text" -> "Clic : ${args.optString("text").take(22)}"
                "type_text", "click_and_type" -> "Saisie de texte…"
                "scroll", "swipe" -> "Défilement…"
                "tap" -> "Appui à l’écran…"
                "wait_text" -> "Attente : ${args.optString("text").take(20)}"
                "back" -> "Retour…"
                "home" -> "Écran d’accueil…"
                "recents" -> "Applications récentes…"
                "notifications" -> "Notifications…"
                "batch" -> "Actions en cours…"
                else -> "Lecture de l’écran…"
            }
            ComputerUseOverlay.markComputerUseAction(context, label, leavesApp)
        }
        return try {
            when (action) {
                "batch" -> executeBatch(context, args).toString()
                "list_apps" -> listApps(context, args.optString("query", ""), args.optBoolean("refresh", false))
                "launch_app" -> {
                    val res = launchApp(context, args.optString("package", "").ifBlank { args.optString("query", "") }.ifBlank { args.optString("text", "") })
                    maybeAttachSnapshot(res, args, defaultWaitMs = 450L)
                    res.toString()
                }
                "open_url" -> {
                    val res = openUrl(context, args.optString("url", ""))
                    maybeAttachSnapshot(res, args, defaultWaitMs = 350L)
                    res.toString()
                }
                "share_text" -> shareText(context, args.optString("text", ""), args.optString("title", "Partager avec"))
                "accessibility_status" -> JSONObject().put("success", true).put("enabled", accessibilityEnabled()).toString()
                "ui_snapshot", "click_text", "long_click_text", "type_text", "click_and_type", "wait_text", "scroll", "tap", "swipe", "back", "home", "recents", "notifications" -> {
                    val res = NemesisAccessibilityService.perform(action, args)
                    if (action != "ui_snapshot" && action != "wait_text") {
                        val defaultWait = when (action) {
                            "type_text", "click_and_type" -> 80L
                            "scroll", "swipe" -> 180L
                            else -> 140L
                        }
                        maybeAttachSnapshot(res, args, defaultWaitMs = defaultWait)
                    }
                    res.toString()
                }
                else -> error("Action Android inconnue")
            }
        } catch (_: SecurityException) { error("Action refusée par Android ou par l’application cible") }
        catch (_: Exception) { error("Action Android impossible") }
    }

    private fun executeBatch(context: Context, args: JSONObject): JSONObject {
        val steps = args.optJSONArray("steps") ?: return JSONObject().put("success", false).put("error", "Liste steps requise")
        val limit = minOf(steps.length(), 10)
        val results = JSONArray()
        var allOk = true
        for (i in 0 until limit) {
            val step = steps.optJSONObject(i) ?: continue
            val act = step.optString("action").trim()
            if (act.isEmpty() || act == "batch") continue
            val waitBefore = step.optLong("wait_before_ms", 0L).coerceIn(0L, 1500L)
            if (waitBefore > 0L) try { Thread.sleep(waitBefore) } catch (_: InterruptedException) {}
            val stepArgs = JSONObject(step.toString()).apply { put("snapshot", false) }
            val stepRes = JSONObject(execute(act, stepArgs.toString()))
            results.put(JSONObject().put("action", act).put("success", stepRes.optBoolean("success")).apply {
                stepRes.optString("error").takeIf { it.isNotBlank() }?.let { put("error", it) }
                stepRes.optString("package").takeIf { it.isNotBlank() }?.let { put("package", it) }
                stepRes.optString("matched").takeIf { it.isNotBlank() }?.let { put("matched", it) }
            })
            if (!stepRes.optBoolean("success")) {
                allOk = false
                if (!step.optBoolean("continue_on_error", false)) break
            }
            val waitAfter = step.optLong("wait_ms", if (act == "launch_app") 450L else 120L).coerceIn(0L, 2000L)
            if (waitAfter > 0L && i < limit - 1) try { Thread.sleep(waitAfter) } catch (_: InterruptedException) {}
        }
        val out = JSONObject().put("success", allOk).put("action", "batch").put("results", results)
        if (args.optBoolean("snapshot", true) && accessibilityEnabled()) {
            val snap = NemesisAccessibilityService.perform("ui_snapshot", JSONObject().put("compact", true).put("max_nodes", 75))
            if (snap.optBoolean("success")) out.put("screen", snap)
        }
        return out
    }

    private fun maybeAttachSnapshot(result: JSONObject, args: JSONObject, defaultWaitMs: Long) {
        if (!result.optBoolean("success") || !args.optBoolean("snapshot", true)) return
        if (!accessibilityEnabled()) return
        val waitMs = if (args.has("wait_ms")) args.optLong("wait_ms", defaultWaitMs).coerceIn(0L, 2000L) else defaultWaitMs
        if (waitMs > 0L) try { Thread.sleep(waitMs) } catch (_: InterruptedException) {}
        val snap = NemesisAccessibilityService.perform("ui_snapshot", JSONObject().put("compact", true).put("max_nodes", 75))
        if (snap.optBoolean("success")) result.put("screen", snap)
    }

    private fun getCachedApps(context: Context, forceRefresh: Boolean = false): List<AppEntry> {
        val now = System.currentTimeMillis()
        val cached = appsCache
        if (!forceRefresh && cached.isNotEmpty() && (now - appsCacheAt) < APPS_CACHE_TTL_MS) {
            return cached
        }
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = try { pm.queryIntentActivities(launcher, 0) } catch (_: Exception) { emptyList() }
        val built = apps.asSequence().mapNotNull { resolve ->
            val pkg = resolve.activityInfo?.packageName ?: return@mapNotNull null
            val label = try { resolve.loadLabel(pm).toString() } catch (_: Exception) { pkg }
            AppEntry(label.take(100), pkg, resolve.activityInfo.name)
        }.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }.toList()
        appsCache = built
        appsCacheAt = now
        return built
    }

    private fun listApps(context: Context, query: String, refresh: Boolean): String {
        val needle = query.trim().take(80)
        val rows = getCachedApps(context, refresh).asSequence()
            .filter { needle.isEmpty() || it.label.contains(needle, true) || it.pkg.contains(needle, true) }
            .take(200)
        val result = JSONArray()
        rows.forEach { result.put(JSONObject().put("label", it.label).put("package", it.pkg)) }
        return JSONObject().put("success", true).put("apps", result).put("count", result.length()).toString()
    }

    private fun openUrl(context: Context, raw: String): JSONObject {
        val value = raw.trim().take(2048)
        val uri = try { android.net.Uri.parse(value) } catch (_: Exception) { null }
        if (uri == null || uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank() || !uri.userInfo.isNullOrBlank()) {
            return JSONObject().put("success", false).put("error", "URL publique HTTP(S) requise")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(context.packageManager) == null) {
            return JSONObject().put("success", false).put("error", "Aucun navigateur ou gestionnaire compatible")
        }
        context.startActivity(intent)
        return JSONObject().put("success", true).put("action", "open_url").put("host", uri.host).put("opened", true)
    }

    private fun shareText(context: Context, text: String, title: String): String {
        val value = text.trim()
        if (value.isEmpty() || value.length > 5000) return JSONObject().put("success", false).put("error", "Texte requis (5 000 caractères maximum)").toString()
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value)
        context.startActivity(Intent.createChooser(send, title.take(80)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return JSONObject().put("success", true).put("action", "share_text").put("draft_opened", true).put("sent", false).toString()
    }

    private fun launchApp(context: Context, packageOrName: String): JSONObject {
        val raw = packageOrName.trim().take(120)
        if (raw.isEmpty()) return JSONObject().put("success", false).put("error", "Package ou nom d’application requis")
        var resolvedPkg = raw
        if (!raw.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) {
            // Fast name resolution via cached launcher list (avoids an extra list_apps LLM round-trip)
            val apps = getCachedApps(context)
            val match = apps.firstOrNull { it.label.equals(raw, true) }
                ?: apps.firstOrNull { it.label.contains(raw, true) }
                ?: apps.firstOrNull { it.pkg.contains(raw, true) }
                ?: return JSONObject().put("success", false).put("error", "Application introuvable : $raw")
            resolvedPkg = match.pkg
        }
        val intent = try { context.packageManager.getLaunchIntentForPackage(resolvedPkg) } catch (_: Exception) { null }
            ?: return JSONObject().put("success", false).put("error", "Application absente ou sans écran de lancement : $resolvedPkg")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return JSONObject().put("success", true).put("package", resolvedPkg).put("launched", true)
    }

    private fun error(message: String) = JSONObject().put("success", false).put("error", message).toString()
}

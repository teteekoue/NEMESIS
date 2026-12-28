package com.nemesis.apk

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Optional user-enabled accessibility service optimized for low-latency Android control.
 * Never reads password fields or captures screenshots.
 */
class NemesisAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() { super.onServiceConnected(); instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* Pull-based on explicit tool calls. */ }
    override fun onInterrupt() { }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    private fun performOnMain(action: String, args: JSONObject): JSONObject {
        if (action in listOf("back", "home", "recents", "notifications")) {
            val global = when (action) {
                "back" -> GLOBAL_ACTION_BACK
                "home" -> GLOBAL_ACTION_HOME
                "recents" -> GLOBAL_ACTION_RECENTS
                else -> GLOBAL_ACTION_NOTIFICATIONS
            }
            return JSONObject().put("success", performGlobalAction(global)).put("action", action)
        }
        val root = rootInActiveWindow ?: return failure("Aucune fenêtre Android active")
        if (action == "ui_snapshot") {
            val compact = args.optBoolean("compact", true)
            val cap = args.optInt("max_nodes", 75).coerceIn(20, 160)
            return try {
                val nodes = JSONArray()
                collect(root, nodes, 0, cap, compact)
                JSONObject()
                    .put("success", true)
                    .put("package", root.packageName?.toString().orEmpty())
                    .put("count", nodes.length())
                    .put("nodes", nodes)
            } finally { safeRecycle(root) }
        }
        return try {
            when (action) {
                "click_text" -> clickText(root, args.optString("text", ""))
                "long_click_text" -> longClickText(root, args.optString("text", ""))
                "type_text" -> typeText(root, args.optString("text", ""), args.optBoolean("submit", false))
                "click_and_type" -> clickAndType(root, args.optString("target", args.optString("query", "")), args.optString("text", ""), args.optBoolean("submit", false))
                "scroll" -> scroll(root, args.optString("direction", "down"))
                "tap" -> gesture(args.optDouble("x", -1.0), args.optDouble("y", -1.0), null, null, 40)
                "swipe" -> gesture(args.optDouble("x1", -1.0), args.optDouble("y1", -1.0), args.optDouble("x2", -1.0), args.optDouble("y2", -1.0), args.optLong("duration_ms", 220).coerceIn(80, 1200))
                else -> failure("Action Accessibilité inconnue")
            }
        } finally { safeRecycle(root) }
    }

    private fun findByTextOrDesc(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val text = query.trim().take(160)
        if (text.isEmpty()) return null
        val fast = try { root.findAccessibilityNodeInfosByText(text).orEmpty() } catch (_: Exception) { emptyList() }
        val exact = fast.firstOrNull {
            !it.isPassword && (it.text?.toString()?.equals(text, true) == true || it.contentDescription?.toString()?.equals(text, true) == true)
        }
        val match = exact ?: fast.firstOrNull { !it.isPassword }
        if (match != null) {
            val copy = AccessibilityNodeInfo.obtain(match)
            fast.forEach { safeRecycle(it) }
            return copy
        }
        fast.forEach { safeRecycle(it) }
        // Fallback DFS matching contentDescription (Android's findAccessibilityNodeInfosByText skips icon buttons)
        return dfsFindMatch(root, text, 0)
    }

    private fun dfsFindMatch(node: AccessibilityNodeInfo, needle: String, depth: Int): AccessibilityNodeInfo? {
        if (depth > 26 || node.isPassword) return null
        val t = node.text?.toString().orEmpty()
        val d = node.contentDescription?.toString().orEmpty()
        if (t.contains(needle, true) || d.contains(needle, true)) {
            return AccessibilityNodeInfo.obtain(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = dfsFindMatch(child, needle, depth + 1)
            safeRecycle(child)
            if (found != null) return found
        }
        return null
    }

    private fun clickText(root: AccessibilityNodeInfo, query: String): JSONObject {
        val text = query.trim().take(160)
        if (text.isEmpty()) return failure("Texte cible requis")
        val match = findByTextOrDesc(root, text) ?: return failure("Élément introuvable : $text")
        var clickable: AccessibilityNodeInfo? = match
        var ownedParent: AccessibilityNodeInfo? = null
        while (clickable != null && !clickable.isClickable) {
            val next = clickable.parent
            if (ownedParent != null) safeRecycle(ownedParent)
            ownedParent = next
            clickable = next
        }
        val target = clickable ?: match
        var ok = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (!ok) {
            // Fast fallback tap at center bounds when target ignores ACTION_CLICK
            val r = Rect(); target.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0) {
                ok = gesture(r.exactCenterX().toDouble(), r.exactCenterY().toDouble(), null, null, 40).optBoolean("success")
            }
        }
        safeRecycle(ownedParent)
        safeRecycle(match)
        return JSONObject().put("success", ok).put("action", "click_text").put("matched", text)
    }

    private fun longClickText(root: AccessibilityNodeInfo, query: String): JSONObject {
        val text = query.trim().take(160)
        if (text.isEmpty()) return failure("Texte cible requis")
        val match = findByTextOrDesc(root, text) ?: return failure("Élément introuvable : $text")
        val ok = match.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
        safeRecycle(match)
        return JSONObject().put("success", ok).put("action", "long_click_text").put("matched", text)
    }

    private fun clickAndType(root: AccessibilityNodeInfo, targetQuery: String, value: String, submit: Boolean): JSONObject {
        if (targetQuery.isNotBlank()) {
            val clickRes = clickText(root, targetQuery)
            if (!clickRes.optBoolean("success")) return clickRes
        }
        return typeText(root, value, submit)
    }

    private fun typeText(root: AccessibilityNodeInfo, value: String, submit: Boolean): JSONObject {
        if (value.length > 2000) return failure("Saisie limitée à 2 000 caractères")
        var target = try { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (_: Exception) { null }
        if (target == null || !target.isEditable) {
            safeRecycle(target)
            target = findEditable(root, 0)
        }
        val node = target ?: return failure("Aucun champ éditable actif")
        if (node.isPassword) { safeRecycle(node); return failure("Refus de saisir dans un champ mot de passe") }
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val bundle = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
        if (ok && submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        safeRecycle(node)
        return JSONObject().put("success", ok).put("action", "type_text").put("characters", value.length)
    }

    private fun findEditable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 24) return null
        if (node.isEditable && !node.isPassword && node.isEnabled) return AccessibilityNodeInfo.obtain(node)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findEditable(child, depth + 1)
            safeRecycle(child)
            if (found != null) return found
        }
        return null
    }

    private fun scroll(root: AccessibilityNodeInfo, direction: String): JSONObject {
        if (direction !in setOf("up", "down", "forward", "backward")) return failure("Direction attendue : up/down")
        val target = findFirstScrollable(root, 0) ?: return failure("Aucun élément défilable visible")
        val act = if (direction == "up" || direction == "backward") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        val ok = target.performAction(act)
        safeRecycle(target)
        return JSONObject().put("success", ok).put("action", "scroll").put("direction", direction)
    }

    private fun findFirstScrollable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 24) return null
        if (node.isScrollable && node.isEnabled) return AccessibilityNodeInfo.obtain(node)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFirstScrollable(child, depth + 1)
            safeRecycle(child)
            if (found != null) return found
        }
        return null
    }

    private fun gesture(x1: Double, y1: Double, x2: Double?, y2: Double?, duration: Long): JSONObject {
        val width = resources.displayMetrics.widthPixels.toDouble()
        val height = resources.displayMetrics.heightPixels.toDouble()
        if (x1 !in 0.0..width || y1 !in 0.0..height) return failure("Coordonnées hors écran")
        if (x2 != null && y2 != null && (x2 !in 0.0..width || y2 !in 0.0..height)) return failure("Coordonnées hors écran")
        val path = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); if (x2 != null && y2 != null) lineTo(x2.toFloat(), y2.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0, if (x2 == null) 40 else duration)
        val accepted = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        return JSONObject().put("success", accepted).put("action", if (x2 == null) "tap" else "swipe")
    }

    private fun collect(node: AccessibilityNodeInfo, out: JSONArray, depth: Int, cap: Int, compact: Boolean) {
        if (depth > 26 || out.length() >= cap) return
        val visible = try { node.isVisibleToUser } catch (_: Exception) { true }
        if (!visible) return

        val text = if (!node.isPassword) node.text?.toString()?.trim()?.take(140).orEmpty() else "[sécurisé]"
        val desc = node.contentDescription?.toString()?.trim()?.take(140).orEmpty()
        val viewId = node.viewIdResourceName?.substringAfterLast('/')?.take(80).orEmpty()
        val interesting = !compact || text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || node.isEditable || node.isScrollable

        if (interesting) {
            val bounds = Rect(); node.getBoundsInScreen(bounds)
            val nonEmpty = bounds.width() > 0 && bounds.height() > 0
            if (!compact || nonEmpty) {
                val row = JSONObject()
                if (text.isNotEmpty()) row.put("t", text)
                if (desc.isNotEmpty() && desc != text) row.put("d", desc)
                if (viewId.isNotEmpty() && (!compact || (text.isEmpty() && desc.isEmpty()))) row.put("id", viewId)
                if (node.isClickable) row.put("click", true)
                if (node.isEditable) row.put("edit", true)
                if (node.isScrollable) row.put("scroll", true)
                if (!node.isEnabled) row.put("off", true)
                if (nonEmpty) {
                    row.put("c", JSONArray().put(bounds.centerX()).put(bounds.centerY()))
                    if (!compact) row.put("bounds", JSONArray().put(bounds.left).put(bounds.top).put(bounds.right).put(bounds.bottom))
                }
                if (!compact) row.put("class", node.className?.toString()?.substringAfterLast('.')?.take(48).orEmpty())
                out.put(row)
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, out, depth + 1, cap, compact)
            safeRecycle(child)
            if (out.length() >= cap) break
        }
    }

    private fun safeRecycle(node: AccessibilityNodeInfo?) {
        if (node != null) try { node.recycle() } catch (_: Exception) { }
    }

    private fun failure(message: String) = JSONObject().put("success", false).put("error", message)

    companion object {
        @Volatile private var instance: NemesisAccessibilityService? = null
        private val main = Handler(Looper.getMainLooper())

        @JvmStatic fun perform(action: String, args: JSONObject): JSONObject {
            val service = instance ?: return JSONObject()
                .put("success", false)
                .put("error", "Contrôle d’interface désactivé. Activez le service NEMESIS dans les réglages Accessibilité Android.")
                .put("accessibility_required", true)

            if (action == "wait_text") {
                val needle = args.optString("text", "").trim()
                val timeoutMs = args.optLong("timeout_ms", 2500L).coerceIn(200L, 6000L)
                if (needle.isEmpty()) return JSONObject().put("success", false).put("error", "Texte cible requis")
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() <= deadline) {
                    val found = performSingle(service, "ui_snapshot", JSONObject().put("compact", true).put("max_nodes", 90))
                    if (found.optBoolean("success")) {
                        val arr = found.optJSONArray("nodes") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val n = arr.optJSONObject(i) ?: continue
                            if (n.optString("t").contains(needle, true) || n.optString("d").contains(needle, true)) {
                                return JSONObject().put("success", true).put("action", "wait_text").put("matched", needle).put("screen", found)
                            }
                        }
                    }
                    try { Thread.sleep(150L) } catch (_: InterruptedException) { break }
                }
                return JSONObject().put("success", false).put("error", "Délai dépassé en attendant : $needle")
            }

            return performSingle(service, action, args)
        }

        private fun performSingle(service: NemesisAccessibilityService, action: String, args: JSONObject): JSONObject {
            if (Looper.myLooper() == Looper.getMainLooper()) return service.performOnMain(action, args)
            val task = FutureTask(Callable { service.performOnMain(action, args) })
            main.post(task)
            return try { task.get(4, TimeUnit.SECONDS) }
            catch (_: Exception) { JSONObject().put("success", false).put("error", "Délai dépassé pendant l’action Android") }
        }
    }
}

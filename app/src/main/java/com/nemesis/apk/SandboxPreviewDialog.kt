package com.nemesis.apk

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * Full-featured Code mode sandbox preview dialog.
 * Supports live localhost dev servers (127.0.0.1 / localhost), local workspace HTML files,
 * mobile/desktop viewport switching, JS console log capture, reload, external browser open,
 * and stopping the managed preview server.
 */
internal object SandboxPreviewDialog {

    private fun isLocalPreviewUrl(url: String): Boolean {
        val u = url.trim()
        return u.matches(Regex("^http://(127\\.0\\.0\\.1|localhost)(:[0-9]{1,5})?(/.*)?$"))
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun show(
        activity: Activity,
        sessionId: String?,
        initialUrl: String? = null,
        discover: (String?, (JSONObject) -> Unit) -> Unit,
        loadHtml: (String, String, (JSONObject) -> Unit) -> Unit,
        stopServer: (String, (Boolean) -> Unit) -> Unit
    ) {
        val ui = StudioDesign
        fun dp(v: Int) = ui.dp(activity, v)
        fun row() = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun col() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun txt(s: String, size: Float, color: Int = ui.ink, bold: Boolean = false, mono: Boolean = false) =
            TextView(activity).apply {
                text = s; textSize = size; setTextColor(color); includeFontPadding = false
                typeface = if (mono) ui.mono else if (bold) ui.medium else ui.body
            }
        fun iconBtn(symbol: String, desc: String, tint: Int = ui.ink, fill: Int = Color.TRANSPARENT, onClick: () -> Unit) =
            FrameLayout(activity).apply {
                contentDescription = desc; isClickable = true; isFocusable = true
                background = ui.ripple(activity, fill, 12)
                addView(StudioGlyph(activity, symbol, tint), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
                setOnClickListener { onClick() }
            }

        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = col().apply {
            background = ui.rounded(activity, ui.paper, 0)
        }

        // 1. Header bar
        val header = row().apply {
            setBackgroundColor(ui.surface)
            setPadding(dp(12), dp(6), dp(6), dp(6))
            minimumHeight = dp(56)
        }
        val statusDot = View(activity).apply {
            background = ui.rounded(activity, ui.muted, 99)
        }
        header.addView(statusDot, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) })
        val headerTexts = col().apply {
            addView(txt("Aperçu · Bac à sable", 16f, ui.ink, bold = true))
            val sub = txt("Détection des serveurs et fichiers HTML…", 11.5f, ui.muted).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            }
            addView(sub)
        }
        val statusSub = headerTexts.getChildAt(1) as TextView
        header.addView(headerTexts, LinearLayout.LayoutParams(0, -2, 1f))

        val stopBtn = TextView(activity).apply {
            text = "Arrêter"
            textSize = 12f
            typeface = ui.medium
            setTextColor(ui.error)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = ui.ripple(activity, ui.errorTint, 10)
            visibility = View.GONE
            isClickable = true; isFocusable = true
        }
        header.addView(stopBtn, LinearLayout.LayoutParams(-2, dp(48)).apply { marginEnd = dp(4) })
        header.addView(iconBtn("close", "Fermer l’aperçu", ui.ink) { dlg.dismiss() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(header)
        root.addView(ui.divider(activity))

        // 2. Address bar + controls
        val barWrap = col().apply {
            setBackgroundColor(ui.surface)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val urlRow = row().apply {
            background = ui.rounded(activity, ui.surfaceWarm, 12, ui.edge)
            setPadding(dp(10), 0, dp(2), 0)
            minimumHeight = dp(48)
        }
        val urlField = EditText(activity).apply {
            hint = "http://127.0.0.1:5173"
            textSize = 12.5f
            typeface = ui.mono
            setTextColor(ui.ink)
            setHintTextColor(ui.muted)
            background = null
            setSingleLine(true)
            setText(initialUrl.orEmpty())
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
        }
        urlRow.addView(urlField, LinearLayout.LayoutParams(0, dp(46), 1f))

        var mobileMode = false
        var consoleOpen = false
        var currentUrl = initialUrl.orEmpty()
        var currentHtmlPath: String? = null
        val logs = mutableListOf<Pair<ConsoleMessage.MessageLevel, String>>()

        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(ui.clay)
            visibility = View.GONE
        }

        val viewportFrame = FrameLayout(activity).apply {
            setBackgroundColor(if (ui.isDark) 0xFF0A111A.toInt() else 0xFFE5EFF8.toInt())
        }
        val webHolder = FrameLayout(activity).apply {
            setBackgroundColor(Color.WHITE)
        }

        val emptyState = col().apply {
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            visibility = View.VISIBLE
            addView(ui.iconBadge(activity, "monitor", ui.clay, ui.tint, 52, 26, 14), LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(View(activity), LinearLayout.LayoutParams(1, dp(14)))
            addView(txt("Aucun aperçu actif", 17f, ui.ink, bold = true).apply { gravity = Gravity.CENTER })
            addView(View(activity), LinearLayout.LayoutParams(1, dp(6)))
            addView(txt(
                "Demandez à l’agent de lancer un serveur local (Vite, Next, Python HTTP…) ou sélectionnez un fichier HTML / port détecté ci-dessus.",
                13f, ui.muted
            ).apply { gravity = Gravity.CENTER; setLineSpacing(dp(3).toFloat(), 1f) })
        }

        val consoleDrawer = col().apply {
            setBackgroundColor(if (ui.isDark) 0xFF0B121B.toInt() else 0xFF102030.toInt())
            visibility = View.GONE
        }
        val consoleHead = row().apply {
            setPadding(dp(12), dp(6), dp(6), dp(6))
            minimumHeight = dp(44)
        }
        val consoleTitle = txt("CONSOLE JS (0)", 10.5f, 0xFFB8D4EC.toInt(), bold = true).apply { letterSpacing = 0.08f }
        consoleHead.addView(consoleTitle, LinearLayout.LayoutParams(0, -2, 1f))
        consoleHead.addView(TextView(activity).apply {
            text = "Effacer"; textSize = 11.5f; setTextColor(0xFF4FC3F7.toInt()); typeface = ui.medium
            gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), 0, dp(12), 0)
            isClickable = true; isFocusable = true
        })
        consoleDrawer.addView(consoleHead)
        val consoleList = col().apply { setPadding(dp(12), dp(2), dp(12), dp(10)) }
        val consoleScroll = ScrollView(activity).apply { addView(consoleList) }
        consoleDrawer.addView(consoleScroll, LinearLayout.LayoutParams(-1, dp(150)))

        fun renderLogs() {
            consoleTitle.text = "CONSOLE JS (${logs.size})"
            consoleList.removeAllViews()
            if (logs.isEmpty()) {
                consoleList.addView(txt("Aucun message console.", 11.5f, 0xFF7FA3C2.toInt(), mono = true))
                return
            }
            for ((lvl, msg) in logs.takeLast(80)) {
                val c = when (lvl) {
                    ConsoleMessage.MessageLevel.ERROR -> 0xFFFF8A80.toInt()
                    ConsoleMessage.MessageLevel.WARNING -> 0xFFFFD180.toInt()
                    else -> 0xFFE3F2FD.toInt()
                }
                consoleList.addView(txt(msg, 11f, c, mono = true).apply {
                    setPadding(0, dp(2), 0, dp(2))
                    setTextIsSelectable(true)
                })
            }
            consoleScroll.post { consoleScroll.fullScroll(View.FOCUS_DOWN) }
        }
        (consoleHead.getChildAt(1) as View).setOnClickListener { logs.clear(); renderLogs() }

        val web = WebView(activity).apply {
            setBackgroundColor(Color.WHITE)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowContentAccess = false
                allowFileAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                    val u = request.url.toString()
                    if (isLocalPreviewUrl(u)) return false
                    if (request.isForMainFrame && (u.startsWith("https://") || u.startsWith("http://"))) {
                        try { activity.startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Throwable) {}
                        return true
                    }
                    return true
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    progress.visibility = View.VISIBLE
                    emptyState.visibility = View.GONE
                    webHolder.visibility = View.VISIBLE
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    progress.visibility = View.GONE
                    statusDot.background = ui.rounded(activity, ui.success, 99)
                    statusSub.text = currentHtmlPath?.let { "Fichier workspace : $it" } ?: (url ?: "Aperçu prêt")
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame == true) {
                        progress.visibility = View.GONE
                        statusDot.background = ui.rounded(activity, ui.error, 99)
                        statusSub.text = "Injoignable : ${error?.description ?: "vérifiez le serveur"}"
                        logs.add(ConsoleMessage.MessageLevel.ERROR to "Erreur réseau: ${error?.description ?: "chargement impossible"}")
                        renderLogs()
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                    if (cm != null) {
                        val line = "[${cm.lineNumber()}] ${cm.message()}"
                        logs.add(cm.messageLevel() to line)
                        if (logs.size > 120) logs.removeAt(0)
                        renderLogs()
                    }
                    return true
                }
            }
        }
        webHolder.addView(web, FrameLayout.LayoutParams(-1, -1))
        webHolder.visibility = View.GONE
        viewportFrame.addView(webHolder, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        viewportFrame.addView(emptyState, FrameLayout.LayoutParams(-1, -1))

        fun applyViewport() {
            val lp = webHolder.layoutParams as FrameLayout.LayoutParams
            if (mobileMode) {
                val targetW = minOf(dp(390), viewportFrame.width.takeIf { it > 0 } ?: dp(390))
                lp.width = targetW
                lp.gravity = Gravity.CENTER_HORIZONTAL
                lp.topMargin = dp(10)
                lp.bottomMargin = dp(10)
                webHolder.elevation = dp(4).toFloat()
            } else {
                lp.width = FrameLayout.LayoutParams.MATCH_PARENT
                lp.gravity = Gravity.CENTER
                lp.topMargin = 0
                lp.bottomMargin = 0
                webHolder.elevation = 0f
            }
            webHolder.layoutParams = lp
        }

        fun openUrl(raw: String) {
            val target = raw.trim().let {
                if (it.matches(Regex("^[0-9]{2,5}$"))) "http://127.0.0.1:$it" else it
            }
            if (!isLocalPreviewUrl(target)) {
                Toast.makeText(activity, "Seules les URLs locales (127.0.0.1 / localhost) sont autorisées.", Toast.LENGTH_SHORT).show()
                return
            }
            currentUrl = target
            currentHtmlPath = null
            urlField.setText(target)
            statusSub.text = "Connexion à $target…"
            emptyState.visibility = View.GONE
            webHolder.visibility = View.VISIBLE
            web.loadUrl(target)
        }

        fun openHtml(rel: String) {
            if (sessionId.isNullOrBlank()) return
            statusSub.text = "Chargement de $rel…"
            loadHtml(sessionId, rel) { res ->
                if (!dlg.isShowing) return@loadHtml
                if (res.optBoolean("ok")) {
                    currentHtmlPath = rel
                    currentUrl = ""
                    urlField.setText(rel)
                    emptyState.visibility = View.GONE
                    webHolder.visibility = View.VISIBLE
                    web.loadDataWithBaseURL(
                        res.optString("base_url", "https://nemesis.local/"),
                        res.optString("html"),
                        "text/html",
                        "UTF-8",
                        null
                    )
                } else {
                    Toast.makeText(activity, res.optString("error", "HTML illisible."), Toast.LENGTH_SHORT).show()
                }
            }
        }

        fun reload() {
            val hp = currentHtmlPath
            if (hp != null) openHtml(hp)
            else if (urlField.text.toString().isNotBlank()) openUrl(urlField.text.toString())
        }

        urlField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO) {
                openUrl(urlField.text.toString())
                true
            } else false
        }

        urlRow.addView(iconBtn("refresh", "Recharger", ui.clay) { reload() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        barWrap.addView(urlRow)

        // Quick chips strip (detected ports + HTML files + viewport/console/external)
        val toolStrip = row().apply { setPadding(0, dp(6), 0, 0) }
        val chipsScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val chipsRow = row()
        chipsScroll.addView(chipsRow)
        toolStrip.addView(chipsScroll, LinearLayout.LayoutParams(0, -2, 1f))

        lateinit var vpBtn: FrameLayout
        vpBtn = iconBtn("phone", "Basculer vue mobile / bureau", ui.muted) {
            mobileMode = !mobileMode
            applyViewport()
            vpBtn.removeAllViews()
            vpBtn.addView(StudioGlyph(activity, if (mobileMode) "monitor" else "phone", if (mobileMode) ui.clay else ui.muted), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            vpBtn.background = ui.ripple(activity, if (mobileMode) ui.tint else Color.TRANSPARENT, 10)
            Toast.makeText(activity, if (mobileMode) "Vue mobile (390 dp)" else "Vue bureau", Toast.LENGTH_SHORT).show()
        }
        lateinit var consoleBtn: FrameLayout
        consoleBtn = iconBtn("terminal", "Afficher la console JS", ui.muted) {
            consoleOpen = !consoleOpen
            consoleDrawer.visibility = if (consoleOpen) View.VISIBLE else View.GONE
            consoleBtn.background = ui.ripple(activity, if (consoleOpen) ui.tint else Color.TRANSPARENT, 10)
            if (consoleOpen) renderLogs()
        }
        val extBtn = iconBtn("external", "Ouvrir dans le navigateur", ui.muted) {
            if (isLocalPreviewUrl(currentUrl)) {
                try { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl))) }
                catch (_: Throwable) { Toast.makeText(activity, "Aucun navigateur disponible.", Toast.LENGTH_SHORT).show() }
            } else {
                Toast.makeText(activity, "Ouvrez d’abord un serveur local http://127.0.0.1:port.", Toast.LENGTH_SHORT).show()
            }
        }
        toolStrip.addView(vpBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        toolStrip.addView(consoleBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        toolStrip.addView(extBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        barWrap.addView(toolStrip)

        root.addView(barWrap)
        root.addView(progress, LinearLayout.LayoutParams(-1, dp(3)))
        root.addView(ui.divider(activity))
        root.addView(viewportFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(consoleDrawer, LinearLayout.LayoutParams(-1, -2))

        fun addChip(labelStr: String, active: Boolean = false, onClick: () -> Unit) {
            val pill = TextView(activity).apply {
                text = labelStr
                textSize = 11.5f
                typeface = if (active) ui.medium else ui.mono
                setTextColor(if (active) ui.clay else ui.inkSoft)
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = ui.ripple(activity, if (active) ui.tint else ui.surfaceWarm, 99, if (active) ui.clay else ui.edge)
                isClickable = true; isFocusable = true
                setOnClickListener { onClick() }
            }
            chipsRow.addView(pill, LinearLayout.LayoutParams(-2, dp(48)).apply { marginEnd = dp(6) })
        }

        // Discover active ports + HTML files
        discover(sessionId) { info ->
            if (!dlg.isShowing) return@discover
            chipsRow.removeAllViews()
            val running = info.optBoolean("running")
            val activeUrl = info.optString("url")
            val ports = info.optJSONArray("open_ports") ?: JSONArray()
            val htmls = info.optJSONArray("html_files") ?: JSONArray()

            if (running && !sessionId.isNullOrBlank()) {
                stopBtn.visibility = View.VISIBLE
                stopBtn.setOnClickListener {
                    stopBtn.isEnabled = false
                    stopServer(sessionId) { ok ->
                        stopBtn.isEnabled = true
                        if (ok) {
                            stopBtn.visibility = View.GONE
                            statusDot.background = ui.rounded(activity, ui.muted, 99)
                            statusSub.text = "Serveur arrêté"
                            Toast.makeText(activity, "Serveur d’aperçu arrêté.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }

            if (activeUrl.isNotBlank()) addChip("● :${info.optInt("port")}", active = true) { openUrl(activeUrl) }
            for (i in 0 until ports.length()) {
                val p = ports.optInt(i)
                if (p > 0 && p != info.optInt("port")) addChip(":$p") { openUrl("http://127.0.0.1:$p") }
            }
            for (i in 0 until htmls.length()) {
                val rel = htmls.optString(i)
                if (rel.isNotBlank()) addChip(rel.substringAfterLast('/')) { openHtml(rel) }
            }
            if (chipsRow.childCount == 0) {
                addChip("Aucun port / HTML détecté") {}
            }

            // Auto-open target if caller supplied one, else active server, else first HTML file.
            if (!initialUrl.isNullOrBlank()) openUrl(initialUrl)
            else if (activeUrl.isNotBlank()) openUrl(activeUrl)
            else if (ports.length() > 0) openUrl("http://127.0.0.1:${ports.optInt(0)}")
            else if (htmls.length() > 0) openHtml(htmls.optString(0))
            else {
                statusSub.text = "Prêt — aucun serveur lancé"
                statusDot.background = ui.rounded(activity, ui.muted, 99)
            }
        }

        dlg.setContentView(root)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(ui.paper))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dlg.setOnDismissListener {
            web.stopLoading()
            web.destroy()
        }
        dlg.show()
    }
}

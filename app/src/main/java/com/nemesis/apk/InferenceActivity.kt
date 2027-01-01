package com.nemesis.apk

import android.animation.LayoutTransition
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import com.chaquo.python.Python
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Refined Claude-style inference engine configuration and TokenHarbor control screen.
 * Automatically picks up TOKEN_HABOR from BuildConfig when provided via AI Studio Secrets,
 * while preserving encrypted Android Keystore override support.
 */
class InferenceActivity : Activity() {
    private val ui = StudioDesign
    private val worker = Executors.newSingleThreadExecutor()
    private var detail = false
    private var loading = false
    private var autoLoadedOnce = false
    private var notice = ""
    private var failure = false
    private lateinit var body: LinearLayout

    private val cloudScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun syncProvidersToCloudAsync() {
        if (NemesisAuthManager.currentUser() == null) return
        val appCtx = applicationContext
        val snapshot = try { InferenceStore.exportForCloud(appCtx) } catch (_: Throwable) { return }
        cloudScope.launch {
            try {
                NemesisCloudRepository(appCtx).syncProvidersToCloud(snapshot)
            } catch (_: Throwable) {
                // Silent background sync; next full backup will retry
            }
        }
    }

    private fun deleteProviderFromCloudAsync(providerId: String) {
        if (NemesisAuthManager.currentUser() == null) return
        val appCtx = applicationContext
        cloudScope.launch {
            try {
                NemesisCloudRepository(appCtx).deleteProviderFromCloud(providerId)
            } catch (_: Throwable) {
                // Ignore transient offline errors
            }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui.init(this)
        detail = state?.getBoolean("detail") ?: false
        ui.applySystemBars(this, ui.paper, ui.paper)
        render()
        if (detail && !autoLoadedOnce && InferenceStore.hasKey(this) && InferenceStore.models(this).length() == 0) {
            autoLoadedOnce = true
            refresh()
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("detail", detail)
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (detail) {
            detail = false
            notice = ""
            render()
        } else finish()
    }

    private fun dp(v: Int) = ui.dp(this, v)
    private fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun txt(s: String, size: Float, color: Int = ui.ink, bold: Boolean = false, serif: Boolean = false, mono: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            includeFontPadding = false
            typeface = when {
                mono -> ui.mono
                serif -> ui.display
                bold -> ui.medium
                else -> ui.body
            }
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    private fun gap(c: LinearLayout, v: Int) {
        c.addView(View(this), LinearLayout.LayoutParams(1, dp(v)))
    }

    private fun button(s: String, solid: Boolean = false, danger: Boolean = false, enabled: Boolean = true, fn: () -> Unit) =
        TextView(this).apply {
            text = s
            textSize = 14f
            typeface = ui.medium
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            val fill = when {
                danger -> ui.errorTint
                solid -> ui.clay
                else -> ui.surfaceWarm
            }
            val border = when {
                danger -> null
                solid -> null
                else -> ui.edge
            }
            val textColor = when {
                danger -> ui.error
                solid -> ui.onClay
                else -> ui.ink
            }
            background = ui.ripple(this@InferenceActivity, fill, 13, border)
            setTextColor(textColor)
            isEnabled = enabled
            isClickable = enabled
            isFocusable = enabled
            alpha = if (enabled) 1f else 0.45f
            setOnClickListener { fn() }
        }

    private fun group(name: String): LinearLayout {
        gap(body, 18)
        body.addView(txt(name, 10.5f, ui.muted, bold = true).apply { letterSpacing = 0.08f; setPadding(dp(4), 0, 0, 0) })
        gap(body, 7)
        return col().apply {
            layoutTransition = LayoutTransition()
            background = ui.rounded(this@InferenceActivity, ui.surface, 18, ui.edge)
            setPadding(dp(16), dp(15), dp(16), dp(15))
            body.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun desc(c: LinearLayout, s: String) {
        gap(c, 5)
        c.addView(txt(s, 13f, ui.muted))
    }

    private fun note(s: String, bad: Boolean = false) {
        notice = s
        failure = bad
        render()
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    }

    private fun openDetail() {
        detail = true
        notice = ""
        render()
        if (!autoLoadedOnce && InferenceStore.hasKey(this) && InferenceStore.models(this).length() == 0 && !loading) {
            autoLoadedOnce = true
            refresh()
        }
    }

    private fun sheet(title: String, subtitle: String = "", build: (LinearLayout, Dialog) -> Unit): Dialog {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val root = col().apply {
            background = ui.rounded(this@InferenceActivity, ui.surface, 24, ui.edge)
            setPadding(dp(20), dp(10), dp(20), dp(20))
        }
        val handle = View(this).apply { background = ui.rounded(this@InferenceActivity, ui.edgeStrong, 99) }
        val handleWrap = FrameLayout(this).apply {
            addView(handle, FrameLayout.LayoutParams(dp(38), dp(4), Gravity.CENTER))
            setPadding(0, dp(2), 0, dp(14))
        }
        root.addView(handleWrap)
        val head = row()
        val titles = col().apply {
            addView(txt(title, 22f, ui.ink, serif = true))
            if (subtitle.isNotBlank()) {
                gap(this, 4)
                addView(txt(subtitle, 13f, ui.muted))
            }
        }
        head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        val closeBtn = FrameLayout(this).apply {
            contentDescription = "Fermer"
            isClickable = true
            isFocusable = true
            background = ui.ripple(this@InferenceActivity, ui.surfaceWarm, 99)
            addView(StudioGlyph(this@InferenceActivity, "close", ui.muted), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { dlg.dismiss() }
        }
        head.addView(closeBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(head)
        gap(root, 12)
        root.addView(ui.divider(this))
        gap(root, 12)
        val content = col()
        val scroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxFromScreen = (this@InferenceActivity.resources.displayMetrics.heightPixels * 0.68f).toInt()
                val parentMax = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    Int.MAX_VALUE
                } else {
                    MeasureSpec.getSize(heightMeasureSpec)
                }
                val cap = minOf(maxFromScreen, parentMax).coerceAtLeast(dp(180))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
            }
        }.apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            addView(content)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        build(content, dlg)
        dlg.setContentView(root)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            attributes = attributes?.apply { dimAmount = 0.42f }
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        dlg.show()
        return dlg
    }

    private fun styledInput(hintText: String, value: String = "", secret: Boolean = false, numeric: Boolean = false): EditText =
        EditText(this).apply {
            hint = hintText
            textSize = 14.5f
            typeface = ui.body
            setTextColor(ui.ink)
            setHintTextColor(ui.muted)
            background = ui.rounded(this@InferenceActivity, ui.surfaceWarm, 14, ui.edge)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            minHeight = dp(50)
            setSingleLine(true)
            inputType = when {
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                numeric -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (secret) {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                isSaveEnabled = false
                imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            }
            setText(value)
        }

    private fun busy() = JobRunner.busySession != null

    private fun toggle(id: String) {
        if (busy()) {
            toast("Attendez la fin de l’envoi en cours.")
            return
        }
        val current = InferenceStore.engine(this)
        if (current == id) {
            InferenceStore.select(this, InferenceStore.OFF)
            syncProvidersToCloudAsync()
            note("Moteur désactivé. Choisissez un moteur pour reprendre les envois.")
            return
        }
        if (InferenceStore.isCustom(id)) {
            if (InferenceStore.select(this, id)) {
                syncProvidersToCloudAsync()
                note("Provider actif : ${InferenceStore.title(this)} · sous-agents prêts.")
            } else {
                note("Impossible d’activer ce provider.", true)
            }
            return
        }
        if (id == InferenceStore.TH) {
            if (!InferenceStore.hasKey(this)) {
                detail = true
                note("Configurez la clé TokenHarbor ou ajoutez TOKEN_HABOR dans les Secrets.")
                return
            }
            if (InferenceStore.model(this) == null) {
                detail = true
                if (InferenceStore.models(this).length() > 0) {
                    pickModel()
                } else {
                    note("Chargez le catalogue puis sélectionnez un modèle.")
                    refresh()
                }
                return
            }
            sheet(
                "Activer TokenHarbor ?",
                "Les prochains messages, médias autorisés et résultats d’outils transiteront par TokenHarbor."
            ) { box, dlg ->
                box.addView(button("Activer maintenant", solid = true) {
                    dlg.dismiss()
                    if (!busy() && InferenceStore.select(this, id)) {
                        syncProvidersToCloudAsync()
                        note("TokenHarbor est actif pour vos prochains messages.")
                    } else toast("Activation impossible.")
                })
                gap(box, 8)
                box.addView(button("Annuler") { dlg.dismiss() })
            }
        } else {
            InferenceStore.select(this, id)
            syncProvidersToCloudAsync()
            note("NemApi est actif pour vos prochains messages.")
        }
    }

    private fun render() {
        ui.applySystemBars(this, ui.paper, ui.paper)
        val outer = col().apply { setBackgroundColor(ui.paper) }

        val header = row().apply {
            setBackgroundColor(ui.paper)
            setPadding(dp(8), dp(6), dp(14), dp(6))
            minimumHeight = dp(58)
        }
        val backBtn = FrameLayout(this).apply {
            contentDescription = "Retour"
            isClickable = true
            isFocusable = true
            background = ui.ripple(this@InferenceActivity, Color.TRANSPARENT, 12)
            addView(StudioGlyph(this@InferenceActivity, "left", ui.ink), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            setOnClickListener { onBackPressed() }
        }
        header.addView(backBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        val head = col().apply {
            setPadding(dp(8), 0, 0, 0)
            addView(txt(if (detail) "TokenHarbor" else "Moteurs d’inférence", 17f, ui.ink, bold = true))
            addView(txt(if (detail) "tokenharbor.ai · Catalogue & réglages" else "Choisissez le moteur actif", 12f, ui.muted))
        }
        header.addView(head, LinearLayout.LayoutParams(0, -2, 1f))
        outer.addView(header)
        outer.addView(ui.divider(this))

        val scroll = ScrollView(this).apply { isFillViewport = true }
        body = col().apply {
            layoutTransition = LayoutTransition()
            setPadding(dp(18), dp(14), dp(18), dp(30))
        }
        scroll.addView(body)
        outer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(outer)

        if (notice.isNotEmpty()) {
            val banner = row().apply {
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = ui.rounded(this@InferenceActivity, if (failure) ui.errorTint else ui.tint, 14, if (failure) ui.error else ui.edge)
                addView(StudioGlyph(this@InferenceActivity, if (failure) "alert" else "spark", if (failure) ui.error else ui.clay), LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(10) })
                addView(txt(notice, 13f, if (failure) ui.error else ui.clay, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            }
            body.addView(banner)
            gap(body, 10)
        }
        if (detail) detailPage() else listPage()
    }

    private fun listPage() {
        val current = InferenceStore.engine(this)
        val envReady = InferenceStore.hasBundledKey()
        body.addView(txt("Moteur d’inférence", 30f, ui.ink, serif = true))
        desc(body, "Sélectionnez le moteur utilisé pour vos discussions. Basculement instantané, sans perte d’historique.")

        // Status summary pill bar
        gap(body, 14)
        val statusBar = row().apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = ui.rounded(this@InferenceActivity, ui.surface, 16, ui.edge)
        }
        val dot = View(this).apply {
            background = ui.rounded(this@InferenceActivity, if (current == InferenceStore.OFF) ui.muted else ui.success, 99)
        }
        statusBar.addView(dot, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(10) })
        statusBar.addView(txt("Actif : ${InferenceStore.title(this)}", 13.5f, ui.ink, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        if (envReady) {
            statusBar.addView(ui.badge(this, "TOKEN_HABOR PRÊT", ui.success, ui.successTint))
        }
        body.addView(statusBar)

        fun card(
            id: String,
            logoKey: String,
            name: String,
            tag: String,
            copy: String,
            statusNote: String? = null,
            open: () -> Unit
        ) {
            val active = current == id
            val c = group(tag)
            if (active) {
                c.background = ui.rounded(this, ui.surface, 18, ui.clay, 1.4f)
            }
            val headRow = row()
            headRow.addView(ConnectorLogo(this, logoKey), LinearLayout.LayoutParams(dp(44), dp(44)))
            headRow.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
            val info = col().apply {
                addView(txt(name, 17f, ui.ink, bold = true))
                if (!statusNote.isNullOrBlank()) {
                    gap(this, 2)
                    addView(txt(statusNote, 12f, if (id == InferenceStore.TH && envReady) ui.success else ui.muted, bold = id == InferenceStore.TH && envReady))
                }
            }
            headRow.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            headRow.addView(ui.badge(this, if (active) "ACTIF" else "INACTIF", if (active) ui.success else ui.muted, if (active) ui.successTint else ui.surfaceWarm))
            c.addView(headRow)
            desc(c, copy)
            c.isClickable = true
            c.isFocusable = true
            c.setOnClickListener { open() }
            gap(c, 14)
            val actions = row()
            actions.addView(button("Configurer", solid = false, enabled = true, fn = open), LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
            actions.addView(button(if (active) "Désactiver" else "Activer", solid = !active, danger = active, enabled = !busy()) { toggle(id) }, LinearLayout.LayoutParams(0, -2, 1f))
            c.addView(actions)
        }

        card(
            InferenceStore.TH,
            "tokenharbor",
            "TokenHarbor",
            "01 · API MULTI-MODÈLES",
            "Catalogue complet de modèles (:free par défaut), outils natifs et orchestration de sous-agents.",
            statusNote = when (InferenceStore.keySource(this)) {
                InferenceStore.KEY_ENV -> "TOKEN_HABOR prêt · Sous-agents actifs"
                InferenceStore.KEY_CUSTOM -> "Clé enregistrée · Sous-agents actifs"
                else -> "Clé API requise · Sous-agents supportés"
            }
        ) { openDetail() }

        card(
            InferenceStore.NEM,
            "nemapi",
            "NemApi",
            "02 · MOTEUR INTÉGRÉ",
            "Session web intégrée pour démarrer immédiatement sans clé API externe (sans sous-agents).",
            statusNote = "Session intégrée · sans sous-agents"
        ) { startActivity(Intent(this, com.nemap.android.MainActivity::class.java)) }

        // 03 · Custom OpenAI-compatible Providers
        val customs = InferenceStore.customProviders(this)
        for ((idx, item) in customs.withIndex()) {
            val cid = item.optString("id")
            val cname = item.optString("name", "Provider personnalisé")
            val cmodel = item.optString("model")
            val curl = item.optString("base_url")
            val ctools = item.optBoolean("tools_enabled", true)
            val active = current == cid
            val c = group("0${idx + 3} · PROVIDER PERSONNALISÉ")
            if (active) {
                c.background = ui.rounded(this, ui.surface, 18, ui.clay, 1.4f)
            }
            val headRow = row()
            headRow.addView(ConnectorLogo(this, cname), LinearLayout.LayoutParams(dp(44), dp(44)))
            headRow.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
            val info = col().apply {
                addView(txt(cname, 17f, ui.ink, bold = true))
                gap(this, 2)
                addView(txt("$cmodel · temp ${item.optDouble("temperature", 0.2)}", 12f, if (ctools) ui.clay else ui.muted, bold = ctools).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
            }
            headRow.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            headRow.addView(ui.badge(this, if (active) "ACTIF" else "INACTIF", if (active) ui.success else ui.muted, if (active) ui.successTint else ui.surfaceWarm))
            c.addView(headRow)
            desc(c, "$curl${if (ctools) " · Outils et sous-agents actifs" else " · Mode texte simple"}")
            gap(c, 12)
            val actions = row()
            actions.addView(button("Modifier", solid = false) { editCustomProviderSheet(item) }, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
            actions.addView(button(if (active) "Désactiver" else "Activer", solid = !active, danger = active, enabled = !busy()) { toggle(cid) }, LinearLayout.LayoutParams(0, -2, 1f))
            c.addView(actions)
        }

        val addCard = group("PROVIDER PERSONNALISÉ · COMPATIBLE OPENAI")
        val addHead = row()
        addHead.addView(ui.iconBadge(this, "plus", ui.clay, ui.tint, 44, 22, 12), LinearLayout.LayoutParams(dp(44), dp(44)))
        addHead.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
        addHead.addView(col().apply {
            addView(txt("Ajouter un provider", 17f, ui.ink, bold = true))
            gap(this, 2)
            addView(txt("OpenRouter, Groq, Mistral, Ollama, vLLM…", 12f, ui.muted))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addHead.addView(ui.badge(this, "SOUS-AGENTS", ui.clay, ui.tint))
        addCard.addView(addHead)
        desc(addCard, "Connectez n’importe quelle API compatible Chat Completions avec réglages agent par défaut et clé chiffrée.")
        gap(addCard, 12)
        addCard.addView(button("＋  Créer un provider personnalisé", solid = true, enabled = !busy()) { editCustomProviderSheet(null) })

        gap(body, 16)
        body.addView(txt("Les sous-agents fonctionnent avec TokenHarbor et tous vos providers personnalisés. Aucun basculement automatique entre moteurs.", 12.5f, ui.muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
        })
    }

    private fun editCustomProviderSheet(existing: JSONObject?) {
        val isEdit = existing != null
        val existingId = existing?.optString("id")
        sheet(
            if (isEdit) "Modifier le provider" else "Nouveau provider",
            "Paramètres pré-remplis pour une configuration agent optimale. Clé chiffrée via Android Keystore."
        ) { box, dlg ->
            val nameField = styledInput("Ex. OpenRouter, Groq, Mistral…", existing?.optString("name").orEmpty())
            val urlField = styledInput("https://api.openai.com/v1", existing?.optString("base_url").orEmpty().ifBlank { "https://api.openai.com/v1" })
            val keyField = styledInput(
                if (isEdit) "Laisser vide pour conserver la clé actuelle" else "sk-… (optionnelle pour localhost)",
                "",
                secret = true
            )
            val modelField = styledInput("Ex. gpt-4o-mini, llama-3.3-70b-versatile…", existing?.optString("model").orEmpty())
            val tempField = styledInput("0.2", (existing?.optDouble("temperature", 0.2) ?: 0.2).toString())
            val topPField = styledInput("0.9", (existing?.optDouble("top_p", 0.9) ?: 0.9).toString())
            val maxTokField = styledInput("16384", (existing?.optInt("max_tokens", 16384) ?: 16384).toString())
            val ctxField = styledInput("128000", (existing?.optInt("context_length", 128000) ?: 128000).toString())
            var toolsEnabled = existing?.optBoolean("tools_enabled", true) ?: true

            if (!isEdit) {
                box.addView(txt("PRÉRÉGLAGES RAPIDES", 10.5f, ui.muted, bold = true).apply { letterSpacing = 0.08f })
                gap(box, 6)
                val presets = listOf(
                    Triple("OpenRouter", "https://openrouter.ai/api/v1", "deepseek/deepseek-chat-v3-0324:free"),
                    Triple("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
                    Triple("Mistral", "https://api.mistral.ai/v1", "mistral-large-latest"),
                    Triple("Ollama", "http://127.0.0.1:11434/v1", "qwen2.5-coder:7b")
                )
                val presetScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                val presetRow = row()
                presets.forEachIndexed { idx, (pn, pu, pm) ->
                    val pill = txt(pn, 12.5f, ui.clay, bold = true).apply {
                        setPadding(dp(14), dp(8), dp(14), dp(8))
                        minHeight = dp(48)
                        gravity = Gravity.CENTER
                        background = ui.ripple(this@InferenceActivity, ui.tint, 99, ui.edge)
                        isClickable = true; isFocusable = true
                        setOnClickListener {
                            nameField.setText(pn)
                            urlField.setText(pu)
                            modelField.setText(pm)
                        }
                    }
                    presetRow.addView(pill, LinearLayout.LayoutParams(-2, dp(48)).apply { if (idx > 0) marginStart = dp(8) })
                }
                presetScroll.addView(presetRow)
                box.addView(presetScroll)
                gap(box, 14)
            }

            fun fieldLabel(label: String, target: View) {
                box.addView(txt(label, 10.5f, ui.muted, bold = true).apply { letterSpacing = 0.07f })
                gap(box, 4)
                box.addView(target)
                gap(box, 10)
            }

            fieldLabel("NOM DU PROVIDER", nameField)
            fieldLabel("URL DE BASE (OPENAI-COMPATIBLE)", urlField)
            fieldLabel("CLÉ API", keyField)
            fieldLabel("MODÈLE PAR DÉFAUT", modelField)

            val pair1 = row()
            val cTemp = col().apply {
                addView(txt("TEMPÉRATURE", 10.5f, ui.muted, bold = true).apply { letterSpacing = 0.07f })
                gap(this, 4)
                addView(tempField.apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL })
            }
            val cTopP = col().apply {
                addView(txt("TOP-P", 10.5f, ui.muted, bold = true).apply { letterSpacing = 0.07f })
                gap(this, 4)
                addView(topPField.apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL })
            }
            pair1.addView(cTemp, LinearLayout.LayoutParams(0, -2, 1f))
            pair1.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
            pair1.addView(cTopP, LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(pair1)
            gap(box, 10)

            val pair2 = row()
            val cMax = col().apply {
                addView(txt("MAX TOKENS SORTIE", 10.5f, ui.muted, bold = true).apply { letterSpacing = 0.07f })
                gap(this, 4)
                addView(maxTokField.apply { inputType = InputType.TYPE_CLASS_NUMBER })
            }
            val cCtx = col().apply {
                addView(txt("CONTEXTE MAX", 10.5f, ui.muted, bold = true).apply { letterSpacing = 0.07f })
                gap(this, 4)
                addView(ctxField.apply { inputType = InputType.TYPE_CLASS_NUMBER })
            }
            pair2.addView(cMax, LinearLayout.LayoutParams(0, -2, 1f))
            pair2.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
            pair2.addView(cCtx, LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(pair2)
            gap(box, 12)

            val toolsRow = row().apply {
                setPadding(dp(12), dp(8), dp(8), dp(8))
                background = ui.rounded(this@InferenceActivity, ui.surfaceWarm, 14, ui.edge)
            }
            toolsRow.addView(col().apply {
                addView(txt("Outils & sous-agents", 14f, ui.ink, bold = true))
                gap(this, 2)
                addView(txt("Active les appels de fonctions natifs et les sous-agents parallèles.", 11.5f, ui.muted))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val toolsSwitch = Switch(this).apply {
                isChecked = toolsEnabled
                contentDescription = "Activer outils et sous-agents"
                setOnCheckedChangeListener { _, checked -> toolsEnabled = checked }
            }
            toolsRow.addView(toolsSwitch)
            box.addView(toolsRow)
            gap(box, 16)

            box.addView(button(if (isEdit) "Enregistrer les modifications" else "Créer et activer", solid = true) {
                try {
                    val tempVal = tempField.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.2
                    val topPVal = topPField.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.9
                    val maxTokVal = maxTokField.text.toString().toIntOrNull() ?: 16384
                    val ctxVal = ctxField.text.toString().toIntOrNull() ?: 128000
                    val savedId = InferenceStore.saveCustomProvider(
                        this@InferenceActivity,
                        existingId = existingId,
                        name = nameField.text.toString(),
                        baseUrl = urlField.text.toString(),
                        model = modelField.text.toString(),
                        apiKey = keyField.text.toString().takeIf { it.isNotBlank() },
                        temperature = tempVal,
                        maxTokens = maxTokVal,
                        contextLength = ctxVal,
                        topP = topPVal,
                        toolsEnabled = toolsEnabled
                    )
                    if (!isEdit) InferenceStore.select(this@InferenceActivity, savedId)
                    syncProvidersToCloudAsync()
                    dlg.dismiss()
                    note(if (isEdit) "Provider mis à jour et sauvegardé dans le cloud." else "Provider créé, activé et sauvegardé dans le cloud.")
                } catch (e: Exception) {
                    toast(e.message ?: "Vérifiez les champs du formulaire.")
                }
            })
            if (isEdit && existingId != null) {
                gap(box, 8)
                box.addView(button("Supprimer ce provider", danger = true) {
                    dlg.dismiss()
                    InferenceStore.deleteCustomProvider(this@InferenceActivity, existingId)
                    deleteProviderFromCloudAsync(existingId)
                    syncProvidersToCloudAsync()
                    note("Provider supprimé.")
                })
            }
        }
    }

    private fun detailPage() {
        val keySource = InferenceStore.keySource(this)
        val has = InferenceStore.hasKey(this)
        val m = InferenceStore.model(this)
        val id = InferenceStore.selected(this)
        val cfg = InferenceStore.tuning(this)
        val active = InferenceStore.engine(this) == InferenceStore.TH

        // Hero identity row
        val hero = row().apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = ui.rounded(this@InferenceActivity, ui.surface, 18, if (active) ui.clay else ui.edge, if (active) 1.4f else 1f)
        }
        hero.addView(ConnectorLogo(this, "tokenharbor"), LinearLayout.LayoutParams(dp(46), dp(46)))
        hero.addView(View(this), LinearLayout.LayoutParams(dp(14), 1))
        hero.addView(col().apply {
            addView(txt("TokenHarbor", 21f, ui.ink, serif = true))
            gap(this, 2)
            addView(txt(if (active) "Moteur actif pour les envois" else "Prêt à être configuré et activé", 12.5f, if (active) ui.success else ui.muted, bold = active))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(ui.badge(this, if (active) "ACTIF" else "INACTIF", if (active) ui.success else ui.muted, if (active) ui.successTint else ui.surfaceWarm))
        body.addView(hero)

        // 1. API Key Card
        val a = group("AUTHENTIFICATION")
        val keyRow = row()
        data class KeyUi(val title: String, val sub: String, val badge: String, val badgeColor: Int, val badgeBg: Int)
        val keyUi = when (keySource) {
            InferenceStore.KEY_ENV -> KeyUi("Secret TOKEN_HABOR connecté", "Injecté automatiquement depuis vos Secrets.", "AUTO", ui.success, ui.successTint)
            InferenceStore.KEY_CUSTOM -> KeyUi("Clé personnelle active", "Chiffrée avec Android Keystore sur cet appareil.", "KEYSTORE", ui.success, ui.successTint)
            else -> KeyUi("Aucune clé configurée", "Ajoutez TOKEN_HABOR dans les Secrets ou saisissez une clé.", "REQUIS", ui.clay, ui.tint)
        }
        keyRow.addView(ui.iconBadge(this, if (has) "shield" else "key", if (has) ui.success else ui.clay, if (has) ui.successTint else ui.tint, 36, 18, 10), LinearLayout.LayoutParams(dp(36), dp(36)))
        keyRow.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
        keyRow.addView(col().apply {
            addView(txt(keyUi.title, 15f, ui.ink, bold = true))
            gap(this, 2)
            addView(txt(keyUi.sub, 12.5f, ui.muted))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        keyRow.addView(ui.badge(this, keyUi.badge, keyUi.badgeColor, keyUi.badgeBg))
        a.addView(keyRow)
        gap(a, 12)
        val keyActions = row()
        keyActions.addView(button(if (keySource == InferenceStore.KEY_NONE) "Saisir une clé" else "Remplacer la clé", solid = !has, enabled = !loading && !busy()) { editKey() }, LinearLayout.LayoutParams(0, -2, 1f))
        if (keySource == InferenceStore.KEY_CUSTOM) {
            keyActions.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
            keyActions.addView(button(if (InferenceStore.hasBundledKey()) "Revenir à TOKEN_HABOR" else "Supprimer", danger = true, enabled = !loading && !busy()) {
                sheet(
                    if (InferenceStore.hasBundledKey()) "Revenir au secret ?" else "Oublier la clé ?",
                    if (InferenceStore.hasBundledKey()) "La clé saisie sera retirée et TOKEN_HABOR sera réutilisé." else "Les discussions sont conservées."
                ) { box, dlg ->
                    box.addView(button("Confirmer", danger = true) {
                        dlg.dismiss()
                        InferenceStore.forget(this)
                        deleteProviderFromCloudAsync(InferenceStore.TH)
                        syncProvidersToCloudAsync()
                        note(if (InferenceStore.hasBundledKey()) "Secret TOKEN_HABOR rétabli." else "Clé supprimée.")
                    })
                    gap(box, 8)
                    box.addView(button("Annuler") { dlg.dismiss() })
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        a.addView(keyActions)

        // 2. Model Catalog Card
        val cat = group("MODÈLE & CATALOGUE")
        val count = InferenceStore.models(this).length()
        val modelRow = row()
        modelRow.addView(ui.iconBadge(this, "cpu", ui.clay, ui.tint, 36, 18, 10), LinearLayout.LayoutParams(dp(36), dp(36)))
        modelRow.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
        modelRow.addView(col().apply {
            addView(txt(if (id.isBlank()) "Aucun modèle sélectionné" else id, 14.5f, ui.ink, bold = true, mono = id.isNotBlank()).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            })
            gap(this, 3)
            val cap = m?.optInt("context") ?: 0
            addView(txt(
                when {
                    loading -> "Actualisation du catalogue…"
                    count == 0 -> "Chargez le catalogue pour choisir un modèle."
                    cap > 0 -> "$count modèles · fenêtre max $cap tokens"
                    else -> "$count modèles disponibles"
                }, 12.5f, ui.muted
            ))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (loading) {
            modelRow.addView(ProgressBar(this).apply {
                indeterminateTintList = android.content.res.ColorStateList.valueOf(ui.clay)
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
        }
        cat.addView(modelRow)
        gap(cat, 12)
        val catActions = row()
        catActions.addView(button(if (loading) "Chargement…" else "Actualiser", solid = false, enabled = has && !loading) { refresh() }, LinearLayout.LayoutParams(0, -2, 1f))
        catActions.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
        catActions.addView(button("Choisir un modèle", solid = count > 0 && id.isBlank(), enabled = count > 0 && !loading && !busy()) { pickModel() }, LinearLayout.LayoutParams(0, -2, 1f))
        cat.addView(catActions)

        // 3. Context & Interactive Thinking Pill Selector
        val options = group("RAISONNEMENT & CONTEXTE")
        options.addView(txt("Effort de réflexion", 14f, ui.ink, bold = true))
        gap(options, 8)
        val known = m?.optJSONArray("efforts")
        val effortValues = mutableListOf("")
        if (m == null || m.optBoolean("can_disable")) effortValues.add("none")
        effortValues.addAll(
            if (known == null) listOf("low", "medium", "high")
            else (0 until known.length()).map { known.optString(it) }
        )
        val currentEffort = cfg.optString("effort")
        val pillScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val pillRow = row()
        for (value in effortValues.distinct()) {
            val selected = currentEffort == value
            val labelText = when (value) {
                "" -> "Auto"
                "none" -> "Off"
                "minimal" -> "Min"
                "low" -> "Low"
                "medium" -> "Med"
                "high" -> "High"
                "xhigh" -> "Max"
                else -> value.replaceFirstChar { it.uppercase() }
            }
            val pill = txt(labelText, 13f, if (selected) ui.onClay else ui.inkSoft, bold = selected).apply {
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setPadding(dp(15), dp(8), dp(15), dp(8))
                background = ui.ripple(this@InferenceActivity, if (selected) ui.clay else ui.surfaceWarm, 99, if (selected) null else ui.edge)
                isClickable = m != null && !busy()
                isFocusable = m != null && !busy()
                alpha = if (m != null && !busy()) 1f else 0.45f
                setOnClickListener {
                    if (m != null && !busy()) {
                        InferenceStore.update(this@InferenceActivity, id, InferenceStore.tuning(this@InferenceActivity).put("effort", value))
                        render()
                    }
                }
            }
            pillRow.addView(pill, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(7) })
        }
        pillScroll.addView(pillRow)
        options.addView(pillScroll)

        gap(options, 14)
        options.addView(ui.divider(this))
        gap(options, 10)
        val limit = cfg.optInt("context")
        val out = cfg.optInt("output")
        val budgetRow = row().apply {
            isClickable = m != null && !busy()
            isFocusable = m != null && !busy()
            alpha = if (m != null && !busy()) 1f else 0.5f
            background = ui.ripple(this@InferenceActivity, Color.TRANSPARENT, 12)
            setPadding(dp(2), dp(8), dp(2), dp(8))
            minimumHeight = dp(48)
            setOnClickListener { if (m != null && !busy()) limits() }
        }
        budgetRow.addView(col().apply {
            addView(txt("Budget de tokens", 14f, ui.ink, bold = true))
            gap(this, 2)
            addView(txt("Fenêtre : ${if (limit > 0) "$limit" else "auto"}  ·  Sortie max : ${if (out > 0) "$out" else "défaut"}", 12.5f, ui.muted))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        budgetRow.addView(StudioGlyph(this, "right", ui.muted), LinearLayout.LayoutParams(dp(14), dp(14)))
        options.addView(budgetRow)

        // 4. Attachments / Modalities Card
        val media = group("MODALITÉS & PIÈCES JOINTES")
        val mods = m?.optJSONArray("modalities")
        val available = mods?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }
        if (m == null) {
            media.addView(txt("Sélectionnez d’abord un modèle pour ajuster les entrées multimodales.", 13f, ui.muted))
        } else {
            fun mediaRow(key: String, symbol: String, title: String, subtitle: String, allowed: Boolean, addDivider: Boolean = false) {
                if (addDivider) {
                    gap(media, 6)
                    media.addView(ui.divider(this))
                    gap(media, 6)
                }
                val r = row().apply { minimumHeight = dp(52) }
                r.addView(ui.iconBadge(this, symbol, if (allowed) ui.clay else ui.muted, if (allowed) ui.tint else ui.surfaceWarm, 34, 17, 10), LinearLayout.LayoutParams(dp(34), dp(34)))
                r.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
                r.addView(col().apply {
                    addView(txt(title, 14f, ui.ink, bold = true))
                    gap(this, 2)
                    addView(txt(if (allowed) subtitle else "Non pris en charge par ce modèle", 12f, ui.muted))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                val sw = Switch(this).apply {
                    isEnabled = allowed && !busy()
                    isChecked = cfg.optBoolean(key) && allowed
                    contentDescription = title
                    setOnCheckedChangeListener { _, v ->
                        InferenceStore.update(this@InferenceActivity, id, InferenceStore.tuning(this@InferenceActivity).put(key, v))
                    }
                }
                r.addView(sw)
                media.addView(r)
            }
            mediaRow("images", "spark", "Images", "Envoi de captures et photos", available == null || "image" in available)
            mediaRow("media", "file", "Documents & fichiers", "PDF, texte et autres médias", available == null || available.any { it in setOf("audio", "file", "pdf", "document", "documents", "text") }, addDivider = true)
        }

        gap(body, 22)
        body.addView(button(if (active) "Désactiver TokenHarbor" else "Activer TokenHarbor", solid = !active, danger = active, enabled = !busy()) { toggle(InferenceStore.TH) })
    }

    private fun editKey() {
        val field = styledInput("sk-…", secret = true)
        sheet("Clé API TokenHarbor", "Chiffrée avec Android Keystore. Remplace temporairement le secret d’environnement.") { box, dlg ->
            box.addView(field)
            gap(box, 14)
            box.addView(button("Enregistrer et charger les modèles", solid = true) {
                try {
                    InferenceStore.saveKey(this, field.text.toString())
                    syncProvidersToCloudAsync()
                    field.text.clear()
                    dlg.dismiss()
                    notice = "Clé enregistrée et synchronisée. Chargement du catalogue…"
                    failure = false
                    refresh()
                } catch (_: IllegalArgumentException) {
                    field.error = "Clé invalide ou incomplète."
                } catch (_: Exception) {
                    field.error = "Impossible de chiffrer la clé sur cet appareil."
                }
            })
            gap(box, 8)
            box.addView(button("Annuler") { dlg.dismiss() })
        }
    }

    private fun refresh() {
        if (loading || !InferenceStore.hasKey(this)) return
        loading = true
        failure = false
        notice = "Lecture du catalogue TokenHarbor…"
        render()
        val c = applicationContext
        val rev = InferenceStore.revision(c)
        worker.execute {
            val answer = try {
                JSONObject(Python.getInstance().getModule("providers.tokenharbor").callAttr("catalog_json", InferenceStore.readKey(c, rev)).toString())
            } catch (_: Throwable) {
                JSONObject().put("ok", false).put("error", "Impossible de lire le catalogue. Vérifiez la connexion réseau et la clé.")
            }
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    loading = false
                    if (rev != InferenceStore.revision(c)) {
                        note("La clé a changé. Actualisez le catalogue.")
                        return@runOnUiThread
                    }
                    val a = answer.optJSONArray("models")
                    if (answer.optBoolean("ok") && a != null && InferenceStore.cache(c, rev, a)) {
                        val sel = InferenceStore.selected(c)
                        val selNote = if (sel.isNotBlank()) " · Par défaut : ${InferenceStore.shortModelName(sel)}" else ""
                        note(if (a.length() == 0) "Aucun modèle disponible pour cette clé." else "Catalogue actualisé · ${a.length()} modèles prêts$selNote")
                    } else note(answer.optString("error", "Catalogue indisponible."), true)
                }
            }
        }
    }

    private fun pickModel() {
        val arr = InferenceStore.models(this)
        val entries = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        val currentId = InferenceStore.selected(this)
        sheet("Choisir un modèle", "${entries.size} modèle${if (entries.size > 1) "s" else ""} disponible${if (entries.size > 1) "s" else ""}") { box, dlg ->
            val filter = styledInput("Rechercher un modèle…")
            box.addView(filter)
            gap(box, 12)
            val listHost = col()
            val listScroll = ScrollView(this).apply { addView(listHost) }
            box.addView(listScroll, LinearLayout.LayoutParams(-1, dp(340)))

            fun renderList(q: String) {
                listHost.removeAllViews()
                val filtered = entries.filter { it.optString("id").contains(q, ignoreCase = true) }
                if (filtered.isEmpty()) {
                    listHost.addView(txt("Aucun modèle trouvé.", 13.5f, ui.muted).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, dp(24), 0, dp(24))
                    })
                    return
                }
                for (item in filtered.take(120)) {
                    val mid = item.optString("id")
                    val cap = item.optInt("context")
                    val selected = mid == currentId
                    val isFree = mid.endsWith(":free")
                    val r = row().apply {
                        setPadding(dp(12), dp(11), dp(12), dp(11))
                        background = ui.ripple(this@InferenceActivity, if (selected) ui.tint else ui.surfaceWarm, 13, if (selected) ui.clay else ui.edge)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            InferenceStore.choose(this@InferenceActivity, mid)
                            syncProvidersToCloudAsync()
                            dlg.dismiss()
                            note("Modèle sélectionné : $mid")
                        }
                    }
                    r.addView(col().apply {
                        addView(txt(mid, 13.5f, if (selected) ui.clay else ui.ink, bold = true, mono = true).apply {
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.MIDDLE
                        })
                        if (cap > 0) {
                            gap(this, 2)
                            addView(txt("$cap tokens de contexte", 11.5f, ui.muted))
                        }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    if (isFree) {
                        r.addView(ui.badge(this@InferenceActivity, "FREE", ui.success, ui.successTint))
                    } else if (selected) {
                        r.addView(StudioGlyph(this@InferenceActivity, "check", ui.clay), LinearLayout.LayoutParams(dp(18), dp(18)))
                    }
                    listHost.addView(r)
                    gap(listHost, 7)
                }
            }
            renderList("")
            filter.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, f: Int) {}
                override fun afterTextChanged(s: Editable?) {}
                override fun onTextChanged(s: CharSequence?, i: Int, b: Int, c: Int) { renderList(s.toString()) }
            })
        }
    }

    private fun limits() {
        val m = InferenceStore.model(this) ?: return
        val id = m.getString("id")
        val cfg = InferenceStore.tuning(this)
        val cap = m.optInt("context")
        sheet("Budget de tokens", (if (cap > 0) "Fenêtre maximale du modèle : $cap tokens. " else "") + "Laissez vide pour le mode automatique.") { box, dlg ->
            box.addView(txt("Fenêtre totale (tokens)", 13f, ui.ink, bold = true))
            gap(box, 6)
            val ctx = styledInput("Automatique", cfg.optInt("context").takeIf { it > 0 }?.toString().orEmpty(), numeric = true)
            box.addView(ctx)
            gap(box, 12)
            box.addView(txt("Réponse maximale (tokens)", 13f, ui.ink, bold = true))
            gap(box, 6)
            val out = styledInput("Par défaut", cfg.optInt("output").takeIf { it > 0 }?.toString().orEmpty(), numeric = true)
            box.addView(out)
            gap(box, 16)
            box.addView(button("Enregistrer le budget", solid = true) {
                fun get(e: EditText) = if (e.text.isBlank()) 0 else e.text.toString().toIntOrNull() ?: -1
                val x = get(ctx)
                val y = get(out)
                if (x < 0 || (cap > 0 && x > cap)) { ctx.error = "Valeur invalide ou supérieure au modèle."; return@button }
                val max = if (x > 0) x else cap
                if (y < 0 || (max > 0 && y >= max)) { out.error = "Laissez de la place pour l’historique."; return@button }
                InferenceStore.update(this, id, cfg.put("context", x).put("output", y))
                dlg.dismiss()
                note("Budget de tokens enregistré.")
            })
        }
    }
}

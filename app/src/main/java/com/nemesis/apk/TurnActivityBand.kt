package com.nemesis.apk

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/**
 * Claude-style collapsible tool activity block.
 * Displays a calm summary pill header that expands into structured tool call cards
 * with category icons, monospace target chips, status indicators, and copyable I/O panels.
 */
internal class TurnActivityBand(
    context: Context,
    private val inspect: (View, () -> View?) -> Unit,
    private val load: (Int, (JSONObject?) -> Unit) -> Unit,
    private val detail: (Long, (JSONObject?) -> Unit) -> Unit,
    initialExpanded: Boolean = false
) : LinearLayout(context) {

    private val ui = StudioDesign
    private fun dp(x: Int) = ui.dp(context, x)
    private fun label(v: String, size: Float, color: Int = ui.muted, bold: Boolean = false) =
        TextView(context).apply {
            text = v
            textSize = size
            setTextColor(color)
            typeface = if (bold) ui.medium else ui.body
            includeFontPadding = false
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    private fun pin(v: View) {
        val key = v.tag
        inspect(v) { if (v.isAttachedToWindow && v.isShown) v else key?.let { findViewWithTag<View>(it) } }
    }

    private fun a11y(v: View, desc: String, fill: Int = Color.TRANSPARENT, radius: Int = 12, border: Int? = null, onClick: () -> Unit) {
        v.isClickable = true
        v.isFocusable = true
        v.contentDescription = desc
        v.background = ui.ripple(context, fill, radius, border)
        v.setOnClickListener { pin(v); onClick() }
    }

    private val lead = TextView(context).apply {
        textSize = 16.5f
        setTextColor(ui.ink)
        typeface = ui.responseTypeface()
        setLineSpacing(dp(4).toFloat(), 1f)
        setPadding(dp(2), dp(6), dp(2), dp(8))
        visibility = GONE
    }

    private fun opening(name: String): String {
        val verb = when (name) {
            "automation_now" -> "vérifier la date et l’heure locales"
            "bash" -> "exécuter une commande dans l’espace Linux"
            "web_search" -> "rechercher des sources sur le Web"
            "web_fetch" -> "consulter la page Web"
            "create_pdf" -> "préparer le document PDF"
            "create_document" -> "préparer le document Word"
            "create_spreadsheet" -> "préparer le classeur"
            "runtime_info" -> "vérifier l’environnement d’exécution"
            "list_dir", "glob" -> "inspecter les fichiers du dossier"
            "grep" -> "rechercher dans les fichiers"
            "read_file", "read_lines" -> "lire le fichier"
            "write_file", "edit", "append" -> "mettre à jour le fichier"
            "todo" -> "organiser les étapes"
            "check_syntax" -> "vérifier la syntaxe"
            "test_project", "run_python_tests", "run_sql_tests" -> "lancer les tests"
            else -> "utiliser l’outil « $name »"
        }
        return "Je vais $verb."
    }

    private val card = LinearLayout(context).apply {
        orientation = VERTICAL
        background = ui.rounded(context, ui.surfaceWarm, 14, ui.edge)
    }

    private val top = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        tag = "turn-header"
    }

    private val headerIcon = StudioGlyph(context, "steps", ui.muted)
    private val title = label("", 13.5f, ui.inkSoft, bold = true).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val arrow = StudioGlyph(context, "right", ui.muted)
    private val indicator = NemesisEagleMark(context, working = false, showHexFrame = true).apply {
        contentDescription = "NEMESIS travaille"
        visibility = GONE
    }
    private val panelDivider = ui.divider(context)
    private val panel = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = GONE
        setPadding(dp(10), dp(8), dp(10), dp(10))
    }

    private var expanded = initialExpanded
    private var didInitialFetch = false
    private var page = 0
    private var serial = 0
    private var current = JSONObject()
    private var isWorking = false
    private var openId = -1L
    private var closeOpen: (() -> Unit)? = null

    private val titles = mapOf(
        "automation_now" to "Date et heure locales",
        "bash" to "Commande Bash",
        "web_search" to "Recherche Web",
        "web_fetch" to "Lecture de page Web",
        "create_pdf" to "Création du PDF",
        "create_document" to "Document Word",
        "create_spreadsheet" to "Classeur Excel",
        "write_file" to "Écriture de fichier",
        "edit" to "Modification de fichier",
        "append" to "Ajout au fichier",
        "read_file" to "Lecture de fichier",
        "read_lines" to "Lecture de lignes",
        "runtime_info" to "Inspection du système",
        "list_dir" to "Inspection du dossier",
        "glob" to "Recherche de fichiers",
        "grep" to "Recherche dans le code",
        "todo" to "Plan des étapes",
        "analyze_csv" to "Analyse CSV",
        "check_syntax" to "Vérification syntaxique",
        "code_outline" to "Structure du code",
        "run_sql_tests" to "Tests SQL",
        "run_python_tests" to "Tests Python",
        "diff_files" to "Comparaison de fichiers",
        "test_project" to "Tests du projet",
        "skill_read" to "Lecture d’un skill",
        "skill_list" to "Inventaire des skills",
        "subagent_run" to "Sous-agent spécialisé",
        "subagent_parallel" to "Sous-agents en parallèle",
        "scratchpad" to "Bloc-notes de travail",
        "http_json" to "Requête API JSON"
    )

    private fun toolGlyph(name: String): String = when (name) {
        "web_search", "web_fetch", "http_json" -> "globe"
        "bash", "runtime_info" -> "terminal"
        "list_dir", "glob" -> "folder"
        "grep" -> "search"
        "check_syntax", "code_outline", "run_sql_tests", "run_python_tests", "test_project", "diff_files" -> "code"
        "automation_now" -> "clock"
        "todo" -> "steps"
        "scratchpad" -> "edit"
        "subagent_run", "subagent_parallel" -> "layers"
        "skill_read", "skill_list" -> "book"
        else -> if (name.startsWith("mcp_")) "plug" else "file"
    }

    private fun toolAccent(name: String, failed: Boolean): Pair<Int, Int> = when {
        failed -> ui.error to ui.errorTint
        name in setOf("subagent_run", "subagent_parallel") -> ui.clay to ui.tint
        name in setOf("web_search", "web_fetch", "http_json") -> 0xFF2B6CB0.toInt() to (if (ui.isDark) 0xFF1D2C3F.toInt() else 0xFFEBF3FC.toInt())
        name in setOf("bash", "runtime_info") -> ui.ink to (if (ui.isDark) 0xFF33312B.toInt() else 0xFFE7E4DC.toInt())
        name in setOf("create_pdf", "create_document", "create_spreadsheet", "write_file", "edit", "scratchpad") -> ui.clay to ui.tint
        else -> ui.muted to ui.surface
    }

    init {
        orientation = VERTICAL
        id = R.id.activity_band
        addView(lead)

        top.addView(ui.iconBadge(context, "steps", ui.clay, ui.tint, 28, 15, 8).also {
            // Keep badge compact inside the disclosure row.
            it.layoutParams = LayoutParams(dp(28), dp(28))
        })
        top.addView(View(context), LayoutParams(dp(10), 1))
        top.addView(title, LayoutParams(0, -2, 1f))
        top.addView(indicator, LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
        top.addView(arrow, LayoutParams(dp(14), dp(14)))

        a11y(top, "Afficher l’activité des outils", Color.TRANSPARENT, 14) {
            expanded = !expanded
            refreshHeader()
            if (expanded) refreshPage() else {
                serial++
                closeOpen = null
                panel.removeAllViews()
            }
        }

        card.addView(top)
        card.addView(panelDivider)
        card.addView(panel)
        addView(card, LayoutParams(-1, -2))
    }

    fun bind(summary: JSONObject, busy: Boolean) {
        val changed = current.toString() != summary.toString() || isWorking != busy
        current = summary
        isWorking = busy
        refreshHeader()
        if (expanded && (changed || !didInitialFetch)) {
            didInitialFetch = true
            refreshPage()
        }
    }

    private fun refreshHeader() {
        val first = current.optString("lead_tool")
        lead.visibility = if (first.isNotBlank()) VISIBLE else GONE
        if (first.isNotBlank()) {
            val cue = opening(first)
            if (lead.text != cue) {
                lead.text = cue
                lead.contentDescription = "Introduction · $cue"
            }
        }
        val n = current.optInt("count")
        val names = current.optJSONObject("names") ?: JSONObject()
        val fail = current.optInt("failed")
        val pending = (current.optJSONArray("pending")?.length() ?: 0) > 0
        val groups = linkedMapOf<String, Int>()
        for (k in names.keys()) {
            val type = when (k) {
                "bash" -> "cmd"
                "web_search" -> "search"
                "web_fetch" -> "page"
                "create_pdf", "create_document", "create_spreadsheet", "write_file", "download_file" -> "file"
                "read_file", "read_lines" -> "read"
                else -> "other"
            }
            groups[type] = (groups[type] ?: 0) + names.optInt(k)
        }

        fun partLabel(type: String, num: Int): String {
            val p = num != 1
            return when (type) {
                "cmd" -> if (p) "$num commandes" else "1 commande"
                "search" -> if (p) "$num recherches Web" else "1 recherche Web"
                "page" -> if (p) "$num pages lues" else "1 page lue"
                "file" -> if (p) "$num fichiers" else "1 fichier produit"
                "read" -> if (p) "$num lectures" else "1 lecture"
                else -> if (p) "$num actions" else "1 action"
            }
        }

        val summaryText = when {
            pending && isWorking -> if (n <= 1) "Exécution d’un outil…" else "$n outils · en cours…"
            pending -> "$n action${if (n > 1) "s" else ""} · résultat à vérifier"
            fail > 0 -> "$n action${if (n > 1) "s" else ""} · $fail échec${if (fail > 1) "s" else ""}"
            n == 0 -> "Raisonnement & étapes"
            groups.size == 1 && groups.containsKey("cmd") -> partLabel("cmd", n) + if (n > 1) " exécutées" else " exécutée"
            groups.size in 1..2 && "other" !in groups -> groups.entries.joinToString(" · ") { partLabel(it.key, it.value) }
            n > 1 && (groups["file"] ?: 0) > 0 -> "$n actions · " + partLabel("file", groups.getValue("file"))
            n == 1 -> titles[names.keys().asSequence().firstOrNull()] ?: "1 action effectuée"
            else -> "$n outils utilisés"
        }

        indicator.isWorking = isWorking
        indicator.visibility = if (isWorking) VISIBLE else GONE
        title.text = summaryText
        title.setTextColor(if (fail > 0) ui.error else ui.inkSoft)
        arrow.rotation = if (expanded) 90f else 0f
        panelDivider.visibility = if (expanded) VISIBLE else GONE
        panel.visibility = if (expanded) VISIBLE else GONE
        top.contentDescription = "${if (expanded) "Replier" else "Afficher"} les étapes · $summaryText"
    }

    private fun refreshPage() {
        val ticket = ++serial
        if (panel.childCount == 0) {
            panel.addView(label("Chargement des étapes…", 12.5f, ui.muted).apply {
                setPadding(dp(6), dp(6), dp(6), dp(6))
            })
        }
        load(page) { data ->
            if (ticket != serial || !expanded || !isAttachedToWindow) return@load
            closeOpen = null
            panel.removeAllViews()
            if (data == null) {
                val retry = label("Étapes indisponibles · appuyer pour réessayer", 13f, ui.error).apply {
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                }
                a11y(retry, "Recharger les étapes") { refreshPage() }
                panel.addView(retry)
                return@load
            }
            page = data.getInt("page")
            val events = data.getJSONArray("events")
            for (i in 0 until events.length()) {
                val e = events.getJSONObject(i)
                if (e.optString("kind") == "note") {
                    val noteBox = LinearLayout(context).apply {
                        orientation = HORIZONTAL
                        setPadding(dp(6), dp(4), dp(6), dp(8))
                    }
                    noteBox.addView(View(context).apply {
                        setBackgroundColor(ui.edgeStrong)
                    }, LayoutParams(dp(2), -1).apply { marginEnd = dp(10) })
                    val noteCol = LinearLayout(context).apply { orientation = VERTICAL }
                    val noteText = TextView(context).apply {
                        text = e.optString("note")
                        textSize = 13f
                        setTextColor(ui.muted)
                        typeface = ui.display
                        setTextIsSelectable(true)
                        setLineSpacing(dp(2).toFloat(), 1f)
                    }
                    noteCol.addView(noteText)
                    if (e.optBoolean("has_more")) {
                        val more = label("Lire la note complète ›", 12f, ui.clay, bold = true).apply {
                            minimumHeight = dp(48)
                            gravity = Gravity.CENTER_VERTICAL
                        }
                        var full: String? = null
                        var pos = 0
                        fun draw() {
                            val txt = full ?: return
                            var end = minOf(txt.length, pos + 2200)
                            if (end < txt.length && Character.isHighSurrogate(txt[end - 1])) end--
                            noteText.text = txt.substring(pos, end)
                            pos = if (end < txt.length) end else 0
                            more.text = if (pos > 0) "Lire la suite ›" else "‹ Début de la note"
                            if (txt.length <= 2200) more.visibility = GONE
                        }
                        a11y(more, "Parcourir la note complète") {
                            if (full != null) draw() else detail(e.getLong("id")) { v ->
                                if (ticket == serial && expanded && more.isAttachedToWindow && v?.has("note") == true) {
                                    full = v.getString("note")
                                    draw()
                                }
                            }
                        }
                        noteCol.addView(more)
                    }
                    noteBox.addView(noteCol, LayoutParams(0, -2, 1f))
                    panel.addView(noteBox)
                } else {
                    addStep(e, ticket, i < events.length() - 1)
                }
            }

            val size = data.getInt("size")
            val pages = (data.getInt("total") + size - 1) / size
            if (pages > 1) {
                val nav = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(6), dp(4), 0)
                }
                fun control(t: String, delta: Int) {
                    val v = label(t, 12.5f, ui.clay, bold = true).apply {
                        gravity = Gravity.CENTER
                        minimumHeight = dp(48)
                    }
                    a11y(v, t) { page += delta; openId = -1L; refreshPage() }
                    nav.addView(v, LayoutParams(0, -2, 1f))
                }
                if (page > 0) control("‹ Précédentes", -1)
                nav.addView(label("${page + 1} / $pages", 12f, ui.muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), 0, dp(8), 0)
                })
                if (page + 1 < pages) control("Suivantes ›", 1)
                panel.addView(nav)
            }
        }
    }

    private fun copyText(labelText: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(labelText, value))
        Toast.makeText(context, "$labelText copié", Toast.LENGTH_SHORT).show()
    }

    private fun addStep(e: JSONObject, ticket: Int, hasMore: Boolean) {
        val key = e.getLong("id")
        val name = e.optString("tool")
        val state = e.optString("state")
        val target = e.optString("target")
        val preview = e.optString("preview")
        val stepTitle = titles[name] ?: name
        val isFailed = state == "failed"
        val isPending = state == "pending"
        val (accentColor, accentFill) = toolAccent(name, isFailed)

        val stepCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = ui.rounded(context, ui.surface, 12, ui.edge)
        }

        val row = LinearLayout(context).apply {
            tag = "step:$key"
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        val iconBadge = ui.iconBadge(context, toolGlyph(name), accentColor, accentFill, 32, 16, 9)
        row.addView(iconBadge, LayoutParams(dp(32), dp(32)))
        row.addView(View(context), LayoutParams(dp(10), 1))

        val col = LinearLayout(context).apply { orientation = VERTICAL }
        col.addView(label(stepTitle, 13.5f, if (isFailed) ui.error else ui.ink, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (target.isNotBlank()) {
            col.addView(label(target, 11.5f, ui.muted).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                typeface = if (name == "bash") ui.mono else ui.body
                setPadding(0, dp(2), 0, 0)
            })
        }
        if (preview.isNotBlank()) {
            col.addView(label(preview, 11.5f, ui.inkSoft).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })
        }
        row.addView(col, LayoutParams(0, -2, 1f))

        // Status pill on the right.
        val statusView: View = when {
            isPending && isWorking -> ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                indeterminateTintList = android.content.res.ColorStateList.valueOf(ui.clay)
            }
            isFailed -> ui.iconBadge(context, "alert", ui.error, ui.errorTint, 22, 13, 99)
            state == "ok" -> ui.iconBadge(context, "check", ui.success, ui.successTint, 22, 13, 99)
            else -> View(context)
        }
        row.addView(statusView, LayoutParams(dp(22), dp(22)).apply { marginStart = dp(8); marginEnd = dp(6) })

        val toggle = StudioGlyph(context, "right", ui.muted)
        row.addView(toggle, LayoutParams(dp(12), dp(12)))

        val output = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = ui.rounded(context, ui.codeBg, 10, ui.edge)
            visibility = GONE
        }
        val outputWrap = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(8), 0, dp(8), dp(8))
            visibility = GONE
            addView(output)
        }

        fun open() {
            closeOpen = {
                outputWrap.visibility = GONE
                output.visibility = GONE
                toggle.rotation = 0f
            }
            outputWrap.visibility = VISIBLE
            output.visibility = VISIBLE
            toggle.rotation = 90f
            output.removeAllViews()
            output.addView(label("Lecture du détail…", 12f, ui.muted))
            detail(key) { v ->
                if (ticket != serial || !output.isAttachedToWindow || openId != key) return@detail
                output.removeAllViews()
                if (v == null) {
                    output.addView(label("Détail indisponible.", 12.5f, ui.error))
                    return@detail
                }
                val desc = v.optString("description")
                if (desc.isNotBlank()) {
                    output.addView(label(desc, 12f, ui.muted).apply { setPadding(0, 0, 0, dp(8)) })
                }
                val args = v.optJSONObject("parameters") ?: JSONObject()
                val result = v.optJSONObject("result") ?: JSONObject()

                if (name == "subagent_run" || name == "subagent_parallel") {
                    val items = mutableListOf<JSONObject>()
                    if (name == "subagent_parallel") {
                        val arr = result.optJSONArray("results")
                        if (arr != null) {
                            for (idx in 0 until arr.length()) arr.optJSONObject(idx)?.let { items.add(it) }
                        }
                    } else if (result.has("role") || result.has("summary") || result.has("error")) {
                        items.add(result)
                    }
                    if (items.isNotEmpty()) {
                        output.addView(label("SOUS-AGENTS (${items.size})", 10f, ui.clay, bold = true).apply {
                            letterSpacing = 0.08f
                            setPadding(0, 0, 0, dp(6))
                        })
                        for (sub in items) {
                            val okSub = sub.optBoolean("success", false)
                            val roleName = sub.optString("role", "Spécialiste")
                            val prof = sub.optString("profile", "analysis").uppercase()
                            val elapsedMs = sub.optLong("elapsed_ms", 0L)
                            val stepCount = sub.optInt("steps", 0)
                            val taskTxt = sub.optString("task")
                            val sumTxt = sub.optString("summary").ifBlank { sub.optString("error") }

                            val subCard = LinearLayout(context).apply {
                                orientation = VERTICAL
                                background = ui.rounded(context, ui.surface, 10, if (okSub) ui.edge else ui.error)
                                setPadding(dp(10), dp(8), dp(10), dp(8))
                            }
                            val sHead = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                            sHead.addView(ui.iconBadge(context, if (okSub) "check" else "alert", if (okSub) ui.success else ui.error, if (okSub) ui.successTint else ui.errorTint, 22, 12, 99), LayoutParams(dp(22), dp(22)))
                            sHead.addView(View(context), LayoutParams(dp(8), 1))
                            sHead.addView(label(roleName, 13f, ui.ink, bold = true).apply {
                                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                            }, LayoutParams(0, -2, 1f))
                            sHead.addView(ui.badge(context, prof, ui.clay, ui.tint))
                            subCard.addView(sHead)
                            val metaParts = buildList {
                                if (stepCount > 0) add("$stepCount étape${if (stepCount > 1) "s" else ""}")
                                if (elapsedMs > 0L) add(String.format(java.util.Locale.FRENCH, "%.1f s", elapsedMs / 1000.0))
                            }
                            if (metaParts.isNotEmpty()) {
                                subCard.addView(label(metaParts.joinToString(" · "), 11f, ui.muted).apply { setPadding(0, dp(3), 0, 0) })
                            }
                            if (taskTxt.isNotBlank()) {
                                subCard.addView(label(taskTxt, 11.5f, ui.inkSoft).apply {
                                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(4), 0, 0)
                                })
                            }
                            if (sumTxt.isNotBlank()) {
                                val sumView = label(sumTxt, 12f, if (okSub) ui.ink else ui.error).apply {
                                    setPadding(0, dp(6), 0, 0)
                                    setTextIsSelectable(true)
                                    maxLines = 4
                                    ellipsize = TextUtils.TruncateAt.END
                                }
                                subCard.addView(sumView)
                                if (sumTxt.length > 220) {
                                    var expandedSum = false
                                    val toggleSum = label("Voir la synthèse complète ›", 11.5f, ui.clay, bold = true).apply {
                                        minimumHeight = dp(40)
                                        gravity = Gravity.CENTER_VERTICAL
                                    }
                                    a11y(toggleSum, "Afficher toute la synthèse") {
                                        expandedSum = !expandedSum
                                        sumView.maxLines = if (expandedSum) Int.MAX_VALUE else 4
                                        toggleSum.text = if (expandedSum) "‹ Réduire" else "Voir la synthèse complète ›"
                                    }
                                    subCard.addView(toggleSum)
                                }
                            }
                            output.addView(subCard, LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                        }
                    }
                }

                fun block(heading: String, value: String) {
                    val headRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                    headRow.addView(label(heading.uppercase(), 10f, ui.muted, bold = true).apply { letterSpacing = 0.08f }, LayoutParams(0, -2, 1f))
                    val copyBtn = FrameLayout(context).apply {
                        contentDescription = "Copier $heading"
                        background = ui.ripple(context, Color.TRANSPARENT, 8)
                        isClickable = true
                        isFocusable = true
                        addView(StudioGlyph(context, "copy", ui.muted), FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
                        setOnClickListener { copyText(heading, value) }
                    }
                    headRow.addView(copyBtn, LayoutParams(dp(48), dp(48)))
                    output.addView(headRow)

                    val tx = TextView(context).apply {
                        textSize = 11.5f
                        setTextColor(ui.ink)
                        typeface = ui.mono
                        setTextIsSelectable(true)
                        setLineSpacing(dp(2).toFloat(), 1f)
                        setPadding(dp(8), dp(6), dp(8), dp(8))
                        background = ui.rounded(context, ui.surface, 8, ui.edge)
                    }
                    output.addView(tx, LayoutParams(-1, -2))

                    var pos = 0
                    val next = label("Lire la suite ›", 12f, ui.clay, bold = true).apply {
                        minimumHeight = dp(44)
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    fun draw() {
                        val end = minOf(value.length, pos + 2500).let {
                            if (it < value.length && Character.isHighSurrogate(value[it - 1])) it - 1 else it
                        }
                        tx.text = value.substring(pos, end)
                        next.visibility = if (value.length > 2500) VISIBLE else GONE
                        next.text = if (end < value.length) "Lire la suite ›" else "‹ Revenir au début"
                        pos = if (end == value.length) 0 else end
                    }
                    draw()
                    a11y(next, "Parcourir $heading") { draw() }
                    output.addView(next)
                }

                val cmdText = if (name == "bash" && args.has("command")) args.getString("command") else args.toString(2)
                block(if (name == "bash") "Commande" else "Paramètres", cmdText)
                val resText = if (result.optBoolean("pending")) {
                    if (isWorking) "Exécution en cours…" else "Résultat non confirmé."
                } else {
                    result.toString(2)
                }
                block("Résultat", resText)
            }
        }

        val spoken = when (state) {
            "ok" -> "terminé"
            "pending" -> if (isWorking) "en cours" else "non confirmé"
            "failed" -> "échec"
            else -> "état inconnu"
        }
        a11y(row, "Outil $stepTitle · $spoken", Color.TRANSPARENT, 12) {
            if (openId == key) {
                openId = -1L
                closeOpen?.invoke()
                closeOpen = null
            } else {
                closeOpen?.invoke()
                openId = key
                open()
            }
        }

        stepCard.addView(row)
        stepCard.addView(outputWrap)
        panel.addView(stepCard, LayoutParams(-1, -2).apply {
            if (hasMore) bottomMargin = dp(6)
        })
        if (openId == key) open()
    }
}

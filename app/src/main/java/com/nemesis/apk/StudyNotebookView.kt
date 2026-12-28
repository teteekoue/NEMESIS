package com.nemesis.apk

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.chaquo.python.PyObject
import io.noties.markwon.Markwon
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * NotebookLM-inspired Study Hub & 3-tab Notebook Workspace (Sources | Chat | Studio).
 * Studio artifacts are generated directly from active sources using the user's active AI engine.
 */
internal object StudyNotebookView {

    data class StudioType(
        val key: String,
        val title: String,
        val subtitle: String,
        val icon: String,
        val color: Int,
        val tint: Int
    )

    val STUDIO_TYPES = listOf(
        StudioType("audio_overview", "Résumé audio", "Podcast à 2 voix + TTS", "podcast", 0xFF2563EB.toInt(), 0x182563EB),
        StudioType("video_explainer", "Vidéo faceless", "Vidéo MP4 + voix synchro", "video", 0xFFE11D48.toInt(), 0x18E11D48),
        StudioType("presentation", "Présentation", "Diaporama HTML pro", "slides", 0xFF7C3AED.toInt(), 0x187C3AED),
        StudioType("infographic", "Infographie SVG", "Graphismes vectoriels", "chart", 0xFF0D9488.toInt(), 0x180D9488),
        StudioType("quiz", "Quiz interactif", "QCM corrigés & score", "quiz", 0xFFD97706.toInt(), 0x18D97706),
        StudioType("flashcards", "Fiches révision", "Cartes recto / verso", "cards", 0xFF059669.toInt(), 0x18059669),
        StudioType("mindmap", "Arbre de liaison", "Carte mentale interactive", "mindmap", 0xFF4F46E5.toInt(), 0x184F46E5),
        StudioType("summary_table", "Tableau synthèse", "Comparatif structuré", "table", 0xFF0284C7.toInt(), 0x180284C7),
        StudioType("study_guide", "Guide & rapport", "Glossaire, notes & FAQ", "book", 0xFF475569.toInt(), 0x18475569),
        StudioType("timeline", "Frise chrono.", "Étapes clés & dates", "timeline", 0xFFEA580C.toInt(), 0x18EA580C)
    )

    private fun accentColor(name: String): Pair<Int, Int> = when (name) {
        "teal" -> 0xFF0D9488.toInt() to 0x1A0D9488
        "indigo" -> 0xFF4F46E5.toInt() to 0x1A4F46E5
        "amber" -> 0xFFD97706.toInt() to 0x1AD97706
        "rose" -> 0xFFE11D48.toInt() to 0x1AE11D48
        else -> StudioDesign.clay to StudioDesign.tint
    }

    private fun dp(c: Context, v: Int) = StudioDesign.dp(c, v)
    private fun col(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private fun row(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun gap(c: Context, h: Int) = View(c).apply { layoutParams = LinearLayout.LayoutParams(1, dp(c, h)) }
    private fun lbl(c: Context, s: String, size: Float, color: Int, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color); includeFontPadding = false
        typeface = if (bold) StudioDesign.medium else StudioDesign.body
        setLineSpacing(dp(c, 2).toFloat(), 1f)
    }
    private fun btn(c: Context, s: String, fill: Int, fg: Int, edge: Int? = null, onClick: () -> Unit) = TextView(c).apply {
        text = s; textSize = 13.5f; setTextColor(fg); typeface = StudioDesign.medium
        gravity = Gravity.CENTER; minHeight = dp(c, 48); setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8))
        background = StudioDesign.ripple(c, fill, 12, edge)
        isClickable = true; isFocusable = true
        setOnClickListener { onClick() }
    }
    private fun iconActionBtn(c: Context, sym: String, label: String, fill: Int, fg: Int, edge: Int? = null, onClick: () -> Unit): View =
        row(c).apply {
            gravity = Gravity.CENTER; minimumHeight = dp(c, 48)
            setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10))
            background = StudioDesign.ripple(c, fill, 13, edge)
            isClickable = true; isFocusable = true
            contentDescription = label
            addView(StudioGlyph(c, sym, fg), LinearLayout.LayoutParams(dp(c, 16), dp(c, 16)))
            addView(View(c), LinearLayout.LayoutParams(dp(c, 8), 1))
            addView(lbl(c, label, 13f, fg, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            setOnClickListener { onClick() }
        }
    private fun iconBtn(c: Context, sym: String, desc: String, tint: Int, onClick: () -> Unit) = FrameLayout(c).apply {
        contentDescription = desc; isClickable = true; isFocusable = true
        background = StudioDesign.ripple(c, Color.TRANSPARENT, 12)
        addView(StudioGlyph(c, sym, tint), FrameLayout.LayoutParams(dp(c, 19), dp(c, 19), Gravity.CENTER))
        setOnClickListener { onClick() }
    }

    /** Builds the Study / Notebooks Hub screen body inside the given ScrollView container. */
    fun buildHub(
        activity: Activity,
        py: PyObject,
        body: LinearLayout,
        onOpenNotebook: (String) -> Unit,
        onCreateDialog: (presetTitle: String, presetSubject: String) -> Unit,
        onNotebookOptions: (JSONObject) -> Unit,
        onOpenAiSettings: () -> Unit
    ) {
        val ui = StudioDesign
        body.removeAllViews()
        body.addView(gap(activity, 6))
        body.addView(row(activity).apply {
            addView(lbl(activity, "APPRENTISSAGE & NOTEBOOKS", 10.5f, ui.muted, true).apply { letterSpacing = 0.09f }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ui.badge(activity, "STUDIO IA", ui.clay, ui.tint))
        })
        body.addView(gap(activity, 6))
        body.addView(TextView(activity).apply {
            text = "Étude"
            textSize = 31f
            setTextColor(ui.ink)
            typeface = ui.display
            includeFontPadding = false
            letterSpacing = -0.025f
        })
        body.addView(gap(activity, 6))
        body.addView(lbl(activity, "Importe tes cours, échange avec un assistant ancré sur tes sources et génère audios, vidéos, présentations, quiz et cartes mentales.", 13.5f, ui.muted))
        body.addView(gap(activity, 14))

        val notebooks = try { JSONArray(py.callAttr("notebook_list").toString()) } catch (_: Throwable) { JSONArray() }

        // Header action strip
        val summaryCard = row(activity).apply {
            setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 12), dp(activity, 14))
            background = ui.rounded(activity, ui.surface, 18, ui.edge)
        }
        summaryCard.addView(col(activity).apply {
            addView(lbl(activity, "${notebooks.length()} notebook${if (notebooks.length() > 1) "s" else ""}", 15f, ui.ink, true))
            addView(gap(activity, 2))
            val engineLabel = InferenceStore.activeModelLabel(activity)
            addView(lbl(activity, "Moteur · $engineLabel", 12f, ui.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        summaryCard.addView(iconActionBtn(activity, "plus", "Nouveau", ui.clay, ui.onClay) { onCreateDialog("", "") })
        body.addView(summaryCard)

        val engine = InferenceStore.engine(activity)
        val hasBundled = InferenceStore.hasBundledKey()
        if ((engine == InferenceStore.NEM || engine == InferenceStore.OFF) || (engine == InferenceStore.TH && InferenceStore.selected(activity).isBlank())) {
            body.addView(gap(activity, 10))
            val bannerText = when {
                hasBundled && engine != InferenceStore.TH -> "Secret TokenHarbor détecté — appuie pour activer ou attends la connexion automatique."
                hasBundled -> "TokenHarbor connecté via le secret — chargement du modèle par défaut…"
                else -> "Pour alimenter le Chat et le Studio, sélectionne TokenHarbor ou un fournisseur API compatible."
            }
            val warn = row(activity).apply {
                setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 10), dp(activity, 12))
                background = ui.ripple(activity, if (hasBundled) ui.tint else ui.surfaceWarm, 14, if (hasBundled) ui.clay else ui.edge)
                isClickable = true; isFocusable = true
                addView(StudioGlyph(activity, "cpu", ui.clay), LinearLayout.LayoutParams(dp(activity, 18), dp(activity, 18)))
                addView(View(activity), LinearLayout.LayoutParams(dp(activity, 10), 1))
                addView(lbl(activity, bannerText, 12f, if (hasBundled) ui.clay else ui.inkSoft), LinearLayout.LayoutParams(0, -2, 1f))
                addView(StudioGlyph(activity, "right", if (hasBundled) ui.clay else ui.muted), LinearLayout.LayoutParams(dp(activity, 14), dp(activity, 14)))
                setOnClickListener { onOpenAiSettings() }
            }
            body.addView(warn)
        }

        body.addView(gap(activity, 16))

        // Search box
        var query = ""
        val listHost = col(activity)
        if (notebooks.length() > 0) {
            val searchBox = row(activity).apply {
                setPadding(dp(activity, 12), 0, dp(activity, 8), 0)
                background = ui.rounded(activity, ui.surface, 13, ui.edge)
                minimumHeight = dp(activity, 48)
            }
            searchBox.addView(StudioGlyph(activity, "search", ui.muted), LinearLayout.LayoutParams(dp(activity, 17), dp(activity, 17)).apply { marginEnd = dp(activity, 8) })
            val input = EditText(activity).apply {
                hint = "Rechercher un notebook…"; textSize = 14f; typeface = ui.body
                setTextColor(ui.ink); setHintTextColor(ui.muted); setSingleLine(true); background = null
            }
            searchBox.addView(input, LinearLayout.LayoutParams(0, dp(activity, 48), 1f))
            body.addView(searchBox)
            body.addView(gap(activity, 14))

            fun populate() {
                listHost.removeAllViews()
                val q = query.trim()
                val matches = (0 until notebooks.length()).mapNotNull { notebooks.optJSONObject(it) }
                    .filter { q.isEmpty() || it.optString("title").contains(q, true) || it.optString("subject").contains(q, true) }
                if (matches.isEmpty()) {
                    listHost.addView(lbl(activity, "Aucun notebook ne correspond à « $q ».", 13.5f, ui.muted).apply {
                        gravity = Gravity.CENTER; setPadding(0, dp(activity, 24), 0, dp(activity, 24))
                    })
                    return
                }
                listHost.addView(lbl(activity, "VOS NOTEBOOKS", 10.5f, ui.muted, true).apply { letterSpacing = 0.09f })
                listHost.addView(gap(activity, 8))
                for (nb in matches) {
                    val nid = nb.optString("id")
                    val (fg, tint) = accentColor(nb.optString("accent", "clay"))
                    val srcCount = nb.optInt("source_count", 0)
                    val artCount = nb.optInt("artifact_count", 0)
                    val card = row(activity).apply {
                        setPadding(dp(activity, 14), dp(activity, 14), dp(activity, 6), dp(activity, 14))
                        background = ui.ripple(activity, ui.surface, 18, ui.edge)
                        isClickable = true; isFocusable = true
                        setOnClickListener { onOpenNotebook(nid) }
                        addView(ui.iconBadge(activity, "graduation", fg, tint, 44, 22, 13), LinearLayout.LayoutParams(dp(activity, 44), dp(activity, 44)))
                        addView(View(activity), LinearLayout.LayoutParams(dp(activity, 12), 1))
                        addView(col(activity).apply {
                            addView(lbl(activity, nb.optString("title"), 15.5f, ui.ink, true).apply {
                                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                            })
                            val subj = nb.optString("subject").trim()
                            addView(gap(activity, 3))
                            addView(lbl(
                                activity,
                                listOfNotNull(
                                    subj.takeIf { it.isNotBlank() },
                                    "$srcCount source${if (srcCount > 1) "s" else ""}",
                                    "$artCount artefact${if (artCount > 1) "s" else ""}"
                                ).joinToString(" · "),
                                12f, ui.muted
                            ).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(iconBtn(activity, "more", "Options du notebook ${nb.optString("title")}", ui.muted) {
                            onNotebookOptions(nb)
                        }, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))
                    }
                    listHost.addView(card)
                    listHost.addView(gap(activity, 10))
                }
            }
            populate()
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun afterTextChanged(s: Editable?) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {
                    query = s?.toString().orEmpty(); populate()
                }
            })
            body.addView(listHost)
        } else {
            val emptyCard = col(activity).apply {
                setPadding(dp(activity, 22), dp(activity, 26), dp(activity, 22), dp(activity, 24))
                background = ui.rounded(activity, ui.surface, 20, ui.edge)
                gravity = Gravity.CENTER_HORIZONTAL
                addView(ui.iconBadge(activity, "graduation", ui.clay, ui.tint, 56, 28, 18))
                addView(gap(activity, 14))
                addView(lbl(activity, "Crée ton premier Notebook", 18f, ui.ink, true))
                addView(gap(activity, 6))
                addView(lbl(activity, "Rassemble tes cours PDF, notes ou liens Web pour étudier plus vite avec le Studio IA.", 13.5f, ui.muted).apply { gravity = Gravity.CENTER })
                addView(gap(activity, 18))
                addView(iconActionBtn(activity, "plus", "Créer un notebook", ui.clay, ui.onClay) { onCreateDialog("", "") }, LinearLayout.LayoutParams(-1, -2))
            }
            body.addView(emptyCard)
            body.addView(gap(activity, 18))
            body.addView(lbl(activity, "MODÈLES DE DÉPART", 10.5f, ui.muted, true).apply { letterSpacing = 0.09f })
            body.addView(gap(activity, 8))
            val templates = listOf(
                Triple("Cours universitaire", "Université", "book"),
                Triple("Préparation examen", "Révisions", "quiz"),
                Triple("Veille & recherche", "Synthèse", "globe")
            )
            for ((tTitle, tSubj, tIcon) in templates) {
                body.addView(row(activity).apply {
                    setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 12), dp(activity, 12))
                    background = ui.ripple(activity, ui.surface, 15, ui.edge)
                    isClickable = true; isFocusable = true
                    addView(ui.iconBadge(activity, tIcon, ui.clay, ui.tint, 38, 18, 11), LinearLayout.LayoutParams(dp(activity, 38), dp(activity, 38)))
                    addView(View(activity), LinearLayout.LayoutParams(dp(activity, 12), 1))
                    addView(col(activity).apply {
                        addView(lbl(activity, tTitle, 14.5f, ui.ink, true))
                        addView(lbl(activity, tSubj, 12f, ui.muted))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(StudioGlyph(activity, "plus", ui.muted), LinearLayout.LayoutParams(dp(activity, 16), dp(activity, 16)))
                    setOnClickListener { onCreateDialog(tTitle, tSubj) }
                })
                body.addView(gap(activity, 8))
            }
        }
    }

    /**
     * Renders the NotebookLM-inspired 3-tab Notebook workspace inside [container].
     */
    fun buildWorkspace(
        activity: Activity,
        py: PyObject,
        container: LinearLayout,
        notebookId: String,
        activeTab: String,
        markwon: Markwon?,
        engineCfgProvider: () -> JSONObject,
        onTabChanged: (String) -> Unit,
        onPickFile: () -> Unit,
        onAddNoteSheet: () -> Unit,
        onSearchWebSheet: () -> Unit,
        onAddUrlSheet: () -> Unit,
        onPreviewSource: (JSONObject) -> Unit,
        onOpenStudioOptions: (StudioType, (prompt: String, count: Int) -> Unit) -> Unit,
        onOpenAiSettings: () -> Unit,
        onReload: () -> Unit,
        onDownloadArtifact: ((JSONObject) -> Unit)? = null
    ) {
        val ui = StudioDesign
        val main = Handler(Looper.getMainLooper())
        container.removeAllViews()

        val data = try { JSONObject(py.callAttr("notebook_get", notebookId).toString()) } catch (_: Throwable) { JSONObject() }
        if (!data.optBoolean("ok")) {
            container.addView(lbl(activity, data.optString("error", "Notebook introuvable."), 14f, ui.error).apply {
                setPadding(dp(activity, 20), dp(activity, 24), dp(activity, 20), dp(activity, 24))
            })
            return
        }
        val nb = data.getJSONObject("notebook")
        val sources = data.optJSONArray("sources") ?: JSONArray()
        val messages = data.optJSONArray("messages") ?: JSONArray()
        val artifacts = data.optJSONArray("artifacts") ?: JSONArray()
        val activeSrcCount = (0 until sources.length()).count { sources.optJSONObject(it)?.optInt("enabled", 1) == 1 }

        // NotebookLM-style segmented pill bar: Sources | Chat | Studio
        val tabWrap = FrameLayout(activity).apply {
            setBackgroundColor(ui.surface)
            setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 10))
        }
        val tabBar = row(activity).apply {
            setPadding(dp(activity, 4), dp(activity, 4), dp(activity, 4), dp(activity, 4))
            background = ui.rounded(activity, ui.surfaceWarm, 14, ui.edge)
        }
        val tabs = listOf(
            Triple("sources", "Sources · ${sources.length()}", "file"),
            Triple("chat", "Discussion", "chat"),
            Triple("studio", "Studio · ${artifacts.length()}", "spark")
        )
        for ((key, labelText, glyph) in tabs) {
            val selected = key == activeTab
            val chip = row(activity).apply {
                gravity = Gravity.CENTER; minimumHeight = dp(activity, 48)
                background = ui.ripple(
                    activity,
                    if (selected) ui.surface else Color.TRANSPARENT,
                    11,
                    if (selected) ui.edge else null
                )
                if (selected) elevation = if (ui.isDark) 0f else dp(activity, 1).toFloat()
                isClickable = true; isFocusable = true
                contentDescription = labelText
                addView(StudioGlyph(activity, glyph, if (selected) ui.clay else ui.muted), LinearLayout.LayoutParams(dp(activity, 15), dp(activity, 15)))
                addView(View(activity), LinearLayout.LayoutParams(dp(activity, 6), 1))
                addView(lbl(activity, labelText, 12.5f, if (selected) ui.ink else ui.muted, selected).apply { maxLines = 1 })
                setOnClickListener { onTabChanged(key) }
            }
            tabBar.addView(chip, LinearLayout.LayoutParams(0, dp(activity, 48), 1f))
        }
        tabWrap.addView(tabBar)
        container.addView(tabWrap)
        container.addView(ui.divider(activity))

        when (activeTab) {
            "sources" -> {
                val scroll = ScrollView(activity).apply { isFillViewport = true }
                val body = col(activity).apply { setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 24)) }
                scroll.addView(body)
                container.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

                body.addView(lbl(activity, "AJOUTER DES SOURCES", 10.5f, ui.muted, true).apply { letterSpacing = 0.09f })
                body.addView(gap(activity, 8))

                // Discovery + add actions (2x2 clean grid with vector glyphs)
                val grid1 = row(activity).apply {
                    addView(iconActionBtn(activity, "upload", "Importer fichier", ui.clay, ui.onClay) { onPickFile() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(activity, 6) })
                    addView(iconActionBtn(activity, "globe", "Recherche Web", ui.tint, ui.clay, ui.edge) { onSearchWebSheet() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(activity, 6) })
                }
                val grid2 = row(activity).apply {
                    addView(iconActionBtn(activity, "edit", "Coller une note", ui.surface, ui.ink, ui.edge) { onAddNoteSheet() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(activity, 6) })
                    addView(iconActionBtn(activity, "links", "URL publique", ui.surface, ui.ink, ui.edge) { onAddUrlSheet() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(activity, 6) })
                }
                body.addView(grid1); body.addView(gap(activity, 8)); body.addView(grid2)
                body.addView(gap(activity, 8))
                body.addView(lbl(activity, "Formats pris en charge : PDF, Word (.docx), Excel (.xlsx), Markdown, TXT, CSV, HTML et pages Web.", 11.5f, ui.muted))
                body.addView(gap(activity, 18))

                body.addView(row(activity).apply {
                    addView(lbl(activity, "SOURCES ACTIVES ($activeSrcCount / ${sources.length()})", 10.5f, ui.muted, true).apply { letterSpacing = 0.09f }, LinearLayout.LayoutParams(0, -2, 1f))
                })
                body.addView(gap(activity, 8))

                if (sources.length() == 0) {
                    body.addView(col(activity).apply {
                        setPadding(dp(activity, 18), dp(activity, 24), dp(activity, 18), dp(activity, 24))
                        background = ui.rounded(activity, ui.surface, 16, ui.edge)
                        gravity = Gravity.CENTER_HORIZONTAL
                        addView(lbl(activity, "Aucune source ajoutée", 15f, ui.ink, true))
                        addView(gap(activity, 4))
                        addView(lbl(activity, "Importe un cours ou recherche des sources sur le Web pour spécialiser ce notebook.", 13f, ui.muted).apply { gravity = Gravity.CENTER })
                    })
                } else {
                    for (i in 0 until sources.length()) {
                        val s = sources.getJSONObject(i)
                        val sid = s.optString("id")
                        val enabled = s.optInt("enabled", 1) == 1
                        val kind = s.optString("kind", "note")
                        val kindBadge = when (kind) {
                            "file" -> "FICHIER"
                            "web" -> "WEB"
                            else -> "NOTE"
                        }
                        val card = row(activity).apply {
                            setPadding(dp(activity, 8), dp(activity, 10), dp(activity, 6), dp(activity, 10))
                            background = ui.ripple(activity, ui.surface, 15, if (enabled) ui.edgeStrong else ui.edge)
                            isClickable = true; isFocusable = true
                            setOnClickListener { onPreviewSource(s) }
                            addView(CheckBox(activity).apply {
                                isChecked = enabled
                                minimumWidth = dp(activity, 48); minimumHeight = dp(activity, 48)
                                contentDescription = "Utiliser la source ${s.optString("title")}"
                                setOnClickListener {
                                    val checked = isChecked
                                    try { py.callAttr("notebook_toggle_source", notebookId, sid, checked) } catch (_: Throwable) {}
                                    onReload()
                                }
                            })
                            addView(col(activity).apply {
                                addView(row(activity).apply {
                                    addView(lbl(activity, s.optString("title"), 14f, ui.ink, true).apply {
                                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                                    }, LinearLayout.LayoutParams(0, -2, 1f))
                                    addView(ui.badge(activity, kindBadge, ui.clay, ui.tint))
                                })
                                addView(gap(activity, 3))
                                val chars = s.optInt("char_count", 0)
                                addView(lbl(activity, "${chars} caractères · ${s.optString("preview").replace('\n', ' ')}", 11.5f, ui.muted).apply {
                                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                                })
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(iconBtn(activity, "trash", "Supprimer la source", ui.muted) {
                                try { py.callAttr("notebook_delete_source", notebookId, sid) } catch (_: Throwable) {}
                                Toast.makeText(activity, "Source supprimée", Toast.LENGTH_SHORT).show()
                                onReload()
                            }, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))
                        }
                        body.addView(card)
                        body.addView(gap(activity, 8))
                    }
                }
            }

            "chat" -> {
                var chatTts: StudyTtsPlayer? = null
                val scroll = ScrollView(activity).apply { isFillViewport = true }
                val chatList = col(activity).apply { setPadding(dp(activity, 14), dp(activity, 14), dp(activity, 14), dp(activity, 14)) }
                scroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}
                    override fun onViewDetachedFromWindow(v: View) {
                        chatTts?.release()
                        chatTts = null
                    }
                })
                scroll.addView(chatList)
                container.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

                val statusLine = lbl(activity, "Ancré sur $activeSrcCount source${if (activeSrcCount > 1) "s" else ""} active${if (activeSrcCount > 1) "s" else ""}", 11.5f, ui.muted).apply {
                    setPadding(dp(activity, 14), dp(activity, 6), dp(activity, 14), dp(activity, 4))
                    setBackgroundColor(ui.surface)
                }
                val compose = row(activity).apply {
                    setBackgroundColor(ui.surface)
                    setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 10), dp(activity, 10))
                }
                val input = EditText(activity).apply {
                    hint = "Pose une question sur ton cours…"; textSize = 14.5f; typeface = ui.body
                    setTextColor(ui.ink); setHintTextColor(ui.muted); maxLines = 4
                    imeOptions = EditorInfo.IME_ACTION_SEND
                    background = ui.rounded(activity, ui.surfaceWarm, 14, ui.edge)
                    setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10))
                }
                val sendBtn = FrameLayout(activity).apply {
                    background = ui.ripple(activity, ui.clay, 14)
                    isClickable = true; isFocusable = true; contentDescription = "Envoyer la question"
                    addView(StudioGlyph(activity, "up", ui.onClay), FrameLayout.LayoutParams(dp(activity, 19), dp(activity, 19), Gravity.CENTER))
                }
                compose.addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(activity, 8) })
                compose.addView(sendBtn, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))

                var sending = false
                fun sendQuestion(question: String) {
                    val q = question.trim()
                    if (q.isEmpty() || sending) return
                    if (activeSrcCount == 0) {
                        Toast.makeText(activity, "Ajoute d’abord une source dans l’onglet Sources.", Toast.LENGTH_LONG).show()
                        onTabChanged("sources"); return
                    }
                    sending = true
                    input.setText("")
                    // Optimistic user bubble + thinking bubble
                    chatList.addView(col(activity).apply {
                        setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10))
                        background = ui.rounded(activity, ui.tint, 16, ui.edge)
                        addView(lbl(activity, q, 14.5f, ui.ink))
                    }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 10); leftMargin = dp(activity, 36) })
                    val thinking = row(activity).apply {
                        setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12))
                        background = ui.rounded(activity, ui.surface, 16, ui.edge)
                        addView(ProgressBar(activity).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(activity, 18), dp(activity, 18)))
                        addView(View(activity), LinearLayout.LayoutParams(dp(activity, 10), 1))
                        addView(lbl(activity, "Analyse des sources…", 13.5f, ui.muted))
                    }
                    chatList.addView(thinking)
                    scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }

                    val cfgJson = engineCfgProvider().toString()
                    Thread {
                        val res = try { JSONObject(py.callAttr("notebook_chat", notebookId, q, cfgJson).toString()) }
                        catch (e: Throwable) { JSONObject().put("ok", false).put("error", e.message ?: "Erreur") }
                        main.post {
                            sending = false
                            if (activity.isFinishing || activity.isDestroyed) return@post
                            if (!res.optBoolean("ok")) {
                                chatList.removeView(thinking)
                                val err = res.optString("error", "Erreur d’analyse")
                                Toast.makeText(activity, err, Toast.LENGTH_LONG).show()
                                if (err.contains("Paramètres", true) || err.contains("clé API", true)) {
                                    chatList.addView(btn(activity, "Configurer le moteur IA →", ui.tint, ui.clay, ui.edge) { onOpenAiSettings() })
                                }
                            } else {
                                onReload()
                            }
                        }
                    }.start()
                }

                sendBtn.setOnClickListener { sendQuestion(input.text?.toString().orEmpty()) }
                input.setOnEditorActionListener { _, a, _ ->
                    if (a == EditorInfo.IME_ACTION_SEND) { sendQuestion(input.text?.toString().orEmpty()); true } else false
                }

                // Populate chat messages
                if (messages.length() == 0) {
                    chatList.addView(col(activity).apply {
                        setPadding(dp(activity, 18), dp(activity, 20), dp(activity, 18), dp(activity, 18))
                        background = ui.rounded(activity, ui.surface, 18, ui.edge)
                        addView(lbl(activity, "Bienvenue dans ${nb.optString("title")}", 17f, ui.ink, true))
                        addView(gap(activity, 6))
                        addView(lbl(activity, "Je réponds en m’appuyant sur tes $activeSrcCount source${if (activeSrcCount > 1) "s" else ""} active${if (activeSrcCount > 1) "s" else ""}. Pose une question ou choisis une piste :", 13.5f, ui.muted))
                        addView(gap(activity, 12))
                        val starters = listOf(
                            "Résume l’essentiel de mes sources",
                            "Explique les concepts difficiles simplement",
                            "Propose-moi un plan de révision structuré"
                        )
                        for (st in starters) {
                            addView(btn(activity, st, ui.surfaceWarm, ui.ink, ui.edge) { sendQuestion(st) }, LinearLayout.LayoutParams(-1, -2))
                            addView(gap(activity, 7))
                        }
                    })
                } else {
                    for (i in 0 until messages.length()) {
                        val m = messages.getJSONObject(i)
                        val isUser = m.optString("role") == "user"
                        val text = m.optString("text")
                        val bubble = col(activity).apply {
                            setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 10))
                            background = ui.rounded(activity, if (isUser) ui.tint else ui.surface, 16, ui.edge)
                            val tv = lbl(activity, text, 14.5f, ui.ink).apply { setTextIsSelectable(true) }
                            if (!isUser && markwon != null) try { markwon.setMarkdown(tv, text) } catch (_: Throwable) {}
                            addView(tv)
                            if (!isUser) {
                                val cites = m.optJSONArray("citations") ?: JSONArray()
                                if (cites.length() > 0) {
                                    addView(gap(activity, 8))
                                    val cRow = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
                                    val cInner = row(activity)
                                    for (ci in 0 until cites.length()) {
                                        val cObj = cites.getJSONObject(ci)
                                        cInner.addView(ui.badge(activity, "[${cObj.optInt("num")}] ${cObj.optString("title").take(24)}", ui.clay, ui.tint), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(activity, 6) })
                                    }
                                    cRow.addView(cInner)
                                    addView(cRow)
                                }
                                addView(gap(activity, 6))
                                addView(row(activity).apply {
                                    addView(iconBtn(activity, "copy", "Copier la réponse", ui.muted) {
                                        try {
                                            val cb = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cb.setPrimaryClip(ClipData.newPlainText("Réponse Étude", text))
                                            Toast.makeText(activity, "Copié", Toast.LENGTH_SHORT).show()
                                        } catch (_: Throwable) {}
                                    }, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))
                                    addView(iconBtn(activity, "volume", "Lire à haute voix (TTS)", ui.muted) {
                                        if (chatTts == null) chatTts = StudyTtsPlayer(activity)
                                        if (chatTts?.isPlaying == true) chatTts?.stop() else chatTts?.speak(text, "chat_$i", "B")
                                    }, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))
                                })
                                val sugg = m.optJSONArray("suggestions") ?: JSONArray()
                                if (i == messages.length() - 1 && sugg.length() > 0) {
                                    addView(gap(activity, 6))
                                    for (si in 0 until sugg.length()) {
                                        val sq = sugg.optString(si)
                                        addView(btn(activity, "→ $sq", ui.surfaceWarm, ui.clay, ui.edge) { sendQuestion(sq) }, LinearLayout.LayoutParams(-1, -2))
                                        addView(gap(activity, 6))
                                    }
                                }
                            }
                        }
                        chatList.addView(bubble, LinearLayout.LayoutParams(-1, -2).apply {
                            bottomMargin = dp(activity, 10)
                            if (isUser) leftMargin = dp(activity, 34)
                        })
                    }
                    scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                }
                container.addView(ui.divider(activity))
                container.addView(statusLine)
                container.addView(compose)
            }

            else -> { // "studio"
                val scroll = ScrollView(activity).apply { isFillViewport = true }
                val body = col(activity).apply { setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 28)) }
                scroll.addView(body)
                container.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

                // Multi-job resilient status stack (supports multiple concurrent generations + network recovery)
                StudioJobManager.init(activity, py, engineCfgProvider)
                val jobsHost = col(activity)
                body.addView(jobsHost)

                var jobsPollActive = true
                fun renderJobsStack() {
                    if (activity.isFinishing || activity.isDestroyed) return
                    jobsHost.removeAllViews()
                    val jobs = StudioJobManager.listJobs(notebookId)
                    if (jobs.length() == 0) return

                    jobsHost.addView(row(activity).apply {
                        addView(lbl(activity, "TÂCHES EN COURS (${jobs.length()})", 10.5f, ui.clay, true).apply { letterSpacing = 0.08f }, LinearLayout.LayoutParams(0, -2, 1f))
                    })
                    jobsHost.addView(gap(activity, 6))

                    for (ji in 0 until jobs.length()) {
                        val j = jobs.optJSONObject(ji) ?: continue
                        val jid = j.optString("id")
                        val jKind = j.optString("kind")
                        val meta = STUDIO_TYPES.firstOrNull { it.key == jKind }
                        val status = j.optString("status", "queued")
                        val pct = j.optInt("progress_pct", 0).coerceIn(0, 100)
                        val detail = j.optString("detail").ifBlank { "Préparation…" }
                        val runningNow = StudioJobManager.isRunning(jid) || status == "running" || status == "rendering"
                        val waitingNet = status == "waiting_network"
                        val paused = status == "paused"
                        val isErr = status == "error" || status == "cancelled"

                        val borderCol = when {
                            waitingNet -> 0xFFD97706.toInt()
                            isErr -> ui.error
                            else -> ui.clay
                        }
                        val bgCol = when {
                            waitingNet -> 0x18D97706
                            isErr -> ui.errorTint
                            else -> ui.tint
                        }
                        val badgeLabel = when {
                            status == "rendering" -> "MP4 $pct%"
                            waitingNet -> "Hors ligne"
                            paused -> "En pause"
                            status == "cancelled" -> "Annulé"
                            status == "error" -> "Erreur"
                            else -> "$pct%"
                        }

                        val card = col(activity).apply {
                            setPadding(dp(activity, 13), dp(activity, 11), dp(activity, 8), dp(activity, 11))
                            background = ui.rounded(activity, bgCol, 15, borderCol)
                            addView(row(activity).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                if (runningNow && !waitingNet && !isErr) {
                                    addView(ProgressBar(activity).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(activity, 18), dp(activity, 18)))
                                    addView(View(activity), LinearLayout.LayoutParams(dp(activity, 10), 1))
                                } else {
                                    addView(StudioGlyph(activity, if (waitingNet || isErr) "alert" else (meta?.icon ?: "layers"), borderCol), LinearLayout.LayoutParams(dp(activity, 18), dp(activity, 18)))
                                    addView(View(activity), LinearLayout.LayoutParams(dp(activity, 10), 1))
                                }
                                addView(lbl(activity, meta?.title ?: j.optString("title"), 13.5f, ui.ink, true).apply {
                                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                                }, LinearLayout.LayoutParams(0, -2, 1f))
                                addView(ui.badge(activity, badgeLabel, borderCol, ui.surface))
                                if (waitingNet || paused || isErr) {
                                    addView(iconBtn(activity, "refresh", "Reprendre la génération", ui.clay) {
                                        StudioJobManager.resumeJob(activity, j)
                                        renderJobsStack()
                                    }, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))
                                    addView(iconBtn(activity, "close", "Retirer cette tâche", ui.muted) {
                                        StudioJobManager.dismiss(jid, notebookId)
                                        renderJobsStack()
                                    }, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))
                                } else {
                                    addView(iconBtn(activity, "stop", "Annuler cette génération", ui.error) {
                                        StudioJobManager.cancel(jid, notebookId)
                                        renderJobsStack()
                                    }, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))
                                }
                            })
                            if (runningNow || waitingNet || paused) {
                                addView(gap(activity, 6))
                                addView(ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                                    max = 100; progress = pct
                                    progressTintList = android.content.res.ColorStateList.valueOf(borderCol)
                                }, LinearLayout.LayoutParams(-1, dp(activity, 5)))
                            }
                            addView(gap(activity, 5))
                            addView(lbl(activity, detail, 11.5f, ui.inkSoft).apply { maxLines = 2 })
                        }
                        jobsHost.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(activity, 8) })
                    }
                    jobsHost.addView(gap(activity, 6))
                }

                val jobsListener: (String) -> Unit = { changedNb ->
                    if (changedNb == notebookId && !activity.isFinishing && !activity.isDestroyed) {
                        renderJobsStack()
                    }
                }
                StudioJobManager.addListener(jobsListener)
                val pollJobs = object : Runnable {
                    override fun run() {
                        if (!jobsPollActive || activity.isFinishing || activity.isDestroyed) {
                            StudioJobManager.removeListener(jobsListener)
                            return
                        }
                        if (!jobsHost.isAttachedToWindow) {
                            StudioJobManager.removeListener(jobsListener)
                            return
                        }
                        renderJobsStack()
                        main.postDelayed(this, 1000L)
                    }
                }
                jobsHost.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        jobsPollActive = true
                        StudioJobManager.addListener(jobsListener)
                        renderJobsStack()
                        main.postDelayed(pollJobs, 900L)
                    }
                    override fun onViewDetachedFromWindow(v: View) {
                        jobsPollActive = false
                        StudioJobManager.removeListener(jobsListener)
                        main.removeCallbacks(pollJobs)
                    }
                })
                renderJobsStack()

                fun launchStudioJob(type: StudioType, prompt: String, count: Int) {
                    if (activeSrcCount == 0) {
                        Toast.makeText(activity, "Ajoute d’abord au moins une source.", Toast.LENGTH_LONG).show()
                        onTabChanged("sources"); return
                    }
                    val optsJson = JSONObject().put("prompt", prompt).put("count", count).toString()
                    StudioJobManager.launch(
                        context = activity,
                        py = py,
                        notebookId = notebookId,
                        kind = type.key,
                        optionsJson = optsJson,
                        engineCfgProvider = engineCfgProvider,
                        onComplete = { ok, _, aid, msg ->
                            if (activity.isFinishing || activity.isDestroyed) return@launch
                            if (ok) {
                                Toast.makeText(activity, "${type.title} prêt !", Toast.LENGTH_SHORT).show()
                                onReload()
                                if (aid.isNotBlank() && StudioJobManager.listJobs(notebookId).length() == 0) {
                                    val full = try { JSONObject(py.callAttr("notebook_get_artifact", aid).toString()).optJSONObject("artifact") } catch (_: Throwable) { null }
                                    if (full != null) NotebookStudioViewer.show(
                                        activity = activity,
                                        artifact = full,
                                        markwon = markwon,
                                        onDownload = onDownloadArtifact,
                                        onDelete = {
                                            StudyVideoRenderer.deleteVideo(activity, aid)
                                            try { py.callAttr("notebook_delete_artifact", aid) } catch (_: Throwable) {}
                                            onReload()
                                        }
                                    )
                                }
                            } else if (msg.isNotBlank() && msg != "Annulé") {
                                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                                renderJobsStack()
                            }
                        }
                    )
                    renderJobsStack()
                    scroll.smoothScrollTo(0, 0)
                }

                body.addView(row(activity).apply {
                    addView(lbl(activity, "STUDIO", 10.5f, ui.muted, true).apply { letterSpacing = 0.09f }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(ui.badge(activity, "$activeSrcCount source${if (activeSrcCount > 1) "s" else ""} active${if (activeSrcCount > 1) "s" else ""}", ui.clay, ui.tint))
                })
                body.addView(gap(activity, 4))
                body.addView(lbl(activity, "Crée des supports de révision interactifs directement à partir de tes sources.", 12.5f, ui.muted))
                body.addView(gap(activity, 12))

                // 2-column Studio tile grid
                STUDIO_TYPES.chunked(2).forEach { pair ->
                    val r = row(activity)
                    pair.forEachIndexed { idx, t ->
                        val tile = col(activity).apply {
                            setPadding(dp(activity, 14), dp(activity, 14), dp(activity, 14), dp(activity, 12))
                            background = ui.ripple(activity, ui.surface, 18, ui.edge)
                            isClickable = true; isFocusable = true
                            minimumHeight = dp(activity, 114)
                            addView(row(activity).apply {
                                addView(ui.iconBadge(activity, t.icon, t.color, t.tint, 38, 19, 12), LinearLayout.LayoutParams(dp(activity, 38), dp(activity, 38)))
                                addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
                                addView(StudioGlyph(activity, "plus", ui.muted), LinearLayout.LayoutParams(dp(activity, 14), dp(activity, 14)))
                            })
                            addView(gap(activity, 12))
                            addView(lbl(activity, t.title, 14f, ui.ink, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                            addView(gap(activity, 2))
                            addView(lbl(activity, t.subtitle, 11.5f, ui.muted).apply { maxLines = 2 })
                            setOnClickListener {
                                onOpenStudioOptions(t) { prompt, count ->
                                    launchStudioJob(t, prompt, count)
                                }
                            }
                        }
                        r.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                            if (idx == 0) marginEnd = dp(activity, 5) else marginStart = dp(activity, 5)
                        })
                    }
                    if (pair.size == 1) r.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(activity, 5) })
                    body.addView(r)
                    body.addView(gap(activity, 10))
                }

                body.addView(gap(activity, 12))
                body.addView(lbl(activity, "ARTEFACTS CRÉÉS (${artifacts.length()})", 10.5f, ui.muted, true).apply { letterSpacing = 0.09f })
                body.addView(gap(activity, 8))

                if (artifacts.length() == 0) {
                    body.addView(lbl(activity, "Tes podcasts, vidéos, slides, infographies, quiz et cartes mentales apparaîtront ici.", 13f, ui.muted).apply {
                        setPadding(dp(activity, 16), dp(activity, 18), dp(activity, 16), dp(activity, 18))
                        background = ui.rounded(activity, ui.surface, 15, ui.edge)
                    })
                } else {
                    for (i in 0 until artifacts.length()) {
                        val a = artifacts.getJSONObject(i)
                        val aid = a.optString("id")
                        val meta = STUDIO_TYPES.firstOrNull { it.key == a.optString("kind") }
                        val card = row(activity).apply {
                            setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 6), dp(activity, 12))
                            background = ui.ripple(activity, ui.surface, 15, ui.edge)
                            isClickable = true; isFocusable = true
                            addView(ui.iconBadge(activity, meta?.icon ?: "layers", meta?.color ?: ui.clay, meta?.tint ?: ui.tint, 40, 20, 12), LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 40)))
                            addView(View(activity), LinearLayout.LayoutParams(dp(activity, 12), 1))
                            addView(col(activity).apply {
                                addView(lbl(activity, a.optString("title"), 14.5f, ui.ink, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                                addView(gap(activity, 2))
                                addView(lbl(activity, a.optString("subtitle").ifBlank { meta?.title.orEmpty() }, 12f, ui.muted).apply { maxLines = 1 })
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            if (onDownloadArtifact != null) {
                                addView(iconBtn(activity, "download", "Télécharger cet artefact", ui.clay) {
                                    val full = try { JSONObject(py.callAttr("notebook_get_artifact", aid).toString()).optJSONObject("artifact") } catch (_: Throwable) { null }
                                    if (full != null) onDownloadArtifact(full)
                                    else Toast.makeText(activity, "Artefact introuvable", Toast.LENGTH_SHORT).show()
                                }, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))
                            }
                            addView(iconBtn(activity, "trash", "Supprimer l’artefact", ui.muted) {
                                StudyVideoRenderer.deleteVideo(activity, aid)
                                try { py.callAttr("notebook_delete_artifact", aid) } catch (_: Throwable) {}
                                onReload()
                            }, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))
                            setOnClickListener {
                                val full = try { JSONObject(py.callAttr("notebook_get_artifact", aid).toString()).optJSONObject("artifact") } catch (_: Throwable) { null }
                                if (full != null) NotebookStudioViewer.show(
                                    activity = activity,
                                    artifact = full,
                                    markwon = markwon,
                                    onDownload = onDownloadArtifact,
                                    onDelete = {
                                        StudyVideoRenderer.deleteVideo(activity, aid)
                                        try { py.callAttr("notebook_delete_artifact", aid) } catch (_: Throwable) {}
                                        onReload()
                                    }
                                ) else {
                                    Toast.makeText(activity, "Artefact introuvable", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        body.addView(card)
                        body.addView(gap(activity, 8))
                    }
                }
            }
        }
    }
}

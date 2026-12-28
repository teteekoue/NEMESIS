package com.nemesis.apk

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.noties.markwon.Markwon
import org.json.JSONArray
import org.json.JSONObject

/**
 * Full-screen interactive viewers for every NotebookLM-inspired Studio artifact:
 * - audio_overview  : Two-voice podcast script with native Android TTS playback & chapter highlight
 * - video_explainer : Animated HTML/SVG faceless explainer synchronized with TTS voice-over
 * - presentation    : Professional HTML/CSS/SVG slide deck with speaker notes & TTS narration
 * - infographic     : Custom inline SVG/HTML visual summary poster (strict offline sandbox)
 * - quiz            : Interactive MCQ runner with explanations, score tracker & retry
 * - flashcards      : Flippable revision cards with mastery / review tracking
 * - mindmap         : Interactive HTML/SVG node-link concept tree with clickable details
 * - summary_table   : Scrollable structured synthesis table with Markdown copy/share
 * - timeline        : Visual chronological milestone sequence
 * - study_guide     : Rich formatted study sheet, glossary & FAQ
 */
internal object NotebookStudioViewer {

    private fun safeHtmlEscape(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun sanitizeInlineSvg(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.contains("<svg", ignoreCase = true)) return ""
        return trimmed
            .replace(Regex("(?is)<script[\\s\\S]*?</script>"), "")
            .replace(Regex("(?i)on[a-z]+\\s*=\\s*\"[^\"]*\""), "")
            .replace(Regex("(?i)on[a-z]+\\s*=\\s*'[^']*'"), "")
            .replace(Regex("(?i)javascript:"), "")
    }

    fun show(
        activity: Activity,
        artifact: JSONObject,
        markwon: Markwon?,
        onDelete: (() -> Unit)? = null,
        onDownload: ((JSONObject) -> Unit)? = null
    ) {
        val ui = StudioDesign
        fun dp(v: Int) = ui.dp(activity, v)
        fun col() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun row() = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun gap(h: Int) = View(activity).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }
        fun txt(s: String, size: Float, c: Int = ui.ink, bold: Boolean = false) = TextView(activity).apply {
            text = s; textSize = size; setTextColor(c); includeFontPadding = false
            typeface = if (bold) ui.medium else ui.body
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        fun btn(label: String, fill: Int, fg: Int, edge: Int? = null, onClick: () -> Unit) = TextView(activity).apply {
            text = label; textSize = 13.5f; setTextColor(fg); typeface = ui.medium
            gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(8), dp(14), dp(8))
            background = ui.ripple(activity, fill, 12, edge)
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }
        fun iconBtn(sym: String, desc: String, tint: Int = ui.ink, onClick: () -> Unit) = FrameLayout(activity).apply {
            contentDescription = desc; isClickable = true; isFocusable = true
            background = ui.ripple(activity, Color.TRANSPARENT, 12)
            addView(StudioGlyph(activity, sym, tint), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            setOnClickListener { onClick() }
        }

        val kind = artifact.optString("kind")
        val title = artifact.optString("title", "Artefact Étude")
        val subtitle = artifact.optString("subtitle", "")
        val payload = artifact.optJSONObject("payload") ?: JSONObject()

        var tts: StudyTtsPlayer? = null
        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setOnDismissListener {
            tts?.release()
            tts = null
        }

        val root = col().apply { setBackgroundColor(ui.paper) }

        // Top bar
        val header = row().apply {
            setBackgroundColor(ui.surface)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            minimumHeight = dp(58)
        }
        header.addView(iconBtn("left", "Fermer", ui.ink) { dlg.dismiss() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(col().apply {
            setPadding(dp(4), 0, dp(4), 0)
            addView(txt(title, 15.5f, ui.ink, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (subtitle.isNotBlank()) addView(txt(subtitle, 11.5f, ui.muted).apply { maxLines = 1 })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (onDownload != null) {
            header.addView(iconBtn("download", "Télécharger cet artefact", ui.clay) {
                onDownload(artifact)
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        header.addView(iconBtn("share", "Partager cet artefact", ui.muted) {
            val exportText = exportAsText(kind, title, payload)
            try {
                activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, title); putExtra(Intent.EXTRA_TEXT, exportText)
                }, "Partager"))
            } catch (_: Throwable) {}
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        if (onDelete != null) {
            header.addView(iconBtn("trash", "Supprimer cet artefact", ui.error) {
                dlg.dismiss(); onDelete()
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        root.addView(header)
        root.addView(ui.divider(activity))

        val contentHost = FrameLayout(activity)
        root.addView(contentHost, LinearLayout.LayoutParams(-1, 0, 1f))

        fun copyText(s: String, msg: String = "Copié dans le presse-papiers") {
            try {
                val cb = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText(title, s))
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) {}
        }

        when (kind) {
            "quiz" -> {
                data class QuizOption(val text: String, val isCorrect: Boolean)
                data class QuizQuestion(
                    val question: String,
                    val options: List<QuizOption>,
                    val explanation: String,
                    val difficulty: String,
                    val sourceRef: String
                )
                val rawQs = payload.optJSONArray("questions") ?: JSONArray()
                fun buildShuffledQuestions(shuffleOrder: Boolean): List<QuizQuestion> {
                    val rng = java.security.SecureRandom()
                    val list = mutableListOf<QuizQuestion>()
                    var prevRight = -1
                    for (i in 0 until rawQs.length()) {
                        val q = rawQs.optJSONObject(i) ?: continue
                        val optsArr = q.optJSONArray("options") ?: JSONArray()
                        val rawAns = if (q.has("answer_index")) q.optInt("answer_index", 0) else q.optInt("correct_index", 0)
                        val safeAns = rawAns.coerceIn(0, (optsArr.length() - 1).coerceAtLeast(0))
                        val opts = (0 until optsArr.length()).map { idxOpt ->
                            QuizOption(optsArr.optString(idxOpt), idxOpt == safeAns)
                        }.toMutableList()
                        if (opts.size > 1) {
                            // Shuffle option positions uniformly and avoid repeating the same correct slot twice in a row.
                            repeat(8) {
                                opts.shuffle(rng)
                                val newRight = opts.indexOfFirst { it.isCorrect }
                                if (opts.size <= 2 || newRight != prevRight) return@repeat
                            }
                            prevRight = opts.indexOfFirst { it.isCorrect }
                        }
                        list.add(
                            QuizQuestion(
                                question = q.optString("question"),
                                options = opts,
                                explanation = q.optString("explanation"),
                                difficulty = q.optString("difficulty"),
                                sourceRef = q.optString("source_ref")
                            )
                        )
                    }
                    if (shuffleOrder && list.size > 1) list.shuffle(rng)
                    return list
                }

                var questions = buildShuffledQuestions(shuffleOrder = false)
                var idx = 0
                var score = 0
                val answers = mutableMapOf<Int, Int>()
                val scroll = ScrollView(activity).apply { isFillViewport = true }
                val body = col().apply { setPadding(dp(18), dp(18), dp(18), dp(26)) }
                scroll.addView(body)
                contentHost.addView(scroll, FrameLayout.LayoutParams(-1, -1))

                fun renderQuestion() {
                    body.removeAllViews()
                    if (questions.isEmpty()) {
                        body.addView(txt("Aucune question dans ce quiz.", 14f, ui.muted)); return
                    }
                    if (idx >= questions.size) {
                        val pct = ((score * 100f) / questions.size).toInt()
                        val missed = questions.size - score
                        val card = col().apply {
                            setPadding(dp(24), dp(28), dp(24), dp(26))
                            gravity = Gravity.CENTER_HORIZONTAL
                            background = ui.rounded(activity, ui.surface, 22, ui.edge)
                        }
                        card.addView(ui.iconBadge(activity, "quiz", ui.clay, ui.tint, 60, 30, 18))
                        card.addView(gap(16))
                        card.addView(TextView(activity).apply {
                            text = "$pct%"
                            textSize = 40f
                            typeface = ui.display
                            setTextColor(when {
                                pct >= 80 -> ui.success
                                pct >= 55 -> ui.clay
                                else -> ui.error
                            })
                            includeFontPadding = false
                        })
                        card.addView(gap(4))
                        card.addView(txt("$score bonne${if (score > 1) "s" else ""} réponse${if (score > 1) "s" else ""} sur ${questions.size}", 15f, ui.ink, true))
                        card.addView(gap(10))
                        card.addView(row().apply {
                            gravity = Gravity.CENTER
                            addView(ui.badge(activity, "✓ $score exact${if (score > 1) "s" else ""}", ui.success, ui.successTint))
                            addView(View(activity), LinearLayout.LayoutParams(dp(8), 1))
                            addView(ui.badge(activity, "✗ $missed à revoir", ui.error, ui.errorTint))
                        })
                        card.addView(gap(12))
                        card.addView(txt(
                            when {
                                pct >= 80 -> "Excellente maîtrise de tes sources !"
                                pct >= 55 -> "Bon niveau. Revois les notions manquées pour consolider."
                                else -> "Parcours les fiches et relis les points clés du guide."
                            }, 13.5f, ui.muted
                        ).apply { gravity = Gravity.CENTER })
                        card.addView(gap(22))
                        card.addView(btn("Recommencer (ordre mélangé)", ui.clay, ui.onClay) {
                            questions = buildShuffledQuestions(shuffleOrder = true)
                            idx = 0; score = 0; answers.clear(); renderQuestion()
                        }, LinearLayout.LayoutParams(-1, -2))
                        body.addView(card)
                        return
                    }
                    val q = questions[idx]
                    val prog = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = questions.size; progress = idx + 1
                    }
                    body.addView(row().apply {
                        addView(txt("QUESTION ${idx + 1} / ${questions.size}", 11f, ui.clay, true).apply { letterSpacing = 0.08f }, LinearLayout.LayoutParams(0, -2, 1f))
                        val diff = q.difficulty.uppercase()
                        if (diff.isNotBlank()) addView(ui.badge(activity, diff, ui.muted, ui.surfaceWarm, ui.edge))
                    })
                    body.addView(gap(8))
                    body.addView(prog, LinearLayout.LayoutParams(-1, dp(6)))
                    body.addView(gap(16))

                    val qCard = col().apply {
                        setPadding(dp(20), dp(20), dp(20), dp(18))
                        background = ui.rounded(activity, ui.surface, 20, ui.edge)
                        addView(TextView(activity).apply {
                            text = q.question
                            textSize = 18.5f
                            typeface = ui.display
                            setTextColor(ui.ink)
                            setLineSpacing(dp(4).toFloat(), 1f)
                        })
                        if (q.sourceRef.isNotBlank()) {
                            addView(gap(12))
                            addView(ui.badge(activity, "Source · ${q.sourceRef.take(36)}", ui.muted, ui.surfaceWarm, ui.edge))
                        }
                    }
                    body.addView(qCard)
                    body.addView(gap(14))

                    val correct = q.options.indexOfFirst { it.isCorrect }.coerceAtLeast(0)
                    val chosen = answers[idx]

                    for ((o, opt) in q.options.withIndex()) {
                        val isPicked = chosen == o
                        val isRight = o == correct
                        val fill = when {
                            chosen == null -> ui.surface
                            isRight -> ui.successTint
                            isPicked -> ui.errorTint
                            else -> ui.surface
                        }
                        val edge = when {
                            chosen == null -> ui.edge
                            isRight -> ui.success
                            isPicked -> ui.error
                            else -> ui.edge
                        }
                        val letter = ('A' + o).toString()
                        val optRow = row().apply {
                            setPadding(dp(14), dp(13), dp(14), dp(13)); minimumHeight = dp(56)
                            background = ui.ripple(activity, fill, 15, edge)
                            isClickable = chosen == null; isFocusable = chosen == null
                            addView(ui.monogramBadge(activity, letter, if (chosen != null && isRight) Color.WHITE else if (isPicked && !isRight) Color.WHITE else ui.ink, if (chosen != null && isRight) ui.success else if (isPicked && !isRight) ui.error else ui.surfaceWarm, 30, 99), LinearLayout.LayoutParams(dp(30), dp(30)))
                            addView(View(activity), LinearLayout.LayoutParams(dp(12), 1))
                            addView(txt(opt.text, 14.5f, ui.ink), LinearLayout.LayoutParams(0, -2, 1f))
                            setOnClickListener {
                                if (answers.containsKey(idx)) return@setOnClickListener
                                answers[idx] = o
                                if (o == correct) score++
                                renderQuestion()
                            }
                        }
                        body.addView(optRow)
                        body.addView(gap(9))
                    }

                    if (chosen != null) {
                        body.addView(gap(6))
                        val expBox = col().apply {
                            setPadding(dp(16), dp(14), dp(16), dp(14))
                            background = ui.rounded(activity, if (chosen == correct) ui.successTint else ui.surfaceWarm, 15, if (chosen == correct) ui.success else ui.edge)
                            addView(txt(if (chosen == correct) "Exact !" else "Pas tout à fait — la bonne réponse était ${('A' + correct)}", 13.5f, if (chosen == correct) ui.success else ui.ink, true))
                            if (q.explanation.isNotBlank()) {
                                addView(gap(5))
                                addView(txt(q.explanation, 13.5f, ui.inkSoft))
                            }
                        }
                        body.addView(expBox)
                        body.addView(gap(16))
                        body.addView(btn(if (idx == questions.size - 1) "Voir le résultat →" else "Question suivante →", ui.clay, ui.onClay) {
                            idx++; renderQuestion()
                            scroll.post { scroll.fullScroll(View.FOCUS_UP) }
                        }, LinearLayout.LayoutParams(-1, -2))
                    } else {
                        body.addView(gap(8))
                        body.addView(row().apply {
                            gravity = Gravity.CENTER
                            addView(txt("Score actuel : $score / ${answers.size}", 12f, ui.muted))
                        })
                    }
                }
                renderQuestion()
            }

            "flashcards" -> {
                val rawCards = payload.optJSONArray("cards") ?: JSONArray()
                var cardList = (0 until rawCards.length()).mapNotNull { rawCards.optJSONObject(it) }.toMutableList()
                var idx = 0
                var flipped = false
                val mastered = mutableSetOf<Int>()
                val body = col().apply { setPadding(dp(18), dp(18), dp(18), dp(22)) }
                contentHost.addView(body, FrameLayout.LayoutParams(-1, -1))

                fun renderCard(animateFlip: Boolean = false) {
                    body.removeAllViews()
                    if (cardList.isEmpty()) {
                        body.addView(txt("Aucune fiche disponible.", 14f, ui.muted)); return
                    }
                    val c = cardList[idx]
                    val prog = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = cardList.size; progress = idx + 1
                    }
                    body.addView(row().apply {
                        addView(txt("FICHE ${idx + 1} / ${cardList.size}", 11f, ui.clay, true).apply { letterSpacing = 0.08f }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(ui.badge(activity, "✓ ${mastered.size} maîtrisée${if (mastered.size > 1) "s" else ""}", ui.success, ui.successTint))
                        addView(View(activity), LinearLayout.LayoutParams(dp(6), 1))
                        addView(iconBtn("refresh", "Mélanger les fiches", ui.muted) {
                            cardList.shuffle(java.security.SecureRandom())
                            mastered.clear(); idx = 0; flipped = false; renderCard(false)
                            Toast.makeText(activity, "Fiches mélangées", Toast.LENGTH_SHORT).show()
                        }, LinearLayout.LayoutParams(dp(48), dp(48)))
                    })
                    body.addView(gap(4))
                    body.addView(prog, LinearLayout.LayoutParams(-1, dp(5)))
                    body.addView(gap(16))

                    val cardView = col().apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(24), dp(34), dp(24), dp(30))
                        minimumHeight = dp(290)
                        background = ui.ripple(activity, if (flipped) ui.tint else ui.surface, 24, if (flipped) ui.clay else ui.edge)
                        isClickable = true; isFocusable = true
                        contentDescription = "Retourner la fiche"
                        val tagStr = c.optString("tag").ifBlank { if (flipped) "RÉPONSE" else "NOTION" }
                        addView(ui.badge(activity, tagStr.uppercase(), if (flipped) ui.clay else ui.muted, if (flipped) ui.surface else ui.surfaceWarm, ui.edge))
                        addView(gap(20))
                        addView(TextView(activity).apply {
                            text = if (flipped) c.optString("back") else c.optString("front")
                            textSize = if (flipped) 17.5f else 22f
                            typeface = if (flipped) ui.body else ui.display
                            setTextColor(ui.ink)
                            gravity = Gravity.CENTER
                            setLineSpacing(dp(4).toFloat(), 1f)
                        })
                        if (!flipped && c.optString("hint").isNotBlank()) {
                            addView(gap(16))
                            addView(txt("Indice · ${c.optString("hint")}", 12.5f, ui.muted).apply { gravity = Gravity.CENTER })
                        }
                        addView(gap(24))
                        addView(txt(if (flipped) "Toucher pour revenir au recto" else "Toucher pour révéler la réponse", 11.5f, ui.muted))
                        setOnClickListener { flipped = !flipped; renderCard(animateFlip = true) }
                    }
                    if (animateFlip) {
                        cardView.scaleX = 0.94f; cardView.scaleY = 0.97f; cardView.alpha = 0.6f
                        cardView.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180).start()
                    }
                    body.addView(cardView, LinearLayout.LayoutParams(-1, 0, 1f))
                    body.addView(gap(16))
                    body.addView(row().apply {
                        addView(btn("À revoir", ui.surfaceWarm, ui.ink, ui.edge) {
                            mastered.remove(idx); flipped = false; idx = (idx + 1) % cardList.size; renderCard(false)
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                        addView(btn("Maîtrisée ✓", ui.success, Color.WHITE) {
                            mastered.add(idx); flipped = false; idx = (idx + 1) % cardList.size; renderCard(false)
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
                    })
                    body.addView(gap(10))
                    body.addView(row().apply {
                        addView(btn("← Préc.", ui.surface, ui.ink, ui.edge) {
                            flipped = false; idx = if (idx == 0) cardList.size - 1 else idx - 1; renderCard(false)
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                        addView(btn("Suiv. →", ui.surface, ui.ink, ui.edge) {
                            flipped = false; idx = (idx + 1) % cardList.size; renderCard(false)
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
                    })
                }
                renderCard(false)
            }

            "audio_overview" -> {
                val segments = payload.optJSONArray("segments") ?: JSONArray()
                var currentSeg = 0
                var autoPlay = false
                var speeds = listOf(0.85f, 1.0f, 1.25f, 1.5f)
                var speedIdx = 1

                val rootCol = col()
                contentHost.addView(rootCol, FrameLayout.LayoutParams(-1, -1))
                val scroll = ScrollView(activity).apply { isFillViewport = true }
                val transcriptCol = col().apply { setPadding(dp(16), dp(14), dp(16), dp(20)) }
                scroll.addView(transcriptCol)
                rootCol.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
                rootCol.addView(ui.divider(activity))

                val playerBar = col().apply {
                    setBackgroundColor(ui.surface)
                    setPadding(dp(16), dp(12), dp(16), dp(14))
                }
                val statusLbl = txt("Prêt à écouter · 2 voix synthétisées", 12f, ui.muted)
                val controlsRow = row()
                val playBtn = btn("▶  Écouter le podcast", ui.clay, ui.onClay) {}
                val speedBtn = btn("1.0x", ui.surfaceWarm, ui.ink, ui.edge) {}
                controlsRow.addView(playBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                controlsRow.addView(speedBtn, LinearLayout.LayoutParams(dp(74), -2))
                playerBar.addView(statusLbl)
                playerBar.addView(gap(8))
                playerBar.addView(controlsRow)
                rootCol.addView(playerBar)

                fun renderTranscript() {
                    transcriptCol.removeAllViews()
                    if (payload.optString("summary").isNotBlank()) {
                        transcriptCol.addView(col().apply {
                            setPadding(dp(16), dp(14), dp(16), dp(14))
                            background = ui.rounded(activity, ui.tint, 16, ui.edge)
                            addView(txt("RÉSUMÉ DE L’ÉPISODE", 10.5f, ui.clay, true).apply { letterSpacing = 0.08f })
                            addView(gap(4))
                            addView(txt(payload.optString("summary"), 13.5f, ui.inkSoft))
                        })
                        transcriptCol.addView(gap(14))
                    }
                    var lastChapter = ""
                    var activeBubbleView: View? = null
                    for (i in 0 until segments.length()) {
                        val s = segments.getJSONObject(i)
                        val ch = s.optString("chapter")
                        if (ch.isNotBlank() && ch != lastChapter) {
                            lastChapter = ch
                            transcriptCol.addView(txt(ch.uppercase(), 10.5f, ui.muted, true).apply {
                                letterSpacing = 0.09f; setPadding(dp(4), dp(8), 0, dp(6))
                            })
                        }
                        val active = i == currentSeg
                        val spk = s.optString("speaker", "A")
                        val spkName = s.optString("name", if (spk == "A") "Marc" else "Claire")
                        val bubble = col().apply {
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            background = ui.ripple(activity, if (active) ui.tint else ui.surface, 14, if (active) ui.clay else ui.edge)
                            isClickable = true; isFocusable = true
                            addView(row().apply {
                                addView(ui.monogramBadge(activity, spkName.take(1).uppercase(), Color.WHITE, if (spk == "A") 0xFF2563EB.toInt() else 0xFF0D9488.toInt(), 24, 99), LinearLayout.LayoutParams(dp(24), dp(24)))
                                addView(View(activity), LinearLayout.LayoutParams(dp(8), 1))
                                addView(txt(spkName, 12.5f, if (spk == "A") 0xFF2563EB.toInt() else 0xFF0D9488.toInt(), true), LinearLayout.LayoutParams(0, -2, 1f))
                                if (active && autoPlay) addView(ui.badge(activity, "EN LECTURE", ui.clay, ui.surface))
                            })
                            addView(gap(6))
                            addView(txt(s.optString("text"), 14f, ui.ink))
                            setOnClickListener {
                                currentSeg = i; autoPlay = true
                                tts?.speak(s.optString("text"), "seg_$i", spk)
                                statusLbl.text = "Lecture : $spkName (${i + 1}/${segments.length()})"
                                playBtn.text = "⏸  Pause"
                                renderTranscript()
                            }
                        }
                        if (active) activeBubbleView = bubble
                        transcriptCol.addView(bubble)
                        transcriptCol.addView(gap(8))
                    }
                    activeBubbleView?.let { target ->
                        scroll.post {
                            val y = (target.top - dp(40)).coerceAtLeast(0)
                            scroll.smoothScrollTo(0, y)
                        }
                    }
                }

                tts = StudyTtsPlayer(
                    activity,
                    onSegmentDone = { utt ->
                        if (autoPlay && utt.startsWith("seg_")) {
                            val next = currentSeg + 1
                            if (next < segments.length()) {
                                currentSeg = next
                                val seg = segments.getJSONObject(next)
                                val spk = seg.optString("speaker", "A")
                                val nm = seg.optString("name", if (spk == "A") "Marc" else "Claire")
                                statusLbl.text = "Lecture : $nm (${next + 1}/${segments.length()})"
                                tts?.speak(seg.optString("text"), "seg_$next", spk)
                                renderTranscript()
                            } else {
                                autoPlay = false
                                playBtn.text = "▶  Réécouter le podcast"
                                statusLbl.text = "Épisode terminé."
                                renderTranscript()
                            }
                        }
                    },
                    onError = { msg ->
                        autoPlay = false
                        playBtn.text = "▶  Écouter le podcast"
                        statusLbl.text = msg
                    }
                )

                playBtn.setOnClickListener {
                    if (segments.length() == 0) return@setOnClickListener
                    if (autoPlay) {
                        autoPlay = false; tts?.stop()
                        playBtn.text = "▶  Reprendre"
                        statusLbl.text = "En pause (${currentSeg + 1}/${segments.length()})"
                        renderTranscript()
                    } else {
                        autoPlay = true
                        if (currentSeg >= segments.length()) currentSeg = 0
                        val seg = segments.getJSONObject(currentSeg)
                        val spk = seg.optString("speaker", "A")
                        val nm = seg.optString("name", if (spk == "A") "Marc" else "Claire")
                        tts?.speak(seg.optString("text"), "seg_$currentSeg", spk)
                        playBtn.text = "⏸  Pause"
                        statusLbl.text = "Lecture : $nm (${currentSeg + 1}/${segments.length()})"
                        renderTranscript()
                    }
                }
                speedBtn.setOnClickListener {
                    speedIdx = (speedIdx + 1) % speeds.size
                    val s = speeds[speedIdx]
                    tts?.setSpeed(s)
                    speedBtn.text = "${s}x"
                }
                renderTranscript()
            }

            "video_explainer" -> {
                val aid = artifact.optString("id")
                val scenes = payload.optJSONArray("scenes") ?: JSONArray()
                val rootCol = col()
                contentHost.addView(rootCol, FrameLayout.LayoutParams(-1, -1))
                val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                var tickRunnable: Runnable? = null
                var renderCancelled = false

                dlg.setOnDismissListener {
                    renderCancelled = true
                    tickRunnable?.let { mainHandler.removeCallbacks(it) }
                    tts?.release()
                    tts = null
                }

                fun fmtMs(ms: Long): String {
                    val totalS = (ms.coerceAtLeast(0L) / 1000L).toInt()
                    val m = totalS / 60
                    val s = totalS % 60
                    return String.format(java.util.Locale.FRANCE, "%d:%02d", m, s)
                }

                fun mountMp4Player(mp4File: java.io.File) {
                    rootCol.removeAllViews()
                    val videoFrame = FrameLayout(activity).apply {
                        setBackgroundColor(Color.BLACK)
                    }
                    val videoView = android.widget.VideoView(activity)
                    val playOverlay = FrameLayout(activity).apply {
                        background = ui.rounded(activity, Color.argb(135, 15, 23, 42), 36, null)
                        contentDescription = "Lire ou mettre en pause la vidéo"
                        addView(StudioGlyph(activity, "play", Color.WHITE), FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
                    }
                    videoFrame.addView(videoView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
                    videoFrame.addView(playOverlay, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
                    // 16:9 cinema player height proportional to screen width
                    val playerH = (activity.resources.displayMetrics.widthPixels * 9) / 16
                    rootCol.addView(videoFrame, LinearLayout.LayoutParams(-1, playerH.coerceIn(dp(210), dp(340))))

                    // Controls bar: play/pause, seekbar, time, speed
                    val ctrlCol = col().apply {
                        setBackgroundColor(ui.surface)
                        setPadding(dp(12), dp(8), dp(12), dp(10))
                    }
                    val seek = android.widget.SeekBar(activity)
                    val timeLbl = txt("0:00 / 0:00", 12f, ui.muted, true)
                    var curSpeed = 1.0f
                    var mpRef: android.media.MediaPlayer? = null
                    var userSeeking = false

                    val toggleBtn = iconBtn("pause", "Lecture / Pause", ui.clay) {}
                    val speedBtn = btn("1x", ui.surfaceWarm, ui.ink, ui.edge) {}.apply {
                        text = "1x"
                        minWidth = dp(56)
                    }
                    speedBtn.setOnClickListener {
                        curSpeed = when (curSpeed) {
                            1.0f -> 1.25f
                            1.25f -> 1.5f
                            1.5f -> 2.0f
                            else -> 1.0f
                        }
                        speedBtn.text = if (curSpeed == curSpeed.toInt().toFloat()) "${curSpeed.toInt()}x" else "${curSpeed}x"
                        try {
                            mpRef?.let { mp ->
                                val wasPlaying = videoView.isPlaying
                                mp.playbackParams = mp.playbackParams.setSpeed(curSpeed)
                                if (!wasPlaying) videoView.pause()
                            }
                        } catch (_: Throwable) {}
                    }

                    fun syncOverlay(playing: Boolean) {
                        playOverlay.visibility = if (playing) View.GONE else View.VISIBLE
                        toggleBtn.removeAllViews()
                        toggleBtn.addView(StudioGlyph(activity, if (playing) "pause" else "play", ui.clay), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                    }

                    fun togglePlay() {
                        try {
                            if (videoView.isPlaying) {
                                videoView.pause(); syncOverlay(false)
                            } else {
                                videoView.start(); syncOverlay(true)
                            }
                        } catch (_: Throwable) {}
                    }
                    toggleBtn.setOnClickListener { togglePlay() }
                    playOverlay.setOnClickListener { togglePlay() }
                    videoFrame.setOnClickListener { togglePlay() }

                    val ctrlRow = row().apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(toggleBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
                        addView(seek, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4); marginEnd = dp(6) })
                        addView(timeLbl, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
                        addView(speedBtn, LinearLayout.LayoutParams(-2, dp(40)))
                    }
                    ctrlCol.addView(ctrlRow)
                    rootCol.addView(ctrlCol)
                    rootCol.addView(ui.divider(activity))

                    videoView.setVideoPath(mp4File.absolutePath)
                    videoView.setOnPreparedListener { mp ->
                        mpRef = mp
                        val dur = mp.duration.coerceAtLeast(1)
                        seek.max = dur
                        timeLbl.text = "0:00 / ${fmtMs(dur.toLong())}"
                        videoView.start()
                        syncOverlay(true)
                    }
                    videoView.setOnCompletionListener {
                        syncOverlay(false)
                        seek.progress = seek.max
                    }
                    videoView.setOnErrorListener { _, _, _ ->
                        syncOverlay(false)
                        Toast.makeText(activity, "Lecture MP4 impossible.", Toast.LENGTH_SHORT).show()
                        true
                    }
                    seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: android.widget.SeekBar?, prog: Int, fromUser: Boolean) {
                            if (fromUser) timeLbl.text = "${fmtMs(prog.toLong())} / ${fmtMs((sb?.max ?: 0).toLong())}"
                        }
                        override fun onStartTrackingTouch(sb: android.widget.SeekBar?) { userSeeking = true }
                        override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {
                            userSeeking = false
                            try { videoView.seekTo(sb?.progress ?: 0) } catch (_: Throwable) {}
                        }
                    })

                    val ticker = object : Runnable {
                        override fun run() {
                            if (!dlg.isShowing) return
                            try {
                                if (!userSeeking && videoView.duration > 0) {
                                    val pos = videoView.currentPosition
                                    seek.progress = pos
                                    timeLbl.text = "${fmtMs(pos.toLong())} / ${fmtMs(videoView.duration.toLong())}"
                                }
                            } catch (_: Throwable) {}
                            mainHandler.postDelayed(this, 300L)
                        }
                    }
                    tickRunnable = ticker
                    mainHandler.postDelayed(ticker, 300L)

                    // Scrollable chapters & transcript below player
                    val bodyScroll = ScrollView(activity).apply { isFillViewport = true }
                    val body = col().apply { setPadding(dp(16), dp(14), dp(16), dp(24)) }

                    val chapters = StudyVideoRenderer.readChapters(activity, aid)
                    if (chapters.isNotEmpty()) {
                        body.addView(txt("CHAPITRES", 10.5f, ui.muted, true).apply { letterSpacing = 0.08f })
                        body.addView(gap(8))
                        val chScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
                        val chRow = row()
                        chapters.forEach { (label, startMs) ->
                            val chip = row().apply {
                                minimumHeight = dp(48)
                                setPadding(dp(12), dp(8), dp(12), dp(8))
                                background = ui.ripple(activity, ui.surface, 12, ui.edge)
                                isClickable = true; isFocusable = true
                                addView(txt(fmtMs(startMs), 11.5f, ui.clay, true).apply { setPadding(0, 0, dp(8), 0) })
                                addView(txt(label, 12.5f, ui.ink, false).apply { maxLines = 1 })
                                setOnClickListener {
                                    try {
                                        videoView.seekTo(startMs.toInt())
                                        if (!videoView.isPlaying) { videoView.start(); syncOverlay(true) }
                                    } catch (_: Throwable) {}
                                }
                            }
                            chRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
                        }
                        chScroll.addView(chRow)
                        body.addView(chScroll)
                        body.addView(gap(16))
                    }

                    body.addView(row().apply {
                        addView(txt("TRANSCRIPTION SYNCHRONISÉE", 10.5f, ui.muted, true).apply { letterSpacing = 0.08f }, LinearLayout.LayoutParams(0, -2, 1f))
                        if (onDownload != null) {
                            addView(btn("Télécharger MP4", ui.clay, ui.onClay) { onDownload(artifact) })
                        }
                    })
                    body.addView(gap(10))
                    for (si in 0 until scenes.length()) {
                        val sc = scenes.optJSONObject(si) ?: continue
                        val startMs = chapters.getOrNull(si)?.second ?: 0L
                        val card = col().apply {
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            background = ui.ripple(activity, ui.surface, 14, ui.edge)
                            isClickable = true; isFocusable = true
                            addView(row().apply {
                                addView(ui.badge(activity, sc.optString("chapter").ifBlank { "Scène ${si + 1}" }, ui.clay, ui.tint))
                                addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
                                if (chapters.isNotEmpty()) addView(txt(fmtMs(startMs), 11.5f, ui.muted, true))
                            })
                            addView(gap(6))
                            addView(txt(sc.optString("title"), 14.5f, ui.ink, true))
                            addView(gap(4))
                            addView(txt(sc.optString("narration"), 13.5f, ui.inkSoft))
                            setOnClickListener {
                                if (chapters.isNotEmpty()) {
                                    try {
                                        videoView.seekTo(startMs.toInt())
                                        if (!videoView.isPlaying) { videoView.start(); syncOverlay(true) }
                                    } catch (_: Throwable) {}
                                }
                            }
                        }
                        body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                    }
                    bodyScroll.addView(body)
                    rootCol.addView(bodyScroll, LinearLayout.LayoutParams(-1, 0, 1f))
                }

                fun showRenderPrompt() {
                    rootCol.removeAllViews()
                    val wrap = col().apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(28), dp(28), dp(28), dp(28))
                    }
                    wrap.addView(ui.iconBadge(activity, "video", 0xFFE11D48.toInt(), 0x18E11D48, 64, 30, 18), LinearLayout.LayoutParams(dp(64), dp(64)))
                    wrap.addView(gap(16))
                    wrap.addView(txt("Vidéo MP4 prête à être compilée", 19f, ui.ink, true).apply { gravity = Gravity.CENTER })
                    wrap.addView(gap(8))
                    wrap.addView(txt("La vidéo synchronise la voix off française avec les graphiques animés et les sous-titres en un vrai fichier .mp4 hors ligne (${scenes.length()} scènes).", 13.5f, ui.muted).apply { gravity = Gravity.CENTER })
                    wrap.addView(gap(20))
                    val pBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100; progress = 0; visibility = View.GONE
                    }
                    val statusTxt = txt("", 12.5f, ui.clay, true).apply { gravity = Gravity.CENTER; visibility = View.GONE }
                    val renderBtn = btn("Générer la vidéo MP4", ui.clay, ui.onClay) {}
                    renderBtn.setOnClickListener {
                        renderBtn.isEnabled = false
                        pBar.visibility = View.VISIBLE
                        statusTxt.visibility = View.VISIBLE
                        statusTxt.text = "Préparation…"
                        renderCancelled = false
                        Thread {
                            try {
                                val res = StudyVideoRenderer.renderToMp4(
                                    context = activity,
                                    artifactId = aid,
                                    title = title,
                                    payload = payload,
                                    isCancelled = { renderCancelled },
                                    onProgress = { pct, detail ->
                                        mainHandler.post {
                                            if (dlg.isShowing) {
                                                pBar.progress = pct
                                                statusTxt.text = detail
                                            }
                                        }
                                    }
                                )
                                mainHandler.post {
                                    if (dlg.isShowing && !renderCancelled) mountMp4Player(res.file)
                                }
                            } catch (e: Throwable) {
                                mainHandler.post {
                                    if (dlg.isShowing) {
                                        renderBtn.isEnabled = true
                                        pBar.visibility = View.GONE
                                        statusTxt.text = e.message ?: "Rendu vidéo impossible."
                                    }
                                }
                            }
                        }.start()
                    }
                    wrap.addView(renderBtn, LinearLayout.LayoutParams(-1, -2))
                    wrap.addView(gap(12))
                    wrap.addView(pBar, LinearLayout.LayoutParams(-1, -2))
                    wrap.addView(gap(6))
                    wrap.addView(statusTxt, LinearLayout.LayoutParams(-1, -2))
                    rootCol.addView(wrap, LinearLayout.LayoutParams(-1, -1))
                }

                val existingMp4 = StudyVideoRenderer.videoFileFor(activity, aid)
                if (existingMp4.isFile && existingMp4.length() > 16_000L) {
                    mountMp4Player(existingMp4)
                } else {
                    showRenderPrompt()
                }
            }

            "presentation" -> {
                val items = payload.optJSONArray("slides") ?: JSONArray()
                var idx = 0
                var autoPlay = false

                val rootCol = col()
                contentHost.addView(rootCol, FrameLayout.LayoutParams(-1, -1))
                val web = createSandboxedWebView(activity)
                rootCol.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
                rootCol.addView(ui.divider(activity))

                val notesBox = txt("", 12.5f, ui.muted).apply {
                    maxLines = 3; ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(16), dp(8), dp(16), dp(4))
                }
                val ctrlBar = row().apply {
                    setBackgroundColor(ui.surface)
                    setPadding(dp(12), dp(8), dp(12), dp(12))
                }
                val prevBtn = btn("←", ui.surfaceWarm, ui.ink, ui.edge) {}
                val playBtn = btn("Lire la slide", ui.clay, ui.onClay) {}
                val nextBtn = btn("→", ui.surfaceWarm, ui.ink, ui.edge) {}
                ctrlBar.addView(prevBtn, LinearLayout.LayoutParams(dp(56), -2).apply { marginEnd = dp(8) })
                ctrlBar.addView(playBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                ctrlBar.addView(nextBtn, LinearLayout.LayoutParams(dp(56), -2))
                val footWrap = col().apply { setBackgroundColor(ui.surface); addView(notesBox); addView(ctrlBar) }
                rootCol.addView(footWrap)

                fun showSlide() {
                    if (items.length() == 0) return
                    val obj = items.getJSONObject(idx)
                    val htmlDoc = buildPresentationSlideHtml(obj, idx, items.length(), title)
                    web.loadDataWithBaseURL("https://nemesis.local/", htmlDoc, "text/html", "utf-8", null)
                    val narr = obj.optString("speaker_notes")
                    notesBox.text = "${idx + 1}/${items.length()}  ·  " + narr.ifBlank { obj.optString("title") }
                }

                tts = StudyTtsPlayer(
                    activity,
                    onSegmentDone = {
                        autoPlay = false
                        playBtn.text = "Lire la slide"
                    },
                    onError = {
                        autoPlay = false
                        playBtn.text = "Lire la slide"
                    }
                )

                playBtn.setOnClickListener {
                    if (items.length() == 0) return@setOnClickListener
                    if (autoPlay) {
                        autoPlay = false; tts?.stop()
                        playBtn.text = "Lire la slide"
                    } else {
                        autoPlay = true
                        val narr = items.getJSONObject(idx).optString("speaker_notes")
                            .ifBlank { items.getJSONObject(idx).optString("title") }
                        playBtn.text = "Pause"
                        tts?.speak(narr, "sld_$idx", "B")
                    }
                }
                prevBtn.setOnClickListener {
                    if (items.length() == 0) return@setOnClickListener
                    tts?.stop(); autoPlay = false
                    playBtn.text = "Lire la slide"
                    idx = if (idx == 0) items.length() - 1 else idx - 1
                    showSlide()
                }
                nextBtn.setOnClickListener {
                    if (items.length() == 0) return@setOnClickListener
                    tts?.stop(); autoPlay = false
                    playBtn.text = "Lire la slide"
                    idx = (idx + 1) % items.length()
                    showSlide()
                }
                showSlide()
            }

            "infographic" -> {
                val web = createSandboxedWebView(activity)
                val htmlDoc = payload.optString("html", "<html><body><p>Infographie vide.</p></body></html>")
                web.loadDataWithBaseURL("https://nemesis.local/", htmlDoc, "text/html", "utf-8", null)
                contentHost.addView(web, FrameLayout.LayoutParams(-1, -1))
            }

            "mindmap" -> {
                val web = createSandboxedWebView(activity)
                val htmlDoc = buildMindMapHtml(payload)
                web.loadDataWithBaseURL("https://nemesis.local/", htmlDoc, "text/html", "utf-8", null)
                contentHost.addView(web, FrameLayout.LayoutParams(-1, -1))
            }

            "timeline" -> {
                val web = createSandboxedWebView(activity)
                val htmlDoc = buildTimelineHtml(payload)
                web.loadDataWithBaseURL("https://nemesis.local/", htmlDoc, "text/html", "utf-8", null)
                contentHost.addView(web, FrameLayout.LayoutParams(-1, -1))
            }

            "summary_table" -> {
                val cols = payload.optJSONArray("columns") ?: JSONArray()
                val rows = payload.optJSONArray("rows") ?: JSONArray()
                val vScroll = ScrollView(activity).apply { isFillViewport = true }
                val wrap = col().apply { setPadding(dp(16), dp(16), dp(16), dp(24)) }
                if (payload.optString("description").isNotBlank()) {
                    wrap.addView(txt(payload.optString("description"), 13.5f, ui.muted))
                    wrap.addView(gap(12))
                }
                val hScroll = HorizontalScrollView(activity)
                val tableCol = col().apply { background = ui.rounded(activity, ui.surface, 16, ui.edge) }
                // Header row
                val hdr = row().apply { setBackgroundColor(ui.tint); setPadding(dp(6), dp(10), dp(6), dp(10)) }
                for (c in 0 until cols.length()) {
                    hdr.addView(txt(cols.optString(c), 12.5f, ui.clay, true).apply {
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                    }, LinearLayout.LayoutParams(dp(150), -2))
                }
                tableCol.addView(hdr)
                for (r in 0 until rows.length()) {
                    tableCol.addView(ui.divider(activity))
                    val rArr = rows.optJSONArray(r) ?: continue
                    val lineRow = row().apply {
                        setPadding(dp(6), dp(10), dp(6), dp(10))
                        if (r % 2 == 1) setBackgroundColor(ui.surfaceWarm)
                    }
                    for (c in 0 until cols.length()) {
                        lineRow.addView(txt(rArr.optString(c), 13f, ui.ink, c == 0).apply {
                            setPadding(dp(10), dp(4), dp(10), dp(4))
                        }, LinearLayout.LayoutParams(dp(150), -2))
                    }
                    tableCol.addView(lineRow)
                }
                hScroll.addView(tableCol)
                wrap.addView(hScroll)
                wrap.addView(gap(16))
                wrap.addView(btn("Copier le tableau (Markdown)", ui.clay, ui.onClay) {
                    copyText(exportAsText(kind, title, payload), "Tableau copié en Markdown")
                }, LinearLayout.LayoutParams(-1, -2))
                vScroll.addView(wrap)
                contentHost.addView(vScroll, FrameLayout.LayoutParams(-1, -1))
            }

            else -> { // study_guide / markdown
                val md = payload.optString("markdown", "")
                val scroll = ScrollView(activity).apply { isFillViewport = true }
                val body = col().apply { setPadding(dp(18), dp(18), dp(18), dp(28)) }
                val tv = txt(md, 14.5f, ui.ink).apply { setTextIsSelectable(true) }
                if (markwon != null) try { markwon.setMarkdown(tv, md) } catch (_: Throwable) {}
                body.addView(tv)
                body.addView(gap(18))
                body.addView(row().apply {
                    addView(btn("Copier", ui.surfaceWarm, ui.ink, ui.edge) { copyText(md) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                    addView(btn("🔊 Écouter", ui.clay, ui.onClay) {
                        if (tts == null) tts = StudyTtsPlayer(activity)
                        if (tts?.isPlaying == true) tts?.stop() else tts?.speak(md.take(3600), "guide", "B")
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
                })
                scroll.addView(body)
                contentHost.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            }
        }

        dlg.setContentView(root)
        dlg.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(ui.paper))
        }
        dlg.show()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createSandboxedWebView(context: Context): WebView = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.domStorageEnabled = false
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
        }
    }

    private fun buildVideoSceneHtml(scene: JSONObject, idx: Int, total: Int, deckTitle: String): String {
        val accent = scene.optString("accent", "#2563EB").takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) } ?: "#2563EB"
        val title = safeHtmlEscape(scene.optString("title"))
        val sub = safeHtmlEscape(scene.optString("subtitle"))
        val svg = sanitizeInlineSvg(scene.optString("svg"))
        val bullets = scene.optJSONArray("bullets") ?: JSONArray()
        val bulletsHtml = buildString {
            for (i in 0 until bullets.length()) {
                append("<li style=\"animation-delay:${i * 0.25}s\">${safeHtmlEscape(bullets.optString(i))}</li>")
            }
        }
        val pct = ((idx + 1) * 100) / maxOf(1, total)
        return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
*{box-sizing:border-box}
body{margin:0;min-height:100vh;background:radial-gradient(circle at 80% 10%, ${accent}33, #0b1120 60%);
color:#f8fafc;font-family:-apple-system,Segoe UI,Roboto,sans-serif;display:flex;flex-direction:column;padding:20px;}
.top{display:flex;justify-content:space-between;align-items:center;font-size:12px;color:#94a3b8;letter-spacing:.08em;text-transform:uppercase}
.bar{height:4px;background:#1e293b;border-radius:99px;margin:10px 0 22px;overflow:hidden}
.fill{height:100%;width:${pct}%;background:${accent};border-radius:99px}
.card{flex:1;display:flex;flex-direction:column;justify-content:center;gap:14px;animation:fade .55s ease}
.kicker{display:inline-block;padding:6px 12px;border-radius:99px;background:${accent}26;border:1px solid ${accent}66;color:#fff;font-size:12px;font-weight:600;width:fit-content}
h1{margin:0;font-size:28px;line-height:1.15;letter-spacing:-.02em}
.visual{background:rgba(255,255,255,.04);border:1px solid rgba(255,255,255,.1);border-radius:18px;padding:14px;display:flex;justify-content:center;align-items:center;min-height:170px}
.visual svg{width:100%;max-height:210px;height:auto}
ul{margin:0;padding-left:20px;display:flex;flex-direction:column;gap:8px;font-size:15px;color:#e2e8f0}
li{opacity:0;animation:slideUp .45s ease forwards}
@keyframes fade{from{opacity:.2;transform:scale(.98)}to{opacity:1;transform:scale(1)}}
@keyframes slideUp{from{opacity:0;transform:translateY(8px)}to{opacity:1;transform:translateY(0)}}
</style></head><body>
<div class="top"><span>${safeHtmlEscape(deckTitle)}</span><span>Scène ${idx + 1}/${total}</span></div>
<div class="bar"><div class="fill"></div></div>
<div class="card">
${if (sub.isNotBlank()) "<div class=\"kicker\">$sub</div>" else ""}
<h1>$title</h1>
${if (svg.isNotBlank()) "<div class=\"visual\">$svg</div>" else ""}
${if (bulletsHtml.isNotBlank()) "<ul>$bulletsHtml</ul>" else ""}
</div></body></html>"""
    }

    private fun buildPresentationSlideHtml(slide: JSONObject, idx: Int, total: Int, deckTitle: String): String {
        val accent = slide.optString("accent", "#1D4ED8").takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) } ?: "#1D4ED8"
        val title = safeHtmlEscape(slide.optString("title"))
        val kicker = safeHtmlEscape(slide.optString("kicker"))
        val highlight = safeHtmlEscape(slide.optString("highlight"))
        val svg = sanitizeInlineSvg(slide.optString("svg"))
        val pts = slide.optJSONArray("points") ?: JSONArray()
        val ptsHtml = buildString {
            for (i in 0 until pts.length()) {
                append("<div class=\"pt\"><span class=\"dot\"></span><span>${safeHtmlEscape(pts.optString(i))}</span></div>")
            }
        }
        return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
*{box-sizing:border-box}
body{margin:0;min-height:100vh;background:#f8fafc;color:#0f172a;font-family:-apple-system,Segoe UI,Roboto,sans-serif;padding:22px;display:flex;flex-direction:column}
.meta{display:flex;justify-content:space-between;font-size:11px;font-weight:600;color:#64748b;letter-spacing:.08em;text-transform:uppercase;margin-bottom:16px}
.slide{flex:1;background:#ffffff;border:1px solid #e2e8f0;border-top:5px solid ${accent};border-radius:20px;padding:24px;display:flex;flex-direction:column;gap:14px;box-shadow:0 12px 30px rgba(15,23,42,.06)}
.kicker{color:${accent};font-size:12px;font-weight:700;text-transform:uppercase;letter-spacing:.08em}
h1{margin:0;font-size:26px;line-height:1.18;color:#0f172a;letter-spacing:-.02em}
.hl{background:${accent}14;border-left:4px solid ${accent};padding:12px 14px;border-radius:10px;font-size:16px;font-weight:700;color:${accent}}
.pt{display:flex;gap:10px;align-items:flex-start;font-size:15px;line-height:1.5;color:#334155;padding:6px 0}
.dot{width:8px;height:8px;border-radius:99px;background:${accent};margin-top:7px;flex-shrink:0}
.svgbox{background:#f8fafc;border:1px solid #e2e8f0;border-radius:14px;padding:12px;display:flex;justify-content:center}
.svgbox svg{width:100%;max-height:190px;height:auto}
</style></head><body>
<div class="meta"><span>${safeHtmlEscape(deckTitle)}</span><span>${idx + 1} / ${total}</span></div>
<div class="slide">
${if (kicker.isNotBlank()) "<div class=\"kicker\">$kicker</div>" else ""}
<h1>$title</h1>
${if (highlight.isNotBlank()) "<div class=\"hl\">$highlight</div>" else ""}
${if (svg.isNotBlank()) "<div class=\"svgbox\">$svg</div>" else ""}
<div>$ptsHtml</div>
</div></body></html>"""
    }

    private fun buildMindMapHtml(payload: JSONObject): String {
        val dataJson = payload.toString().replace("</", "<\\/")
        return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
*{box-sizing:border-box}
body{margin:0;padding:18px;background:#f8fafc;color:#0f172a;font-family:-apple-system,Segoe UI,Roboto,sans-serif}
h2{margin:0 0 6px;font-size:18px}
.hint{font-size:12.5px;color:#64748b;margin-bottom:14px}
.root-card{background:#1d4ed8;color:#fff;padding:14px 16px;border-radius:16px;font-weight:700;font-size:16px;margin-bottom:16px;box-shadow:0 8px 20px rgba(29,78,216,.2)}
.branch{background:#fff;border:1px solid #e2e8f0;border-left:5px solid #2563eb;border-radius:14px;padding:12px 14px;margin-bottom:12px}
.bhead{display:flex;justify-content:space-between;align-items:center;font-weight:700;font-size:14.5px;cursor:pointer}
.detail{font-size:12.5px;color:#475569;margin-top:6px;line-height:1.45}
.kids{margin-top:10px;padding-left:12px;border-left:2px dashed #cbd5e1;display:flex;flex-direction:column;gap:7px}
.kid{background:#f1f5f9;border-radius:10px;padding:8px 10px;font-size:13px;cursor:pointer}
.kid b{color:#0f172a}
.kid .kd{color:#475569;font-size:12px;margin-top:4px;display:none}
.kid.open .kd{display:block}
</style></head><body>
<h2 id="t">Arbre de liaison</h2>
<div class="hint">Appuie sur chaque notion pour afficher son explication.</div>
<div id="app"></div>
<script>
const data=$dataJson;
document.getElementById('t').textContent=data.title||'Arbre de liaison';
const app=document.getElementById('app');
const r=data.root||{label:'Sujet',children:[]};
const rc=document.createElement('div');
rc.className='root-card';
rc.innerHTML=esc(r.label)+(r.detail?'<div style="font-weight:400;font-size:12.5px;opacity:.9;margin-top:4px">'+esc(r.detail)+'</div>':'');
app.appendChild(rc);
(r.children||[]).forEach(b=>{
  const d=document.createElement('div');d.className='branch';d.style.borderLeftColor=b.color||'#2563eb';
  const h=document.createElement('div');h.className='bhead';h.innerHTML='<span>'+esc(b.label)+'</span><span style="color:#94a3b8">▾</span>';
  d.appendChild(h);
  if(b.detail){const p=document.createElement('div');p.className='detail';p.textContent=b.detail;d.appendChild(p);}
  const kids=document.createElement('div');kids.className='kids';
  (b.children||[]).forEach(k=>{
    const kd=document.createElement('div');kd.className='kid';
    kd.innerHTML='<b>'+esc(k.label)+'</b><div class="kd">'+esc(k.detail||'')+'</div>';
    kd.onclick=()=>kd.classList.toggle('open');
    kids.appendChild(kd);
  });
  d.appendChild(kids);
  h.onclick=()=>{kids.style.display=kids.style.display==='none'?'flex':'none';};
  app.appendChild(d);
});
function esc(s){return String(s||'').replace(/[&<>"]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]));}
</script></body></html>"""
    }

    private fun buildTimelineHtml(payload: JSONObject): String {
        val events = payload.optJSONArray("events") ?: JSONArray()
        val itemsHtml = buildString {
            for (i in 0 until events.length()) {
                val e = events.getJSONObject(i)
                val accent = e.optString("accent", "#2563EB").takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) } ?: "#2563EB"
                append("""<div class="ev"><div class="dot" style="background:$accent"></div>
<div class="card"><div class="mk" style="color:$accent">${safeHtmlEscape(e.optString("marker"))}</div>
<h3>${safeHtmlEscape(e.optString("title"))}</h3>
<p>${safeHtmlEscape(e.optString("detail"))}</p></div></div>""")
            }
        }
        return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
body{margin:0;padding:20px;background:#f8fafc;color:#0f172a;font-family:-apple-system,Segoe UI,Roboto,sans-serif}
.wrap{border-left:3px solid #cbd5e1;margin-left:10px;padding-left:20px;display:flex;flex-direction:column;gap:14px}
.ev{position:relative}
.dot{position:absolute;left:-28px;top:14px;width:13px;height:13px;border-radius:99px;border:3px solid #f8fafc}
.card{background:#fff;border:1px solid #e2e8f0;border-radius:14px;padding:14px}
.mk{font-size:11px;font-weight:700;text-transform:uppercase;letter-spacing:.08em}
h3{margin:4px 0 6px;font-size:15.5px}
p{margin:0;font-size:13.5px;color:#475569;line-height:1.5}
</style></head><body><div class="wrap">$itemsHtml</div></body></html>"""
    }

    private fun exportAsText(kind: String, title: String, payload: JSONObject): String = when (kind) {
        "study_guide" -> payload.optString("markdown")
        "summary_table" -> {
            val cols = payload.optJSONArray("columns") ?: JSONArray()
            val rows = payload.optJSONArray("rows") ?: JSONArray()
            buildString {
                append("| ").append((0 until cols.length()).joinToString(" | ") { cols.optString(it) }).append(" |\n")
                append("| ").append((0 until cols.length()).joinToString(" | ") { "---" }).append(" |\n")
                for (r in 0 until rows.length()) {
                    val rr = rows.optJSONArray(r) ?: continue
                    append("| ").append((0 until cols.length()).joinToString(" | ") { rr.optString(it) }).append(" |\n")
                }
            }
        }
        "audio_overview" -> {
            val segs = payload.optJSONArray("segments") ?: JSONArray()
            buildString {
                append("# ").append(title).append("\n\n")
                for (i in 0 until segs.length()) {
                    val s = segs.getJSONObject(i)
                    append(s.optString("name")).append(" : ").append(s.optString("text")).append("\n\n")
                }
            }
        }
        else -> "$title\n\n${payload.toString(2).take(4000)}"
    }

    data class ExportBundle(val filename: String, val mimeType: String, val file: java.io.File)

    private fun slug(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(48).ifBlank { "artefact" }

    private fun csvCell(v: String): String = "\"" + v.replace("\"", "\"\"") + "\""

    /**
     * Builds a ready-to-save local file in cacheDir matching the artifact format:
     * - audio_overview -> real .wav synthesized via Android TextToSpeech (fallback .html)
     * - summary_table  -> .csv (UTF-8 BOM, Excel/Sheets friendly)
     * - study_guide    -> .md
     * - video_explainer / presentation / infographic / mindmap / quiz / flashcards / timeline -> standalone offline .html
     */
    fun prepareDownloadFile(context: Context, artifact: JSONObject, cacheDir: java.io.File): ExportBundle {
        val kind = artifact.optString("kind")
        val title = artifact.optString("title", "Artefact")
        val payload = artifact.optJSONObject("payload") ?: JSONObject()
        val base = slug(title)

        if (kind == "video_explainer") {
            val aid = artifact.optString("id")
            val cached = if (aid.isNotBlank()) StudyVideoRenderer.videoFileFor(context, aid) else null
            val mp4Source = if (cached != null && cached.isFile && cached.length() > 16_000L) {
                cached
            } else {
                try {
                    StudyVideoRenderer.renderToMp4(context, aid.ifBlank { "exp_${System.nanoTime()}" }, title, payload).file
                } catch (_: Throwable) {
                    null
                }
            }
            if (mp4Source != null && mp4Source.isFile && mp4Source.length() > 16_000L) {
                val copy = java.io.File.createTempFile("studio-dl-", ".mp4", cacheDir)
                mp4Source.copyTo(copy, overwrite = true)
                return ExportBundle("$base.mp4", "video/mp4", copy)
            }
            val html = buildStandaloneVideoHtml(title, payload)
            val f = java.io.File.createTempFile("studio-dl-", ".html", cacheDir)
            f.writeText(html, Charsets.UTF_8)
            return ExportBundle("$base.html", "text/html", f)
        }
        if (kind == "audio_overview") {
            val wav = trySynthesizePodcastWav(context, payload, cacheDir)
            if (wav != null && wav.length() > 100) {
                return ExportBundle("$base.wav", "audio/wav", wav)
            }
            val html = buildAudioScriptHtml(title, payload)
            val f = java.io.File.createTempFile("studio-dl-", ".html", cacheDir)
            f.writeText(html, Charsets.UTF_8)
            return ExportBundle("$base-script.html", "text/html", f)
        }
        if (kind == "summary_table") {
            val cols = payload.optJSONArray("columns") ?: JSONArray()
            val rows = payload.optJSONArray("rows") ?: JSONArray()
            val csv = buildString {
                append('\uFEFF')
                append((0 until cols.length()).joinToString(",") { csvCell(cols.optString(it)) }).append("\r\n")
                for (r in 0 until rows.length()) {
                    val rr = rows.optJSONArray(r) ?: continue
                    append((0 until cols.length()).joinToString(",") { csvCell(rr.optString(it)) }).append("\r\n")
                }
            }
            val f = java.io.File.createTempFile("studio-dl-", ".csv", cacheDir)
            f.writeText(csv, Charsets.UTF_8)
            return ExportBundle("$base.csv", "text/csv", f)
        }
        if (kind == "study_guide") {
            val md = payload.optString("markdown").ifBlank { "# $title\n\n" }
            val f = java.io.File.createTempFile("studio-dl-", ".md", cacheDir)
            f.writeText(md, Charsets.UTF_8)
            return ExportBundle("$base.md", "text/markdown", f)
        }

        val html = when (kind) {
            "infographic" -> payload.optString("html", "<html><body><p>Infographie vide.</p></body></html>")
            "mindmap" -> buildMindMapHtml(payload)
            "timeline" -> buildTimelineHtml(payload)
            "video_explainer" -> buildStandaloneVideoHtml(title, payload)
            "presentation" -> buildStandaloneDeckHtml(title, payload)
            "quiz" -> buildStandaloneQuizHtml(title, payload)
            "flashcards" -> buildStandaloneCardsHtml(title, payload)
            else -> "<!DOCTYPE html><html lang='fr'><head><meta charset='utf-8'><title>${safeHtmlEscape(title)}</title></head><body><pre>${safeHtmlEscape(exportAsText(kind, title, payload))}</pre></body></html>"
        }
        val f = java.io.File.createTempFile("studio-dl-", ".html", cacheDir)
        f.writeText(html, Charsets.UTF_8)
        return ExportBundle("$base.html", "text/html", f)
    }

    private fun trySynthesizePodcastWav(context: Context, payload: JSONObject, cacheDir: java.io.File): java.io.File? {
        val segs = payload.optJSONArray("segments") ?: return null
        if (segs.length() == 0) return null
        val fullText = buildString {
            for (i in 0 until segs.length()) {
                val s = segs.optJSONObject(i) ?: continue
                val t = s.optString("text").trim()
                if (t.isNotEmpty()) {
                    append(t)
                    if (!t.endsWith(".") && !t.endsWith("!") && !t.endsWith("?")) append(".")
                    append(" ")
                }
            }
        }.trim().take(12000)
        if (fullText.isBlank()) return null

        val outFile = java.io.File.createTempFile("studio-audio-", ".wav", cacheDir)
        val ready = java.util.concurrent.CountDownLatch(1)
        var initOk = false
        var ttsRef: android.speech.tts.TextToSpeech? = null
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        main.post {
            try {
                ttsRef = android.speech.tts.TextToSpeech(context.applicationContext) { status ->
                    initOk = status == android.speech.tts.TextToSpeech.SUCCESS
                    ready.countDown()
                }
            } catch (_: Throwable) {
                ready.countDown()
            }
        }
        if (!ready.await(5, java.util.concurrent.TimeUnit.SECONDS) || !initOk) {
            main.post { try { ttsRef?.shutdown() } catch (_: Throwable) {} }
            outFile.delete()
            return null
        }
        val done = java.util.concurrent.CountDownLatch(1)
        var synthOk = false
        val uttId = "podcast_export_" + System.currentTimeMillis()
        main.post {
            val t = ttsRef
            if (t == null) { done.countDown(); return@post }
            try {
                t.language = java.util.Locale.FRENCH
                t.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { if (id == uttId) { synthOk = true; done.countDown() } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) { if (id == uttId) done.countDown() }
                    override fun onError(id: String?, errorCode: Int) { if (id == uttId) done.countDown() }
                })
                val res = t.synthesizeToFile(fullText, null, outFile, uttId)
                if (res != android.speech.tts.TextToSpeech.SUCCESS) done.countDown()
            } catch (_: Throwable) {
                done.countDown()
            }
        }
        val finished = done.await(45, java.util.concurrent.TimeUnit.SECONDS)
        main.post { try { ttsRef?.shutdown() } catch (_: Throwable) {} }
        return if (finished && synthOk && outFile.exists() && outFile.length() > 100) outFile else { outFile.delete(); null }
    }

    private fun buildAudioScriptHtml(title: String, payload: JSONObject): String {
        val segs = payload.optJSONArray("segments") ?: JSONArray()
        val rows = buildString {
            for (i in 0 until segs.length()) {
                val s = segs.optJSONObject(i) ?: continue
                val sp = s.optString("speaker", "A")
                val name = safeHtmlEscape(s.optString("name", if (sp == "A") "Voix A" else "Voix B"))
                val cls = if (sp == "A") "a" else "b"
                append("<div class='seg $cls'><div class='sp'>$name</div><p>${safeHtmlEscape(s.optString("text"))}</p></div>")
            }
        }
        return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${safeHtmlEscape(title)}</title>
<style>body{font-family:-apple-system,Segoe UI,Roboto,sans-serif;max-width:760px;margin:0 auto;padding:24px;background:#f8fafc;color:#0f172a}
h1{font-size:24px;margin:0 0 18px}.seg{background:#fff;border:1px solid #e2e8f0;border-radius:14px;padding:14px 16px;margin-bottom:12px}
.seg.a{border-left:4px solid #2563eb}.seg.b{border-left:4px solid #0d9488}.sp{font-size:12px;font-weight:700;text-transform:uppercase;letter-spacing:.06em;margin-bottom:4px;color:#475569}p{margin:0;line-height:1.55}</style></head>
<body><h1>${safeHtmlEscape(title)}</h1>$rows</body></html>"""
    }

    private fun buildStandaloneVideoHtml(title: String, payload: JSONObject): String {
        val scenes = payload.optJSONArray("scenes") ?: JSONArray()
        val arrJson = scenes.toString().replace("</", "<\\/")
        return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${safeHtmlEscape(title)}</title>
<style>body{margin:0;background:#0f172a;color:#f8fafc;font-family:-apple-system,Segoe UI,Roboto,sans-serif;display:flex;flex-direction:column;min-height:100vh}
.stage{flex:1;display:flex;flex-direction:column;align-items:center;justify-content:center;padding:28px;text-align:center}
.card{max-width:860px;width:100%;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.14);border-radius:20px;padding:28px}
.badge{font-size:11px;letter-spacing:.12em;text-transform:uppercase;color:#93c5fd;margin-bottom:10px}
h1{font-size:28px;margin:0 0 14px}p.cap{font-size:17px;line-height:1.55;color:#e2e8f0;margin:16px 0 0}
.bar{display:flex;gap:10px;justify-content:center;align-items:center;padding:16px;background:#020617;border-top:1px solid #1e293b}
button{background:#2563eb;color:#fff;border:0;border-radius:10px;padding:10px 18px;font-size:14px;cursor:pointer}button.alt{background:#334155}
svg{max-width:100%;height:auto;max-height:300px}</style></head><body>
<div class="stage"><div class="card"><div class="badge" id="bdg"></div><h1 id="hd"></h1><div id="vis"></div><p class="cap" id="cap"></p></div></div>
<div class="bar"><button class="alt" onclick="go(-1)">← Préc.</button><button id="playBtn" onclick="toggle()">▶ Lecture</button><button class="alt" onclick="go(1)">Suiv. →</button></div>
<script>const S=$arrJson;let i=0,playing=false;
function show(){const s=S[i]||{};document.getElementById('bdg').textContent='SCÈNE '+(i+1)+' / '+S.length;
document.getElementById('hd').textContent=s.title||'';document.getElementById('cap').textContent=s.narration||'';
document.getElementById('vis').innerHTML=String(s.svg||'').replace(/<script[\s\S]*?<\/script>/gi,'');}
function go(d){i=(i+d+S.length)%Math.max(1,S.length);stopSpeech();show();if(playing)speak();}
function stopSpeech(){if('speechSynthesis'in window)window.speechSynthesis.cancel();}
function speak(){if(!('speechSynthesis'in window)||!S[i])return;const u=new SpeechSynthesisUtterance(S[i].narration||'');u.lang='fr-FR';
u.onend=()=>{if(playing&&i<S.length-1){i++;show();speak();}else{playing=false;document.getElementById('playBtn').textContent='▶ Lecture';}};
window.speechSynthesis.speak(u);}
function toggle(){playing=!playing;document.getElementById('playBtn').textContent=playing?'⏸ Pause':'▶ Lecture';stopSpeech();if(playing)speak();}
show();</script></body></html>"""
    }

    private fun buildStandaloneDeckHtml(title: String, payload: JSONObject): String {
        val slides = payload.optJSONArray("slides") ?: JSONArray()
        val arrJson = slides.toString().replace("</", "<\\/")
        return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${safeHtmlEscape(title)}</title>
<style>body{margin:0;background:#eef2f7;color:#0f172a;font-family:-apple-system,Segoe UI,Roboto,sans-serif;display:flex;flex-direction:column;min-height:100vh}
.wrap{flex:1;display:flex;align-items:center;justify-content:center;padding:24px}
.slide{max-width:900px;width:100%;background:#fff;border:1px solid #cbd5e1;border-top:5px solid #2563eb;border-radius:18px;padding:34px;box-shadow:0 12px 30px rgba(15,23,42,.06)}
.idx{font-size:11px;font-weight:700;letter-spacing:.1em;color:#2563eb;text-transform:uppercase}
.hl{margin:12px 0;padding:12px 14px;border-left:4px solid #2563eb;background:#eff6ff;border-radius:10px;font-weight:700;color:#1d4ed8}
.svgbox{margin:14px 0;text-align:center}.svgbox svg{max-width:100%;max-height:220px;height:auto}
h1{font-size:28px;margin:8px 0 18px}ul{font-size:17px;line-height:1.65;padding-left:22px}.notes{margin-top:22px;padding:12px 14px;background:#f8fafc;border-radius:10px;font-size:13.5px;color:#475569}
.nav{display:flex;gap:12px;justify-content:center;padding:16px}button{background:#2563eb;color:#fff;border:0;border-radius:10px;padding:10px 18px;cursor:pointer;font-size:14px}button.alt{background:#fff;color:#0f172a;border:1px solid #cbd5e1}</style></head><body>
<div class="wrap"><div class="slide" id="card"><div class="idx" id="idx"></div><h1 id="t"></h1><div class="hl" id="hl"></div><div class="svgbox" id="sv"></div><ul id="b"></ul><div class="notes" id="n"></div></div></div>
<div class="nav"><button class="alt" onclick="go(-1)">← Précédent</button><button onclick="go(1)">Suivant →</button></div>
<script>const D=$arrJson;let i=0;
function show(){const s=D[i]||{};const ac=/^#[0-9a-fA-F]{6}$/.test(s.accent||'')?s.accent:'#2563eb';
document.getElementById('card').style.borderTopColor=ac;
const idx=document.getElementById('idx');idx.style.color=ac;idx.textContent=(s.kicker?(s.kicker+' · '):'')+'DIAPOSITIVE '+(i+1)+' / '+D.length;
document.getElementById('t').textContent=s.title||'';
const hl=document.getElementById('hl');hl.textContent=s.highlight||'';hl.style.display=s.highlight?'block':'none';hl.style.borderLeftColor=ac;hl.style.color=ac;
const sv=document.getElementById('sv');sv.innerHTML=String(s.svg||'').replace(/<script[\s\S]*?<\/script>/gi,'');sv.style.display=s.svg?'block':'none';
const ul=document.getElementById('b');ul.innerHTML='';(s.points||s.bullets||[]).forEach(x=>{const li=document.createElement('li');li.textContent=x;ul.appendChild(li);});
const n=document.getElementById('n');n.textContent=s.speaker_notes||'';n.style.display=s.speaker_notes?'block':'none';}
function go(d){i=(i+d+D.length)%Math.max(1,D.length);show();}
document.addEventListener('keydown',e=>{if(e.key==='ArrowRight')go(1);if(e.key==='ArrowLeft')go(-1);});show();</script></body></html>"""
    }

    private fun buildStandaloneQuizHtml(title: String, payload: JSONObject): String {
        val qs = payload.optJSONArray("questions") ?: JSONArray()
        val arrJson = qs.toString().replace("</", "<\\/")
        return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${safeHtmlEscape(title)}</title>
<style>body{font-family:-apple-system,Segoe UI,Roboto,sans-serif;max-width:720px;margin:0 auto;padding:24px;background:#f8fafc;color:#0f172a}
.card{background:#fff;border:1px solid #e2e8f0;border-radius:16px;padding:18px;margin-bottom:16px}
.opt{display:block;width:100%;text-align:left;margin:8px 0;padding:11px 14px;border-radius:10px;border:1px solid #cbd5e1;background:#fff;cursor:pointer;font-size:14.5px}
.opt.ok{background:#dcfce7;border-color:#16a34a}.opt.ko{background:#fee2e2;border-color:#dc2626}
.exp{margin-top:8px;font-size:13px;color:#475569;background:#f1f5f9;padding:10px;border-radius:8px;display:none}</style></head><body>
<h1>${safeHtmlEscape(title)}</h1><div id="score" style="margin-bottom:14px;font-weight:700;color:#2563eb"></div><div id="app"></div>
<script>const Q=$arrJson;let ok=0,done=0;const app=document.getElementById('app');
Q.forEach((q,qi)=>{const c=document.createElement('div');c.className='card';
const h=document.createElement('h3');h.textContent=(qi+1)+'. '+(q.question||'');c.appendChild(h);
const exp=document.createElement('div');exp.className='exp';exp.textContent=q.explanation||'';
const raw=(q.answer_index!==undefined?q.answer_index:(q.correct_index!==undefined?q.correct_index:0));
const orig=(q.options||[]).map((t,idx)=>({t,right:idx===raw}));
for(let k=orig.length-1;k>0;k--){const r=Math.floor(Math.random()*(k+1));const tmp=orig[k];orig[k]=orig[r];orig[r]=tmp;}
const correct=Math.max(0,orig.findIndex(x=>x.right));
let locked=false;orig.forEach((o,oi)=>{const b=document.createElement('button');b.className='opt';b.textContent=String.fromCharCode(65+oi)+'. '+o.t;
b.onclick=()=>{if(locked)return;locked=true;done++;if(oi===correct){b.classList.add('ok');ok++;}else{b.classList.add('ko');const good=c.querySelectorAll('.opt')[correct];if(good)good.classList.add('ok');}
if(q.explanation)exp.style.display='block';document.getElementById('score').textContent='Score : '+ok+' / '+done;};c.appendChild(b);});
c.appendChild(exp);app.appendChild(c);});</script></body></html>"""
    }

    private fun buildStandaloneCardsHtml(title: String, payload: JSONObject): String {
        val cards = payload.optJSONArray("cards") ?: JSONArray()
        val arrJson = cards.toString().replace("</", "<\\/")
        return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${safeHtmlEscape(title)}</title>
<style>body{font-family:-apple-system,Segoe UI,Roboto,sans-serif;max-width:640px;margin:0 auto;padding:24px;background:#f8fafc;color:#0f172a;text-align:center}
.card{background:#fff;border:1px solid #cbd5e1;border-radius:18px;padding:40px 24px;min-height:180px;display:flex;align-items:center;justify-content:center;font-size:20px;cursor:pointer;margin:20px 0;box-shadow:0 8px 24px rgba(15,23,42,.06)}
.hint{font-size:12px;color:#64748b}button{background:#2563eb;color:#fff;border:0;border-radius:10px;padding:10px 18px;margin:0 6px;cursor:pointer}</style></head><body>
<h1>${safeHtmlEscape(title)}</h1><div class="hint" id="meta"></div>
<div class="card" id="c" onclick="flip()"></div>
<button onclick="go(-1)">← Préc.</button><button onclick="go(1)">Suiv. →</button>
<script>const K=$arrJson;let i=0,back=false;
function show(){const k=K[i]||{};document.getElementById('meta').textContent='Carte '+(i+1)+' / '+K.length+(back?' · VERSO':' · RECTO (touche pour retourner)');
document.getElementById('c').textContent=back?(k.back||''):(k.front||'');}
function flip(){back=!back;show();}function go(d){i=(i+d+K.length)%Math.max(1,K.length);back=false;show();}show();</script></body></html>"""
    }
}

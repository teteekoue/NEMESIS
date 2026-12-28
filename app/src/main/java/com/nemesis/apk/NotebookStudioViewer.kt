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
                val qs = payload.optJSONArray("questions") ?: JSONArray()
                var idx = 0
                var score = 0
                val answers = mutableMapOf<Int, Int>()
                val scroll = ScrollView(activity).apply { isFillViewport = true }
                val body = col().apply { setPadding(dp(18), dp(18), dp(18), dp(24)) }
                scroll.addView(body)
                contentHost.addView(scroll, FrameLayout.LayoutParams(-1, -1))

                fun renderQuestion() {
                    body.removeAllViews()
                    if (qs.length() == 0) {
                        body.addView(txt("Aucune question dans ce quiz.", 14f, ui.muted)); return
                    }
                    if (idx >= qs.length()) {
                        val pct = ((score * 100f) / qs.length()).toInt()
                        val card = col().apply {
                            setPadding(dp(22), dp(26), dp(22), dp(26))
                            gravity = Gravity.CENTER_HORIZONTAL
                            background = ui.rounded(activity, ui.surface, 20, ui.edge)
                        }
                        card.addView(ui.iconBadge(activity, "quiz", ui.clay, ui.tint, 56, 28, 18))
                        card.addView(gap(14))
                        card.addView(txt("$score / ${qs.length()}  ($pct%)", 28f, ui.ink, true))
                        card.addView(gap(6))
                        card.addView(txt(
                            when {
                                pct >= 80 -> "Excellente maîtrise du cours !"
                                pct >= 55 -> "Bon niveau, revois les notions manquées."
                                else -> "Continue à réviser avec les fiches et le chat."
                            }, 14.5f, ui.muted
                        ).apply { gravity = Gravity.CENTER })
                        card.addView(gap(20))
                        card.addView(btn("Recommencer le quiz", ui.clay, ui.onClay) {
                            idx = 0; score = 0; answers.clear(); renderQuestion()
                        }, LinearLayout.LayoutParams(-1, -2))
                        body.addView(card)
                        return
                    }
                    val q = qs.getJSONObject(idx)
                    val prog = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = qs.length(); progress = idx + 1
                    }
                    body.addView(row().apply {
                        addView(txt("QUESTION ${idx + 1} / ${qs.length()}", 11.5f, ui.clay, true).apply { letterSpacing = 0.08f }, LinearLayout.LayoutParams(0, -2, 1f))
                        val diff = q.optString("difficulty").uppercase()
                        if (diff.isNotBlank()) addView(ui.badge(activity, diff, ui.muted, ui.surfaceWarm, ui.edge))
                    })
                    body.addView(gap(8))
                    body.addView(prog, LinearLayout.LayoutParams(-1, dp(6)))
                    body.addView(gap(16))

                    val qCard = col().apply {
                        setPadding(dp(18), dp(18), dp(18), dp(18))
                        background = ui.rounded(activity, ui.surface, 18, ui.edge)
                    }
                    qCard.addView(txt(q.optString("question"), 17f, ui.ink, true))
                    body.addView(qCard)
                    body.addView(gap(14))

                    val opts = q.optJSONArray("options") ?: JSONArray()
                    val correct = q.optInt("answer_index", 0)
                    val chosen = answers[idx]

                    for (o in 0 until opts.length()) {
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
                            setPadding(dp(14), dp(13), dp(14), dp(13)); minimumHeight = dp(54)
                            background = ui.ripple(activity, fill, 14, edge)
                            isClickable = chosen == null; isFocusable = chosen == null
                            addView(ui.monogramBadge(activity, letter, if (chosen != null && isRight) Color.WHITE else ui.ink, if (chosen != null && isRight) ui.success else if (isPicked && !isRight) ui.error else ui.surfaceWarm, 30, 99), LinearLayout.LayoutParams(dp(30), dp(30)))
                            addView(View(activity), LinearLayout.LayoutParams(dp(12), 1))
                            addView(txt(opts.optString(o), 14.5f, ui.ink), LinearLayout.LayoutParams(0, -2, 1f))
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
                            background = ui.rounded(activity, if (chosen == correct) ui.successTint else ui.surfaceWarm, 14, if (chosen == correct) ui.success else ui.edge)
                            addView(txt(if (chosen == correct) "Exact !" else "Pas tout à fait", 13.5f, if (chosen == correct) ui.success else ui.ink, true))
                            addView(gap(4))
                            addView(txt(q.optString("explanation"), 13.5f, ui.inkSoft))
                        }
                        body.addView(expBox)
                        body.addView(gap(16))
                        body.addView(btn(if (idx == qs.length() - 1) "Voir le résultat" else "Question suivante →", ui.clay, ui.onClay) {
                            idx++; renderQuestion()
                        }, LinearLayout.LayoutParams(-1, -2))
                    }
                }
                renderQuestion()
            }

            "flashcards" -> {
                val cards = payload.optJSONArray("cards") ?: JSONArray()
                var idx = 0
                var flipped = false
                var mastered = mutableSetOf<Int>()
                val body = col().apply { setPadding(dp(18), dp(20), dp(18), dp(22)) }
                contentHost.addView(body, FrameLayout.LayoutParams(-1, -1))

                fun renderCard() {
                    body.removeAllViews()
                    if (cards.length() == 0) {
                        body.addView(txt("Aucune fiche disponible.", 14f, ui.muted)); return
                    }
                    val c = cards.getJSONObject(idx)
                    body.addView(row().apply {
                        addView(txt("FICHE ${idx + 1} / ${cards.length()}", 11.5f, ui.clay, true).apply { letterSpacing = 0.08f }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(ui.badge(activity, "✓ ${mastered.size} maîtrisée${if (mastered.size > 1) "s" else ""}", ui.success, ui.successTint))
                    })
                    body.addView(gap(16))

                    val cardView = col().apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(24), dp(34), dp(24), dp(34))
                        minimumHeight = dp(280)
                        background = ui.ripple(activity, if (flipped) ui.tint else ui.surface, 24, if (flipped) ui.clay else ui.edge)
                        isClickable = true; isFocusable = true
                        contentDescription = "Retourner la fiche"
                        val tagStr = c.optString("tag").ifBlank { if (flipped) "RÉPONSE" else "QUESTION" }
                        addView(ui.badge(activity, tagStr.uppercase(), if (flipped) ui.clay else ui.muted, if (flipped) ui.surface else ui.surfaceWarm, ui.edge))
                        addView(gap(18))
                        addView(txt(if (flipped) c.optString("back") else c.optString("front"), if (flipped) 17f else 21f, ui.ink, !flipped).apply {
                            gravity = Gravity.CENTER
                        })
                        if (!flipped && c.optString("hint").isNotBlank()) {
                            addView(gap(16))
                            addView(txt("Indice : ${c.optString("hint")}", 12.5f, ui.muted).apply { gravity = Gravity.CENTER })
                        }
                        addView(gap(22))
                        addView(txt(if (flipped) "Appuyer pour voir la question" else "Appuyer pour révéler la réponse", 11.5f, ui.muted))
                        setOnClickListener { flipped = !flipped; renderCard() }
                    }
                    body.addView(cardView, LinearLayout.LayoutParams(-1, 0, 1f))
                    body.addView(gap(16))
                    body.addView(row().apply {
                        addView(btn("À revoir", ui.surfaceWarm, ui.ink, ui.edge) {
                            mastered.remove(idx); flipped = false; idx = (idx + 1) % cards.length(); renderCard()
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                        addView(btn("Je maîtrise ✓", ui.success, Color.WHITE) {
                            mastered.add(idx); flipped = false; idx = (idx + 1) % cards.length(); renderCard()
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
                    })
                    body.addView(gap(10))
                    body.addView(row().apply {
                        addView(btn("← Préc.", ui.surface, ui.ink, ui.edge) {
                            flipped = false; idx = if (idx == 0) cards.length() - 1 else idx - 1; renderCard()
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                        addView(btn("Suiv. →", ui.surface, ui.ink, ui.edge) {
                            flipped = false; idx = (idx + 1) % cards.length(); renderCard()
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
                    })
                }
                renderCard()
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
                        transcriptCol.addView(bubble)
                        transcriptCol.addView(gap(8))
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

            "video_explainer", "presentation" -> {
                val isVideo = kind == "video_explainer"
                val items = payload.optJSONArray(if (isVideo) "scenes" else "slides") ?: JSONArray()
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
                val playBtn = btn(if (isVideo) "▶  Lire avec voix off" else "🔊  Lire la slide", ui.clay, ui.onClay) {}
                val nextBtn = btn("→", ui.surfaceWarm, ui.ink, ui.edge) {}
                ctrlBar.addView(prevBtn, LinearLayout.LayoutParams(dp(56), -2).apply { marginEnd = dp(8) })
                ctrlBar.addView(playBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                ctrlBar.addView(nextBtn, LinearLayout.LayoutParams(dp(56), -2))
                val footWrap = col().apply { setBackgroundColor(ui.surface); addView(notesBox); addView(ctrlBar) }
                rootCol.addView(footWrap)

                fun showSlide() {
                    if (items.length() == 0) return
                    val obj = items.getJSONObject(idx)
                    val htmlDoc = if (isVideo) buildVideoSceneHtml(obj, idx, items.length(), title)
                    else buildPresentationSlideHtml(obj, idx, items.length(), title)
                    web.loadDataWithBaseURL("https://nemesis.local/", htmlDoc, "text/html", "utf-8", null)
                    val narr = obj.optString(if (isVideo) "narration" else "speaker_notes")
                    notesBox.text = "${idx + 1}/${items.length()}  ·  " + narr.ifBlank { obj.optString("title") }
                }

                tts = StudyTtsPlayer(
                    activity,
                    onSegmentDone = { utt ->
                        if (isVideo && autoPlay && utt.startsWith("vid_")) {
                            if (idx + 1 < items.length()) {
                                idx++; showSlide()
                                val nextText = items.getJSONObject(idx).optString("narration")
                                tts?.speak(nextText, "vid_$idx", "B")
                            } else {
                                autoPlay = false
                                playBtn.text = "▶  Rejouer la vidéo"
                            }
                        } else if (!isVideo) {
                            autoPlay = false
                            playBtn.text = "🔊  Lire la slide"
                        }
                    },
                    onError = {
                        autoPlay = false
                        playBtn.text = if (isVideo) "▶  Lire avec voix off" else "🔊  Lire la slide"
                    }
                )

                playBtn.setOnClickListener {
                    if (items.length() == 0) return@setOnClickListener
                    if (autoPlay) {
                        autoPlay = false; tts?.stop()
                        playBtn.text = if (isVideo) "▶  Reprendre" else "🔊  Lire la slide"
                    } else {
                        autoPlay = true
                        val narr = items.getJSONObject(idx).optString(if (isVideo) "narration" else "speaker_notes")
                            .ifBlank { items.getJSONObject(idx).optString("title") }
                        playBtn.text = "⏸  Pause"
                        tts?.speak(narr, if (isVideo) "vid_$idx" else "sld_$idx", "B")
                    }
                }
                prevBtn.setOnClickListener {
                    if (items.length() == 0) return@setOnClickListener
                    tts?.stop(); autoPlay = false
                    playBtn.text = if (isVideo) "▶  Lire avec voix off" else "🔊  Lire la slide"
                    idx = if (idx == 0) items.length() - 1 else idx - 1
                    showSlide()
                }
                nextBtn.setOnClickListener {
                    if (items.length() == 0) return@setOnClickListener
                    tts?.stop(); autoPlay = false
                    playBtn.text = if (isVideo) "▶  Lire avec voix off" else "🔊  Lire la slide"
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
.slide{max-width:900px;width:100%;background:#fff;border:1px solid #cbd5e1;border-radius:18px;padding:34px;box-shadow:0 12px 30px rgba(15,23,42,.06)}
.idx{font-size:11px;font-weight:700;letter-spacing:.1em;color:#2563eb;text-transform:uppercase}
h1{font-size:28px;margin:8px 0 18px}ul{font-size:17px;line-height:1.65;padding-left:22px}.notes{margin-top:22px;padding:12px 14px;background:#f8fafc;border-radius:10px;font-size:13.5px;color:#475569}
.nav{display:flex;gap:12px;justify-content:center;padding:16px}button{background:#2563eb;color:#fff;border:0;border-radius:10px;padding:10px 18px;cursor:pointer;font-size:14px}button.alt{background:#fff;color:#0f172a;border:1px solid #cbd5e1}</style></head><body>
<div class="wrap"><div class="slide"><div class="idx" id="idx"></div><h1 id="t"></h1><ul id="b"></ul><div class="notes" id="n"></div></div></div>
<div class="nav"><button class="alt" onclick="go(-1)">← Précédent</button><button onclick="go(1)">Suivant →</button></div>
<script>const D=$arrJson;let i=0;
function show(){const s=D[i]||{};document.getElementById('idx').textContent='DIAPOSITIVE '+(i+1)+' / '+D.length;
document.getElementById('t').textContent=s.title||'';
const ul=document.getElementById('b');ul.innerHTML='';(s.bullets||[]).forEach(x=>{const li=document.createElement('li');li.textContent=x;ul.appendChild(li);});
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
<h1>${safeHtmlEscape(title)}</h1><div id="score"></div><div id="app"></div>
<script>const Q=$arrJson;let ok=0,done=0;const app=document.getElementById('app');
Q.forEach((q,qi)=>{const c=document.createElement('div');c.className='card';
const h=document.createElement('h3');h.textContent=(qi+1)+'. '+(q.question||'');c.appendChild(h);
const exp=document.createElement('div');exp.className='exp';exp.textContent=q.explanation||'';
let locked=false;(q.options||[]).forEach((o,oi)=>{const b=document.createElement('button');b.className='opt';b.textContent=o;
b.onclick=()=>{if(locked)return;locked=true;done++;if(oi===q.correct_index){b.classList.add('ok');ok++;}else{b.classList.add('ko');const good=c.querySelectorAll('.opt')[q.correct_index];if(good)good.classList.add('ok');}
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

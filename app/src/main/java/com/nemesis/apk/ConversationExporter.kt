package com.nemesis.apk

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Generates clean Markdown, plain-text, and paginated PDF exports of NEMESIS conversations
 * and exposes sharing via ExportFileProvider.
 */
internal object ConversationExporter {

    enum class Format(val ext: String, val mime: String, val label: String) {
        MARKDOWN("md", "text/markdown", "Markdown (.md)"),
        TEXT("txt", "text/plain", "Texte (.txt)"),
        PDF("pdf", "application/pdf", "Document PDF (.pdf)")
    }

    fun safeBaseName(title: String): String {
        val cleaned = title.trim()
            .replace(Regex("[^\\p{L}\\p{N}\\-_ ]+"), "")
            .replace(Regex("\\s+"), "_")
            .take(48)
            .trim('_')
        return cleaned.ifBlank { "discussion_nemesis" }
    }

    private fun dateText(epochSeconds: Double): String {
        val ms = if (epochSeconds > 1_000_000_000_000.0) epochSeconds.toLong() else (epochSeconds * 1000.0).toLong()
        return if (ms <= 0L) "" else SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.FRENCH).format(Date(ms))
    }

    fun buildMarkdown(session: JSONObject): String {
        val title = session.optString("title", "Discussion NEMESIS")
        val mode = if (session.optString("mode") == "code") "Code" else "Agent"
        val updated = dateText(session.optDouble("updated", 0.0))
        val msgs = session.optJSONArray("messages") ?: JSONArray()
        return buildString {
            appendLine("# $title")
            appendLine()
            append("> Exporté depuis **NEMESIS** · Mode $mode")
            if (updated.isNotBlank()) append(" · $updated")
            appendLine()
            appendLine()
            appendLine("---")
            appendLine()
            for (i in 0 until msgs.length()) {
                val m = msgs.optJSONObject(i) ?: continue
                when (m.optString("role")) {
                    "user" -> {
                        appendLine("## Vous")
                        appendLine()
                        appendLine(m.optString("text").trim())
                        appendLine()
                    }
                    "assistant" -> {
                        val dur = if (m.isNull("duration_ms")) "" else String.format(Locale.FRENCH, " _(%.1f s)_", m.optLong("duration_ms") / 1000.0)
                        appendLine("## NEMESIS$dur")
                        appendLine()
                        appendLine(m.optString("text").trim())
                        appendLine()
                    }
                    "tool" -> {
                        val icon = if (m.optString("state") == "failed") "!" else "•"
                        val target = m.optString("target").take(100)
                        appendLine("- `[$icon ${m.optString("tool")}]`" + if (target.isNotBlank()) " $target" else "")
                    }
                    "error" -> {
                        appendLine("> **Erreur :** ${m.optString("text").trim()}")
                        appendLine()
                    }
                }
            }
        }.trimEnd() + "\n"
    }

    fun buildPlainText(session: JSONObject): String {
        val title = session.optString("title", "Discussion NEMESIS")
        val mode = if (session.optString("mode") == "code") "Code" else "Agent"
        val updated = dateText(session.optDouble("updated", 0.0))
        val msgs = session.optJSONArray("messages") ?: JSONArray()
        return buildString {
            appendLine(title.uppercase(Locale.FRENCH))
            appendLine("NEMESIS · Mode $mode" + if (updated.isNotBlank()) " · $updated" else "")
            appendLine("=".repeat(42))
            appendLine()
            for (i in 0 until msgs.length()) {
                val m = msgs.optJSONObject(i) ?: continue
                when (m.optString("role")) {
                    "user" -> {
                        appendLine("[VOUS]")
                        appendLine(m.optString("text").trim())
                        appendLine()
                    }
                    "assistant" -> {
                        appendLine("[NEMESIS]")
                        appendLine(VoiceController.stripMarkdown(m.optString("text").trim()))
                        appendLine()
                    }
                    "tool" -> {
                        val target = m.optString("target").take(100)
                        appendLine("  · outil ${m.optString("tool")}" + if (target.isNotBlank()) ": $target" else "")
                    }
                    "error" -> {
                        appendLine("[ERREUR] ${m.optString("text").trim()}")
                        appendLine()
                    }
                }
            }
        }.trimEnd() + "\n"
    }

    fun writeExport(context: Context, session: JSONObject, format: Format): File {
        val dir = ExportFileProvider.exportDir(context)
        // Clean exports older than 24h so cache stays lean.
        val cutoff = System.currentTimeMillis() - 86_400_000L
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        val file = File(dir, "${safeBaseName(session.optString("title"))}.${format.ext}")
        when (format) {
            Format.MARKDOWN -> file.writeText(buildMarkdown(session), Charsets.UTF_8)
            Format.TEXT -> file.writeText(buildPlainText(session), Charsets.UTF_8)
            Format.PDF -> writePdf(session, file)
        }
        return file
    }

    private fun writePdf(session: JSONObject, file: File) {
        val pageW = 595 // A4 pt
        val pageH = 842
        val margin = 44f
        val contentW = (pageW - margin * 2).toInt()
        val doc = PdfDocument()

        val accent = Color.parseColor("#1E90E8")
        val ink = Color.parseColor("#0E2032")
        val muted = Color.parseColor("#54708B")
        val userTint = Color.parseColor("#EAF4FC")

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink; textSize = 18f; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted; textSize = 9.5f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val rolePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent; textSize = 9.5f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink; textSize = 10.5f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C7DFF2"); strokeWidth = 0.8f
        }

        var pageNum = 0
        var page: PdfDocument.Page? = null
        var canvas: android.graphics.Canvas? = null
        var y = 0f

        fun startPage() {
            page?.let {
                canvas?.drawText("NEMESIS · Page $pageNum", margin, pageH - 22f, metaPaint)
                doc.finishPage(it)
            }
            pageNum++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
            canvas = page!!.canvas
            y = margin
            if (pageNum == 1) {
                fillPaint.color = accent
                canvas!!.drawRect(margin, y, margin + 4f, y + 34f, fillPaint)
                val title = session.optString("title", "Discussion NEMESIS").take(80)
                canvas!!.drawText(title, margin + 12f, y + 16f, titlePaint)
                val mode = if (session.optString("mode") == "code") "Code" else "Agent"
                val dt = dateText(session.optDouble("updated", 0.0))
                canvas!!.drawText("NEMESIS · Mode $mode" + if (dt.isNotBlank()) " · $dt" else "", margin + 12f, y + 31f, metaPaint)
                y += 48f
                canvas!!.drawLine(margin, y, pageW - margin, y, linePaint)
                y += 16f
            }
        }

        fun drawWrapped(text: String, paint: TextPaint, bgColor: Int? = null, extraPad: Float = 0f) {
            val clean = text.trim()
            if (clean.isEmpty()) return
            @Suppress("DEPRECATION")
            val layout = StaticLayout(clean, paint, (contentW - extraPad * 2).toInt().coerceAtLeast(80), Layout.Alignment.ALIGN_NORMAL, 1.25f, 0f, false)
            var lineIdx = 0
            while (lineIdx < layout.lineCount) {
                if (y > pageH - 54f) startPage()
                val avail = (pageH - 50f - y).coerceAtLeast(16f)
                var endLine = lineIdx
                while (endLine < layout.lineCount) {
                    val h = layout.getLineBottom(endLine) - layout.getLineTop(lineIdx) + extraPad * 2
                    if (endLine > lineIdx && h > avail) break
                    endLine++
                }
                val chunkTop = layout.getLineTop(lineIdx)
                val chunkBottom = layout.getLineBottom(endLine - 1)
                val chunkH = (chunkBottom - chunkTop).toFloat()
                if (bgColor != null) {
                    fillPaint.color = bgColor
                    canvas!!.drawRoundRect(margin, y - 3f, pageW - margin, y + chunkH + extraPad * 1.4f, 8f, 8f, fillPaint)
                }
                canvas!!.save()
                canvas!!.translate(margin + extraPad, y + extraPad * 0.4f - chunkTop)
                for (l in lineIdx until endLine) {
                    val start = layout.getLineStart(l)
                    val end = layout.getLineEnd(l)
                    val lineStr = clean.substring(start, end).trimEnd('\n')
                    canvas!!.drawText(lineStr, 0f, layout.getLineBaseline(l).toFloat(), paint)
                }
                canvas!!.restore()
                y += chunkH + extraPad * 1.4f + 5f
                lineIdx = endLine
            }
        }

        startPage()
        val msgs = session.optJSONArray("messages") ?: JSONArray()
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            when (m.optString("role")) {
                "user" -> {
                    if (y > pageH - 80f) startPage()
                    rolePaint.color = accent
                    canvas!!.drawText("VOUS", margin, y + 8f, rolePaint)
                    y += 14f
                    drawWrapped(m.optString("text"), bodyPaint, bgColor = userTint, extraPad = 7f)
                    y += 8f
                }
                "assistant" -> {
                    if (y > pageH - 80f) startPage()
                    rolePaint.color = ink
                    canvas!!.drawText("NEMESIS", margin, y + 8f, rolePaint)
                    y += 14f
                    drawWrapped(VoiceController.stripMarkdown(m.optString("text")), bodyPaint)
                    y += 10f
                }
                "tool" -> {
                    if (y > pageH - 48f) startPage()
                    val t = "• Outil ${m.optString("tool")}: ${m.optString("target").take(90)}"
                    canvas!!.drawText(t.take(105), margin + 8f, y + 8f, metaPaint)
                    y += 13f
                }
                "error" -> {
                    if (y > pageH - 60f) startPage()
                    rolePaint.color = Color.parseColor("#C23B2B")
                    canvas!!.drawText("ERREUR", margin, y + 8f, rolePaint)
                    y += 13f
                    drawWrapped(m.optString("text"), metaPaint)
                    y += 6f
                }
            }
        }
        page?.let {
            canvas?.drawText("NEMESIS · Page $pageNum", margin, pageH - 22f, metaPaint)
            doc.finishPage(it)
        }
        FileOutputStream(file).use { doc.writeTo(it) }
        doc.close()
    }

    fun shareIntent(context: Context, file: File, format: Format, title: String): Intent {
        val uri = ExportFileProvider.uriFor(context, file)
        return Intent(Intent.ACTION_SEND).apply {
            type = format.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

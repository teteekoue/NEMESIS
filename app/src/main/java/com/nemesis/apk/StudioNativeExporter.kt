package com.nemesis.apk

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Html
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.StyleSpan
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Native offline exporter for Student Studio artifacts.
 * Produces real vector PDF documents (slides, infographic, quiz + answer key, flashcards,
 * mind map, study guide, table) and real Office Open XML Excel (.xlsx) workbooks.
 * Never exports static HTML.
 */
internal object StudioNativeExporter {

    private const val PORTRAIT_W = 595
    private const val PORTRAIT_H = 842
    private const val LANDSCAPE_W = 842
    private const val LANDSCAPE_H = 595

    private val INK = Color.rgb(15, 23, 42)
    private val INK_SOFT = Color.rgb(51, 65, 85)
    private val MUTED = Color.rgb(100, 116, 139)
    private val LINE = Color.rgb(226, 232, 240)
    private val SURFACE = Color.rgb(248, 250, 252)
    private val PRIMARY = Color.rgb(37, 99, 235)
    private val PRIMARY_TINT = Color.rgb(239, 246, 255)
    private val SUCCESS = Color.rgb(5, 150, 105)
    private val SUCCESS_TINT = Color.rgb(236, 253, 245)

    private val BRANCH_COLORS = intArrayOf(
        Color.rgb(37, 99, 235),
        Color.rgb(124, 58, 237),
        Color.rgb(13, 148, 136),
        Color.rgb(217, 119, 6),
        Color.rgb(225, 29, 72),
        Color.rgb(5, 150, 105),
        Color.rgb(2, 132, 199),
        Color.rgb(79, 70, 229)
    )

    private fun textPaint(size: Float, color: Int, bold: Boolean = false, mono: Boolean = false): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = when {
                mono -> Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
                bold -> Typeface.create("sans-serif", Typeface.BOLD)
                else -> Typeface.create("sans-serif", Typeface.NORMAL)
            }
        }

    private fun fillPaint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = color
    }

    private fun strokePaint(color: Int, width: Float = 1f, dashed: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        this.color = color
        strokeWidth = width
        if (dashed) pathEffect = DashPathEffect(floatArrayOf(5f, 4f), 0f)
    }

    private fun makeLayout(text: CharSequence, paint: TextPaint, width: Int, lineAdd: Float = 3f): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(24))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(lineAdd, 1.0f)
            .build()

    private fun drawFooter(c: Canvas, w: Int, h: Int, leftText: String, pageNum: Int, totalPages: Int = 0) {
        val m = 40f
        c.drawLine(m, h - 34f, w - m, h - 34f, strokePaint(LINE, 0.8f))
        val p = textPaint(8f, MUTED)
        c.drawText(leftText.take(64), m, h - 20f, p)
        val num = if (totalPages > 0) "Page $pageNum / $totalPages" else "Page $pageNum"
        c.drawText(num, w - m - p.measureText(num), h - 20f, p)
    }

    private fun drawHeaderBar(c: Canvas, w: Int, title: String, category: String, pageNum: Int) {
        val m = 40f
        c.drawColor(Color.WHITE)
        c.drawRect(0f, 0f, w.toFloat(), 5f, fillPaint(PRIMARY))
        if (pageNum == 1) {
            val badgeP = textPaint(8f, PRIMARY, bold = true)
            val catText = category.uppercase()
            val bw = badgeP.measureText(catText) + 18f
            c.drawRoundRect(RectF(m, 22f, m + bw, 40f), 9f, 9f, fillPaint(PRIMARY_TINT))
            c.drawText(catText, m + 9f, 34f, badgeP)
        } else {
            c.drawText(title.take(72), m, 34f, textPaint(8.5f, MUTED, bold = true))
            val catP = textPaint(8f, PRIMARY, bold = true)
            val ct = category.uppercase()
            c.drawText(ct, w - m - catP.measureText(ct), 34f, catP)
            c.drawLine(m, 42f, w - m, 42f, strokePaint(LINE, 0.8f))
        }
    }

    private fun saveDoc(doc: PdfDocument, cacheDir: File): File {
        val out = File.createTempFile("studio-pdf-", ".pdf", cacheDir)
        FileOutputStream(out).use { doc.writeTo(it) }
        return out
    }

    fun exportPdf(kind: String, title: String, payload: JSONObject, cacheDir: File): File = when (kind) {
        "presentation" -> exportPresentationPdf(title, payload, cacheDir)
        "infographic" -> exportInfographicPdf(title, payload, cacheDir)
        "summary_table" -> exportTablePdf(title, payload, cacheDir)
        "quiz" -> exportQuizPdf(title, payload, cacheDir)
        "flashcards" -> exportFlashcardsPdf(title, payload, cacheDir)
        "mindmap" -> exportMindMapPdf(title, payload, cacheDir)
        "study_guide" -> exportStudyGuidePdf(title, payload, cacheDir)
        else -> exportGenericPdf(title, payload, cacheDir)
    }

    // ---- 1. Presentation (Landscape A4 deck) -------------------------------------
    private fun exportPresentationPdf(title: String, payload: JSONObject, cacheDir: File): File {
        val slides = payload.optJSONArray("slides") ?: JSONArray()
        val total = max(1, slides.length())
        val doc = PdfDocument()
        try {
            val w = LANDSCAPE_W; val h = LANDSCAPE_H
            val m = 48f
            // Cover slide
            run {
                val pInfo = PdfDocument.PageInfo.Builder(w, h, 1).create()
                val page = doc.startPage(pInfo)
                val c = page.canvas
                c.drawColor(Color.rgb(15, 23, 42))
                c.drawRoundRect(RectF(w - 220f, -60f, w + 80f, 240f), 150f, 150f, fillPaint(Color.argb(40, 59, 130, 246)))
                c.drawRoundRect(RectF(-80f, h - 180f, 200f, h + 100f), 140f, 140f, fillPaint(Color.argb(30, 124, 58, 237)))
                c.drawRoundRect(RectF(m, 160f, m + 56f, 166f), 3f, 3f, fillPaint(Color.rgb(96, 165, 250)))
                c.drawText("PRÉSENTATION · $total DIAPOSITIVES", m, 148f, textPaint(10f, Color.rgb(147, 197, 253), bold = true))
                val tLay = makeLayout(title, textPaint(34f, Color.WHITE, bold = true), (w - 2 * m).toInt(), 8f)
                c.save(); c.translate(m, 192f); tLay.draw(c); c.restore()
                val sub = payload.optString("subtitle").ifBlank { "Synthèse visuelle générée depuis vos sources" }
                val sLay = makeLayout(sub, textPaint(14f, Color.rgb(203, 213, 225)), (w - 2 * m - 100).toInt(), 4f)
                c.save(); c.translate(m, 192f + tLay.height + 22f); sLay.draw(c); c.restore()
                doc.finishPage(page)
            }
            for (i in 0 until slides.length()) {
                val s = slides.optJSONObject(i) ?: continue
                val accent = BRANCH_COLORS[i % BRANCH_COLORS.size]
                val pInfo = PdfDocument.PageInfo.Builder(w, h, i + 2).create()
                val page = doc.startPage(pInfo)
                val c = page.canvas
                c.drawColor(Color.WHITE)
                c.drawRect(0f, 0f, w.toFloat(), 8f, fillPaint(accent))
                c.drawText("SLIDE ${i + 1} / $total", m, 44f, textPaint(9.5f, accent, bold = true))
                val sTitle = s.optString("title", "Diapositive ${i + 1}")
                val stLay = makeLayout(sTitle, textPaint(24f, INK, bold = true), (w - 2 * m).toInt(), 5f)
                c.save(); c.translate(m, 58f); stLay.draw(c); c.restore()
                var y = 58f + stLay.height + 14f
                c.drawLine(m, y, w - m, y, strokePaint(LINE, 1.2f))
                y += 22f

                val bullets = s.optJSONArray("points") ?: s.optJSONArray("bullets") ?: JSONArray()
                val stat = s.optString("highlight").ifBlank { s.optString("stat") }
                val hasSide = stat.isNotBlank() && stat.length <= 80
                val contentW = if (hasSide) ((w - 2 * m) * 0.64f).toInt() else (w - 2 * m).toInt()

                if (hasSide) {
                    val bx = m + contentW + 24f
                    val br = RectF(bx, y, w - m, min(h - 90f, y + 190f))
                    c.drawRoundRect(br, 16f, 16f, fillPaint(Color.argb(20, Color.red(accent), Color.green(accent), Color.blue(accent))))
                    c.drawRoundRect(br, 16f, 16f, strokePaint(Color.argb(60, Color.red(accent), Color.green(accent), Color.blue(accent)), 1.2f))
                    val sp = makeLayout(stat, textPaint(20f, accent, bold = true), (br.width() - 32f).toInt(), 5f)
                    c.save(); c.translate(br.left + 16f, br.centerY() - sp.height / 2f); sp.draw(c); c.restore()
                }

                val bPaint = textPaint(13.5f, INK_SOFT)
                for (b in 0 until bullets.length()) {
                    val lineText = bullets.optString(b).trim()
                    if (lineText.isEmpty()) continue
                    if (y > h - 92f) break
                    c.drawCircle(m + 7f, y + 9f, 3.8f, fillPaint(accent))
                    val bLay = makeLayout(lineText, bPaint, contentW - 24, 4f)
                    c.save(); c.translate(m + 22f, y); bLay.draw(c); c.restore()
                    y += bLay.height + 14f
                }

                val notes = s.optString("notes").ifBlank { s.optString("speaker_notes") }.trim()
                if (notes.isNotEmpty() && y < h - 92f) {
                    val boxTop = max(y + 12f, h - 108f)
                    c.drawRoundRect(RectF(m, boxTop, w - m, h - 46f), 10f, 10f, fillPaint(SURFACE))
                    c.drawRoundRect(RectF(m, boxTop, m + 4f, h - 46f), 2f, 2f, fillPaint(accent))
                    val np = makeLayout(notes.take(260), textPaint(9.5f, MUTED), (w - 2 * m - 28f).toInt(), 2.5f)
                    c.save(); c.translate(m + 14f, boxTop + 9f); np.draw(c); c.restore()
                }
                drawFooter(c, w, h, title, i + 2, total + 1)
                doc.finishPage(page)
            }
            return saveDoc(doc, cacheDir)
        } finally {
            doc.close()
        }
    }

    // ---- 2. Infographic (Structured Vector PDF) ----------------------------------
    private fun exportInfographicPdf(title: String, payload: JSONObject, cacheDir: File): File {
        val rawHtml = payload.optString("html", "")
        // Extract structured blocks from HTML (headings, KPIs, paragraphs, list items)
        val blocks = parseInfographicBlocks(rawHtml)
        val doc = PdfDocument()
        try {
            val w = PORTRAIT_W; val h = PORTRAIT_H
            val m = 40f; val cw = w - 2 * m
            var pNum = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pNum).create())
            var c = page.canvas
            drawHeaderBar(c, w, title, "Infographie", pNum)
            var y = 50f

            fun newPage() {
                drawFooter(c, w, h, title, pNum)
                doc.finishPage(page)
                pNum++
                page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pNum).create())
                c = page.canvas
                drawHeaderBar(c, w, title, "Infographie", pNum)
                y = 56f
            }

            // Title hero banner
            val heroTitle = makeLayout(title, textPaint(21f, Color.WHITE, bold = true), (cw - 36f).toInt(), 4f)
            val heroH = heroTitle.height + 34f
            c.drawRoundRect(RectF(m, y, w - m, y + heroH), 14f, 14f, fillPaint(Color.rgb(13, 148, 136)))
            c.save(); c.translate(m + 18f, y + 17f); heroTitle.draw(c); c.restore()
            y += heroH + 18f

            if (blocks.isEmpty()) {
                val plain = Html.fromHtml(rawHtml, Html.FROM_HTML_MODE_LEGACY).toString().trim().ifBlank { "Aucun contenu disponible." }
                val lay = makeLayout(plain, textPaint(10.5f, INK_SOFT), cw.toInt(), 4f)
                c.save(); c.translate(m, y); lay.draw(c); c.restore()
            } else {
                var cardIdx = 0
                for ((bType, bText) in blocks) {
                    val accent = BRANCH_COLORS[cardIdx % BRANCH_COLORS.size]
                    if (bType == "h") {
                        val lay = makeLayout(bText, textPaint(13.5f, INK, bold = true), cw.toInt(), 3f)
                        if (y + lay.height + 24f > h - 48f) newPage()
                        y += 6f
                        c.drawRoundRect(RectF(m, y + 2f, m + 4f, y + lay.height - 1f), 2f, 2f, fillPaint(accent))
                        c.save(); c.translate(m + 12f, y); lay.draw(c); c.restore()
                        y += lay.height + 10f
                        cardIdx++
                    } else if (bType == "kpi") {
                        val lay = makeLayout(bText, textPaint(11.5f, accent, bold = true), (cw - 28f).toInt(), 3f)
                        val boxH = lay.height + 20f
                        if (y + boxH + 10f > h - 48f) newPage()
                        c.drawRoundRect(RectF(m, y, w - m, y + boxH), 10f, 10f, fillPaint(Color.argb(18, Color.red(accent), Color.green(accent), Color.blue(accent))))
                        c.drawRoundRect(RectF(m, y, w - m, y + boxH), 10f, 10f, strokePaint(Color.argb(65, Color.red(accent), Color.green(accent), Color.blue(accent)), 1f))
                        c.save(); c.translate(m + 14f, y + 10f); lay.draw(c); c.restore()
                        y += boxH + 8f
                    } else if (bType == "li") {
                        val lay = makeLayout(bText, textPaint(10.5f, INK_SOFT), (cw - 22f).toInt(), 3f)
                        if (y + lay.height + 8f > h - 48f) newPage()
                        c.drawCircle(m + 8f, y + 7f, 2.8f, fillPaint(PRIMARY))
                        c.save(); c.translate(m + 18f, y); lay.draw(c); c.restore()
                        y += lay.height + 7f
                    } else {
                        val lay = makeLayout(bText, textPaint(10.5f, INK_SOFT), (cw - 20f).toInt(), 3.2f)
                        val boxH = lay.height + 16f
                        if (y + boxH + 10f > h - 48f) newPage()
                        c.drawRoundRect(RectF(m, y, w - m, y + boxH), 8f, 8f, fillPaint(SURFACE))
                        c.save(); c.translate(m + 10f, y + 8f); lay.draw(c); c.restore()
                        y += boxH + 8f
                    }
                }
            }
            drawFooter(c, w, h, title, pNum)
            doc.finishPage(page)
            return saveDoc(doc, cacheDir)
        } finally {
            doc.close()
        }
    }

    private fun parseInfographicBlocks(rawHtml: String): List<Pair<String, String>> {
        if (rawHtml.isBlank()) return emptyList()
        val cleaned = rawHtml
            .replace(Regex("(?is)<style.*?</style>"), " ")
            .replace(Regex("(?is)<script.*?</script>"), " ")
            .replace(Regex("(?is)<svg.*?</svg>"), " ")
        val out = mutableListOf<Pair<String, String>>()
        val pat = Regex("(?is)<(h[1-4]|li|p|td|th|figcaption|blockquote)[^>]*>(.*?)</\\1>")
        for (m in pat.findAll(cleaned)) {
            val tag = m.groupValues[1].lowercase()
            val text = Html.fromHtml(m.groupValues[2], Html.FROM_HTML_MODE_LEGACY).toString()
                .replace(Regex("\\s+"), " ").trim()
            if (text.length < 2) continue
            val type = when {
                tag.startsWith("h") -> "h"
                tag == "li" -> "li"
                Regex("^\\d+[\\d\\s.,%€\\u0024kKmM+x×/\\-]*$").matches(text.take(20)) || (text.length <= 45 && text.contains("%")) -> "kpi"
                else -> "p"
            }
            if (out.lastOrNull()?.second != text) out.add(type to text)
        }
        return out
    }

    // ---- 3. Summary Table -> PDF (Landscape) -------------------------------------
    private fun exportTablePdf(title: String, payload: JSONObject, cacheDir: File): File {
        val cols = payload.optJSONArray("columns") ?: JSONArray()
        val rows = payload.optJSONArray("rows") ?: JSONArray()
        val nCols = max(1, cols.length())
        val doc = PdfDocument()
        try {
            val w = LANDSCAPE_W; val h = LANDSCAPE_H
            val m = 34f; val tableW = w - 2 * m
            val colW = tableW / nCols
            val padX = 7f; val padY = 6f
            val hPaint = textPaint(9.5f, Color.WHITE, bold = true)
            val cPaint = textPaint(9f, INK_SOFT)

            var pNum = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pNum).create())
            var c = page.canvas
            drawHeaderBar(c, w, title, "Tableau de synthèse", pNum)
            var y = 48f
            val tLay = makeLayout(title, textPaint(16f, INK, bold = true), tableW.toInt(), 3f)
            c.save(); c.translate(m, y); tLay.draw(c); c.restore()
            y += tLay.height + 14f

            fun drawHeaderRow() {
                val layouts = (0 until nCols).map { makeLayout(cols.optString(it), hPaint, (colW - 2 * padX).toInt(), 2f) }
                val rh = (layouts.maxOfOrNull { it.height } ?: 14) + 2 * padY
                c.drawRoundRect(RectF(m, y, m + tableW, y + rh), 4f, 4f, fillPaint(Color.rgb(30, 58, 138)))
                for (ci in 0 until nCols) {
                    val x = m + ci * colW
                    if (ci > 0) c.drawLine(x, y, x, y + rh, strokePaint(Color.argb(60, 255, 255, 255), 0.7f))
                    c.save(); c.translate(x + padX, y + padY); layouts[ci].draw(c); c.restore()
                }
                y += rh
            }

            drawHeaderRow()
            for (ri in 0 until rows.length()) {
                val rr = rows.optJSONArray(ri) ?: continue
                val layouts = (0 until nCols).map { makeLayout(rr.optString(it), cPaint, (colW - 2 * padX).toInt(), 2.2f) }
                val rh = (layouts.maxOfOrNull { it.height } ?: 12) + 2 * padY
                if (y + rh > h - 46f) {
                    drawFooter(c, w, h, title, pNum)
                    doc.finishPage(page)
                    pNum++
                    page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pNum).create())
                    c = page.canvas
                    drawHeaderBar(c, w, title, "Tableau de synthèse", pNum)
                    y = 54f
                    drawHeaderRow()
                }
                val bg = if (ri % 2 == 1) SURFACE else Color.WHITE
                c.drawRect(RectF(m, y, m + tableW, y + rh), fillPaint(bg))
                c.drawRect(RectF(m, y, m + tableW, y + rh), strokePaint(LINE, 0.6f))
                for (ci in 0 until nCols) {
                    val x = m + ci * colW
                    if (ci > 0) c.drawLine(x, y, x, y + rh, strokePaint(LINE, 0.6f))
                    c.save(); c.translate(x + padX, y + padY); layouts[ci].draw(c); c.restore()
                }
                y += rh
            }
            drawFooter(c, w, h, title, pNum)
            doc.finishPage(page)
            return saveDoc(doc, cacheDir)
        } finally {
            doc.close()
        }
    }

    // ---- 4. Summary Table -> Real Excel (.xlsx) ----------------------------------
    fun exportXlsx(title: String, payload: JSONObject, cacheDir: File): File {
        val cols = payload.optJSONArray("columns") ?: JSONArray()
        val rows = payload.optJSONArray("rows") ?: JSONArray()
        val nCols = max(1, cols.length())
        val sheetName = title.replace(Regex("[\\\\/?*\\[\\]:]"), " ").trim().take(28).ifBlank { "Synthèse" }

        fun xmlEsc(s: String): String = buildString(s.length) {
            for (ch in s) when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                '\n', '\r', '\t' -> append(ch)
                else -> if (ch.code >= 32) append(ch)
            }
        }

        fun colRef(idx: Int): String {
            var n = idx + 1
            val sb = StringBuilder()
            while (n > 0) {
                val r = (n - 1) % 26
                sb.append(('A'.code + r).toChar())
                n = (n - 1) / 26
            }
            return sb.reverse().toString()
        }

        val colWidths = IntArray(nCols) { ci -> max(14, min(46, cols.optString(ci).length + 4)) }
        for (ri in 0 until rows.length()) {
            val rr = rows.optJSONArray(ri) ?: continue
            for (ci in 0 until nCols) {
                colWidths[ci] = max(colWidths[ci], min(46, rr.optString(ci).length + 3))
            }
        }

        val lastColRef = colRef(nCols - 1)
        val headerRowIdx = 3
        val lastRowIdx = headerRowIdx + rows.length()

        val sheetXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
            append("""<dimension ref="A1:$lastColRef$lastRowIdx"/>""")
            append("""<sheetViews><sheetView workbookViewId="0"><pane ySplit="3" topLeftCell="A4" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
            append("""<cols>""")
            for (ci in 0 until nCols) {
                append("""<col min="${ci + 1}" max="${ci + 1}" width="${colWidths[ci]}" customWidth="1"/>""")
            }
            append("""</cols><sheetData>""")
            // Row 1: Title banner
            append("""<row r="1" ht="28" customHeight="1"><c r="A1" t="inlineStr" s="1"><is><t>${xmlEsc(title)}</t></is></c></row>""")
            append("""<row r="2" ht="8" customHeight="1"/>""")
            // Row 3: Header
            append("""<row r="$headerRowIdx" ht="24" customHeight="1">""")
            for (ci in 0 until nCols) {
                val ref = "${colRef(ci)}$headerRowIdx"
                append("""<c r="$ref" t="inlineStr" s="2"><is><t>${xmlEsc(cols.optString(ci))}</t></is></c>""")
            }
            append("""</row>""")
            // Data rows
            for (ri in 0 until rows.length()) {
                val rr = rows.optJSONArray(ri) ?: continue
                val excelRow = headerRowIdx + 1 + ri
                val styleIdx = if (ri % 2 == 1) 4 else 3
                var maxLines = 1
                val cells = (0 until nCols).map { ci ->
                    val v = rr.optString(ci)
                    val est = ceil(v.length.toDouble() / max(12, colWidths[ci] - 2)).toInt()
                    maxLines = max(maxLines, est + v.count { it == '\n' })
                    v
                }
                val rowHt = max(20, min(140, maxLines * 15 + 6))
                append("""<row r="$excelRow" ht="$rowHt" customHeight="1">""")
                for (ci in 0 until nCols) {
                    val v = cells[ci].trim()
                    val ref = "${colRef(ci)}$excelRow"
                    val num = v.replace(" ", "").replace(",", ".").toDoubleOrNull()
                    if (num != null && !num.isNaN() && !num.isInfinite() && Regex("^-?\\d+([.,]\\d+)?$").matches(v.replace(" ", ""))) {
                        append("""<c r="$ref" t="n" s="$styleIdx"><v>$num</v></c>""")
                    } else {
                        append("""<c r="$ref" t="inlineStr" s="$styleIdx"><is><t xml:space="preserve">${xmlEsc(cells[ci])}</t></is></c>""")
                    }
                }
                append("""</row>""")
            }
            append("""</sheetData>""")
            if (nCols > 1) {
                append("""<mergeCells count="1"><mergeCell ref="A1:${lastColRef}1"/></mergeCells>""")
            }
            append("""<autoFilter ref="A$headerRowIdx:$lastColRef$lastRowIdx"/>""")
            append("""<pageMargins left="0.4" right="0.4" top="0.5" bottom="0.5" header="0.2" footer="0.2"/>""")
            append("""<pageSetup orientation="landscape" paperSize="9" fitToWidth="1" fitToHeight="0"/>""")
            append("""</worksheet>""")
        }

        val stylesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="3">
    <font><sz val="11"/><color rgb="FF0F172A"/><name val="Calibri"/></font>
    <font><b/><sz val="14"/><color rgb="FF1E3A8A"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
  </fonts>
  <fills count="4">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF1E3A8A"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFF8FAFC"/></patternFill></fill>
  </fills>
  <borders count="2">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border>
      <left style="thin"><color rgb="FFCBD5E1"/></left>
      <right style="thin"><color rgb="FFCBD5E1"/></right>
      <top style="thin"><color rgb="FFCBD5E1"/></top>
      <bottom style="thin"><color rgb="FFCBD5E1"/></bottom>
      <diagonal/>
    </border>
  </borders>
  <cellXfs count="5">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
    <xf numFmtId="0" fontId="1" fillId="0" borderId="0" applyFont="1" applyAlignment="1"><alignment vertical="center"/></xf>
    <xf numFmtId="0" fontId="2" fillId="2" borderId="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="3" borderId="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="left" vertical="center" wrapText="1"/></xf>
  </cellXfs>
</styleSheet>"""

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

        val workbookXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="${xmlEsc(sheetName)}" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""

        val workbookRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

        val out = File.createTempFile("studio-xlsx-", ".xlsx", cacheDir)
        ZipOutputStream(FileOutputStream(out)).use { z ->
            fun put(name: String, content: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(content.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            put("[Content_Types].xml", contentTypes)
            put("_rels/.rels", rootRels)
            put("xl/workbook.xml", workbookXml)
            put("xl/_rels/workbook.xml.rels", workbookRels)
            put("xl/styles.xml", stylesXml)
            put("xl/worksheets/sheet1.xml", sheetXml)
        }
        return out
    }

    // ---- 5. Quiz -> Printable Exam PDF + Answer Key Page -------------------------
    private fun exportQuizPdf(title: String, payload: JSONObject, cacheDir: File): File {
        val qs = payload.optJSONArray("questions") ?: JSONArray()
        val letters = arrayOf("A", "B", "C", "D", "E", "F")
        val doc = PdfDocument()
        try {
            val w = PORTRAIT_W; val h = PORTRAIT_H
            val m = 42f; val cw = w - 2 * m
            var pNum = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pNum).create())
            var c = page.canvas
            drawHeaderBar(c, w, title, "Quiz · ${qs.length()} questions", pNum)
            var y = 50f

            fun newPage(cat: String = "Quiz") {
                drawFooter(c, w, h, title, pNum)
                doc.finishPage(page)
                pNum++
                page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pNum).create())
                c = page.canvas
                drawHeaderBar(c, w, title, cat, pNum)
                y = 56f
            }

            val tLay = makeLayout(title, textPaint(20f, INK, bold = true), cw.toInt(), 4f)
            c.save(); c.translate(m, y); tLay.draw(c); c.restore()
            y += tLay.height + 6f
            c.drawText("Nom : ________________________    Date : ____________    Score : ____ / ${qs.length()}", m, y + 10f, textPaint(9.5f, MUTED))
            y += 28f
            c.drawLine(m, y, w - m, y, strokePaint(LINE, 1f))
            y += 18f

            for (i in 0 until qs.length()) {
                val q = qs.optJSONObject(i) ?: continue
                val opts = q.optJSONArray("options") ?: JSONArray()
                val qLay = makeLayout("${i + 1}.  ${q.optString("question")}", textPaint(11f, INK, bold = true), cw.toInt(), 3f)
                val estH = qLay.height + opts.length() * 22 + 24
                if (y + estH > h - 48f && y > 90f) newPage()
                c.save(); c.translate(m, y); qLay.draw(c); c.restore()
                y += qLay.height + 10f
                for (o in 0 until opts.length()) {
                    val oLay = makeLayout("${letters.getOrElse(o) { "${o + 1}" }}.  ${opts.optString(o)}", textPaint(10.2f, INK_SOFT), (cw - 32f).toInt(), 2.5f)
                    if (y + oLay.height + 8f > h - 48f) newPage()
                    c.drawRoundRect(RectF(m + 6f, y + 1f, m + 17f, y + 12f), 2.5f, 2.5f, strokePaint(MUTED, 1f))
                    c.save(); c.translate(m + 25f, y); oLay.draw(c); c.restore()
                    y += oLay.height + 7f
                }
                y += 12f
            }

            // Answer Key Page
            newPage("Corrigé & Explications")
            val keyTitle = makeLayout("Corrigé détaillé", textPaint(18f, PRIMARY, bold = true), cw.toInt(), 4f)
            c.save(); c.translate(m, y); keyTitle.draw(c); c.restore()
            y += keyTitle.height + 14f

            for (i in 0 until qs.length()) {
                val q = qs.optJSONObject(i) ?: continue
                val opts = q.optJSONArray("options") ?: JSONArray()
                val ansIdx = q.optInt("answer_index", 0).coerceIn(0, max(0, opts.length() - 1))
                val letter = letters.getOrElse(ansIdx) { "${ansIdx + 1}" }
                val ansText = opts.optString(ansIdx)
                val exp = q.optString("explanation").trim()
                val headLay = makeLayout("Q${i + 1} · Réponse $letter — $ansText", textPaint(10.5f, SUCCESS, bold = true), (cw - 24f).toInt(), 2.5f)
                val expLay = if (exp.isNotEmpty()) makeLayout(exp, textPaint(9.5f, INK_SOFT), (cw - 24f).toInt(), 2.5f) else null
                val boxH = headLay.height + (expLay?.height?.plus(6f) ?: 0f) + 16f
                if (y + boxH > h - 48f) newPage("Corrigé & Explications")
                c.drawRoundRect(RectF(m, y, w - m, y + boxH), 8f, 8f, fillPaint(SUCCESS_TINT))
                c.drawRoundRect(RectF(m, y, m + 4f, y + boxH), 2f, 2f, fillPaint(SUCCESS))
                c.save(); c.translate(m + 12f, y + 8f); headLay.draw(c); c.restore()
                if (expLay != null) {
                    c.save(); c.translate(m + 12f, y + 8f + headLay.height + 5f); expLay.draw(c); c.restore()
                }
                y += boxH + 8f
            }

            drawFooter(c, w, h, title, pNum)
            doc.finishPage(page)
            return saveDoc(doc, cacheDir)
        } finally {
            doc.close()
        }
    }

    // ---- 6. Flashcards -> Printable Cut-Out Grid PDF -----------------------------
    private fun exportFlashcardsPdf(title: String, payload: JSONObject, cacheDir: File): File {
        val cards = payload.optJSONArray("cards") ?: JSONArray()
        val doc = PdfDocument()
        try {
            val w = PORTRAIT_W; val h = PORTRAIT_H
            val m = 34f; val gapX = 12f; val gapY = 12f
            val cardW = (w - 2 * m - gapX) / 2f
            val cardH = 160f
            val perPage = 4 // 4 pairs (Q left, A right) per page
            val totalPages = max(1, ceil(cards.length().toDouble() / perPage).toInt())

            for (pi in 0 until totalPages) {
                val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pi + 1).create())
                val c = page.canvas
                drawHeaderBar(c, w, title, "Fiches de révision · découpe", pi + 1)
                var y = 52f
                if (pi == 0) {
                    c.drawText(title.take(64), m, y + 10f, textPaint(15f, INK, bold = true))
                    y += 26f
                }
                val start = pi * perPage
                val end = min(cards.length(), start + perPage)
                for (idx in start until end) {
                    val card = cards.optJSONObject(idx) ?: continue
                    val qRect = RectF(m, y, m + cardW, y + cardH)
                    val aRect = RectF(m + cardW + gapX, y, w - m, y + cardH)
                    // Front (Question)
                    c.drawRoundRect(qRect, 12f, 12f, fillPaint(PRIMARY_TINT))
                    c.drawRoundRect(qRect, 12f, 12f, strokePaint(PRIMARY, 1f, dashed = true))
                    c.drawText("FICHE #${idx + 1} · QUESTION", qRect.left + 12f, qRect.top + 20f, textPaint(7.8f, PRIMARY, bold = true))
                    val qLay = makeLayout(card.optString("front"), textPaint(11f, INK, bold = true), (cardW - 24f).toInt(), 3f)
                    val qy = qRect.top + 32f + max(0f, (cardH - 44f - qLay.height) / 2f)
                    c.save(); c.translate(qRect.left + 12f, qy); c.clipRect(0f, 0f, cardW - 24f, cardH - 42f); qLay.draw(c); c.restore()
                    // Back (Answer)
                    c.drawRoundRect(aRect, 12f, 12f, fillPaint(Color.WHITE))
                    c.drawRoundRect(aRect, 12f, 12f, strokePaint(SUCCESS, 1f, dashed = true))
                    c.drawText("RÉPONSE", aRect.left + 12f, aRect.top + 20f, textPaint(7.8f, SUCCESS, bold = true))
                    val aLay = makeLayout(card.optString("back"), textPaint(10f, INK_SOFT), (cardW - 24f).toInt(), 2.8f)
                    val ay = aRect.top + 32f + max(0f, (cardH - 44f - aLay.height) / 2f)
                    c.save(); c.translate(aRect.left + 12f, ay); c.clipRect(0f, 0f, cardW - 24f, cardH - 42f); aLay.draw(c); c.restore()
                    y += cardH + gapY
                }
                drawFooter(c, w, h, title, pi + 1, totalPages)
                doc.finishPage(page)
            }
            return saveDoc(doc, cacheDir)
        } finally {
            doc.close()
        }
    }

    // ---- 7. Mindmap -> Vector Tree PDF (Landscape) -------------------------------
    private fun exportMindMapPdf(title: String, payload: JSONObject, cacheDir: File): File {
        val rootObj = payload.optJSONObject("root") ?: payload
        val rootLabel = rootObj.optString("label").ifBlank { title }
        val branches = rootObj.optJSONArray("children") ?: JSONArray()
        val doc = PdfDocument()
        try {
            val w = LANDSCAPE_W; val h = LANDSCAPE_H
            val page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, 1).create())
            val c = page.canvas
            drawHeaderBar(c, w, title, "Arbre de liaison", 1)

            // Center root node
            val cx = w / 2f; val cy = h / 2f + 10f
            val leftBranches = mutableListOf<Pair<Int, JSONObject>>()
            val rightBranches = mutableListOf<Pair<Int, JSONObject>>()
            for (i in 0 until branches.length()) {
                val b = branches.optJSONObject(i) ?: continue
                if (i % 2 == 0) rightBranches.add(i to b) else leftBranches.add(i to b)
            }

            fun drawSide(list: List<Pair<Int, JSONObject>>, isRight: Boolean) {
                if (list.isEmpty()) return
                val topY = 74f; val botY = h - 54f
                val step = (botY - topY) / list.size
                val bxCenter = if (isRight) cx + 195f else cx - 195f
                val bw = 148f
                val lx = if (isRight) bxCenter + bw / 2f + 22f else 32f
                val lw = if (isRight) (w - 32f) - lx else (bxCenter - bw / 2f - 22f) - 32f

                list.forEachIndexed { idx, (origIdx, b) ->
                    val color = BRANCH_COLORS[origIdx % BRANCH_COLORS.size]
                    val by = topY + step * (idx + 0.5f)
                    val startX = if (isRight) cx + 74f else cx - 74f
                    val endX = if (isRight) bxCenter - bw / 2f else bxCenter + bw / 2f
                    val curve = Path().apply {
                        moveTo(startX, cy)
                        cubicTo((startX + endX) / 2f, cy, (startX + endX) / 2f, by, endX, by)
                    }
                    c.drawPath(curve, strokePaint(color, 2.2f))

                    val bLay = makeLayout(b.optString("label", "Branche"), textPaint(9.5f, Color.WHITE, bold = true), (bw - 16f).toInt(), 1.5f)
                    val bh = max(30f, min(58f, bLay.height + 14f))
                    val bRect = RectF(bxCenter - bw / 2f, by - bh / 2f, bxCenter + bw / 2f, by + bh / 2f)
                    c.drawRoundRect(bRect, 9f, 9f, fillPaint(color))
                    c.save(); c.translate(bRect.left + 8f, bRect.centerY() - bLay.height / 2f); c.clipRect(0f, 0f, bw - 16f, bh - 8f); bLay.draw(c); c.restore()

                    val kids = b.optJSONArray("children") ?: JSONArray()
                    val kCount = min(4, kids.length())
                    if (kCount > 0 && lw > 48f) {
                        val span = min(step - 8f, kCount * 24f)
                        val kStart = by - span / 2f
                        val kStep = span / kCount
                        for (ki in 0 until kCount) {
                            val kObj = kids.optJSONObject(ki)
                            val kLabel = kObj?.optString("label") ?: kids.optString(ki)
                            if (kLabel.isBlank()) continue
                            val ky = kStart + kStep * (ki + 0.5f)
                            val kx0 = if (isRight) bRect.right else bRect.left
                            val kx1 = if (isRight) lx else lx + lw
                            val kp = Path().apply {
                                moveTo(kx0, by)
                                cubicTo((kx0 + kx1) / 2f, by, (kx0 + kx1) / 2f, ky, kx1, ky)
                            }
                            c.drawPath(kp, strokePaint(Color.argb(140, Color.red(color), Color.green(color), Color.blue(color)), 1.2f))
                            val kLay = makeLayout(kLabel.take(44), textPaint(7.6f, INK_SOFT), (lw - 10f).toInt(), 1f)
                            val kh = max(16f, min(22f, kLay.height + 6f))
                            val kRect = RectF(lx, ky - kh / 2f, lx + lw, ky + kh / 2f)
                            c.drawRoundRect(kRect, 5f, 5f, fillPaint(SURFACE))
                            c.drawRoundRect(kRect, 5f, 5f, strokePaint(Color.argb(80, Color.red(color), Color.green(color), Color.blue(color)), 0.8f))
                            c.save(); c.translate(kRect.left + 5f, kRect.centerY() - kLay.height / 2f); c.clipRect(0f, 0f, lw - 10f, kh - 2f); kLay.draw(c); c.restore()
                        }
                    }
                }
            }

            drawSide(rightBranches, true)
            drawSide(leftBranches, false)

            // Draw root node on top
            val rLay = makeLayout(rootLabel.take(48), textPaint(11.5f, Color.WHITE, bold = true), 132, 2f)
            val rw = 152f; val rh = max(56f, rLay.height + 24f)
            val rRect = RectF(cx - rw / 2f, cy - rh / 2f, cx + rw / 2f, cy + rh / 2f)
            c.drawRoundRect(rRect, 16f, 16f, fillPaint(INK))
            c.drawRoundRect(rRect, 16f, 16f, strokePaint(PRIMARY, 2.5f))
            c.save(); c.translate(rRect.left + 10f, rRect.centerY() - rLay.height / 2f); rLay.draw(c); c.restore()

            drawFooter(c, w, h, title, 1, 1)
            doc.finishPage(page)
            return saveDoc(doc, cacheDir)
        } finally {
            doc.close()
        }
    }

    // ---- 8. Study Guide -> Rich Markdown PDF -------------------------------------
    private fun exportStudyGuidePdf(title: String, payload: JSONObject, cacheDir: File): File {
        val md = payload.optString("markdown").ifBlank { "# $title\n\n" }
        val doc = PdfDocument()
        try {
            val w = PORTRAIT_W; val h = PORTRAIT_H
            val m = 44f; val cw = (w - 2 * m).toInt()
            var pNum = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pNum).create())
            var c = page.canvas
            drawHeaderBar(c, w, title, "Guide & Rapport", pNum)
            var y = 52f

            fun newPage() {
                drawFooter(c, w, h, title, pNum)
                doc.finishPage(page)
                pNum++
                page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pNum).create())
                c = page.canvas
                drawHeaderBar(c, w, title, "Guide & Rapport", pNum)
                y = 58f
            }

            fun styledInline(raw: String): CharSequence {
                val clean = raw.replace(Regex("`([^`]+)`"), "$1")
                val ssb = SpannableStringBuilder()
                val pat = Regex("\\*\\*(.+?)\\*\\*")
                var last = 0
                for (mt in pat.findAll(clean)) {
                    ssb.append(clean.substring(last, mt.range.first))
                    val start = ssb.length
                    ssb.append(mt.groupValues[1])
                    ssb.setSpan(StyleSpan(Typeface.BOLD), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    last = mt.range.last + 1
                }
                ssb.append(clean.substring(last))
                return ssb
            }

            val h1P = textPaint(19f, INK, bold = true)
            val h2P = textPaint(13.5f, PRIMARY, bold = true)
            val h3P = textPaint(11.5f, INK, bold = true)
            val bP = textPaint(10.3f, INK_SOFT)

            for (rawLine in md.lines()) {
                val line = rawLine.trimEnd()
                if (line.isBlank()) { y += 6f; continue }
                if (line == "---" || line == "***") {
                    if (y + 12f > h - 46f) newPage()
                    c.drawLine(m, y + 4f, w - m, y + 4f, strokePaint(LINE, 1f))
                    y += 12f
                    continue
                }
                when {
                    line.startsWith("# ") -> {
                        val lay = makeLayout(line.removePrefix("# ").trim(), h1P, cw, 4f)
                        if (y + lay.height + 16f > h - 46f) newPage()
                        y += 6f; c.save(); c.translate(m, y); lay.draw(c); c.restore()
                        y += lay.height + 10f
                    }
                    line.startsWith("## ") -> {
                        val lay = makeLayout(line.removePrefix("## ").trim(), h2P, cw, 3f)
                        if (y + lay.height + 18f > h - 46f) newPage()
                        y += 10f; c.save(); c.translate(m, y); lay.draw(c); c.restore()
                        c.drawLine(m, y + lay.height + 3f, w - m, y + lay.height + 3f, strokePaint(PRIMARY_TINT, 1.8f))
                        y += lay.height + 10f
                    }
                    line.startsWith("### ") -> {
                        val lay = makeLayout(line.removePrefix("### ").trim(), h3P, cw, 3f)
                        if (y + lay.height + 12f > h - 46f) newPage()
                        y += 6f; c.save(); c.translate(m, y); lay.draw(c); c.restore()
                        y += lay.height + 6f
                    }
                    line.startsWith("> ") -> {
                        val lay = makeLayout(styledInline(line.removePrefix("> ").trim()), bP, cw - 22, 3f)
                        val bh = lay.height + 12f
                        if (y + bh + 6f > h - 46f) newPage()
                        c.drawRoundRect(RectF(m, y, w - m, y + bh), 6f, 6f, fillPaint(SURFACE))
                        c.drawRoundRect(RectF(m, y, m + 3.5f, y + bh), 2f, 2f, fillPaint(PRIMARY))
                        c.save(); c.translate(m + 12f, y + 6f); lay.draw(c); c.restore()
                        y += bh + 6f
                    }
                    Regex("^[-*•]\\s+").containsMatchIn(line) -> {
                        val content = line.replaceFirst(Regex("^[-*•]\\s+"), "")
                        val lay = makeLayout(styledInline(content), bP, cw - 18, 3f)
                        if (y + lay.height + 6f > h - 46f) newPage()
                        c.drawCircle(m + 6f, y + 7f, 2.4f, fillPaint(PRIMARY))
                        c.save(); c.translate(m + 15f, y); lay.draw(c); c.restore()
                        y += lay.height + 5f
                    }
                    else -> {
                        val lay = makeLayout(styledInline(line), bP, cw, 3.2f)
                        if (y + lay.height + 6f > h - 46f) newPage()
                        c.save(); c.translate(m, y); lay.draw(c); c.restore()
                        y += lay.height + 5f
                    }
                }
            }
            drawFooter(c, w, h, title, pNum)
            doc.finishPage(page)
            return saveDoc(doc, cacheDir)
        } finally {
            doc.close()
        }
    }

    private fun exportGenericPdf(title: String, payload: JSONObject, cacheDir: File): File {
        val wrapped = JSONObject().put("markdown", "# $title\n\n${payload.toString(2).take(12000)}")
        return exportStudyGuidePdf(title, wrapped, cacheDir)
    }
}

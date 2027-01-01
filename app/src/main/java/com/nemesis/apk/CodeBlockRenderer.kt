package com.nemesis.apk

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.noties.markwon.Markwon
import java.util.regex.Pattern

/**
 * Rich assistant message renderer supporting:
 * - Fenced code blocks with language header, horizontal scroll, and dedicated 48dp Copy button + haptic feedback
 * - Lightweight syntax highlighting (adapted to light & dark themes)
 * - Colored unified diff cards (+ green, - red, @@ blue)
 * - Readable inline LaTeX-to-Unicode polish for prose segments
 */
internal object CodeBlockRenderer {
    private sealed class Segment {
        data class Prose(val text: String) : Segment()
        data class Code(val lang: String, val content: String) : Segment()
    }

    private val FENCE_RE = Pattern.compile("(?m)^```([A-Za-z0-9_+#.\\-]{0,24})[ \\t]*\\r?\\n([\\s\\S]*?)\\r?\\n?```[ \\t]*$")

    private val COMMENT_LINE_RE = Pattern.compile("(?m)(^\\s*(?://|#|--).*$)|(/\\*[\\s\\S]*?\\*/)")
    private val STRING_RE = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'")
    private val NUMBER_RE = Pattern.compile("\\b(?:0x[0-9A-Fa-f]+|\\d+(?:\\.\\d+)?)\\b")
    private val KEYWORD_RE = Pattern.compile(
        "\\b(?:fun|val|var|class|object|interface|data|sealed|enum|override|private|public|internal|protected|suspend|return|if|else|when|for|while|do|try|catch|finally|throw|import|package|def|async|await|from|as|with|yield|lambda|None|True|False|null|true|false|function|const|let|export|default|switch|case|break|continue|new|this|super|struct|impl|fn|mut|pub|use|match|SELECT|FROM|WHERE|INSERT|UPDATE|DELETE|CREATE|TABLE|JOIN|ORDER|BY|GROUP|LIMIT|AND|OR|NOT)\\b"
    )
    private val ANNOTATION_RE = Pattern.compile("@[A-Za-z_][A-Za-z0-9_]*")

    private val LATEX_REPLACEMENTS = listOf(
        "\\leq" to "≤", "\\le" to "≤", "\\geq" to "≥", "\\ge" to "≥",
        "\\neq" to "≠", "\\ne" to "≠", "\\approx" to "≈", "\\equiv" to "≡",
        "\\pm" to "±", "\\times" to "×", "\\cdot" to "·", "\\div" to "÷",
        "\\infty" to "∞", "\\rightarrow" to "→", "\\to" to "→", "\\leftarrow" to "←",
        "\\Rightarrow" to "⇒", "\\Leftrightarrow" to "⇔", "\\sum" to "∑",
        "\\prod" to "∏", "\\int" to "∫", "\\partial" to "∂", "\\in" to "∈",
        "\\notin" to "∉", "\\subset" to "⊂", "\\cup" to "∪", "\\cap" to "∩",
        "\\forall" to "∀", "\\exists" to "∃", "\\alpha" to "α", "\\beta" to "β",
        "\\gamma" to "γ", "\\delta" to "δ", "\\epsilon" to "ε", "\\theta" to "θ",
        "\\lambda" to "λ", "\\mu" to "μ", "\\pi" to "π", "\\sigma" to "σ",
        "\\phi" to "φ", "\\omega" to "ω", "\\Delta" to "Δ", "\\Omega" to "Ω",
        "\\Sigma" to "Σ", "\\Pi" to "Π", "\\degree" to "°"
    )
    private val FRAC_RE = Pattern.compile("\\\\frac\\{([^{}]+)\\}\\{([^{}]+)\\}")
    private val SQRT_RE = Pattern.compile("\\\\sqrt\\{([^{}]+)\\}")
    private val INLINE_MATH_RE = Pattern.compile("\\$([^$\\n]{1,120})\\$")
    private val BLOCK_MATH_RE = Pattern.compile("\\$\\$([\\s\\S]{1,400}?)\\$\\$")

    fun hasRichBlocks(text: String): Boolean =
        text.contains("```") || text.contains("\\frac") || text.contains("\\sqrt") || text.contains("$$")

    fun render(
        ctx: Context,
        container: LinearLayout,
        text: String,
        markdown: Markwon?,
        textSizeSp: Float,
        textColor: Int,
        typeface: Typeface,
        lineSpacingExtraPx: Float
    ) {
        val ui = StudioDesign
        fun dp(n: Int) = ui.dp(ctx, n)
        val segments = splitSegments(text)
        segments.forEachIndexed { idx, seg ->
            if (idx > 0) container.addView(View(ctx), LinearLayout.LayoutParams(1, dp(8)))
            when (seg) {
                is Segment.Prose -> {
                    val trimmed = seg.text.trim()
                    if (trimmed.isEmpty()) return@forEachIndexed
                    val polished = polishLatex(trimmed)
                    val tv = TextView(ctx).apply {
                        textSize = textSizeSp
                        setTextColor(textColor)
                        this.typeface = typeface
                        setTextIsSelectable(true)
                        setLineSpacing(lineSpacingExtraPx, 1.04f)
                    }
                    if (markdown != null) {
                        try { markdown.setMarkdown(tv, polished) } catch (_: Throwable) { tv.text = polished }
                    } else {
                        tv.text = polished
                    }
                    container.addView(tv, LinearLayout.LayoutParams(-1, -2))
                }
                is Segment.Code -> {
                    container.addView(buildCodeCard(ctx, seg.lang, seg.content), LinearLayout.LayoutParams(-1, -2))
                }
            }
        }
    }

    private fun splitSegments(text: String): List<Segment> {
        val out = mutableListOf<Segment>()
        val m = FENCE_RE.matcher(text)
        var cursor = 0
        while (m.find()) {
            if (m.start() > cursor) {
                out.add(Segment.Prose(text.substring(cursor, m.start())))
            }
            val lang = m.group(1)?.trim().orEmpty()
            val body = m.group(2).orEmpty().trimEnd('\r', '\n')
            out.add(Segment.Code(lang, body))
            cursor = m.end()
        }
        if (cursor < text.length) {
            out.add(Segment.Prose(text.substring(cursor)))
        }
        return if (out.isEmpty()) listOf(Segment.Prose(text)) else out
    }

    private fun polishLatex(raw: String): String {
        if (!raw.contains('\\') && !raw.contains('$')) return raw
        var s = raw
        val bm = BLOCK_MATH_RE.matcher(s)
        val sb = StringBuffer()
        while (bm.find()) {
            val expr = convertLatexExpr(bm.group(1).orEmpty().trim())
            bm.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement("\n`$expr`\n"))
        }
        bm.appendTail(sb)
        s = sb.toString()

        val im = INLINE_MATH_RE.matcher(s)
        val sb2 = StringBuffer()
        while (im.find()) {
            val inner = im.group(1).orEmpty()
            if (inner.contains('\\') || inner.contains('^') || inner.contains('_') || inner.any { it in "=+-×÷∑∫" }) {
                im.appendReplacement(sb2, java.util.regex.Matcher.quoteReplacement("`${convertLatexExpr(inner)}`"))
            } else {
                im.appendReplacement(sb2, java.util.regex.Matcher.quoteReplacement(im.group(0).orEmpty()))
            }
        }
        im.appendTail(sb2)
        return sb2.toString()
    }

    private fun convertLatexExpr(expr: String): String {
        var e = expr
        var changed = true
        var guard = 0
        while (changed && guard < 4) {
            guard++
            val before = e
            e = FRAC_RE.matcher(e).replaceAll("($1)/($2)")
            e = SQRT_RE.matcher(e).replaceAll("√($1)")
            changed = e != before
        }
        for ((k, v) in LATEX_REPLACEMENTS) {
            e = e.replace(k, v)
        }
        return e.replace("{", "").replace("}", "").replace("\\", "")
    }

    private fun isUnifiedDiff(lang: String, content: String): Boolean {
        if (lang.equals("diff", true) || lang.equals("patch", true)) return true
        var plus = 0
        var minus = 0
        var hunk = false
        content.lineSequence().take(60).forEach { line ->
            when {
                line.startsWith("@@ ") -> hunk = true
                line.startsWith("+") && !line.startsWith("+++") -> plus++
                line.startsWith("-") && !line.startsWith("---") -> minus++
            }
        }
        return hunk && (plus > 0 || minus > 0)
    }

    private fun buildCodeCard(ctx: Context, rawLang: String, content: String): View {
        val ui = StudioDesign
        fun dp(n: Int) = ui.dp(ctx, n)
        val isDiff = isUnifiedDiff(rawLang, content)
        val langLabel = when {
            isDiff -> "DIFF"
            rawLang.isNotBlank() -> rawLang.uppercase()
            else -> "CODE"
        }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.rounded(ctx, ui.codeBg, 14, ui.edge)
            clipToOutline = true
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(if (ui.isDark) 0xFF132234.toInt() else 0xFFDCEBF8.toInt())
            setPadding(dp(12), 0, dp(4), 0)
        }
        val langView = TextView(ctx).apply {
            text = langLabel
            textSize = 11f
            typeface = ui.medium
            letterSpacing = 0.08f
            setTextColor(if (isDiff) ui.clay else ui.muted)
        }
        header.addView(langView, LinearLayout.LayoutParams(0, -2, 1f))

        val copyLabel = TextView(ctx).apply {
            text = "Copier"
            textSize = 11.5f
            typeface = ui.medium
            setTextColor(ui.clay)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        val copyBtn = FrameLayout(ctx).apply {
            isClickable = true
            isFocusable = true
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = "Copier le bloc $langLabel"
            background = ui.ripple(ctx, Color.TRANSPARENT, 10)
            addView(copyLabel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Code $langLabel", content))
                copyLabel.text = "Copié ✓"
                copyLabel.setTextColor(ui.success)
                Toast.makeText(ctx, "Bloc $langLabel copié", Toast.LENGTH_SHORT).show()
                v.postDelayed({
                    copyLabel.text = "Copier"
                    copyLabel.setTextColor(ui.clay)
                }, 1500L)
            }
        }
        header.addView(copyBtn, LinearLayout.LayoutParams(-2, dp(48)))
        card.addView(header, LinearLayout.LayoutParams(-1, dp(44)))

        val codeView = TextView(ctx).apply {
            textSize = 12.6f
            typeface = ui.mono
            setTextColor(ui.ink)
            setTextIsSelectable(true)
            setLineSpacing(dp(3).toFloat(), 1.05f)
            setPadding(dp(12), dp(10), dp(14), dp(12))
            text = if (isDiff) highlightDiff(content, ui.isDark) else highlightSyntax(content, ui.isDark)
        }
        val scroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(codeView, FrameLayout.LayoutParams(-2, -2))
        }
        card.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        return card
    }

    private fun highlightDiff(content: String, dark: Boolean): CharSequence {
        val sb = SpannableStringBuilder()
        val addBg = if (dark) 0xFF123526.toInt() else 0xFFE3F5EB.toInt()
        val addFg = if (dark) 0xFF7BE6B3.toInt() else 0xFF14633E.toInt()
        val delBg = if (dark) 0xFF3E1C24.toInt() else 0xFFFCE8EC.toInt()
        val delFg = if (dark) 0xFFFF8F9B.toInt() else 0xFF9F1D32.toInt()
        val hunkFg = if (dark) 0xFF6BCBFF.toInt() else 0xFF1267B3.toInt()
        val metaFg = if (dark) 0xFF8AA4BC.toInt() else 0xFF5D768E.toInt()

        val lines = content.split('\n')
        lines.forEachIndexed { idx, line ->
            val start = sb.length
            sb.append(line)
            val end = sb.length
            when {
                line.startsWith("@@") -> {
                    sb.setSpan(ForegroundColorSpan(hunkFg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                line.startsWith("+++") || line.startsWith("---") || line.startsWith("diff ") || line.startsWith("index ") -> {
                    sb.setSpan(ForegroundColorSpan(metaFg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                line.startsWith("+") -> {
                    sb.setSpan(BackgroundColorSpan(addBg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(addFg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                line.startsWith("-") -> {
                    sb.setSpan(BackgroundColorSpan(delBg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(delFg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            if (idx < lines.lastIndex) sb.append('\n')
        }
        return sb
    }

    private fun highlightSyntax(content: String, dark: Boolean): CharSequence {
        val sb = SpannableStringBuilder(content)
        // Skip regex highlighting on huge code blocks to keep mobile scrolling silky smooth.
        if (content.length > 18_000) return sb
        val kwColor = if (dark) 0xFF6BCBFF.toInt() else 0xFF1465B8.toInt()
        val strColor = if (dark) 0xFF81E2B2.toInt() else 0xFF1A7A50.toInt()
        val cmtColor = if (dark) 0xFF718EA8.toInt() else 0xFF6D8398.toInt()
        val numColor = if (dark) 0xFFF2BE6B.toInt() else 0xFF9B5A00.toInt()
        val annColor = if (dark) 0xFFD2A4FF.toInt() else 0xFF6B3FA0.toInt()

        fun apply(pattern: Pattern, color: Int, bold: Boolean = false) {
            val m = pattern.matcher(content)
            while (m.find()) {
                sb.setSpan(ForegroundColorSpan(color), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (bold) sb.setSpan(StyleSpan(Typeface.BOLD), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        apply(KEYWORD_RE, kwColor, bold = true)
        apply(ANNOTATION_RE, annColor)
        apply(NUMBER_RE, numColor)
        apply(STRING_RE, strColor)
        apply(COMMENT_LINE_RE, cmtColor)
        return sb
    }
}

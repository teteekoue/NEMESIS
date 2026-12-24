package com.nemesis.apk

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Crisp, resolution-independent vector brand logos for connectors and inference engines.
 * Rendered on Canvas with rounded square tiles so they stay razor-sharp at every density.
 */
internal class ConnectorLogo(context: Context, private val brandKey: String) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val key = brandKey.lowercase().trim()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val side = min(width, height).toFloat()
        if (side <= 0f) return
        val ox = (width - side) / 2f
        val oy = (height - side) / 2f
        val s = side / 48f

        c.save()
        c.translate(ox, oy)
        c.scale(s, s)

        val border = if (StudioDesign.isDark) 0xFF3E3B33.toInt() else 0xFFE6E3DA.toInt()

        fun bg(fill: Int, stroke: Boolean = false) {
            p.reset()
            p.isAntiAlias = true
            p.style = Paint.Style.FILL
            p.color = fill
            rect.set(0.5f, 0.5f, 47.5f, 47.5f)
            c.drawRoundRect(rect, 12f, 12f, p)
            if (stroke) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.2f
                p.color = border
                c.drawRoundRect(rect, 12f, 12f, p)
            }
        }

        fun fill(color: Int) {
            p.style = Paint.Style.FILL
            p.color = color
        }

        fun stroke(color: Int, w: Float) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = w
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            p.color = color
        }

        when {
            key.contains("github") -> {
                bg(0xFF1B1F24.toInt())
                // Iconic simplified octocat head + ears + shoulders
                fill(Color.WHITE)
                c.drawCircle(24f, 23f, 11.2f, p)
                path.reset()
                path.moveTo(15.5f, 18.5f); path.lineTo(14.8f, 11.2f); path.lineTo(20.6f, 14.5f); path.close()
                c.drawPath(path, p)
                path.reset()
                path.moveTo(32.5f, 18.5f); path.lineTo(33.2f, 11.2f); path.lineTo(27.4f, 14.5f); path.close()
                c.drawPath(path, p)
                // Neck/shoulders + tail cut silhouette
                rect.set(17.5f, 30.5f, 30.5f, 44f)
                c.drawRoundRect(rect, 6f, 6f, p)
                // Inner face oval
                fill(0xFF1B1F24.toInt())
                rect.set(16.6f, 19.8f, 31.4f, 29.8f)
                c.drawRoundRect(rect, 5f, 5f, p)
                // Eyes
                fill(Color.WHITE)
                c.drawCircle(20.7f, 24.7f, 1.85f, p)
                c.drawCircle(27.3f, 24.7f, 1.85f, p)
            }

            key.contains("slack") -> {
                bg(0xFFFFFFFF.toInt(), stroke = true)
                // Classic 4-color Slack pinwheel mark
                val teal = 0xFF36C5F0.toInt()
                val green = 0xFF2EB67D.toInt()
                val red = 0xFFE01E5A.toInt()
                val yellow = 0xFFECB22E.toInt()

                fill(teal)
                rect.set(11f, 18.2f, 22.8f, 23f); c.drawRoundRect(rect, 2.4f, 2.4f, p)
                c.drawCircle(20.4f, 13.5f, 2.4f, p)
                rect.set(18f, 11.1f, 22.8f, 15.9f); c.drawRect(18f, 13.5f, 22.8f, 15.9f, p)

                fill(green)
                rect.set(25f, 11f, 29.8f, 22.8f); c.drawRoundRect(rect, 2.4f, 2.4f, p)
                c.drawCircle(34.5f, 20.4f, 2.4f, p)
                c.drawRect(32.1f, 18f, 34.5f, 22.8f, p)

                fill(yellow)
                rect.set(25.2f, 25f, 37f, 29.8f); c.drawRoundRect(rect, 2.4f, 2.4f, p)
                c.drawCircle(27.6f, 34.5f, 2.4f, p)
                c.drawRect(25.2f, 32.1f, 30f, 34.5f, p)

                fill(red)
                rect.set(18.2f, 25.2f, 23f, 37f); c.drawRoundRect(rect, 2.4f, 2.4f, p)
                c.drawCircle(13.5f, 27.6f, 2.4f, p)
                c.drawRect(13.5f, 25.2f, 15.9f, 30f, p)
            }

            key.contains("notion") -> {
                bg(0xFFFFFFFF.toInt(), stroke = true)
                // Clean monochrome 3D Notion block + serif N
                stroke(0xFF191918.toInt(), 2.2f)
                path.reset()
                path.moveTo(12.5f, 14f); path.lineTo(31.5f, 12f); path.lineTo(36f, 15.6f)
                path.lineTo(36f, 34.5f); path.lineTo(16.2f, 36.4f); path.lineTo(12.5f, 32.8f); path.close()
                c.drawPath(path, p)
                stroke(0xFF191918.toInt(), 1.6f)
                c.drawLine(12.5f, 14f, 16.2f, 17.5f, p)
                c.drawLine(16.2f, 17.5f, 36f, 15.6f, p)
                c.drawLine(16.2f, 17.5f, 16.2f, 36.4f, p)
                fill(0xFF191918.toInt())
                p.typeface = Typeface.create("serif", Typeface.BOLD)
                p.textSize = 18.5f
                p.textAlign = Paint.Align.CENTER
                c.drawText("N", 26.2f, 31.8f, p)
            }

            key.contains("linear") -> {
                bg(0xFF5E6AD2.toInt())
                // Signature diagonal luminous slash emblem inside circle
                stroke(Color.WHITE, 2.6f)
                c.drawCircle(24f, 24f, 12.2f, p)
                stroke(Color.WHITE, 2.7f)
                c.drawLine(13.2f, 25.8f, 22.2f, 34.8f, p)
                c.drawLine(13.6f, 20.4f, 27.6f, 34.4f, p)
                c.drawLine(16.8f, 15.4f, 32.6f, 31.2f, p)
            }

            key.contains("atlassian") -> {
                bg(0xFF0052CC.toInt())
                // Twin blue-white peak emblem
                fill(0x88FFFFFF.toInt())
                path.reset()
                path.moveTo(12f, 34.5f); path.lineTo(20.6f, 20.5f); path.lineTo(24.8f, 28.2f); path.lineTo(21.4f, 34.5f); path.close()
                c.drawPath(path, p)
                fill(Color.WHITE)
                path.reset()
                path.moveTo(23.8f, 11.8f); path.lineTo(36f, 34.5f); path.lineTo(27f, 34.5f); path.lineTo(21.2f, 23f); path.close()
                c.drawPath(path, p)
            }

            key.contains("figma") -> {
                bg(0xFF1E1E1E.toInt())
                val r = 5.4f
                fill(0xFFF24E1E.toInt()); rect.set(13.2f, 8.8f, 24f, 19.6f); c.drawRoundRect(rect, r, r, p)
                fill(0xFFFF7262.toInt()); rect.set(24f, 8.8f, 34.8f, 19.6f); c.drawRoundRect(rect, r, r, p)
                fill(0xFFA259FF.toInt()); rect.set(13.2f, 19.6f, 24f, 30.4f); c.drawRoundRect(rect, r, r, p)
                fill(0xFF1ABCFE.toInt()); c.drawCircle(29.4f, 25f, r, p)
                fill(0xFF0ACF83.toInt())
                path.reset()
                path.addRoundRect(RectF(13.2f, 30.4f, 24f, 41.2f), floatArrayOf(r, r, 0f, 0f, r, r, r, r), Path.Direction.CW)
                c.drawPath(path, p)
            }

            key.contains("sentry") -> {
                bg(0xFF362D59.toInt())
                stroke(Color.WHITE, 2.8f)
                path.reset()
                path.moveTo(13f, 33.5f)
                path.lineTo(22.4f, 14.2f)
                path.quadTo(24f, 11.4f, 25.8f, 14.2f)
                path.lineTo(35.4f, 33.5f)
                path.lineTo(29.5f, 33.5f)
                c.drawPath(path, p)
                c.drawArc(RectF(13.5f, 22.8f, 29.8f, 40f), 270f, 92f, false, p)
                c.drawArc(RectF(13.5f, 28f, 24.8f, 39.2f), 270f, 90f, false, p)
                c.drawLine(13f, 33.5f, 19.5f, 33.5f, p)
            }

            key.contains("calendar") -> {
                bg(0xFFFFFFFF.toInt(), stroke = true)
                fill(0xFF4285F4.toInt()); rect.set(11f, 11f, 37f, 18.5f); c.drawRoundRect(rect, 3f, 3f, p)
                c.drawRect(11f, 15.5f, 37f, 18.5f, p)
                stroke(0xFF34A853.toInt(), 3.2f); c.drawLine(36f, 19f, 36f, 32f, p)
                stroke(0xFFFBBC05.toInt(), 3.2f); c.drawLine(12f, 36f, 31f, 36f, p)
                stroke(0xFFEA4335.toInt(), 3.2f); c.drawLine(31f, 36f, 36f, 31f, p)
                stroke(0xFF4285F4.toInt(), 3.2f); c.drawLine(12f, 19f, 12f, 36f, p)
                fill(0xFF1A73E8.toInt())
                p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
                p.textSize = 13.5f
                p.textAlign = Paint.Align.CENTER
                c.drawText("31", 24f, 31.2f, p)
            }

            key.contains("workspace") || key == "google" -> {
                bg(0xFFFFFFFF.toInt(), stroke = true)
                // Classic 4-color Google G mark
                stroke(0xFF4285F4.toInt(), 4.6f)
                c.drawArc(RectF(12.2f, 12.2f, 35.8f, 35.8f), -35f, 75f, false, p)
                c.drawLine(24f, 24f, 35.5f, 24f, p)
                stroke(0xFFEA4335.toInt(), 4.6f)
                c.drawArc(RectF(12.2f, 12.2f, 35.8f, 35.8f), 220f, 105f, false, p)
                stroke(0xFFFBBC05.toInt(), 4.6f)
                c.drawArc(RectF(12.2f, 12.2f, 35.8f, 35.8f), 140f, 82f, false, p)
                stroke(0xFF34A853.toInt(), 4.6f)
                c.drawArc(RectF(12.2f, 12.2f, 35.8f, 35.8f), 38f, 104f, false, p)
            }

            key.contains("brave") -> {
                bg(0xFFFB542B.toInt())
                // Geometric shield / lion crest
                fill(Color.WHITE)
                path.reset()
                path.moveTo(24f, 10f)
                path.lineTo(35f, 14.2f)
                path.lineTo(33.2f, 29.4f)
                path.lineTo(24f, 37.8f)
                path.lineTo(14.8f, 29.4f)
                path.lineTo(13f, 14.2f)
                path.close()
                c.drawPath(path, p)
                fill(0xFFFB542B.toInt())
                path.reset()
                path.moveTo(24f, 15.2f); path.lineTo(29.2f, 21f); path.lineTo(26.6f, 27.6f)
                path.lineTo(24f, 30.8f); path.lineTo(21.4f, 27.6f); path.lineTo(18.8f, 21f); path.close()
                c.drawPath(path, p)
            }

            key.contains("supabase") -> {
                bg(0xFF1C1C1C.toInt())
                fill(0xFF3ECF8E.toInt())
                path.reset()
                path.moveTo(26.8f, 9.5f); path.lineTo(12.5f, 27.2f); path.lineTo(23.8f, 27.2f)
                path.lineTo(21.2f, 38.5f); path.lineTo(35.5f, 20.8f); path.lineTo(24.2f, 20.8f); path.close()
                c.drawPath(path, p)
            }

            key.contains("stripe") -> {
                bg(0xFF635BFF.toInt())
                fill(Color.WHITE)
                p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
                p.textSize = 27f
                p.textAlign = Paint.Align.CENTER
                c.drawText("S", 24f, 33.4f, p)
            }

            key.contains("zapier") -> {
                bg(0xFFFF4F00.toInt())
                stroke(Color.WHITE, 4.2f)
                for (i in 0 until 8) {
                    val a = i * PI / 4.0
                    c.drawLine(
                        (24 + cos(a) * 5.2).toFloat(), (24 + sin(a) * 5.2).toFloat(),
                        (24 + cos(a) * 13.8).toFloat(), (24 + sin(a) * 13.8).toFloat(), p
                    )
                }
            }

            key.contains("context7") -> {
                bg(0xFF0F766E.toInt())
                stroke(Color.WHITE, 2.8f)
                path.reset()
                path.moveTo(17.5f, 15f); path.lineTo(11f, 24f); path.lineTo(17.5f, 33f)
                c.drawPath(path, p)
                path.reset()
                path.moveTo(30.5f, 15f); path.lineTo(37f, 24f); path.lineTo(30.5f, 33f)
                c.drawPath(path, p)
                fill(0xFF99F6E4.toInt())
                p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
                p.textSize = 18.5f
                p.textAlign = Paint.Align.CENTER
                c.drawText("7", 24f, 30.5f, p)
            }

            key.contains("exa") -> {
                bg(0xFF1E3A8A.toInt())
                stroke(0xFF93C5FD.toInt(), 2.8f)
                c.drawLine(14f, 14f, 34f, 34f, p)
                stroke(Color.WHITE, 3.2f)
                c.drawLine(34f, 14f, 14f, 34f, p)
                fill(Color.WHITE)
                c.drawCircle(24f, 24f, 4.2f, p)
            }

            key.contains("linux") || key.contains("terminal") -> {
                bg(0xFF1F2937.toInt())
                stroke(0xFF34D399.toInt(), 2.8f)
                path.reset()
                path.moveTo(13.5f, 16.5f); path.lineTo(22.5f, 24f); path.lineTo(13.5f, 31.5f)
                c.drawPath(path, p)
                stroke(Color.WHITE, 2.8f)
                c.drawLine(25f, 31.5f, 35f, 31.5f, p)
            }

            key.contains("android") -> {
                bg(0xFF2D6A4F.toInt())
                fill(0xFFD8F3DC.toInt())
                c.drawArc(RectF(12.5f, 16.5f, 35.5f, 38.5f), 180f, 180f, true, p)
                c.drawRect(12.5f, 27.5f, 35.5f, 34.5f, p)
                stroke(0xFFD8F3DC.toInt(), 2.4f)
                c.drawLine(17f, 18f, 14f, 12.2f, p)
                c.drawLine(31f, 18f, 34f, 12.2f, p)
                fill(0xFF2D6A4F.toInt())
                c.drawCircle(19.5f, 23.2f, 1.8f, p)
                c.drawCircle(28.5f, 23.2f, 1.8f, p)
            }

            key.contains("nemapi") -> {
                bg(0xFF2563EB.toInt())
                stroke(Color.WHITE, 2.2f)
                c.drawCircle(24f, 24f, 11.5f, p)
                c.drawOval(18f, 12.5f, 30f, 35.5f, p)
                c.drawLine(12.5f, 24f, 35.5f, 24f, p)
            }

            key.contains("tokenharbor") || key.contains("harbor") -> {
                bg(0xFF1E90E8.toInt())
                // Stylized lighthouse / beacon + harbor waves
                fill(Color.WHITE)
                path.reset()
                path.moveTo(20.5f, 16.5f); path.lineTo(27.5f, 16.5f); path.lineTo(29.8f, 31f); path.lineTo(18.2f, 31f); path.close()
                c.drawPath(path, p)
                c.drawCircle(24f, 13.5f, 3.2f, p)
                stroke(0xFFDFF0FC.toInt(), 2.3f)
                path.reset()
                path.moveTo(11f, 34.5f); path.quadTo(17.5f, 31f, 24f, 34.5f); path.quadTo(30.5f, 38f, 37f, 34.5f)
                c.drawPath(path, p)
                // Beacon rays
                c.drawLine(13.5f, 13.5f, 17.5f, 13.5f, p)
                c.drawLine(30.5f, 13.5f, 34.5f, 13.5f, p)
            }

            else -> {
                bg(StudioDesign.tint, stroke = true)
                val label = brandKey.filter { it.isLetterOrDigit() }.take(2).uppercase().ifBlank { "MC" }
                fill(StudioDesign.clay)
                p.typeface = StudioDesign.medium
                p.textSize = 16.5f
                p.textAlign = Paint.Align.CENTER
                c.drawText(label, 24f, 30f, p)
            }
        }

        c.restore()
    }
}

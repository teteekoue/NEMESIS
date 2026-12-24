package com.nemesis.apk

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Animated vector NEMESIS cybernetic eagle emblem inspired by the user's hexagon eagle logo.
 *
 * - Idle: crisp stylized left-facing eagle head with glowing light-blue eye inside a clean hexagon.
 * - Working (generating / running tools): rotating light-blue orbital energy arc around the hexagon,
 *   pulsing eye core & halo, shimmering circuit nodes, and subtle breathing micro-scale.
 * - Ambient idle (optional, e.g. Home hero): gentle calm eye glow pulse.
 */
internal class NemesisEagleMark(
    context: Context,
    working: Boolean = false,
    private val ambientIdle: Boolean = false,
    private val showHexFrame: Boolean = true
) : View(context) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    private var phase = 0f
    private var animator: ValueAnimator? = null

    var isWorking: Boolean = working
        set(value) {
            if (field == value) return
            field = value
            updateAnimation()
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        stopAnimator()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) updateAnimation() else stopAnimator()
    }

    private fun stopAnimator() {
        animator?.cancel()
        animator = null
    }

    private fun updateAnimation() {
        val shouldRun = isAttachedToWindow && visibility == VISIBLE && (isWorking || ambientIdle)
        if (!shouldRun) {
            stopAnimator()
            phase = 0f
            return
        }
        val targetDuration = if (isWorking) 1900L else 4200L
        if (animator != null && animator?.duration == targetDuration && animator?.isRunning == true) return
        stopAnimator()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = targetDuration
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val side = min(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom).toFloat()
        if (side <= 0f) return

        val cx = paddingLeft + (width - paddingLeft - paddingRight) / 2f
        val cy = paddingTop + (height - paddingTop - paddingBottom) / 2f
        val angleRad = phase * 2.0 * PI
        val pulse = ((sin(angleRad) + 1.0) / 2.0).toFloat()
        val workingBoost = if (isWorking) 1f else 0f

        val dark = StudioDesign.isDark
        val accent = StudioDesign.clay
        val cyanBright = if (dark) 0xFF7BE0FF.toInt() else 0xFF38BDF8.toInt()
        val badgeBg = if (dark) 0xFF0E1B2B.toInt() else 0xFF0F2136.toInt()
        val wingLight = if (dark) 0xFFE6F3FF.toInt() else 0xFFF2F8FD.toInt()
        val wingMid = if (dark) 0xFFA4C6E0.toInt() else 0xFFBDD8EE.toInt()
        val wingShadow = if (dark) 0xFF284664.toInt() else 0xFF2C5075.toInt()
        val strokeHex = Color.argb(
            if (isWorking) 185 else 150,
            Color.red(accent), Color.green(accent), Color.blue(accent)
        )

        c.save()
        c.translate(cx, cy)
        val breathe = if (isWorking) 1f + 0.032f * sin(angleRad).toFloat() else 1f
        c.scale(breathe * side / 64f, breathe * side / 64f)

        // Build clean hexagon path centered at (0, 0).
        fun buildHex(radius: Float): Path {
            path.reset()
            for (i in 0 until 6) {
                val a = (PI / 3.0 * i - PI / 2.0).toFloat()
                val hx = cos(a.toDouble()).toFloat() * radius
                val hy = sin(a.toDouble()).toFloat() * radius
                if (i == 0) path.moveTo(hx, hy) else path.lineTo(hx, hy)
            }
            path.close()
            return path
        }

        if (showHexFrame) {
            // Outer glow ring while generating/working
            if (isWorking || (ambientIdle && pulse > 0.25f)) {
                p.reset()
                p.isAntiAlias = true
                p.style = Paint.Style.FILL
                val haloAlpha = if (isWorking) (38 + 42 * pulse).toInt() else (18 + 20 * pulse).toInt()
                p.shader = RadialGradient(
                    0f, 0f, 31f,
                    Color.argb(haloAlpha, Color.red(cyanBright), Color.green(cyanBright), Color.blue(cyanBright)),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                c.drawCircle(0f, 0f, 31f, p)
                p.shader = null
            }

            // Solid navy hexagon core matching the user's eagle brand aesthetic
            p.reset()
            p.isAntiAlias = true
            p.style = Paint.Style.FILL
            p.color = badgeBg
            c.drawPath(buildHex(27.5f), p)

            // Crisp hexagon border
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2.0f
            p.strokeJoin = Paint.Join.ROUND
            p.color = strokeHex
            c.drawPath(buildHex(27.5f), p)

            // Rotating orbital energy arc when working (like Claude's animated mark)
            if (isWorking) {
                p.style = Paint.Style.STROKE
                p.strokeCap = Paint.Cap.ROUND
                p.strokeWidth = 2.5f
                p.color = cyanBright
                rect.set(-29.5f, -29.5f, 29.5f, 29.5f)
                val startDeg = phase * 360f
                c.drawArc(rect, startDeg, 78f, false, p)
                p.alpha = 150
                c.drawArc(rect, startDeg + 180f, 52f, false, p)
                p.alpha = 255
            }

            // Subtle circuit ticks at the lower side edges
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.15f
            p.strokeCap = Paint.Cap.ROUND
            val nodeAlpha = if (isWorking) (130 + 115 * pulse).toInt() else 120
            p.color = Color.argb(nodeAlpha, Color.red(cyanBright), Color.green(cyanBright), Color.blue(cyanBright))
            c.drawLine(-20.5f, 9f, -15f, 12.2f, p)
            c.drawLine(20.5f, 9f, 15f, 12.2f, p)
            p.style = Paint.Style.FILL
            c.drawCircle(-20.5f, 9f, 1.1f, p)
            c.drawCircle(20.5f, 9f, 1.1f, p)
        }

        // Stylized left-facing cybernetic eagle head silhouette centered in the hexagon
        p.style = Paint.Style.FILL

        // Deep shadow feather backing / neck silhouette
        p.color = wingShadow
        path.reset()
        path.moveTo(-12.2f, -4.5f)
        path.quadTo(-6f, -14.8f, 6.2f, -14.6f)
        path.lineTo(2.8f, -11.4f)
        path.lineTo(13.8f, -11.8f)
        path.lineTo(8.5f, -7.2f)
        path.lineTo(16.8f, -5.6f)
        path.lineTo(11.4f, -0.8f)
        path.lineTo(18.0f, 3.4f)
        path.lineTo(11.6f, 6.8f)
        path.lineTo(14.6f, 13.0f)
        path.quadTo(8.8f, 11.4f, 6.8f, 16.4f)
        path.quadTo(2.5f, 12.6f, -0.6f, 17.6f)
        path.quadTo(-3.4f, 11.8f, -7.8f, 13.8f)
        path.quadTo(-8.2f, 6.4f, -10.8f, 2.0f)
        path.close()
        c.drawPath(path, p)

        // Bright crown & swept mid-feathers
        p.color = wingLight
        path.reset()
        path.moveTo(-10.8f, -5.0f)
        path.quadTo(-4.8f, -13.6f, 6.8f, -13.6f)
        path.lineTo(3.2f, -10.2f)
        path.lineTo(13.0f, -10.5f)
        path.lineTo(7.4f, -6.2f)
        path.lineTo(15.2f, -4.4f)
        path.quadTo(6.2f, -3.2f, 1.5f, 0.2f)
        path.quadTo(-3.5f, -1.5f, -10.8f, -5.0f)
        path.close()
        c.drawPath(path, p)

        // Layered silver-blue steel feathers along the cheek & neck
        p.color = wingMid
        // Upper cheek feather
        path.reset()
        path.moveTo(1.2f, -1.2f)
        path.lineTo(15.8f, 2.0f)
        path.quadTo(8.2f, 3.2f, 1.5f, 1.6f)
        path.close()
        c.drawPath(path, p)
        // Lower cheek sweep
        path.reset()
        path.moveTo(-0.8f, 2.2f)
        path.lineTo(13.0f, 10.6f)
        path.quadTo(6.0f, 8.8f, -1.2f, 5.2f)
        path.close()
        c.drawPath(path, p)
        // Neck plume
        path.reset()
        path.moveTo(-4.2f, 4.0f)
        path.quadTo(-2.6f, 10.2f, 0.4f, 15.2f)
        path.quadTo(-4.8f, 11.4f, -6.8f, 12.2f)
        path.quadTo(-7.0f, 7.6f, -4.2f, 4.0f)
        path.close()
        c.drawPath(path, p)

        // Curved sharp silver beak
        p.color = wingLight
        path.reset()
        path.moveTo(-9.6f, -4.6f)
        path.quadTo(-17.8f, -3.0f, -18.2f, 6.4f)
        path.quadTo(-14.6f, 1.8f, -9.2f, 1.2f)
        path.close()
        c.drawPath(path, p)

        // Subtle beak ridge shading
        p.color = wingMid
        path.reset()
        path.moveTo(-9.6f, -0.5f)
        path.quadTo(-14.2f, -0.3f, -17.4f, 4.8f)
        path.quadTo(-13.8f, 1.2f, -9.2f, 1.2f)
        path.close()
        c.drawPath(path, p)

        // Fierce brow cut
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.45f
        p.strokeCap = Paint.Cap.ROUND
        p.color = badgeBg
        path.reset()
        path.moveTo(-9.8f, -3.8f)
        path.quadTo(-4.4f, -6.6f, 1.8f, -5.0f)
        c.drawPath(path, p)

        // Circuit trace line sweeping from eye backward into feathers
        val traceAlpha = if (isWorking) (160 + 95 * sin(angleRad + 1.2).toFloat()).toInt() else 185
        p.strokeWidth = 1.05f
        p.color = Color.argb(traceAlpha, Color.red(cyanBright), Color.green(cyanBright), Color.blue(cyanBright))
        path.reset()
        path.moveTo(0.8f, -3.2f)
        path.lineTo(5.6f, -3.2f)
        path.lineTo(8.8f, -0.6f)
        c.drawPath(path, p)
        path.reset()
        path.moveTo(-0.4f, -1.2f)
        path.lineTo(4.0f, 1.6f)
        path.lineTo(7.4f, 4.8f)
        c.drawPath(path, p)

        // Glowing light-blue cybernetic eye socket + animated pulse core
        val eyeX = -3.4f
        val eyeY = -2.8f
        p.style = Paint.Style.FILL
        p.color = badgeBg
        c.drawCircle(eyeX, eyeY, 3.6f, p)

        val eyeGlowR = if (isWorking) 5.2f + 1.6f * pulse else 4.2f
        val eyeGlowAlpha = if (isWorking) (95 + 80 * pulse).toInt() else if (ambientIdle) (55 + 45 * pulse).toInt() else 75
        p.shader = RadialGradient(
            eyeX, eyeY, eyeGlowR,
            Color.argb(eyeGlowAlpha, Color.red(cyanBright), Color.green(cyanBright), Color.blue(cyanBright)),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        c.drawCircle(eyeX, eyeY, eyeGlowR, p)
        p.shader = null

        p.color = accent
        c.drawCircle(eyeX, eyeY, 2.3f, p)
        p.color = Color.WHITE
        c.drawCircle(eyeX - 0.5f, eyeY - 0.5f, 0.9f + 0.25f * workingBoost * pulse, p)

        c.restore()
    }
}

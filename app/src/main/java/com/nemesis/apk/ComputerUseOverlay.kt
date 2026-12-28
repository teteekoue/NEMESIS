package com.nemesis.apk

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.chaquo.python.Python
import kotlin.math.abs

/**
 * Messenger-style floating overlay bubble shown ONLY when the agent is actively
 * executing a Computer Use task (android_device) and leaves NEMESIS for another app.
 * Auto-dismisses when the user returns to NEMESIS or taps "Fermer".
 */
object ComputerUseOverlay {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var appInForeground: Boolean = true
    @Volatile private var computerUseActiveForJob: Boolean = false
    @Volatile private var leftAppDuringJob: Boolean = false
    @Volatile private var jobRunning: Boolean = false
    @Volatile private var lastStatusText: String = "Pilotage actif…"
    @Volatile private var lastSuccess: Boolean = true

    private var windowManager: WindowManager? = null
    private var rootView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var expanded: Boolean = false
    private var dotView: View? = null
    private var labelView: TextView? = null
    private var detailView: TextView? = null
    private var statusBadge: TextView? = null
    private var stopButton: TextView? = null
    private var cardContainer: LinearLayout? = null
    private var pulseTick = false
    private val pulseRunnable = object : Runnable {
        override fun run() {
            if (rootView == null || !jobRunning) return
            pulseTick = !pulseTick
            dotView?.alpha = if (pulseTick) 1f else 0.35f
            main.postDelayed(this, 650L)
        }
    }

    fun canDraw(context: Context): Boolean =
        try {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
        } catch (_: Throwable) { false }

    fun openPermissionSettings(context: Context): Boolean {
        return try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic fun markAppForeground(inForeground: Boolean) {
        appInForeground = inForeground
        if (inForeground) {
            main.post { dismissInternal() }
        } else if (computerUseActiveForJob && leftAppDuringJob && jobRunning) {
            val app = appCtxRef ?: return
            main.post { showOrUpdate(app, lastStatusText, running = true, success = true) }
        }
    }

    @Volatile private var appCtxRef: Context? = null

    @JvmStatic fun markComputerUseAction(context: Context, actionLabel: String, leftApp: Boolean) {
        val app = context.applicationContext
        appCtxRef = app
        if (JobRunner.busySession == null) return
        jobRunning = true
        computerUseActiveForJob = true
        if (leftApp) leftAppDuringJob = true
        lastStatusText = actionLabel.take(48)
        lastSuccess = true
        // Show strictly when CU leaves the app (or app is already backgrounded)
        if (leftApp || !appInForeground) {
            main.post { showOrUpdate(app, lastStatusText, running = true, success = true) }
        }
    }

    @JvmStatic fun markJobFinished(context: Context, success: Boolean, errorMessage: String? = null) {
        val shouldShowResult = rootView != null || (computerUseActiveForJob && leftAppDuringJob && !appInForeground)
        jobRunning = false
        lastSuccess = success
        if (shouldShowResult) {
            val text = when {
                success -> "Terminé · Toucher pour revenir"
                !errorMessage.isNullOrBlank() -> "Arrêté : ${errorMessage.take(32)}"
                else -> "Tâche arrêtée"
            }
            lastStatusText = text
            main.post { showOrUpdate(context.applicationContext, text, running = false, success = success) }
        } else {
            computerUseActiveForJob = false
            leftAppDuringJob = false
            main.post { dismissInternal() }
        }
    }

    @JvmStatic fun dismiss() {
        computerUseActiveForJob = false
        leftAppDuringJob = false
        main.post { dismissInternal() }
    }

    private fun dismissInternal() {
        main.removeCallbacks(pulseRunnable)
        val v = rootView
        rootView = null
        expanded = false
        dotView = null
        labelView = null
        detailView = null
        statusBadge = null
        stopButton = null
        cardContainer = null
        if (v != null) {
            try { windowManager?.removeViewImmediate(v) } catch (_: Throwable) {
                try { windowManager?.removeView(v) } catch (_: Throwable) {}
            }
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    private fun rounded(context: Context, fill: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(context, radiusDp).toFloat()
            if (stroke != null) setStroke(maxOf(1, dp(context, 1)), stroke)
        }

    private fun bringAppToFront(context: Context) {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        try { context.startActivity(intent) } catch (_: Throwable) {}
        dismiss()
    }

    private fun showOrUpdate(context: Context, text: String, running: Boolean, success: Boolean) {
        if (!canDraw(context)) return
        val accentBlue = Color.parseColor("#2563EB")
        val okGreen = Color.parseColor("#16A34A")
        val errRed = Color.parseColor("#DC2626")
        val ink = Color.parseColor("#0F172A")
        val muted = Color.parseColor("#475569")
        val edge = Color.parseColor("#CBD5E1")
        val dotColor = when {
            running -> accentBlue
            success -> okGreen
            else -> errRed
        }

        if (rootView != null) {
            labelView?.text = if (running) text else if (success) "Terminé" else "Arrêté"
            detailView?.text = text
            statusBadge?.text = if (running) "EN COURS" else if (success) "TERMINÉ" else "ARRÊTÉ"
            statusBadge?.setTextColor(dotColor)
            dotView?.background = rounded(context, dotColor, 99)
            stopButton?.visibility = if (running) View.VISIBLE else View.GONE
            if (running) {
                main.removeCallbacks(pulseRunnable)
                main.post(pulseRunnable)
            } else {
                main.removeCallbacks(pulseRunnable)
                dotView?.alpha = 1f
            }
            return
        }

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        windowManager = wm
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(context, 12)
            y = dp(context, 140)
        }
        params = lp

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }

        // Compact floating pill (Chat Head)
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 10), dp(context, 8), dp(context, 12), dp(context, 8))
            background = rounded(context, Color.WHITE, 99, edge)
            elevation = dp(context, 8).toFloat()
            minimumHeight = dp(context, 48)
            contentDescription = "Bulle de statut NEMESIS"
        }
        val monogram = FrameLayout(context).apply {
            background = rounded(context, accentBlue, 99)
            addView(TextView(context).apply {
                this.text = "N"
                textSize = 13f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                includeFontPadding = false
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        }
        val dot = View(context).apply { background = rounded(context, dotColor, 99) }
        val pillText = TextView(context).apply {
            this.text = if (running) text else if (success) "Terminé" else "Arrêté"
            textSize = 12.5f
            setTextColor(ink)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(context, 165)
            includeFontPadding = false
        }
        pill.addView(monogram, LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)))
        pill.addView(dot, LinearLayout.LayoutParams(dp(context, 8), dp(context, 8)).apply { marginStart = dp(context, 8); marginEnd = dp(context, 6) })
        pill.addView(pillText)

        // Expanded confirmation panel
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
            background = rounded(context, Color.WHITE, 16, edge)
            elevation = dp(context, 10).toFloat()
            visibility = View.GONE
        }
        val badge = TextView(context).apply {
            this.text = if (running) "EN COURS" else if (success) "TERMINÉ" else "ARRÊTÉ"
            textSize = 10f
            setTextColor(dotColor)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
        }
        val detail = TextView(context).apply {
            this.text = text
            textSize = 13.5f
            setTextColor(ink)
            setPadding(0, dp(context, 4), 0, dp(context, 10))
        }
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val openBtn = TextView(context).apply {
            this.text = "Revenir"
            textSize = 12.5f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(context, 44)
            setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
            background = rounded(context, accentBlue, 10)
            isClickable = true; isFocusable = true
            setOnClickListener { bringAppToFront(context) }
        }
        val stopBtn = TextView(context).apply {
            this.text = "Stop"
            textSize = 12.5f
            setTextColor(errRed)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(context, 44)
            setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
            background = rounded(context, Color.parseColor("#FEE2E2"), 10)
            visibility = if (running) View.VISIBLE else View.GONE
            isClickable = true; isFocusable = true
            setOnClickListener {
                try { Python.getInstance().getModule("mobile_agent").callAttr("cancel") } catch (_: Throwable) {}
                detail.text = "Arrêt demandé…"
            }
        }
        val closeBtn = TextView(context).apply {
            this.text = "Fermer"
            textSize = 12.5f
            setTextColor(muted)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(context, 44)
            setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
            background = rounded(context, Color.parseColor("#F1F5F9"), 10)
            isClickable = true; isFocusable = true
            setOnClickListener { dismiss() }
        }
        btnRow.addView(openBtn)
        btnRow.addView(stopBtn, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(context, 6) })
        btnRow.addView(closeBtn, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(context, 6) })
        card.addView(badge)
        card.addView(detail)
        card.addView(btnRow)

        container.addView(pill)
        container.addView(card, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(context, 8) })

        // Smooth drag + tap toggle
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0f; var startY = 0f
        var initX = 0; var initY = 0
        var dragging = false
        pill.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = ev.rawX; startY = ev.rawY
                    initX = lp.x; initY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (startX - ev.rawX).toInt()
                    val dy = (ev.rawY - startY).toInt()
                    if (abs(dx) > slop || abs(dy) > slop) dragging = true
                    if (dragging) {
                        lp.x = (initX + dx).coerceAtLeast(0)
                        lp.y = (initY + dy).coerceAtLeast(dp(context, 24))
                        try { wm.updateViewLayout(container, lp) } catch (_: Throwable) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        expanded = !expanded
                        card.visibility = if (expanded) View.VISIBLE else View.GONE
                        try { wm.updateViewLayout(container, lp) } catch (_: Throwable) {}
                    }
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(container, lp)
            rootView = container
            dotView = dot
            labelView = pillText
            detailView = detail
            statusBadge = badge
            stopButton = stopBtn
            cardContainer = card
            if (running) {
                main.removeCallbacks(pulseRunnable)
                main.post(pulseRunnable)
            }
        } catch (_: Throwable) {
            dismissInternal()
        }
    }
}

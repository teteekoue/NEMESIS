package com.nemesis.apk

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * NEMESIS airy light-blue & midnight-navy design system with light/dark mode,
 * locally bundled Google Fonts (Newsreader, Inter, JetBrains Mono), and user profile storage.
 */
internal object StudioDesign {
    private const val PREFS = "nemesis_ui_prefs"
    private const val KEY_DARK = "dark_mode"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_SERIF_RESPONSES = "serif_responses"
    private const val KEY_USER_NAME = "profile_name"
    private const val KEY_USER_ROLE = "profile_role"
    private const val KEY_USER_BIO = "profile_bio"
    private const val KEY_USER_STYLE = "profile_style"

    var isDark: Boolean = false
        private set
    var themeMode: String = "light"
        private set
    var serifResponses: Boolean = true
        private set
    var userName: String = ""
        private set
    var userRole: String = ""
        private set
    var userBio: String = ""
        private set
    var responseStyle: String = "balanced"
        private set

    // Dynamic palette tokens resolving to Light (airy sky-mist blue) or Dark (midnight navy + glowing sky-blue).
    val paper: Int get() = if (isDark) 0xFF0D1520.toInt() else 0xFFF4F9FD.toInt()
    val surface: Int get() = if (isDark) 0xFF142131.toInt() else 0xFFFFFFFF.toInt()
    val surfaceWarm: Int get() = if (isDark) 0xFF101B29.toInt() else 0xFFEBF3FA.toInt()
    val rail: Int get() = if (isDark) 0xFF0A111A.toInt() else 0xFFECF4FB.toInt()
    val userBubble: Int get() = if (isDark) 0xFF192B40.toInt() else 0xFFE0EEFA.toInt()
    val ink: Int get() = if (isDark) 0xFFEDF5FC.toInt() else 0xFF0E1B2A.toInt()
    val inkSoft: Int get() = if (isDark) 0xFFC2D6E8.toInt() else 0xFF2C4359.toInt()
    val muted: Int get() = if (isDark) 0xFF82A0BA.toInt() else 0xFF5B738A.toInt()
    val edge: Int get() = if (isDark) 0xFF203349.toInt() else 0xFFD2E2EF.toInt()
    val edgeStrong: Int get() = if (isDark) 0xFF2E4864.toInt() else 0xFFB2CBE0.toInt()
    val clay: Int get() = if (isDark) 0xFF4FC3F7.toInt() else 0xFF1E90E8.toInt()
    val clayPressed: Int get() = if (isDark) 0xFF29B6F6.toInt() else 0xFF1674BE.toInt()
    val tint: Int get() = if (isDark) 0xFF122D45.toInt() else 0xFFDFF0FC.toInt()
    val success: Int get() = if (isDark) 0xFF4DD0A7.toInt() else 0xFF1F7A63.toInt()
    val successTint: Int get() = if (isDark) 0xFF13332C.toInt() else 0xFFE3F5EF.toInt()
    val warning: Int get() = if (isDark) 0xFFF2B85B.toInt() else 0xFFB06D09.toInt()
    val warningTint: Int get() = if (isDark) 0xFF3A2C16.toInt() else 0xFFFEF3E1.toInt()
    val error: Int get() = if (isDark) 0xFFF06A78.toInt() else 0xFFC23B48.toInt()
    val errorTint: Int get() = if (isDark) 0xFF3A1F26.toInt() else 0xFFFCEBED.toInt()
    val codeBg: Int get() = if (isDark) 0xFF0F1A27.toInt() else 0xFFE9F2FA.toInt()
    val rippleColor: Int get() = if (isDark) 0x284FC3F7 else 0x1A1E90E8
    val scrimColor: Int get() = if (isDark) 0x99000000.toInt() else 0x550E1B2A
    val onClay: Int get() = if (isDark) 0xFF071320.toInt() else 0xFFFFFFFF.toInt()

    private var loadedFonts = false
    var display: Typeface = Typeface.create("serif", Typeface.NORMAL)
        private set
    var displayMedium: Typeface = Typeface.create("serif", Typeface.BOLD)
        private set
    var body: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        private set
    var medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        private set
    var mono: Typeface = Typeface.MONOSPACE
        private set

    private fun prefs(context: Context, scope: String = AccountScope.currentScope(context)) =
        context.applicationContext.getSharedPreferences(AccountScope.prefsName(PREFS, scope), Context.MODE_PRIVATE)

    fun init(context: Context) {
        val scope = AccountScope.currentScope(context)
        reloadForScope(context, scope)
        if (!loadedFonts) {
            loadedFonts = true
            val serifBase = try { Typeface.create("serif", Typeface.NORMAL) } catch (_: Throwable) { Typeface.SERIF }
            val sansBase = try { Typeface.create("sans-serif", Typeface.NORMAL) } catch (_: Throwable) { Typeface.SANS_SERIF }
            display = loadFont(context, R.font.newsreader, serifBase)
            displayMedium = try { Typeface.create(display, Typeface.BOLD) } catch (_: Throwable) { Typeface.DEFAULT_BOLD }
            body = loadFont(context, R.font.inter, sansBase)
            medium = try { Typeface.create(body, Typeface.BOLD) } catch (_: Throwable) { Typeface.DEFAULT_BOLD }
            mono = loadFont(context, R.font.jetbrains_mono, Typeface.MONOSPACE)
        }
    }

    fun reloadForScope(context: Context, scope: String) {
        AccountScope.migrateLegacyPrefsOnce(context, PREFS, scope)
        val p = prefs(context, scope)
        val savedMode = p.getString(KEY_THEME_MODE, null)
        themeMode = when (savedMode) {
            "dark", "light", "system" -> savedMode
            else -> if (p.getBoolean(KEY_DARK, isDark)) "dark" else "light"
        }
        isDark = resolveIsDark(context, themeMode)
        serifResponses = p.getBoolean(KEY_SERIF_RESPONSES, true)
        userName = p.getString(KEY_USER_NAME, "")?.trim().orEmpty()
        userRole = p.getString(KEY_USER_ROLE, "")?.trim().orEmpty()
        userBio = p.getString(KEY_USER_BIO, "")?.trim().orEmpty()
        responseStyle = p.getString(KEY_USER_STYLE, "balanced")?.trim().orEmpty().ifBlank { "balanced" }
    }

    private fun resolveIsDark(context: Context, mode: String): Boolean = when (mode) {
        "dark" -> true
        "system" -> (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        else -> false
    }

    private fun loadFont(context: Context, resId: Int, fallback: Typeface): Typeface {
        return try {
            context.resources.getFont(resId)
        } catch (_: Throwable) {
            fallback
        }
    }

    fun setThemeMode(context: Context, mode: String) {
        val clean = if (mode in setOf("light", "dark", "system")) mode else "light"
        themeMode = clean
        isDark = resolveIsDark(context, clean)
        prefs(context).edit()
            .putString(KEY_THEME_MODE, clean)
            .putBoolean(KEY_DARK, isDark)
            .apply()
    }

    fun setDarkMode(context: Context, dark: Boolean) {
        setThemeMode(context, if (dark) "dark" else "light")
    }

    fun setSerifResponses(context: Context, enabled: Boolean) {
        serifResponses = enabled
        prefs(context).edit().putBoolean(KEY_SERIF_RESPONSES, enabled).apply()
    }

    fun saveProfile(context: Context, name: String, role: String, bio: String, style: String) {
        userName = name.trim().take(60)
        userRole = role.trim().take(80)
        userBio = bio.trim().take(2000)
        responseStyle = style.trim().ifBlank { "balanced" }
        prefs(context)
            .edit()
            .putString(KEY_USER_NAME, userName)
            .putString(KEY_USER_ROLE, userRole)
            .putString(KEY_USER_BIO, userBio)
            .putString(KEY_USER_STYLE, responseStyle)
            .apply()
    }

    fun profileInitial(): String {
        val clean = userName.trim()
        return if (clean.isNotEmpty()) clean.first().uppercaseChar().toString() else "N"
    }

    fun styleLabel(key: String = responseStyle): String = when (key) {
        "concise" -> "Concis"
        "detailed" -> "Détaillé"
        "technical" -> "Technique"
        else -> "Équilibré"
    }

    fun buildProfileInstructions(extraInstructions: String = ""): String {
        val parts = mutableListOf<String>()
        if (userName.isNotBlank()) parts.add("Prénom de l’utilisateur : $userName.")
        if (userRole.isNotBlank()) parts.add("Rôle / activité : $userRole.")
        when (responseStyle) {
            "concise" -> parts.add("Style souhaité : réponses courtes, directes et structurées.")
            "detailed" -> parts.add("Style souhaité : explications détaillées et pédagogiques.")
            "technical" -> parts.add("Style souhaité : approche technique précise et approfondie.")
        }
        if (userBio.isNotBlank()) parts.add("À propos de l’utilisateur : $userBio")
        val extra = extraInstructions.trim()
        if (extra.isNotBlank()) parts.add(extra)
        return parts.joinToString("\n").take(3900)
    }

    fun applySystemBars(activity: Activity, statusColor: Int = paper, navColor: Int = surface) {
        try {
            val w = activity.window ?: return
            @Suppress("DEPRECATION")
            w.statusBarColor = statusColor
            @Suppress("DEPRECATION")
            w.navigationBarColor = navColor
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                w.insetsController?.let { c ->
                    val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    if (isDark) c.setSystemBarsAppearance(0, mask)
                    else c.setSystemBarsAppearance(mask, mask)
                }
            } else {
                @Suppress("DEPRECATION")
                val flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                @Suppress("DEPRECATION")
                w.decorView.systemUiVisibility = if (isDark) {
                    w.decorView.systemUiVisibility and flags.inv()
                } else {
                    w.decorView.systemUiVisibility or flags
                }
            }
        } catch (_: Throwable) {
            // Some emulators or window configurations reject early bar appearance calls.
        }
    }

    fun responseTypeface(): Typeface = if (serifResponses) display else body

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun rounded(context: Context, fill: Int, radiusDp: Int = 14, border: Int? = null, strokeDp: Float = 1f): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(context, radiusDp).toFloat()
            if (border != null) setStroke(maxOf(1, (strokeDp * context.resources.displayMetrics.density).toInt()), border)
        }

    fun ripple(context: Context, fill: Int, radiusDp: Int = 14, border: Int? = null): RippleDrawable =
        RippleDrawable(
            ColorStateList.valueOf(rippleColor),
            rounded(context, fill, radiusDp, border),
            rounded(context, Color.WHITE, radiusDp)
        )

    fun badge(context: Context, text: String, textColor: Int, fill: Int, border: Int? = null): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 10.5f
            setTextColor(textColor)
            typeface = medium
            letterSpacing = 0.04f
            includeFontPadding = false
            setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
            background = rounded(context, fill, 99, border)
        }

    fun iconBadge(context: Context, symbol: String, iconColor: Int, fill: Int, sizeDp: Int = 34, iconSizeDp: Int = 18, radiusDp: Int = 10, border: Int? = null): FrameLayout =
        FrameLayout(context).apply {
            background = rounded(context, fill, radiusDp, border)
            addView(StudioGlyph(context, symbol, iconColor), FrameLayout.LayoutParams(dp(context, iconSizeDp), dp(context, iconSizeDp), Gravity.CENTER))
        }

    fun monogramBadge(context: Context, letter: String, textColor: Int, fill: Int, sizeDp: Int = 38, radiusDp: Int = 12): FrameLayout =
        FrameLayout(context).apply {
            background = rounded(context, fill, radiusDp)
            addView(
                TextView(context).apply {
                    text = letter
                    textSize = 15f
                    setTextColor(textColor)
                    typeface = medium
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                },
                FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)
            )
        }

    fun divider(context: Context, horizontalMarginDp: Int = 0): View =
        View(context).apply {
            setBackgroundColor(edge)
            layoutParams = LinearLayout.LayoutParams(-1, maxOf(1, (0.75f * context.resources.displayMetrics.density).toInt())).apply {
                if (horizontalMarginDp > 0) {
                    marginStart = dp(context, horizontalMarginDp)
                    marginEnd = dp(context, horizontalMarginDp)
                }
            }
        }
}

/** Crisp vector symbols on a 24-unit grid with an organic starburst brand mark. */
internal class StudioGlyph(context: Context, private val symbol: String, private val color: Int, private val strokeWidth: Float = 1.75f) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shape = Path()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val side = min(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom).toFloat()
        if (side <= 0f) return
        c.save()
        c.translate(paddingLeft + (width - paddingLeft - paddingRight - side) / 2f, paddingTop + (height - paddingTop - paddingBottom - side) / 2f)
        c.scale(side / 24f, side / 24f)
        p.color = color
        p.strokeWidth = strokeWidth
        p.style = Paint.Style.STROKE

        fun path(vararg pts: Float) {
            shape.reset()
            shape.moveTo(pts[0], pts[1])
            var i = 2
            while (i < pts.size) {
                shape.lineTo(pts[i], pts[i + 1])
                i += 2
            }
            c.drawPath(shape, p)
        }

        fun rect(x: Float, y: Float, w: Float, h: Float, r: Float = 2.5f) {
            c.drawRoundRect(x, y, x + w, y + h, r, r, p)
        }

        when (symbol) {
            "mark", "spark" -> {
                // Organic Claude-inspired 10-ray warm starburst emblem for NEMESIS.
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.15f
                val cx = 12f
                val cy = 12f
                val rays = 10
                for (i in 0 until rays) {
                    val angle = (i * 2.0 * PI / rays) - PI / 2.0 + if (i % 2 == 0) 0.04 else -0.05
                    val outer = if (i % 2 == 0) 9.8f else 7.6f
                    val inner = 1.6f
                    val x1 = (cx + cos(angle) * inner).toFloat()
                    val y1 = (cy + sin(angle) * inner).toFloat()
                    val x2 = (cx + cos(angle) * outer).toFloat()
                    val y2 = (cy + sin(angle) * outer).toFloat()
                    c.drawLine(x1, y1, x2, y2, p)
                }
                p.style = Paint.Style.FILL
                c.drawCircle(cx, cy, 2.1f, p)
            }
            "menu" -> {
                path(4f, 7f, 20f, 7f)
                path(4f, 12f, 16f, 12f)
                path(4f, 17f, 12f, 17f)
            }
            "search" -> {
                c.drawCircle(11f, 11f, 6.5f, p)
                path(16f, 16f, 20.5f, 20.5f)
            }
            "new", "edit" -> {
                path(13f, 4.5f, 6.5f, 4.5f, 4.5f, 6.5f, 4.5f, 17.5f, 6.5f, 19.5f, 17.5f, 19.5f, 19.5f, 17.5f, 19.5f, 11f)
                path(10.5f, 13.5f, 11.2f, 10.2f, 18.4f, 3.2f, 20.8f, 5.6f, 13.6f, 12.8f, 10.5f, 13.5f)
            }
            "agent", "chat" -> {
                rect(3.5f, 4.5f, 17f, 12.5f, 4f)
                path(7.5f, 17f, 6.5f, 20.5f, 11f, 17f)
                path(8f, 9.5f, 16f, 9.5f)
                path(8f, 13f, 13f, 13f)
            }
            "projects" -> {
                rect(3.5f, 3.5f, 7.2f, 7.2f, 2f)
                rect(13.3f, 3.5f, 7.2f, 7.2f, 2f)
                rect(3.5f, 13.3f, 7.2f, 7.2f, 2f)
                rect(13.3f, 13.3f, 7.2f, 7.2f, 2f)
            }
            "code" -> {
                path(8f, 7f, 3f, 12f, 8f, 17f)
                path(16f, 7f, 21f, 12f, 16f, 17f)
                path(13.5f, 5f, 10.5f, 19f)
            }
            "terminal" -> {
                rect(3f, 4.5f, 18f, 15f, 3f)
                path(7f, 9.5f, 10f, 12f, 7f, 14.5f)
                path(12f, 14.5f, 16.5f, 14.5f)
            }
            "files", "folder" -> {
                path(3.5f, 8.5f, 3.5f, 5.5f, 9.5f, 5.5f, 12f, 8f, 20.5f, 8f, 20.5f, 18f, 19f, 19.5f, 5f, 19.5f, 3.5f, 18f, 3.5f, 8.5f)
            }
            "file" -> {
                path(6f, 3f, 14f, 3f, 18.5f, 7.5f, 18.5f, 21f, 6f, 21f, 6f, 3f)
                path(14f, 3f, 14f, 7.5f, 18.5f, 7.5f)
                path(9f, 12.5f, 15.5f, 12.5f)
                path(9f, 16f, 13.5f, 16f)
            }
            "close" -> {
                path(6.5f, 6.5f, 17.5f, 17.5f)
                path(17.5f, 6.5f, 6.5f, 17.5f)
            }
            "plus" -> {
                path(5.5f, 12f, 18.5f, 12f)
                path(12f, 5.5f, 12f, 18.5f)
            }
            "up" -> {
                path(12f, 19f, 12f, 5.5f)
                path(6.5f, 11f, 12f, 5.5f, 17.5f, 11f)
            }
            "down" -> {
                path(12f, 5f, 12f, 18.5f)
                path(6.5f, 13f, 12f, 18.5f, 17.5f, 13f)
            }
            "stop" -> {
                p.style = Paint.Style.FILL
                c.drawRoundRect(7f, 7f, 17f, 17f, 2.2f, 2.2f, p)
            }
            "right" -> path(9.5f, 5.5f, 16f, 12f, 9.5f, 18.5f)
            "left" -> path(14.5f, 5.5f, 8f, 12f, 14.5f, 18.5f)
            "clock" -> {
                c.drawCircle(12f, 12f, 8.5f, p)
                path(12f, 7f, 12f, 12f, 15.5f, 14f)
            }
            "settings" -> {
                path(4f, 7f, 20f, 7f)
                path(4f, 17f, 20f, 17f)
                p.style = Paint.Style.FILL
                c.drawCircle(8.5f, 7f, 2.5f, p)
                c.drawCircle(15.5f, 17f, 2.5f, p)
            }
            "links", "plug" -> {
                path(9f, 7f, 9f, 3.5f)
                path(15f, 7f, 15f, 3.5f)
                path(6.5f, 7f, 17.5f, 7f, 17.5f, 11.5f, 15f, 14.5f, 9f, 14.5f, 6.5f, 11.5f, 6.5f, 7f)
                path(12f, 14.5f, 12f, 20.5f)
            }
            "globe" -> {
                c.drawCircle(12f, 12f, 8.5f, p)
                c.drawOval(8.2f, 3.5f, 15.8f, 20.5f, p)
                path(3.8f, 12f, 20.2f, 12f)
            }
            "steps" -> {
                path(3.5f, 7f, 5.5f, 9f, 8.5f, 5.5f)
                path(11.5f, 7f, 20.5f, 7f)
                path(3.5f, 15.5f, 5.5f, 17.5f, 8.5f, 14f)
                path(11.5f, 15.5f, 20.5f, 15.5f)
            }
            "copy" -> {
                rect(8.5f, 7.5f, 11.5f, 13f, 2.2f)
                path(15.5f, 4.5f, 5.5f, 4.5f, 4f, 6f, 4f, 16.5f)
            }
            "thumb_up" -> {
                path(7f, 11f, 7f, 20f, 4f, 20f, 4f, 11f, 7f, 11f)
                path(7f, 11f, 10.5f, 4.5f, 12.2f, 4.5f, 13f, 5.5f, 12.5f, 9.5f, 18.8f, 9.5f, 20f, 11f, 18.8f, 18.5f, 17.2f, 20f, 7f, 20f)
            }
            "thumb_down" -> {
                path(7f, 13f, 7f, 4f, 4f, 4f, 4f, 13f, 7f, 13f)
                path(7f, 13f, 10.5f, 19.5f, 12.2f, 19.5f, 13f, 18.5f, 12.5f, 14.5f, 18.8f, 14.5f, 20f, 13f, 18.8f, 5.5f, 17.2f, 4f, 7f, 4f)
            }
            "check" -> {
                path(5f, 12.5f, 9.5f, 17f, 19f, 7.5f)
            }
            "alert" -> {
                c.drawCircle(12f, 12f, 8.5f, p)
                path(12f, 8f, 12f, 12.8f)
                p.style = Paint.Style.FILL
                c.drawCircle(12f, 16.2f, 1.1f, p)
            }
            "sun" -> {
                c.drawCircle(12f, 12f, 4f, p)
                for (i in 0 until 8) {
                    val a = i * PI / 4.0
                    c.drawLine((12 + cos(a) * 6.8).toFloat(), (12 + sin(a) * 6.8).toFloat(), (12 + cos(a) * 9.5).toFloat(), (12 + sin(a) * 9.5).toFloat(), p)
                }
            }
            "moon" -> {
                path(17.5f, 14.8f, 15.8f, 16.6f, 13.5f, 18f, 10.8f, 18.5f, 8.2f, 18f, 6.2f, 16.5f, 4.8f, 14.2f, 4.5f, 11.5f, 5.2f, 8.8f, 6.8f, 6.8f, 9f, 5.5f, 11.5f, 5f, 10.2f, 7.4f, 10f, 10f, 11f, 12.6f, 13f, 14.5f, 15.5f, 15.2f, 17.5f, 14.8f)
            }
            "cpu" -> {
                rect(6.5f, 6.5f, 11f, 11f, 2f)
                path(9.5f, 3.5f, 9.5f, 6.5f); path(14.5f, 3.5f, 14.5f, 6.5f)
                path(9.5f, 17.5f, 9.5f, 20.5f); path(14.5f, 17.5f, 14.5f, 20.5f)
                path(3.5f, 9.5f, 6.5f, 9.5f); path(3.5f, 14.5f, 6.5f, 14.5f)
                path(17.5f, 9.5f, 20.5f, 9.5f); path(17.5f, 14.5f, 20.5f, 14.5f)
            }
            "shield" -> {
                path(12f, 3.5f, 19f, 6.5f, 19f, 12f, 17.5f, 16.2f, 12f, 20.5f, 6.5f, 16.2f, 5f, 12f, 5f, 6.5f, 12f, 3.5f)
                path(9f, 12f, 11f, 14f, 15.2f, 9.8f)
            }
            "key" -> {
                c.drawCircle(8.5f, 12f, 4f, p)
                path(12.5f, 12f, 20.5f, 12f)
                path(17.5f, 12f, 17.5f, 15.5f)
                path(20f, 12f, 20f, 14.5f)
            }
            "pin" -> {
                path(9f, 4.5f, 15f, 4.5f, 14f, 10f, 17f, 13f, 7f, 13f, 10f, 10f, 9f, 4.5f)
                path(12f, 13f, 12f, 20f)
            }
            "refresh" -> {
                path(18.5f, 9f, 16.8f, 6.4f, 14f, 4.8f, 10.6f, 4.6f, 7.6f, 5.8f, 5.4f, 8.2f, 4.5f, 11.5f)
                path(15.5f, 9f, 18.8f, 9f, 18.8f, 5.5f)
                path(5.5f, 15f, 7.2f, 17.6f, 10f, 19.2f, 13.4f, 19.4f, 16.4f, 18.2f, 18.6f, 15.8f, 19.5f, 12.5f)
                path(8.5f, 15f, 5.2f, 15f, 5.2f, 18.5f)
            }
            "more" -> {
                p.style = Paint.Style.FILL
                c.drawCircle(6f, 12f, 1.6f, p)
                c.drawCircle(12f, 12f, 1.6f, p)
                c.drawCircle(18f, 12f, 1.6f, p)
            }
            "book" -> {
                rect(4.5f, 4f, 15f, 16f, 2.2f)
                path(8.5f, 4f, 8.5f, 20f)
                path(11.5f, 9f, 16.5f, 9f)
                path(11.5f, 12.5f, 15.5f, 12.5f)
            }
            "memory" -> {
                rect(4.5f, 4.5f, 15f, 15f, 4f)
                path(8.5f, 9.5f, 15.5f, 9.5f)
                path(8.5f, 13.5f, 12.5f, 13.5f)
                p.style = Paint.Style.FILL
                c.drawCircle(15.5f, 14f, 1.3f, p)
            }
            "trash" -> {
                path(4.5f, 7f, 19.5f, 7f)
                path(9f, 7f, 9f, 4.5f, 15f, 4.5f, 15f, 7f)
                path(6.5f, 7f, 7.5f, 19.5f, 16.5f, 19.5f, 17.5f, 7f)
                path(10.2f, 11f, 10.2f, 16f)
                path(13.8f, 11f, 13.8f, 16f)
            }
            "download" -> {
                path(12f, 4.5f, 12f, 15f)
                path(8f, 11f, 12f, 15f, 16f, 11f)
                path(5f, 18.5f, 19f, 18.5f)
            }
            "upload" -> {
                path(12f, 15.5f, 12f, 5f)
                path(8f, 9f, 12f, 5f, 16f, 9f)
                path(5f, 19f, 19f, 19f)
            }
            "zap" -> {
                path(13f, 3.5f, 5.5f, 13.5f, 11.5f, 13.5f, 10.5f, 20.5f, 18.5f, 10.5f, 12.5f, 10.5f, 13f, 3.5f)
            }
            "layers" -> {
                path(12f, 4f, 20f, 8.5f, 12f, 13f, 4f, 8.5f, 12f, 4f)
                path(4f, 12.5f, 12f, 17f, 20f, 12.5f)
                path(4f, 16.5f, 12f, 21f, 20f, 16.5f)
            }
            "mic" -> {
                rect(9f, 3.5f, 6f, 11f, 3f)
                path(5.5f, 11.5f, 5.5f, 13f, 7.5f, 16f, 12f, 17.5f, 16.5f, 16f, 18.5f, 13f, 18.5f, 11.5f)
                path(12f, 17.5f, 12f, 21f)
                path(9f, 21f, 15f, 21f)
            }
            "volume" -> {
                path(4f, 9.5f, 8f, 9.5f, 12.5f, 5.5f, 12.5f, 18.5f, 8f, 14.5f, 4f, 14.5f, 4f, 9.5f)
                path(15.8f, 9.2f, 17.2f, 12f, 15.8f, 14.8f)
                path(18.5f, 6.8f, 20.6f, 12f, 18.5f, 17.2f)
            }
            "share" -> {
                c.drawCircle(18f, 6f, 2.5f, p)
                c.drawCircle(6f, 12f, 2.5f, p)
                c.drawCircle(18f, 18f, 2.5f, p)
                path(8.2f, 10.9f, 15.8f, 7.1f)
                path(8.2f, 13.1f, 15.8f, 16.9f)
            }
            "eye" -> {
                path(2.5f, 12f, 6.5f, 6.8f, 12f, 5.5f, 17.5f, 6.8f, 21.5f, 12f, 17.5f, 17.2f, 12f, 18.5f, 6.5f, 17.2f, 2.5f, 12f)
                c.drawCircle(12f, 12f, 3f, p)
            }
            "monitor" -> {
                rect(3f, 4.5f, 18f, 12f, 2f)
                path(9f, 16.5f, 8f, 20f, 16f, 20f, 15f, 16.5f)
            }
            "phone" -> {
                rect(7f, 3f, 10f, 18f, 2.2f)
                path(11f, 18f, 13f, 18f)
            }
            "external" -> {
                path(14f, 4.5f, 19.5f, 4.5f, 19.5f, 10f)
                path(11f, 13f, 19.5f, 4.5f)
                path(10f, 6f, 5f, 6f, 5f, 19f, 18f, 19f, 18f, 14f)
            }
            "play" -> {
                p.style = Paint.Style.FILL
                path(7.5f, 5.5f, 19f, 12f, 7.5f, 18.5f, 7.5f, 5.5f)
            }
            "pause" -> {
                p.style = Paint.Style.FILL
                c.drawRoundRect(6.5f, 5.5f, 10.5f, 18.5f, 1.5f, 1.5f, p)
                c.drawRoundRect(13.5f, 5.5f, 17.5f, 18.5f, 1.5f, 1.5f, p)
            }
            "graduation", "study" -> {
                path(2.5f, 9.5f, 12f, 4.5f, 21.5f, 9.5f, 12f, 14.5f, 2.5f, 9.5f)
                path(6f, 11.5f, 6f, 16.5f, 12f, 19.5f, 18f, 16.5f, 18f, 11.5f)
                path(21.5f, 9.5f, 21.5f, 15.5f)
            }
            "podcast" -> {
                path(7.5f, 15.5f, 7.5f, 18.5f, 16.5f, 18.5f, 16.5f, 15.5f)
                c.drawCircle(12f, 10f, 3.2f, p)
                path(5.5f, 10f, 6.2f, 6.5f, 9.2f, 4.2f, 14.8f, 4.2f, 17.8f, 6.5f, 18.5f, 10f)
                path(12f, 13.2f, 12f, 20.5f)
            }
            "video" -> {
                rect(3f, 6f, 13f, 12f, 2.5f)
                path(16f, 10f, 21f, 7f, 21f, 17f, 16f, 14f)
            }
            "slides" -> {
                rect(3f, 4.5f, 18f, 12f, 2.2f)
                path(12f, 16.5f, 12f, 20f)
                path(8.5f, 20f, 15.5f, 20f)
                path(7.5f, 9f, 16.5f, 9f)
                path(7.5f, 12.5f, 13f, 12.5f)
            }
            "chart" -> {
                path(4f, 19.5f, 20f, 19.5f)
                rect(5.5f, 12f, 3.2f, 7.5f, 0.8f)
                rect(10.4f, 7.5f, 3.2f, 12f, 0.8f)
                rect(15.3f, 4.5f, 3.2f, 15f, 0.8f)
            }
            "mindmap" -> {
                c.drawCircle(12f, 12f, 2.8f, p)
                c.drawCircle(5f, 6f, 2f, p)
                c.drawCircle(19f, 6f, 2f, p)
                c.drawCircle(5f, 18f, 2f, p)
                c.drawCircle(19f, 18f, 2f, p)
                path(9.8f, 10.2f, 6.6f, 7.4f)
                path(14.2f, 10.2f, 17.4f, 7.4f)
                path(9.8f, 13.8f, 6.6f, 16.6f)
                path(14.2f, 13.8f, 17.4f, 16.6f)
            }
            "table" -> {
                rect(3.5f, 4.5f, 17f, 15f, 2.2f)
                path(3.5f, 9.5f, 20.5f, 9.5f)
                path(3.5f, 14.5f, 20.5f, 14.5f)
                path(9.8f, 9.5f, 9.8f, 19.5f)
            }
            "quiz" -> {
                c.drawCircle(12f, 12f, 8.5f, p)
                path(9.5f, 9.2f, 10.5f, 7.4f, 13.5f, 7.4f, 14.5f, 9.2f, 13.5f, 11.4f, 12f, 12.2f, 12f, 13.6f)
                p.style = Paint.Style.FILL
                c.drawCircle(12f, 16.5f, 1.1f, p)
            }
            "cards" -> {
                rect(4.5f, 6.5f, 13f, 13f, 2.2f)
                path(8.5f, 6.5f, 8.5f, 4.5f, 20f, 4.5f, 20f, 15.5f, 17.5f, 15.5f)
                path(7.5f, 11.5f, 14.5f, 11.5f)
                path(7.5f, 15f, 12f, 15f)
            }
            "timeline" -> {
                path(4f, 12f, 20f, 12f)
                p.style = Paint.Style.FILL
                c.drawCircle(6.5f, 12f, 2.1f, p)
                c.drawCircle(12f, 12f, 2.1f, p)
                c.drawCircle(17.5f, 12f, 2.1f, p)
                p.style = Paint.Style.STROKE
                path(6.5f, 12f, 6.5f, 7f)
                path(12f, 12f, 12f, 17f)
                path(17.5f, 12f, 17.5f, 7f)
            }
            else -> {
                c.drawCircle(12f, 12f, 8f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(12f, 12f, 1.8f, p)
            }
        }
        c.restore()
    }
}

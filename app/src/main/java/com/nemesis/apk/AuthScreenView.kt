package com.nemesis.apk

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.min

/**
 * Clean, Claude-inspired authentication screen crafted with NEMESIS StudioDesign tokens
 * (Newsreader editorial display type, Inter body, animated NemesisEagleMark, light/dark adaptive).
 *
 * Authentication uses Google Sign-In exclusively via Jetpack Credential Manager.
 */
internal object AuthScreenView {

    fun build(
        context: Context,
        isLoading: Boolean,
        errorMessage: String?,
        onGoogleClick: () -> Unit,
        onToggleTheme: () -> Unit,
        onLocalModeClick: () -> Unit
    ): View {
        val dp: (Int) -> Int = { v -> StudioDesign.dp(context, v) }
        val isWide = context.resources.configuration.screenWidthDp >= 720

        val rootFrame = FrameLayout(context).apply {
            setBackgroundColor(StudioDesign.paper)
            isFocusableInTouchMode = true
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(14), dp(20), dp(24))
        }

        // Top bar: minimalist NEMESIS brand wordmark + theme toggle (48dp touch target)
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, dp(52))
        }
        val brandCluster = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brandCluster.addView(NemesisEagleMark(context, ambientIdle = false), LinearLayout.LayoutParams(dp(30), dp(30)))
        brandCluster.addView(View(context), LinearLayout.LayoutParams(dp(10), 1))
        brandCluster.addView(TextView(context).apply {
            text = "NEMESIS"
            textSize = 14f
            letterSpacing = 0.14f
            setTextColor(StudioDesign.ink)
            typeface = StudioDesign.medium
            includeFontPadding = false
        })
        topBar.addView(brandCluster, LinearLayout.LayoutParams(0, -2, 1f))

        val themeToggle = FrameLayout(context).apply {
            background = StudioDesign.ripple(context, StudioDesign.surfaceWarm, 12, StudioDesign.edge)
            isClickable = true
            isFocusable = true
            contentDescription = if (StudioDesign.isDark) "Passer en thème clair" else "Passer en thème sombre"
            tag = "auth_theme_toggle"
            addView(
                StudioGlyph(context, if (StudioDesign.isDark) "sun" else "moon", StudioDesign.inkSoft),
                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            )
            setOnClickListener { onToggleTheme() }
        }
        topBar.addView(themeToggle, LinearLayout.LayoutParams(dp(48), dp(48)))
        outer.addView(topBar)

        // Centered vertical content container constrained for tablets & desktops
        val centerWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val maxW = if (isWide) dp(440) else LinearLayout.LayoutParams.MATCH_PARENT
            layoutParams = LinearLayout.LayoutParams(maxW, 0, 1f).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(20)
            }
        }

        // Top flexible spacer for balanced editorial centering
        centerWrap.addView(View(context), LinearLayout.LayoutParams(1, 0, 0.4f))

        // Hero mark + editorial headline
        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        hero.addView(
            NemesisEagleMark(context, working = isLoading, ambientIdle = true),
            LinearLayout.LayoutParams(dp(68), dp(68))
        )
        hero.addView(View(context), LinearLayout.LayoutParams(1, dp(16)))
        hero.addView(TextView(context).apply {
            text = "Votre espace\nde travail intelligent"
            textSize = if (isWide) 36f else 31f
            setTextColor(StudioDesign.ink)
            typeface = StudioDesign.display
            gravity = Gravity.CENTER
            letterSpacing = -0.025f
            includeFontPadding = false
            setLineSpacing(dp(4).toFloat(), 1f)
        })
        hero.addView(View(context), LinearLayout.LayoutParams(1, dp(10)))
        hero.addView(TextView(context).apply {
            text = "Choisissez comment conserver vos discussions, projets et cahiers d’étude. Chaque espace reste strictement séparé."
            textSize = 14f
            setTextColor(StudioDesign.muted)
            typeface = StudioDesign.body
            gravity = Gravity.CENTER
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(8), 0, dp(8), 0)
        })
        centerWrap.addView(hero, LinearLayout.LayoutParams(-1, -2))
        centerWrap.addView(View(context), LinearLayout.LayoutParams(1, dp(24)))

        // Elevated card with two clear, first-class choices
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(20))
            background = StudioDesign.rounded(context, StudioDesign.surface, 22, StudioDesign.edge, 1f)
            elevation = if (StudioDesign.isDark) 0f else dp(2).toFloat()
        }

        // Optional error banner
        if (!errorMessage.isNullOrBlank()) {
            val errBanner = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = StudioDesign.rounded(context, StudioDesign.errorTint, 12, StudioDesign.error, 0.75f)
            }
            errBanner.addView(
                StudioGlyph(context, "alert", StudioDesign.error),
                LinearLayout.LayoutParams(dp(18), dp(18))
            )
            errBanner.addView(View(context), LinearLayout.LayoutParams(dp(10), 1))
            errBanner.addView(TextView(context).apply {
                text = errorMessage
                textSize = 12.5f
                setTextColor(StudioDesign.error)
                typeface = StudioDesign.body
                setLineSpacing(dp(2).toFloat(), 1f)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(errBanner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        }

        // Option 1: Google Sign-In (cloud sync isolated by UID)
        val googleBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = StudioDesign.ripple(
                context,
                if (StudioDesign.isDark) 0xFF1F3248.toInt() else StudioDesign.tint,
                14,
                StudioDesign.clay
            )
            isClickable = !isLoading
            isFocusable = !isLoading
            isEnabled = !isLoading
            alpha = if (isLoading) 0.75f else 1f
            contentDescription = "Continuer avec Google"
            tag = "google_sign_in_button"
            setOnClickListener { if (!isLoading) onGoogleClick() }
        }
        val gIconBox = FrameLayout(context).apply {
            background = StudioDesign.rounded(context, if (StudioDesign.isDark) StudioDesign.surface else 0xFFFFFFFF.toInt(), 11, StudioDesign.edge)
            if (isLoading) {
                addView(ProgressBar(context).apply { isIndeterminate = true }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            } else {
                addView(GoogleGLogo(context), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            }
        }
        googleBtn.addView(gIconBox, LinearLayout.LayoutParams(dp(38), dp(38)))
        googleBtn.addView(View(context), LinearLayout.LayoutParams(dp(12), 1))
        val gCopy = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        gCopy.addView(TextView(context).apply {
            text = if (isLoading) "Connexion en cours…" else "Continuer avec Google"
            textSize = 14.5f
            setTextColor(StudioDesign.ink)
            typeface = StudioDesign.medium
            includeFontPadding = false
        })
        gCopy.addView(TextView(context).apply {
            text = "Sync cloud + Google Workspace lié automatiquement"
            textSize = 11.5f
            setTextColor(StudioDesign.muted)
            typeface = StudioDesign.body
            setPadding(0, dp(2), 0, 0)
        })
        googleBtn.addView(gCopy, LinearLayout.LayoutParams(0, -2, 1f))
        if (!isLoading) {
            googleBtn.addView(StudioGlyph(context, "right", StudioDesign.clay), LinearLayout.LayoutParams(dp(16), dp(16)))
        }
        card.addView(googleBtn, LinearLayout.LayoutParams(-1, -2))

        // Subtle "ou" separator
        val orRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14))
        }
        orRow.addView(StudioDesign.divider(context), LinearLayout.LayoutParams(0, dp(1), 1f))
        orRow.addView(TextView(context).apply {
            text = "ou"
            textSize = 11.5f
            setTextColor(StudioDesign.muted)
            typeface = StudioDesign.body
            setPadding(dp(12), 0, dp(12), 0)
        })
        orRow.addView(StudioDesign.divider(context), LinearLayout.LayoutParams(0, dp(1), 1f))
        card.addView(orRow)

        // Option 2: Use without account (strictly device-local, zero cloud sync)
        val localBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = StudioDesign.ripple(context, StudioDesign.surfaceWarm, 14, StudioDesign.edgeStrong)
            isClickable = !isLoading
            isFocusable = !isLoading
            isEnabled = !isLoading
            alpha = if (isLoading) 0.65f else 1f
            contentDescription = "Utiliser sans compte, données locales sur cet appareil"
            tag = "local_mode_button"
            setOnClickListener { if (!isLoading) onLocalModeClick() }
        }
        val localIconBox = FrameLayout(context).apply {
            background = StudioDesign.rounded(context, StudioDesign.surface, 11, StudioDesign.edge)
            addView(StudioGlyph(context, "phone", StudioDesign.inkSoft), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }
        localBtn.addView(localIconBox, LinearLayout.LayoutParams(dp(38), dp(38)))
        localBtn.addView(View(context), LinearLayout.LayoutParams(dp(12), 1))
        val lCopy = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        lCopy.addView(TextView(context).apply {
            text = "Utiliser sans compte"
            textSize = 14.5f
            setTextColor(StudioDesign.ink)
            typeface = StudioDesign.medium
            includeFontPadding = false
        })
        lCopy.addView(TextView(context).apply {
            text = "Données 100 % locales, aucune synchronisation cloud"
            textSize = 11.5f
            setTextColor(StudioDesign.muted)
            typeface = StudioDesign.body
            setPadding(0, dp(2), 0, 0)
        })
        localBtn.addView(lCopy, LinearLayout.LayoutParams(0, -2, 1f))
        localBtn.addView(StudioGlyph(context, "right", StudioDesign.muted), LinearLayout.LayoutParams(dp(16), dp(16)))
        card.addView(localBtn, LinearLayout.LayoutParams(-1, -2))

        // Clear isolation note
        card.addView(View(context), LinearLayout.LayoutParams(1, dp(14)))
        card.addView(TextView(context).apply {
            text = "Les données locales et celles de chaque compte Google sont totalement isolées et ne sont jamais mélangées."
            textSize = 11.5f
            setTextColor(StudioDesign.muted)
            typeface = StudioDesign.body
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1f)
        })

        centerWrap.addView(card, LinearLayout.LayoutParams(-1, -2))

        // Feature trust pills row below the card
        val trustRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, 0)
        }
        fun trustChip(icon: String, labelText: String): View = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            addView(StudioGlyph(context, icon, StudioDesign.clay), LinearLayout.LayoutParams(dp(13), dp(13)))
            addView(View(context), LinearLayout.LayoutParams(dp(6), 1))
            addView(TextView(context).apply {
                text = labelText
                textSize = 11.5f
                setTextColor(StudioDesign.muted)
                typeface = StudioDesign.medium
                includeFontPadding = false
            })
        }
        trustRow.addView(trustChip("shield", "Espaces isolés"))
        trustRow.addView(trustChip("refresh", "Sync optionnelle"))
        trustRow.addView(trustChip("phone", "Mode local"))
        centerWrap.addView(trustRow, LinearLayout.LayoutParams(-1, -2))

        // Bottom flexible spacer
        centerWrap.addView(View(context), LinearLayout.LayoutParams(1, 0, 0.75f))

        outer.addView(centerWrap)
        scroll.addView(outer, FrameLayout.LayoutParams(-1, -1))
        rootFrame.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        // Subtle entrance motion (< 300ms)
        hero.alpha = 0f
        hero.translationY = dp(10).toFloat()
        card.alpha = 0f
        card.translationY = dp(16).toFloat()
        hero.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
        card.animate().alpha(1f).translationY(0f).setStartDelay(50).setDuration(260).setInterpolator(DecelerateInterpolator()).start()

        return rootFrame
    }

    /** Crisp 4-color Google 'G' mark drawn on Canvas with zero external image assets. */
    private class GoogleGLogo(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arcRect = RectF()
        private val clipPath = Path()

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            val cx = width / 2f
            val cy = height / 2f
            val r = s * 0.42f
            val stroke = s * 0.19f

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.strokeCap = Paint.Cap.BUTT
            arcRect.set(cx - r, cy - r, cx + r, cy + r)

            // Red top arc
            paint.color = 0xFFEA4335.toInt()
            c.drawArc(arcRect, 200f, 118f, false, paint)
            // Yellow left arc
            paint.color = 0xFFFBBC05.toInt()
            c.drawArc(arcRect, 145f, 60f, false, paint)
            // Green bottom arc
            paint.color = 0xFF34A853.toInt()
            c.drawArc(arcRect, 40f, 108f, false, paint)
            // Blue right arc
            paint.color = 0xFF4285F4.toInt()
            c.drawArc(arcRect, -8f, 52f, false, paint)

            // Blue horizontal crossbar
            paint.style = Paint.Style.FILL
            val barH = stroke
            clipPath.reset()
            clipPath.addRect(cx, cy - barH / 2f, cx + r + stroke / 2f, cy + barH / 2f, Path.Direction.CW)
            c.drawPath(clipPath, paint)
        }
    }
}

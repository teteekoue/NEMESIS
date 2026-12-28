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
        // TEMP_LOCAL_TEST_AUTH: remove this callback and button before final release
        onLocalTestClick: (() -> Unit)? = null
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
                topMargin = dp(24)
            }
        }

        // Top flexible spacer for balanced editorial centering
        centerWrap.addView(View(context), LinearLayout.LayoutParams(1, 0, 0.45f))

        // Hero mark + Claude-like editorial headline
        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        hero.addView(
            NemesisEagleMark(context, working = isLoading, ambientIdle = true),
            LinearLayout.LayoutParams(dp(72), dp(72))
        )
        hero.addView(View(context), LinearLayout.LayoutParams(1, dp(18)))
        hero.addView(TextView(context).apply {
            text = "Votre assistant\nde réflexion local"
            textSize = if (isWide) 38f else 33f
            setTextColor(StudioDesign.ink)
            typeface = StudioDesign.display
            gravity = Gravity.CENTER
            letterSpacing = -0.025f
            includeFontPadding = false
            setLineSpacing(dp(4).toFloat(), 1f)
        })
        hero.addView(View(context), LinearLayout.LayoutParams(1, dp(12)))
        hero.addView(TextView(context).apply {
            text = "Connectez-vous pour retrouver vos discussions, votre mémoire et vos projets sur tous vos appareils."
            textSize = 14.5f
            setTextColor(StudioDesign.muted)
            typeface = StudioDesign.body
            gravity = Gravity.CENTER
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(8), 0, dp(8), 0)
        })
        centerWrap.addView(hero, LinearLayout.LayoutParams(-1, -2))
        centerWrap.addView(View(context), LinearLayout.LayoutParams(1, dp(28)))

        // Elevated minimalist Claude-style auth card
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(22))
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

        // Primary CTA: Continue with Google (Jetpack Credential Manager)
        val googleBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(52)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = StudioDesign.ripple(
                context,
                if (StudioDesign.isDark) 0xFF1F3248.toInt() else StudioDesign.surface,
                14,
                StudioDesign.edgeStrong
            )
            isClickable = !isLoading
            isFocusable = !isLoading
            isEnabled = !isLoading
            alpha = if (isLoading) 0.75f else 1f
            contentDescription = "Continuer avec Google"
            tag = "google_sign_in_button"
            setOnClickListener { if (!isLoading) onGoogleClick() }
        }
        if (isLoading) {
            googleBtn.addView(ProgressBar(context).apply {
                isIndeterminate = true
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            googleBtn.addView(View(context), LinearLayout.LayoutParams(dp(12), 1))
            googleBtn.addView(TextView(context).apply {
                text = "Connexion en cours…"
                textSize = 15f
                setTextColor(StudioDesign.ink)
                typeface = StudioDesign.medium
                includeFontPadding = false
            })
        } else {
            googleBtn.addView(GoogleGLogo(context), LinearLayout.LayoutParams(dp(20), dp(20)))
            googleBtn.addView(View(context), LinearLayout.LayoutParams(dp(12), 1))
            googleBtn.addView(TextView(context).apply {
                text = "Continuer avec Google"
                textSize = 15f
                setTextColor(StudioDesign.ink)
                typeface = StudioDesign.medium
                includeFontPadding = false
            })
        }
        card.addView(googleBtn, LinearLayout.LayoutParams(-1, dp(52)))

        // Footnote inside card
        card.addView(View(context), LinearLayout.LayoutParams(1, dp(16)))
        card.addView(TextView(context).apply {
            text = "Vos discussions, souvenirs, projets, préférences et clés API de vos fournisseurs sont synchronisés en privé sur votre compte Google."
            textSize = 11.5f
            setTextColor(StudioDesign.muted)
            typeface = StudioDesign.body
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1f)
        })

        // TEMP_LOCAL_TEST_AUTH: Temporary local-only test door (no Firebase / no cloud sync). Remove before release.
        if (onLocalTestClick != null) {
            card.addView(View(context), LinearLayout.LayoutParams(1, dp(16)))
            card.addView(StudioDesign.divider(context))
            card.addView(View(context), LinearLayout.LayoutParams(1, dp(14)))
            val localBtn = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = StudioDesign.ripple(context, StudioDesign.surfaceWarm, 12, StudioDesign.edge)
                isClickable = !isLoading
                isFocusable = !isLoading
                contentDescription = "Mode test local temporaire sans compte Google"
                tag = "temp_local_test_button"
                addView(StudioGlyph(context, "phone", StudioDesign.muted), LinearLayout.LayoutParams(dp(16), dp(16)))
                addView(View(context), LinearLayout.LayoutParams(dp(8), 1))
                addView(TextView(context).apply {
                    text = "Tester en local (compte fictif temporaire)"
                    textSize = 12.5f
                    setTextColor(StudioDesign.inkSoft)
                    typeface = StudioDesign.medium
                    includeFontPadding = false
                })
                setOnClickListener { if (!isLoading) onLocalTestClick() }
            }
            card.addView(localBtn, LinearLayout.LayoutParams(-1, -2))
            card.addView(View(context), LinearLayout.LayoutParams(1, dp(6)))
            card.addView(TextView(context).apply {
                text = "Accès provisoire local uniquement — aucune donnée cloud Firestore."
                textSize = 10.5f
                setTextColor(StudioDesign.muted)
                typeface = StudioDesign.body
                gravity = Gravity.CENTER
            })
        }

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
        trustRow.addView(trustChip("shield", "Isolé par compte"))
        trustRow.addView(trustChip("refresh", "Multi-appareils"))
        trustRow.addView(trustChip("key", "Clés restaurées"))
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

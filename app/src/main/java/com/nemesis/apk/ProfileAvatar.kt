package com.nemesis.apk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * Lightweight, dependency-free loader for the user's Google account profile photo.
 * Uses an in-memory LRU cache, background thread decoding, circular/rounded cropping,
 * and immediate fallback to the StudioDesign initial monogram.
 */
internal object ProfileAvatar {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val loader = Executors.newCachedThreadPool()
    private val cache = object : LruCache<String, Bitmap>(24) {}

    private fun upgradeGooglePhotoSize(rawUrl: String): String {
        val clean = rawUrl.trim()
        return if (clean.contains("googleusercontent.com") && Regex("=s\\d+").containsMatchIn(clean)) {
            clean.replace(Regex("=s\\d+"), "=s192")
        } else {
            clean
        }
    }

    private fun cropRounded(source: Bitmap, cornerFraction: Float): Bitmap {
        val size = min(source.width, source.height).coerceAtLeast(1)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val dx = (source.width - size) / 2f
        val dy = (source.height - size) / 2f
        val matrix = Matrix().apply { setTranslate(-dx, -dy) }
        shader.setLocalMatrix(matrix)
        paint.shader = shader
        val radius = size * cornerFraction
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), radius, radius, paint)
        return out
    }

    fun create(
        context: Context,
        photoUrl: String?,
        fallbackInitial: String,
        sizeDp: Int = 48,
        radiusDp: Int = 99,
        description: String = "Photo de profil"
    ): FrameLayout {
        val ui = StudioDesign
        val container = FrameLayout(context).apply {
            background = ui.rounded(context, ui.clay, radiusDp)
            contentDescription = description
        }

        val fallbackText = TextView(context).apply {
            text = fallbackInitial.ifBlank { "N" }
            textSize = (sizeDp * 0.36f).coerceIn(13f, 20f)
            setTextColor(ui.onClay)
            typeface = ui.medium
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        container.addView(fallbackText, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

        val imageView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        container.addView(imageView, FrameLayout.LayoutParams(-1, -1))

        val cleanUrl = photoUrl?.trim().orEmpty()
        if (cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) {
            val urlToFetch = upgradeGooglePhotoSize(cleanUrl)
            val cornerFraction = if (radiusDp >= sizeDp / 2) 0.5f else (radiusDp.toFloat() / sizeDp.coerceAtLeast(1))
            val cacheKey = "$urlToFetch|$cornerFraction"
            val cached = cache.get(cacheKey)
            if (cached != null && !cached.isRecycled) {
                imageView.setImageBitmap(cached)
                imageView.visibility = View.VISIBLE
                fallbackText.visibility = View.GONE
            } else {
                imageView.tag = cacheKey
                loader.execute {
                    var conn: HttpURLConnection? = null
                    try {
                        conn = (URL(urlToFetch).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 5000
                            readTimeout = 6000
                            instanceFollowRedirects = true
                            setRequestProperty("User-Agent", "NEMESIS-Android/1.0")
                        }
                        if (conn.responseCode in 200..299) {
                            conn.inputStream.use { stream ->
                                val raw = BitmapFactory.decodeStream(stream)
                                if (raw != null) {
                                    val cropped = cropRounded(raw, cornerFraction)
                                    if (cropped !== raw) raw.recycle()
                                    cache.put(cacheKey, cropped)
                                    mainHandler.post {
                                        if (imageView.tag == cacheKey) {
                                            imageView.setImageBitmap(cropped)
                                            imageView.alpha = 0f
                                            imageView.visibility = View.VISIBLE
                                            imageView.animate().alpha(1f).setDuration(180).start()
                                            fallbackText.visibility = View.GONE
                                        }
                                    }
                                }
                            }
                        }
                    } catch (_: Throwable) {
                        // Gracefully keep monogram fallback when offline or blocked
                    } finally {
                        try { conn?.disconnect() } catch (_: Throwable) {}
                    }
                }
            }
        }
        return container
    }
}

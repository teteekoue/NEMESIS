package com.nemesis.apk

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

/**
 * Native Android TextToSpeech voice-over engine for NEMESIS Étude.
 * Supports French narration, speed tuning, two-voice podcast pitch differentiation,
 * and automatic completion callbacks so narrated faceless videos advance smoothly.
 */
internal class StudyTtsPlayer(
    context: Context,
    private val onStateChanged: (playing: Boolean, utteranceId: String?) -> Unit = { _, _ -> },
    private val onSegmentDone: (utteranceId: String) -> Unit = {},
    private val onError: (String) -> Unit = {}
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pendingSpeak: (() -> Unit)? = null
    private var speed: Float = 1.0f
    @Volatile var isPlaying: Boolean = false
        private set

    init {
        tts = TextToSpeech(app) { status ->
            main.post {
                if (status == TextToSpeech.SUCCESS) {
                    val engine = tts ?: return@post
                    val frRes = engine.setLanguage(Locale.FRENCH)
                    if (frRes == TextToSpeech.LANG_MISSING_DATA || frRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                        engine.setLanguage(Locale.getDefault())
                    }
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            isPlaying = true
                            main.post { onStateChanged(true, utteranceId) }
                        }

                        override fun onDone(utteranceId: String?) {
                            isPlaying = false
                            main.post {
                                onStateChanged(false, utteranceId)
                                if (utteranceId != null) onSegmentDone(utteranceId)
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            handleError(utteranceId)
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            handleError(utteranceId)
                        }

                        private fun handleError(utteranceId: String?) {
                            isPlaying = false
                            main.post {
                                onStateChanged(false, utteranceId)
                                this@StudyTtsPlayer.onError("Synthèse vocale indisponible sur cet appareil.")
                            }
                        }
                    })
                    ready = true
                    pendingSpeak?.invoke()
                    pendingSpeak = null
                } else {
                    ready = false
                    onError("Moteur de voix off Android indisponible.")
                }
            }
        }
    }

    fun setSpeed(rate: Float) {
        speed = rate.coerceIn(0.75f, 1.75f)
        try { tts?.setSpeechRate(speed) } catch (_: Throwable) {}
    }

    fun currentSpeed(): Float = speed

    /**
     * Speaks a text segment with optional speaker differentiation:
     * speaker "A" (Marc) = slightly lower pitch, speaker "B" (Claire) = slightly warmer/higher pitch.
     */
    fun speak(text: String, utteranceId: String = UUID.randomUUID().toString(), speaker: String = "B") {
        val clean = text.replace(Regex("\\[\\d+\\]"), "").trim()
        if (clean.isBlank()) {
            main.post { onSegmentDone(utteranceId) }
            return
        }
        val task: () -> Unit = {
            try {
                val engine = tts
                if (engine != null && ready) {
                    val pitch = when (speaker.uppercase()) {
                        "A" -> 0.88f
                        "B" -> 1.12f
                        else -> 1.0f
                    }
                    engine.setPitch(pitch)
                    engine.setSpeechRate(speed)
                    val safeText = clean.take(3800)
                    engine.speak(safeText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                } else {
                    onError("Voix off non prête. Vérifie les paramètres Synthèse vocale d’Android.")
                }
            } catch (_: Throwable) {
                onError("Lecture vocale impossible.")
            }
        }
        if (ready) task() else pendingSpeak = task
    }

    fun stop() {
        pendingSpeak = null
        isPlaying = false
        try { tts?.stop() } catch (_: Throwable) {}
        main.post { onStateChanged(false, null) }
    }

    fun release() {
        stop()
        try { tts?.shutdown() } catch (_: Throwable) {}
        tts = null
        ready = false
    }
}

package com.nemesis.apk

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Manages live voice dictation (SpeechRecognizer) and assistant audio playback (TextToSpeech).
 * Automatically strips Markdown before speaking and cleans up resources on destroy.
 */
internal class VoiceController(
    private val context: Context,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onTranscript: (text: String, isFinal: Boolean) -> Unit,
    private val onError: (String) -> Unit,
    private val onSpeakingChanged: (messageId: Long?) -> Unit
) {
    private var recognizer: SpeechRecognizer? = null
    private var listening = false

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeak: Pair<Long, String>? = null
    var speakingId: Long? = null
        private set

    val isListening: Boolean get() = listening

    companion object {
        fun stripMarkdown(raw: String): String = raw
            .replace(Regex("```[\\s\\S]*?```"), " bloc de code. ")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
            .replace(Regex("\\*([^*]+)\\*"), "$1")
            .replace(Regex("(?m)^#{1,6}\\s+"), "")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("(?m)^\\s*[-*+]\\s+"), "")
            .replace(Regex("(?m)^\\|.*\\|$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun startDictation() {
        if (listening) {
            stopDictation()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onError("La reconnaissance vocale n’est pas disponible sur cet appareil.")
            return
        }
        stopSpeaking()
        try {
            val sr = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    listening = true
                    onListeningChanged(true)
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    listening = false
                    onListeningChanged(false)
                }

                override fun onError(error: Int) {
                    listening = false
                    onListeningChanged(false)
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Autorisez le microphone pour dicter."
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Aucune parole détectée."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Connexion réseau requise pour la dictée."
                        SpeechRecognizer.ERROR_AUDIO -> "Erreur d’accès au microphone."
                        else -> "Dictée interrompue."
                    }
                    onError(msg)
                }

                override fun onResults(results: Bundle?) {
                    listening = false
                    onListeningChanged(false)
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                    if (text.isNotEmpty()) onTranscript(text, true)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
                    if (text.isNotEmpty()) onTranscript(text, false)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.FRENCH.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            sr.startListening(intent)
            listening = true
            onListeningChanged(true)
        } catch (_: Throwable) {
            listening = false
            onListeningChanged(false)
            onError("Impossible de démarrer la dictée vocale.")
        }
    }

    fun stopDictation() {
        listening = false
        onListeningChanged(false)
        try {
            recognizer?.stopListening()
        } catch (_: Throwable) {}
    }

    fun toggleSpeak(messageId: Long, rawText: String) {
        if (speakingId == messageId) {
            stopSpeaking()
            return
        }
        stopDictation()
        val clean = stripMarkdown(rawText).take(3800)
        if (clean.isBlank()) {
            onError("Aucun texte à lire.")
            return
        }
        if (tts == null) {
            pendingSpeak = messageId to clean
            speakingId = messageId
            onSpeakingChanged(messageId)
            try {
                tts = TextToSpeech(context.applicationContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        val engine = tts
                        val langRes = engine?.setLanguage(Locale.FRENCH) ?: TextToSpeech.LANG_NOT_SUPPORTED
                        if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                            engine?.setLanguage(Locale.getDefault())
                        }
                        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}
                            override fun onDone(utteranceId: String?) {
                                speakingId = null
                                onSpeakingChanged(null)
                            }
                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                speakingId = null
                                onSpeakingChanged(null)
                            }
                        })
                        ttsReady = true
                        pendingSpeak?.let { (id, txt) ->
                            pendingSpeak = null
                            speakNow(id, txt)
                        }
                    } else {
                        ttsReady = false
                        pendingSpeak = null
                        speakingId = null
                        onSpeakingChanged(null)
                        onError("Synthèse vocale indisponible sur cet appareil.")
                    }
                }
            } catch (_: Throwable) {
                pendingSpeak = null
                speakingId = null
                onSpeakingChanged(null)
                onError("Synthèse vocale indisponible.")
            }
            return
        }
        if (!ttsReady) {
            pendingSpeak = messageId to clean
            speakingId = messageId
            onSpeakingChanged(messageId)
            return
        }
        speakNow(messageId, clean)
    }

    private fun speakNow(messageId: Long, text: String) {
        speakingId = messageId
        onSpeakingChanged(messageId)
        try {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nemesis-$messageId")
        } catch (_: Throwable) {
            speakingId = null
            onSpeakingChanged(null)
            onError("Lecture audio impossible.")
        }
    }

    fun stopSpeaking() {
        pendingSpeak = null
        speakingId = null
        onSpeakingChanged(null)
        try {
            tts?.stop()
        } catch (_: Throwable) {}
    }

    fun shutdown() {
        stopDictation()
        stopSpeaking()
        try { recognizer?.destroy() } catch (_: Throwable) {}
        recognizer = null
        try { tts?.shutdown() } catch (_: Throwable) {}
        tts = null
        ttsReady = false
    }
}

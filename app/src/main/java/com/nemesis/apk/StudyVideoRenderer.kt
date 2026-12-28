package com.nemesis.apk

import android.content.Context
import android.graphics.*
import android.media.*
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.*

/**
 * Offline native MP4 explainer video renderer for NEMESIS Étude.
 * Synthesizes per-scene French TTS voice-over, aligns scene timing and animated
 * vector infographic graphics to real PCM audio duration, draws live audio-reactive
 * waveforms and synced phrase subtitles, and muxes H.264 + AAC into a real .mp4 file.
 */
internal object StudyVideoRenderer {

    private const val WIDTH = 960
    private const val HEIGHT = 540
    private const val FPS = 15
    private const val SAMPLE_RATE = 44100
    private const val VIDEO_BITRATE = 1_800_000
    private const val AUDIO_BITRATE = 96_000
    private const val IFRAME_INTERVAL = 2

    data class RenderResult(
        val file: File,
        val durationSec: Double,
        val sceneCount: Int,
        val chapters: List<Pair<String, Long>> // (label, startMs)
    )

    private data class SceneClip(
        val index: Int,
        val chapter: String,
        val title: String,
        val subtitle: String,
        val visualType: String,
        val visualData: JSONObject,
        val bullets: List<String>,
        val narration: String,
        val accent: Int,
        val isIntro: Boolean = false,
        val isOutro: Boolean = false,
        val startMs: Long,
        val audioStartMs: Long,
        val audioEndMs: Long,
        val endMs: Long,
        val captions: List<Triple<Long, Long, String>> // (relStartMs, relEndMs, phrase)
    )

    private data class PcmData(val samples: ShortArray, val sampleRate: Int)

    fun videoDir(context: Context): File {
        val scope = AccountScope.currentScope(context).replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        return File(context.filesDir, "studio_videos/$scope").apply { mkdirs() }
    }

    fun videoFileFor(context: Context, artifactId: String): File {
        val safeId = artifactId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "video" }
        return File(videoDir(context), "$safeId.mp4")
    }

    fun chaptersFileFor(context: Context, artifactId: String): File {
        val safeId = artifactId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "video" }
        return File(videoDir(context), "$safeId.chapters.json")
    }

    fun hasReadyVideo(context: Context, artifactId: String): Boolean {
        val f = videoFileFor(context, artifactId)
        return f.isFile && f.length() > 16_000L
    }

    fun readChapters(context: Context, artifactId: String): List<Pair<String, Long>> {
        val f = chaptersFileFor(context, artifactId)
        if (!f.isFile) return emptyList()
        return try {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                o.optString("label") to o.optLong("startMs")
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun deleteVideo(context: Context, artifactId: String) {
        try { videoFileFor(context, artifactId).delete() } catch (_: Throwable) {}
        try { chaptersFileFor(context, artifactId).delete() } catch (_: Throwable) {}
    }

    private fun parseColor(raw: String?, fallback: Int): Int {
        if (raw.isNullOrBlank()) return fallback
        return try {
            Color.parseColor(raw.trim())
        } catch (_: Throwable) {
            fallback
        }
    }

    private fun estimateSpeechMs(text: String): Long {
        val words = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        return max(3200L, (words * 420L) + 600L)
    }

    private fun splitCaptions(text: String, durationMs: Long): List<Triple<Long, Long, String>> {
        val clean = text.trim()
        if (clean.isEmpty() || durationMs <= 0L) return emptyList()
        val words = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val chunks = mutableListOf<String>()
        val cur = StringBuilder()
        for (w in words) {
            val wouldLen = if (cur.isEmpty()) w.length else cur.length + 1 + w.length
            val breakOnPunct = cur.isNotEmpty() && (cur.last() == '.' || cur.last() == '?' || cur.last() == '!' || cur.last() == '…')
            if (cur.isNotEmpty() && (wouldLen > 62 || breakOnPunct || cur.split(' ').size >= 11)) {
                chunks.add(cur.toString().trim())
                cur.clear()
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(w)
        }
        if (cur.isNotEmpty()) chunks.add(cur.toString().trim())
        val totalWeight = chunks.sumOf { max(4, it.length) }.toDouble()
        var cursor = 0L
        return chunks.mapIndexed { idx, chunk ->
            val share = if (idx == chunks.lastIndex) (durationMs - cursor)
            else ((max(4, chunk.length) / totalWeight) * durationMs).toLong().coerceAtLeast(350L)
            val end = min(durationMs, cursor + share)
            Triple(cursor, end, chunk).also { cursor = end }
        }
    }

    private fun synthesizeSceneWav(
        tts: TextToSpeech?,
        text: String,
        cacheDir: File,
        idx: Int
    ): File? {
        val engine = tts ?: return null
        val clean = text.replace(Regex("\\[\\d+]"), "").replace(Regex("[*_`#]+"), "").trim()
        if (clean.isBlank()) return null
        val outFile = File(cacheDir, "scene_${idx}_${System.nanoTime()}.wav")
        val done = CountDownLatch(1)
        var ok = false
        val uttId = "mp4_sc_${idx}_${System.currentTimeMillis()}"
        val main = Handler(Looper.getMainLooper())
        main.post {
            try {
                engine.setSpeechRate(1.02f)
                engine.setPitch(1.02f)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) {
                        if (id == uttId) { ok = true; done.countDown() }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) {
                        if (id == uttId) done.countDown()
                    }
                    override fun onError(id: String?, errorCode: Int) {
                        if (id == uttId) done.countDown()
                    }
                })
                val rc = engine.synthesizeToFile(clean.take(3600), null, outFile, uttId)
                if (rc != TextToSpeech.SUCCESS) done.countDown()
            } catch (_: Throwable) {
                done.countDown()
            }
        }
        val finished = done.await(35, TimeUnit.SECONDS)
        return if (finished && ok && outFile.exists() && outFile.length() > 44L) outFile
        else { outFile.delete(); null }
    }

    private fun readWavPcm(file: File): PcmData? {
        return try {
            val bytes = FileInputStream(file).use { it.readBytes() }
            if (bytes.size < 44) return null
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
            var pos = 12
            var channels = 1
            var sampleRate = 22050
            var bitsPerSample = 16
            var dataOffset = -1
            var dataSize = 0
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4)
                val size = bb.getInt(pos + 4)
                if (size < 0) break
                val body = pos + 8
                if (id == "fmt " && body + 16 <= bytes.size) {
                    channels = bb.getShort(body + 2).toInt().coerceAtLeast(1)
                    sampleRate = bb.getInt(body + 4).coerceAtLeast(8000)
                    bitsPerSample = bb.getShort(body + 14).toInt()
                } else if (id == "data") {
                    dataOffset = body
                    dataSize = min(size, bytes.size - body)
                    break
                }
                pos = body + size + (size and 1)
            }
            if (dataOffset < 0 || dataSize <= 0) return null
            val out: ShortArray = when (bitsPerSample) {
                16 -> {
                    val totalFrames = dataSize / (2 * channels)
                    ShortArray(totalFrames) { fi ->
                        var sum = 0
                        val base = dataOffset + fi * 2 * channels
                        for (ch in 0 until channels) sum += bb.getShort(base + ch * 2).toInt()
                        (sum / channels).coerceIn(-32768, 32767).toShort()
                    }
                }
                8 -> {
                    val totalFrames = dataSize / channels
                    ShortArray(totalFrames) { fi ->
                        var sum = 0
                        val base = dataOffset + fi * channels
                        for (ch in 0 until channels) sum += ((bytes[base + ch].toInt() and 0xFF) - 128) * 256
                        (sum / channels).coerceIn(-32768, 32767).toShort()
                    }
                }
                else -> return null
            }
            PcmData(out, sampleRate)
        } catch (_: Throwable) {
            null
        }
    }

    private fun resampleLinear(input: ShortArray, srcRate: Int, dstRate: Int): ShortArray {
        if (input.isEmpty() || srcRate <= 0 || srcRate == dstRate) return input
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = max(1, (input.size / ratio).toInt())
        return ShortArray(outLen) { i ->
            val srcPos = i * ratio
            val idx = srcPos.toInt().coerceIn(0, input.lastIndex)
            val next = min(idx + 1, input.lastIndex)
            val frac = srcPos - idx
            val v = input[idx] * (1.0 - frac) + input[next] * frac
            v.roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    fun renderToMp4(
        context: Context,
        artifactId: String,
        title: String,
        payload: JSONObject,
        isCancelled: () -> Boolean = { false },
        onProgress: (pct: Int, detail: String) -> Unit = { _, _ -> }
    ): RenderResult {
        val scenesArr = payload.optJSONArray("scenes") ?: JSONArray()
        require(scenesArr.length() > 0) { "Aucune scène vidéo à compiler." }
        val takeaway = payload.optString("takeaway").trim()
        val palette = listOf(0xFF3B82F6.toInt(), 0xFF10B981.toInt(), 0xFFF59E0B.toInt(), 0xFF8B5CF6.toInt(), 0xFFF43F5E.toInt(), 0xFF06B6D4.toInt(), 0xFF6366F1.toInt())

        val appCtx = context.applicationContext
        val tempDir = File(appCtx.cacheDir, "mp4_tmp_${System.nanoTime()}").apply { mkdirs() }
        val finalFile = videoFileFor(appCtx, artifactId)
        val tmpMp4 = File(finalFile.parentFile, ".${finalFile.name}.part")
        var tts: TextToSpeech? = null

        try {
            // 1. Initialize Android TTS once
            onProgress(71, "Initialisation de la voix off…")
            val ttsReady = CountDownLatch(1)
            var ttsOk = false
            val main = Handler(Looper.getMainLooper())
            main.post {
                try {
                    tts = TextToSpeech(appCtx) { status ->
                        if (status == TextToSpeech.SUCCESS) {
                            val e = tts
                            val res = e?.setLanguage(Locale.FRENCH)
                            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                                e?.setLanguage(Locale.getDefault())
                            }
                            ttsOk = true
                        }
                        ttsReady.countDown()
                    }
                } catch (_: Throwable) {
                    ttsReady.countDown()
                }
            }
            ttsReady.await(6, TimeUnit.SECONDS)
            val engine = if (ttsOk) tts else null

            // 2. Synthesize every scene audio and construct exact synchronized timeline
            val clips = mutableListOf<SceneClip>()
            val pcmSegments = mutableListOf<ShortArray>()
            var cursorSamples = 0L

            fun appendSilence(ms: Long) {
                val n = ((ms * SAMPLE_RATE) / 1000L).toInt().coerceAtLeast(0)
                if (n > 0) {
                    pcmSegments.add(ShortArray(n))
                    cursorSamples += n
                }
            }

            // Intro card (2.2s)
            val introAccent = parseColor(scenesArr.optJSONObject(0)?.optString("accent"), palette[0])
            val introStartMs = 0L
            val introDurMs = 2200L
            appendSilence(introDurMs)
            clips.add(
                SceneClip(
                    index = 0, chapter = "VIDÉO EXPLICATIVE", title = title.take(72),
                    subtitle = "${scenesArr.length()} chapitres · Voix off synchronisée",
                    visualType = "intro", visualData = JSONObject(),
                    bullets = emptyList(), narration = "", accent = introAccent,
                    isIntro = true, startMs = introStartMs,
                    audioStartMs = introStartMs, audioEndMs = introStartMs + introDurMs,
                    endMs = introStartMs + introDurMs, captions = emptyList()
                )
            )

            for (i in 0 until scenesArr.length()) {
                if (isCancelled()) throw InterruptedException("Rendu vidéo annulé.")
                val s = scenesArr.optJSONObject(i) ?: continue
                val narration = s.optString("narration").trim()
                val pct = 72 + ((i.toFloat() / max(1, scenesArr.length())) * 12f).toInt()
                onProgress(pct, "Synthèse voix off · scène ${i + 1}/${scenesArr.length()}…")

                val wavFile = synthesizeSceneWav(engine, narration, tempDir, i)
                val rawPcm = wavFile?.let { readWavPcm(it) }
                wavFile?.delete()
                val scenePcm = if (rawPcm != null && rawPcm.samples.isNotEmpty()) {
                    resampleLinear(rawPcm.samples, rawPcm.sampleRate, SAMPLE_RATE)
                } else {
                    val estMs = estimateSpeechMs(narration)
                    ShortArray(((estMs * SAMPLE_RATE) / 1000L).toInt())
                }

                val sceneStartMs = (cursorSamples * 1000L) / SAMPLE_RATE
                appendSilence(220L) // subtle breath before narration
                val audioStartMs = (cursorSamples * 1000L) / SAMPLE_RATE
                pcmSegments.add(scenePcm)
                cursorSamples += scenePcm.size
                val audioEndMs = (cursorSamples * 1000L) / SAMPLE_RATE
                val audioDurMs = max(1L, audioEndMs - audioStartMs)
                val minTail = max(450L, 3500L - (220L + audioDurMs))
                appendSilence(minTail)
                val sceneEndMs = (cursorSamples * 1000L) / SAMPLE_RATE

                val bulletsArr = s.optJSONArray("bullets") ?: JSONArray()
                val bullets = (0 until min(4, bulletsArr.length())).mapNotNull { bi ->
                    bulletsArr.optString(bi).trim().takeIf { it.isNotEmpty() }
                }
                val accent = parseColor(s.optString("accent"), palette[i % palette.size])
                val chapter = s.optString("chapter").ifBlank { s.optString("subtitle").ifBlank { "CHAPITRE ${i + 1}" } }.uppercase().take(24)

                clips.add(
                    SceneClip(
                        index = i + 1,
                        chapter = chapter,
                        title = s.optString("title").ifBlank { "Point clé ${i + 1}" }.take(76),
                        subtitle = s.optString("subtitle").take(64),
                        visualType = s.optString("visual_type", "process").lowercase(),
                        visualData = s.optJSONObject("visual_data") ?: JSONObject(),
                        bullets = bullets,
                        narration = narration,
                        accent = accent,
                        startMs = sceneStartMs,
                        audioStartMs = audioStartMs,
                        audioEndMs = audioEndMs,
                        endMs = sceneEndMs,
                        captions = splitCaptions(narration, audioDurMs)
                    )
                )
            }

            // Outro card (2.2s)
            val outroStartMs = (cursorSamples * 1000L) / SAMPLE_RATE
            val outroDurMs = 2200L
            appendSilence(outroDurMs)
            clips.add(
                SceneClip(
                    index = clips.size, chapter = "À RETENIR", title = title.take(64),
                    subtitle = takeaway.ifBlank { "Synthèse générée avec NEMESIS Étude" }.take(130),
                    visualType = "outro", visualData = JSONObject(),
                    bullets = emptyList(), narration = "",
                    accent = parseColor(scenesArr.optJSONObject(scenesArr.length() - 1)?.optString("accent"), palette[1]),
                    isOutro = true, startMs = outroStartMs,
                    audioStartMs = outroStartMs, audioEndMs = outroStartMs + outroDurMs,
                    endMs = outroStartMs + outroDurMs, captions = emptyList()
                )
            )

            // Shut down TTS before heavy video encoding
            main.post { try { tts?.shutdown() } catch (_: Throwable) {} }
            tts = null

            val totalSamples = cursorSamples.toInt().coerceAtLeast(SAMPLE_RATE)
            val fullPcm = ShortArray(totalSamples)
            var writeOff = 0
            for (seg in pcmSegments) {
                val n = min(seg.size, fullPcm.size - writeOff)
                if (n > 0) System.arraycopy(seg, 0, fullPcm, writeOff, n)
                writeOff += n
            }
            val totalDurationMs = (totalSamples.toLong() * 1000L) / SAMPLE_RATE
            val totalFrames = max(FPS, ((totalDurationMs * FPS) / 1000L).toInt())

            // Precompute per-frame RMS amplitude for real audio-reactive waveform
            val samplesPerFrame = max(1, SAMPLE_RATE / FPS)
            val rmsPerFrame = FloatArray(totalFrames) { fi ->
                val s0 = fi * samplesPerFrame
                val s1 = min(fullPcm.size, s0 + samplesPerFrame)
                if (s1 <= s0) 0f else {
                    var sumSq = 0.0
                    val step = max(1, (s1 - s0) / 160)
                    var cnt = 0
                    var k = s0
                    while (k < s1) {
                        val v = fullPcm[k] / 32768.0
                        sumSq += v * v
                        cnt++
                        k += step
                    }
                    sqrt(sumSq / max(1, cnt)).toFloat().times(4.5f).coerceIn(0f, 1f)
                }
            }

            // 3. Encode H.264 Video + AAC Audio into real MP4 via MediaCodec + MediaMuxer
            if (tmpMp4.exists()) tmpMp4.delete()
            encodeAndMux(
                outMp4 = tmpMp4,
                clips = clips,
                fullPcm = fullPcm,
                rmsPerFrame = rmsPerFrame,
                totalFrames = totalFrames,
                isCancelled = isCancelled,
                onFrameProgress = { f ->
                    val pct = 84 + ((f.toFloat() / max(1, totalFrames)) * 15f).toInt()
                    val sec = (f / FPS)
                    val totSec = (totalFrames / FPS)
                    onProgress(pct, "Encodage MP4 · ${sec}s / ${totSec}s…")
                }
            )

            if (finalFile.exists()) finalFile.delete()
            if (!tmpMp4.renameTo(finalFile)) {
                tmpMp4.copyTo(finalFile, overwrite = true)
                tmpMp4.delete()
            }

            val chapters = clips.filter { !it.isIntro && !it.isOutro }.map {
                "${it.index}. ${it.title.take(28)}" to it.startMs
            }
            val chapJson = JSONArray().apply {
                chapters.forEach { (lbl, ms) ->
                    put(JSONObject().put("label", lbl).put("startMs", ms))
                }
            }
            chaptersFileFor(appCtx, artifactId).writeText(chapJson.toString(), Charsets.UTF_8)

            onProgress(100, "Vidéo MP4 prête !")
            return RenderResult(
                file = finalFile,
                durationSec = totalDurationMs / 1000.0,
                sceneCount = scenesArr.length(),
                chapters = chapters
            )
        } finally {
            if (tts != null) {
                val t = tts
                Handler(Looper.getMainLooper()).post { try { t?.shutdown() } catch (_: Throwable) {} }
            }
            try { tempDir.deleteRecursively() } catch (_: Throwable) {}
            try { if (tmpMp4.exists()) tmpMp4.delete() } catch (_: Throwable) {}
        }
    }

    private fun pickVideoCodecAndFormat(): Pair<MediaCodecInfo, Int> {
        val list = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        val candidates = list.filter { info ->
            info.isEncoder && info.supportedTypes.any { it.equals("video/avc", ignoreCase = true) }
        }
        // Prefer hardware encoders first, fall back cleanly to software (c2.android.avc.encoder)
        val sorted = candidates.sortedBy { if (it.name.lowercase().contains("google") || it.name.lowercase().contains("c2.android")) 1 else 0 }
        for (info in sorted) {
            val caps = try { info.getCapabilitiesForType("video/avc") } catch (_: Throwable) { continue }
            val fmts = caps.colorFormats
            if (fmts.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)) {
                return info to MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
            }
            if (fmts.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar)) {
                return info to MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
            }
            if (fmts.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)) {
                return info to MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
            }
        }
        error("Encodeur vidéo H.264 indisponible sur cet appareil.")
    }

    private fun encodeAndMux(
        outMp4: File,
        clips: List<SceneClip>,
        fullPcm: ShortArray,
        rmsPerFrame: FloatArray,
        totalFrames: Int,
        isCancelled: () -> Boolean,
        onFrameProgress: (Int) -> Unit
    ) {
        val (codecInfo, colorFormat) = pickVideoCodecAndFormat()
        val isSemiPlanar = colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar

        val vFormat = MediaFormat.createVideoFormat("video/avc", WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
            setInteger(MediaFormat.KEY_BIT_RATE, VIDEO_BITRATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, IFRAME_INTERVAL)
        }
        val aFormat = MediaFormat.createAudioFormat("audio/mp4a-latm", SAMPLE_RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val vEnc = MediaCodec.createByCodecName(codecInfo.name)
        val aEnc = MediaCodec.createEncoderByType("audio/mp4a-latm")
        val muxer = MediaMuxer(outMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        var vTrack = -1
        var aTrack = -1
        var muxerStarted = false

        fun maybeStartMuxer() {
            if (!muxerStarted && vTrack >= 0 && aTrack >= 0) {
                muxer.start()
                muxerStarted = true
            }
        }

        val vInfo = MediaCodec.BufferInfo()
        val aInfo = MediaCodec.BufferInfo()
        val pendingVideo = mutableListOf<Pair<ByteArray, MediaCodec.BufferInfo>>()
        val pendingAudio = mutableListOf<Pair<ByteArray, MediaCodec.BufferInfo>>()

        fun flushPending() {
            if (!muxerStarted) return
            for ((bytes, info) in pendingVideo) muxer.writeSampleData(vTrack, ByteBuffer.wrap(bytes), info)
            pendingVideo.clear()
            for ((bytes, info) in pendingAudio) muxer.writeSampleData(aTrack, ByteBuffer.wrap(bytes), info)
            pendingAudio.clear()
        }

        fun drainVideo(eos: Boolean) {
            var idleTries = 0
            while (true) {
                val outIdx = vEnc.dequeueOutputBuffer(vInfo, if (eos) 10_000L else 0L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!eos || ++idleTries > 800) break
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        idleTries = 0
                        if (vTrack < 0) { vTrack = muxer.addTrack(vEnc.outputFormat); maybeStartMuxer(); flushPending() }
                    }
                    outIdx >= 0 -> {
                        idleTries = 0
                        val buf = vEnc.getOutputBuffer(outIdx)
                        if (buf != null && vInfo.size > 0 && (vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            buf.position(vInfo.offset)
                            buf.limit(vInfo.offset + vInfo.size)
                            if (muxerStarted) {
                                muxer.writeSampleData(vTrack, buf, vInfo)
                            } else {
                                val copy = ByteArray(vInfo.size)
                                buf.get(copy)
                                val infoCopy = MediaCodec.BufferInfo().apply { set(0, vInfo.size, vInfo.presentationTimeUs, vInfo.flags) }
                                pendingVideo.add(copy to infoCopy)
                            }
                        }
                        val done = (vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        vEnc.releaseOutputBuffer(outIdx, false)
                        if (done) break
                    }
                }
            }
        }

        fun drainAudio(eos: Boolean) {
            var idleTries = 0
            while (true) {
                val outIdx = aEnc.dequeueOutputBuffer(aInfo, if (eos) 10_000L else 0L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!eos || ++idleTries > 800) break
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        idleTries = 0
                        if (aTrack < 0) { aTrack = muxer.addTrack(aEnc.outputFormat); maybeStartMuxer(); flushPending() }
                    }
                    outIdx >= 0 -> {
                        idleTries = 0
                        val buf = aEnc.getOutputBuffer(outIdx)
                        if (buf != null && aInfo.size > 0 && (aInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            buf.position(aInfo.offset)
                            buf.limit(aInfo.offset + aInfo.size)
                            if (muxerStarted) {
                                muxer.writeSampleData(aTrack, buf, aInfo)
                            } else {
                                val copy = ByteArray(aInfo.size)
                                buf.get(copy)
                                val infoCopy = MediaCodec.BufferInfo().apply { set(0, aInfo.size, aInfo.presentationTimeUs, aInfo.flags) }
                                pendingAudio.add(copy to infoCopy)
                            }
                        }
                        val done = (aInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        aEnc.releaseOutputBuffer(outIdx, false)
                        if (done) break
                    }
                }
            }
        }

        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val prevBitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val prevCanvas = Canvas(prevBitmap)
        val argb = IntArray(WIDTH * HEIGHT)
        val yuv = ByteArray(WIDTH * HEIGHT * 3 / 2)
        val pcmChunkBytes = ByteArray(4096)

        try {
            vEnc.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aEnc.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            vEnc.start()
            aEnc.start()

            // Feed all AAC audio first so its track format arrives quickly
            var pcmIdx = 0
            while (pcmIdx < fullPcm.size) {
                if (isCancelled()) throw InterruptedException("Rendu vidéo annulé.")
                val inIdx = aEnc.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    val buf = aEnc.getInputBuffer(inIdx)!!
                    buf.clear()
                    val count = min(min(buf.remaining() / 2, pcmChunkBytes.size / 2), fullPcm.size - pcmIdx)
                    val ptsUs = (pcmIdx.toLong() * 1_000_000L) / SAMPLE_RATE
                    for (j in 0 until count) {
                        val s = fullPcm[pcmIdx + j].toInt()
                        pcmChunkBytes[j * 2] = (s and 0xFF).toByte()
                        pcmChunkBytes[j * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                    }
                    buf.put(pcmChunkBytes, 0, count * 2)
                    aEnc.queueInputBuffer(inIdx, 0, count * 2, ptsUs, 0)
                    pcmIdx += count
                }
                drainAudio(false)
            }
            // Audio EOS
            val aEosIdx = aEnc.dequeueInputBuffer(10_000L)
            if (aEosIdx >= 0) {
                val ptsUs = (fullPcm.size.toLong() * 1_000_000L) / SAMPLE_RATE
                aEnc.queueInputBuffer(aEosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drainAudio(true)

            // Render & encode every video frame synchronized to the exact timeline
            val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
            var lastReported = -1
            for (f in 0 until totalFrames) {
                if (isCancelled()) throw InterruptedException("Rendu vidéo annulé.")
                val tMs = (f.toLong() * 1000L) / FPS
                val clipIdx = clips.indexOfLast { tMs >= it.startMs }.coerceAtLeast(0)
                val clip = clips[clipIdx]
                val clipDur = max(1L, clip.endMs - clip.startMs)
                val localMs = (tMs - clip.startMs).coerceIn(0L, clipDur)
                val localP = localMs.toFloat() / clipDur.toFloat()
                val rms = rmsPerFrame.getOrElse(f) { 0f }

                drawSceneFrame(canvas, clip, clips, clipIdx, localMs, localP, tMs, rms)

                // Smooth 360ms cross-fade from previous scene
                if (clipIdx > 0 && localMs < 360L) {
                    val prevClip = clips[clipIdx - 1]
                    drawSceneFrame(prevCanvas, prevClip, clips, clipIdx - 1, prevClip.endMs - prevClip.startMs, 1f, tMs, rms)
                    val alpha = ((1f - localMs / 360f) * 255f).toInt().coerceIn(0, 255)
                    fadePaint.alpha = alpha
                    canvas.drawBitmap(prevBitmap, 0f, 0f, fadePaint)
                }

                bitmap.getPixels(argb, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
                argbToYuv420(argb, yuv, WIDTH, HEIGHT, isSemiPlanar)

                val inIdx = vEnc.dequeueInputBuffer(15_000L)
                if (inIdx >= 0) {
                    val buf = vEnc.getInputBuffer(inIdx)!!
                    buf.clear()
                    val toPut = min(buf.remaining(), yuv.size)
                    buf.put(yuv, 0, toPut)
                    val ptsUs = (f.toLong() * 1_000_000L) / FPS
                    vEnc.queueInputBuffer(inIdx, 0, toPut, ptsUs, 0)
                }
                drainVideo(false)
                if (f % 8 == 0 && f != lastReported) {
                    lastReported = f
                    onFrameProgress(f)
                }
            }

            // Video EOS
            val vEosIdx = vEnc.dequeueInputBuffer(15_000L)
            if (vEosIdx >= 0) {
                val ptsUs = (totalFrames.toLong() * 1_000_000L) / FPS
                vEnc.queueInputBuffer(vEosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drainVideo(true)
            flushPending()
        } finally {
            try { bitmap.recycle() } catch (_: Throwable) {}
            try { prevBitmap.recycle() } catch (_: Throwable) {}
            try { vEnc.stop() } catch (_: Throwable) {}
            try { vEnc.release() } catch (_: Throwable) {}
            try { aEnc.stop() } catch (_: Throwable) {}
            try { aEnc.release() } catch (_: Throwable) {}
            try { if (muxerStarted) muxer.stop() } catch (_: Throwable) {}
            try { muxer.release() } catch (_: Throwable) {}
        }
    }

    private fun argbToYuv420(argb: IntArray, yuv: ByteArray, width: Int, height: Int, semiPlanar: Boolean) {
        val frameSize = width * height
        var yIndex = 0
        var uIndex = frameSize
        var vIndex = frameSize + frameSize / 4
        var uvIndex = frameSize
        var p = 0
        for (j in 0 until height) {
            val evenRow = (j and 1) == 0
            for (i in 0 until width) {
                val c = argb[p++]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yuv[yIndex++] = y.coerceIn(0, 255).toByte()
                if (evenRow && (i and 1) == 0) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    if (semiPlanar) {
                        yuv[uvIndex++] = u.coerceIn(0, 255).toByte()
                        yuv[uvIndex++] = v.coerceIn(0, 255).toByte()
                    } else {
                        yuv[uIndex++] = u.coerceIn(0, 255).toByte()
                        yuv[vIndex++] = v.coerceIn(0, 255).toByte()
                    }
                }
            }
        }
    }

    // ---- Motion Graphics Scene Painter -----------------------------------------

    private fun easeOutCubic(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        val inv = 1f - c
        return 1f - inv * inv * inv
    }

    private fun withAlpha(color: Int, alpha01: Float): Int =
        Color.argb((alpha01.coerceIn(0f, 1f) * 255f).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    private fun drawWrapped(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        maxWidth: Float,
        paint: Paint,
        lineHeight: Float,
        maxLines: Int = 3,
        center: Boolean = false
    ): Float {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val lines = mutableListOf<String>()
        var cur = ""
        for (w in words) {
            val cand = if (cur.isEmpty()) w else "$cur $w"
            if (paint.measureText(cand) <= maxWidth || cur.isEmpty()) {
                cur = cand
            } else {
                lines.add(cur)
                cur = w
                if (lines.size >= maxLines - 1) break
            }
        }
        if (cur.isNotEmpty() && lines.size < maxLines) lines.add(cur)
        var cy = y
        val oldAlign = paint.textAlign
        if (center) paint.textAlign = Paint.Align.CENTER
        for (line in lines) {
            canvas.drawText(line, if (center) x else x, cy, paint)
            cy += lineHeight
        }
        paint.textAlign = oldAlign
        return cy
    }

    private fun drawSceneFrame(
        canvas: Canvas,
        clip: SceneClip,
        allClips: List<SceneClip>,
        clipIdx: Int,
        localMs: Long,
        localP: Float,
        globalMs: Long,
        rms: Float
    ) {
        val w = WIDTH.toFloat()
        val h = HEIGHT.toFloat()
        val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        val accent = clip.accent

        // Deep rich editorial gradient background
        bg.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(0xFF070C18.toInt(), 0xFF0F172A.toInt(), 0xFF0B1224.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, bg)
        bg.shader = null

        // Subtle drifting radial glow orbs matching scene accent
        val driftX = sin(globalMs / 2400.0).toFloat() * 48f
        val driftY = cos(globalMs / 3100.0).toFloat() * 32f
        val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        orbPaint.shader = RadialGradient(w * 0.82f + driftX, h * 0.22f + driftY, 340f, withAlpha(accent, 0.26f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(w * 0.82f + driftX, h * 0.22f + driftY, 340f, orbPaint)
        orbPaint.shader = RadialGradient(w * 0.16f - driftX * 0.7f, h * 0.82f - driftY * 0.6f, 280f, withAlpha(accent, 0.16f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(w * 0.16f - driftX * 0.7f, h * 0.82f - driftY * 0.6f, 280f, orbPaint)

        // Subtle architectural dot grid
        val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(18, 226, 232, 240) }
        var gx = 32f
        while (gx < w) {
            var gy = 32f
            while (gy < h) {
                canvas.drawCircle(gx, gy, 1.3f, dotP)
                gy += 36f
            }
            gx += 36f
        }

        // Intro / Outro full-bleed cinematic cards
        if (clip.isIntro || clip.isOutro) {
            val enter = easeOutCubic(localP / 0.45f)
            val pillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, 0.22f) }
            val pillTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFE0ECFF.toInt()
                textSize = 15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.12f
            }
            val badgeW = max(180f, pillTxt.measureText(clip.chapter) + 44f)
            canvas.drawRoundRect(RectF(w / 2f - badgeW / 2f, 146f - (1f - enter) * 14f, w / 2f + badgeW / 2f, 180f - (1f - enter) * 14f), 17f, 17f, pillP)
            canvas.drawText(clip.chapter, w / 2f, 168f - (1f - enter) * 14f, pillTxt)

            val titleP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(0xFFF8FAFC.toInt(), enter)
                textSize = 44f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val nextY = drawWrapped(canvas, clip.title, w / 2f, 244f + (1f - enter) * 18f, w - 160f, titleP, 54f, maxLines = 2, center = true)

            val barW = 140f * enter
            val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
            canvas.drawRoundRect(RectF(w / 2f - barW / 2f, nextY - 8f, w / 2f + barW / 2f, nextY - 2f), 3f, 3f, lineP)

            val subP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(0xFFCBD5E1.toInt(), enter)
                textSize = 21f
                textAlign = Paint.Align.CENTER
            }
            drawWrapped(canvas, clip.subtitle, w / 2f, nextY + 34f, w - 200f, subP, 30f, maxLines = 2, center = true)

            val brandP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(140, 148, 163, 184)
                textSize = 13f
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.14f
            }
            canvas.drawText("NEMESIS ÉTUDE", w / 2f, h - 34f, brandP)
            return
        }

        // Top segmented chapter progress bar (NotebookLM / Stories style)
        val contentClips = allClips.filter { !it.isIntro && !it.isOutro }
        val contentIdx = contentClips.indexOf(clip).coerceAtLeast(0)
        val segCount = max(1, contentClips.size)
        val segGap = 6f
        val barLeft = 40f
        val barTotalW = w - 80f
        val segW = (barTotalW - segGap * (segCount - 1)) / segCount
        val trackP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(48, 255, 255, 255) }
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        for (si in 0 until segCount) {
            val sx = barLeft + si * (segW + segGap)
            canvas.drawRoundRect(RectF(sx, 20f, sx + segW, 25f), 2.5f, 2.5f, trackP)
            val fill = when {
                si < contentIdx -> 1f
                si == contentIdx -> localP
                else -> 0f
            }
            if (fill > 0f) {
                canvas.drawRoundRect(RectF(sx, 20f, sx + segW * fill, 25f), 2.5f, 2.5f, fillP)
            }
        }

        // Chapter badge & scene index
        val enter = easeOutCubic(localMs / 500f)
        val badgeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, 0.24f) }
        val badgeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(accent, 0.55f); style = Paint.Style.STROKE; strokeWidth = 1.2f
        }
        val chTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE2E8F0.toInt(); textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        val chW = chTxt.measureText(clip.chapter) + 28f
        val chRect = RectF(40f, 38f, 40f + chW, 66f)
        canvas.drawRoundRect(chRect, 14f, 14f, badgeP)
        canvas.drawRoundRect(chRect, 14f, 14f, badgeStroke)
        canvas.drawText(clip.chapter, 54f, 56.5f, chTxt)

        val idxP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF94A3B8.toInt(); textSize = 13f; textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("${contentIdx + 1} / $segCount", w - 40f, 56.5f, idxP)

        // Bold kinetic title
        val titleP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(0xFFF8FAFC.toInt(), enter)
            textSize = 31f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(clip.title, 40f, 108f + (1f - enter) * 14f, titleP)
        canvas.drawRoundRect(RectF(40f, 118f, 40f + 92f * enter, 122f), 2f, 2f, fillP)

        // Visual stage area: x=[40..920], y=[138..422]
        val stage = RectF(40f, 138f, w - 40f, 422f)
        val stageBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(20, 255, 255, 255) }
        val stageBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(34, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 1.2f
        }
        canvas.drawRoundRect(stage, 20f, 20f, stageBg)
        canvas.drawRoundRect(stage, 20f, 20f, stageBorder)

        drawVisualDiagram(canvas, stage, clip, localP, accent)

        // Synced dynamic subtitles bar at bottom + live audio waveform
        val capRect = RectF(40f, 438f, w - 126f, 514f)
        val capBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(175, 2, 6, 23) }
        val capBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 1f
        }
        canvas.drawRoundRect(capRect, 14f, 14f, capBg)
        canvas.drawRoundRect(capRect, 14f, 14f, capBorder)

        val relAudioMs = (clip.startMs + localMs) - clip.audioStartMs
        val activePhrase = clip.captions.firstOrNull { relAudioMs in it.first..it.second }?.third
            ?: if (relAudioMs < 0L) clip.captions.firstOrNull()?.third.orEmpty()
            else clip.captions.lastOrNull()?.third.orEmpty()

        if (activePhrase.isNotBlank()) {
            val subP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFF1F5F9.toInt()
                textSize = 18.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            }
            drawWrapped(canvas, activePhrase, capRect.left + 18f, capRect.top + 32f, capRect.width() - 36f, subP, 24f, maxLines = 2)
        }

        // Audio-reactive waveform indicator (bottom-right)
        val wfBox = RectF(w - 114f, 438f, w - 40f, 514f)
        canvas.drawRoundRect(wfBox, 14f, 14f, capBg)
        canvas.drawRoundRect(wfBox, 14f, 14f, capBorder)
        val barCount = 5
        val wfGap = 5f
        val wfBarW = 6f
        val wfStartX = wfBox.centerX() - (barCount * wfBarW + (barCount - 1) * wfGap) / 2f
        val wfMidY = wfBox.centerY()
        val wfPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        for (bi in 0 until barCount) {
            val wave = 0.22f + 0.78f * abs(sin(globalMs / 150.0 + bi * 1.15)).toFloat() * (0.25f + rms * 1.1f)
            val halfH = (wave.coerceIn(0.14f, 1f) * 22f)
            val bx = wfStartX + bi * (wfBarW + wfGap)
            canvas.drawRoundRect(RectF(bx, wfMidY - halfH, bx + wfBarW, wfMidY + halfH), 3f, 3f, wfPaint)
        }
    }

    private fun drawVisualDiagram(canvas: Canvas, stage: RectF, clip: SceneClip, p: Float, accent: Int) {
        val vd = clip.visualData
        val inner = RectF(stage.left + 26f, stage.top + 22f, stage.right - 26f, stage.bottom - 22f)
        val whiteP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF8FAFC.toInt(); typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val mutedP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCBD5E1.toInt() }
        val cardP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(30, 255, 255, 255) }
        val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(accent, 0.7f); style = Paint.Style.STROKE; strokeWidth = 2f
        }
        val accentFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }

        when (clip.visualType) {
            "stat_hero" -> {
                val e = easeOutCubic(p / 0.45f)
                val value = vd.optString("value").ifBlank { clip.bullets.firstOrNull() ?: "100%" }
                val label = vd.optString("label").ifBlank { clip.subtitle }
                val compare = vd.optString("compare")
                val cx = inner.left + inner.width() * 0.28f
                val cy = inner.centerY()
                val ringBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(35, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 14f
                }
                val ringFg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = accent; style = Paint.Style.STROKE; strokeWidth = 14f; strokeCap = Paint.Cap.ROUND
                }
                val rr = RectF(cx - 96f, cy - 96f, cx + 96f, cy + 96f)
                canvas.drawOval(rr, ringBg)
                canvas.drawArc(rr, -90f, 300f * e, false, ringFg)
                whiteP.textSize = if (value.length > 5) 38f else 50f
                whiteP.textAlign = Paint.Align.CENTER
                canvas.drawText(value.take(10), cx, cy + 16f, whiteP)
                whiteP.textAlign = Paint.Align.LEFT

                val tx = inner.left + inner.width() * 0.50f
                whiteP.textSize = 26f
                val afterY = drawWrapped(canvas, label, tx, cy - 28f, inner.right - tx - 12f, whiteP, 34f, maxLines = 3)
                if (compare.isNotBlank()) {
                    mutedP.textSize = 18f
                    drawWrapped(canvas, compare, tx, afterY + 14f, inner.right - tx - 12f, mutedP, 26f, maxLines = 2)
                }
            }

            "process", "concept_flow" -> {
                val arr = vd.optJSONArray("steps") ?: JSONArray()
                val items = if (arr.length() > 0) (0 until min(4, arr.length())).map {
                    val o = arr.optJSONObject(it)
                    (o?.optString("label") ?: arr.optString(it)) to (o?.optString("detail") ?: "")
                } else clip.bullets.take(3).map { it to "" }
                if (items.isEmpty()) { drawBulletCards(canvas, inner, clip, p, accent); return }
                val n = items.size
                val gap = 36f
                val cardW = (inner.width() - gap * (n - 1)) / n
                val cardH = 166f
                val cy = inner.centerY() - cardH / 2f
                items.forEachIndexed { idx, (lbl, det) ->
                    val segP = easeOutCubic((p - idx * 0.14f) / 0.35f)
                    val x = inner.left + idx * (cardW + gap)
                    val rect = RectF(x, cy + (1f - segP) * 20f, x + cardW, cy + cardH + (1f - segP) * 20f)
                    cardP.alpha = (segP * 40).toInt()
                    strokeP.alpha = (segP * 170).toInt()
                    canvas.drawRoundRect(rect, 18f, 18f, cardP)
                    canvas.drawRoundRect(rect, 18f, 18f, strokeP)

                    val badgeR = 19f
                    accentFill.alpha = (segP * 255).toInt()
                    canvas.drawCircle(rect.left + 28f, rect.top + 30f, badgeR, accentFill)
                    whiteP.textSize = 18f; whiteP.textAlign = Paint.Align.CENTER; whiteP.alpha = (segP * 255).toInt()
                    canvas.drawText("${idx + 1}", rect.left + 28f, rect.top + 36f, whiteP)
                    whiteP.textAlign = Paint.Align.LEFT

                    whiteP.textSize = 19f
                    val ny = drawWrapped(canvas, lbl, rect.left + 16f, rect.top + 76f, rect.width() - 32f, whiteP, 24f, maxLines = 2)
                    if (det.isNotBlank()) {
                        mutedP.textSize = 15f; mutedP.alpha = (segP * 220).toInt()
                        drawWrapped(canvas, det, rect.left + 16f, ny + 8f, rect.width() - 32f, mutedP, 21f, maxLines = 2)
                    }
                    // Directional animated arrow to next step
                    if (idx < n - 1) {
                        val aP = easeOutCubic((p - idx * 0.14f - 0.1f) / 0.25f)
                        val ax1 = rect.right + 6f
                        val ax2 = rect.right + gap - 6f
                        val ay = rect.centerY()
                        val ex = ax1 + (ax2 - ax1) * aP
                        val arrowP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = withAlpha(accent, aP); strokeWidth = 3.5f; strokeCap = Paint.Cap.ROUND
                        }
                        canvas.drawLine(ax1, ay, ex, ay, arrowP)
                        if (aP > 0.7f) {
                            canvas.drawLine(ex - 7f, ay - 7f, ex, ay, arrowP)
                            canvas.drawLine(ex - 7f, ay + 7f, ex, ay, arrowP)
                        }
                    }
                }
            }

            "comparison" -> {
                val leftTitle = vd.optString("left_title", "Approche A")
                val rightTitle = vd.optString("right_title", "Approche B")
                val lArr = vd.optJSONArray("left_items") ?: JSONArray()
                val rArr = vd.optJSONArray("right_items") ?: JSONArray()
                val halfW = (inner.width() - 28f) / 2f
                listOf(
                    Triple(inner.left, leftTitle, (0 until min(4, lArr.length())).map { lArr.optString(it) } to accent),
                    Triple(inner.left + halfW + 28f, rightTitle, (0 until min(4, rArr.length())).map { rArr.optString(it) } to 0xFF10B981.toInt())
                ).forEachIndexed { side, (lx, hd, pair) ->
                    val (list, col) = pair
                    val e = easeOutCubic((p - side * 0.16f) / 0.35f)
                    val rect = RectF(lx, inner.top + 8f + (1f - e) * 18f, lx + halfW, inner.bottom - 8f + (1f - e) * 18f)
                    canvas.drawRoundRect(rect, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(col, 0.12f * e) })
                    canvas.drawRoundRect(rect, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(col, 0.65f * e); style = Paint.Style.STROKE; strokeWidth = 2f })
                    whiteP.textSize = 21f; whiteP.color = withAlpha(0xFFF8FAFC.toInt(), e)
                    canvas.drawText(hd, rect.left + 20f, rect.top + 38f, whiteP)
                    canvas.drawRoundRect(RectF(rect.left + 20f, rect.top + 48f, rect.left + 84f, rect.top + 52f), 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(col, e) })
                    var iy = rect.top + 82f
                    mutedP.textSize = 17.5f; mutedP.color = withAlpha(0xFFE2E8F0.toInt(), e)
                    list.forEachIndexed { li, item ->
                        val ie = easeOutCubic((p - side * 0.16f - li * 0.08f) / 0.3f)
                        canvas.drawCircle(rect.left + 26f, iy - 6f, 4.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(col, ie) })
                        iy = drawWrapped(canvas, item, rect.left + 40f, iy, rect.width() - 56f, mutedP, 23f, maxLines = 2) + 8f
                    }
                }
            }

            "bars" -> {
                val arr = vd.optJSONArray("items") ?: JSONArray()
                val unit = vd.optString("unit")
                val entries = (0 until min(5, arr.length())).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    o.optString("label") to o.optDouble("value", 0.0)
                }
                if (entries.isEmpty()) { drawBulletCards(canvas, inner, clip, p, accent); return }
                val maxV = entries.maxOf { abs(it.second) }.coerceAtLeast(1.0)
                val rowH = (inner.height() - 16f) / entries.size
                entries.forEachIndexed { i, (lbl, valNum) ->
                    val e = easeOutCubic((p - i * 0.1f) / 0.42f)
                    val ry = inner.top + 12f + i * rowH
                    whiteP.textSize = 17.5f; whiteP.alpha = (e * 255).toInt()
                    canvas.drawText(lbl.take(22), inner.left + 8f, ry + rowH * 0.52f, whiteP)
                    val trackL = inner.left + 230f
                    val trackR = inner.right - 92f
                    val trackT = ry + rowH * 0.28f
                    val trackB = ry + rowH * 0.68f
                    canvas.drawRoundRect(RectF(trackL, trackT, trackR, trackB), 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(32, 255, 255, 255) })
                    val frac = ((abs(valNum) / maxV).toFloat() * e).coerceIn(0f, 1f)
                    canvas.drawRoundRect(RectF(trackL, trackT, trackL + (trackR - trackL) * frac, trackB), 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
                    val valTxt = if (valNum % 1.0 == 0.0) "${(valNum * e).toInt()}$unit" else String.format(Locale.FRANCE, "%.1f%s", valNum * e, unit)
                    whiteP.textAlign = Paint.Align.RIGHT
                    canvas.drawText(valTxt, inner.right - 8f, ry + rowH * 0.55f, whiteP)
                    whiteP.textAlign = Paint.Align.LEFT
                }
            }

            "cycle" -> {
                val centerLbl = vd.optString("center").ifBlank { clip.chapter }
                val nArr = vd.optJSONArray("nodes") ?: JSONArray()
                val nodes = if (nArr.length() > 0) (0 until min(5, nArr.length())).map { nArr.optString(it) }
                else clip.bullets.take(4)
                if (nodes.isEmpty()) { drawBulletCards(canvas, inner, clip, p, accent); return }
                val cx = inner.centerX()
                val cy = inner.centerY()
                val rad = 92f
                val orbitP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(accent, 0.45f); style = Paint.Style.STROKE; strokeWidth = 3f
                    pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
                }
                canvas.drawCircle(cx, cy, rad, orbitP)
                canvas.drawCircle(cx, cy, 48f, accentFill)
                whiteP.textSize = 15f; whiteP.textAlign = Paint.Align.CENTER
                drawWrapped(canvas, centerLbl.take(16), cx, cy + 5f, 84f, whiteP, 18f, maxLines = 2, center = true)

                val activeIdx = (p * nodes.size).toInt().coerceIn(0, nodes.lastIndex)
                nodes.forEachIndexed { i, label ->
                    val angle = -PI / 2.0 + (2.0 * PI * i / nodes.size)
                    val nx = cx + cos(angle).toFloat() * (rad + 76f)
                    val ny = cy + sin(angle).toFloat() * rad
                    val lit = i <= activeIdx
                    val box = RectF(nx - 88f, ny - 26f, nx + 88f, ny + 26f)
                    canvas.drawRoundRect(box, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (lit) withAlpha(accent, 0.28f) else Color.argb(26, 255, 255, 255) })
                    canvas.drawRoundRect(box, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (lit) accent else Color.argb(55, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = if (i == activeIdx) 2.5f else 1.2f })
                    whiteP.textSize = 15f; whiteP.alpha = if (lit) 255 else 170
                    canvas.drawText(label.take(18), nx, ny + 5.5f, whiteP)
                }
                whiteP.textAlign = Paint.Align.LEFT
            }

            "timeline" -> {
                val eArr = vd.optJSONArray("events") ?: JSONArray()
                val events = if (eArr.length() > 0) (0 until min(4, eArr.length())).map {
                    val o = eArr.optJSONObject(it)
                    (o?.optString("date") ?: "Étape ${it + 1}") to (o?.optString("label") ?: eArr.optString(it))
                } else clip.bullets.take(4).mapIndexed { i, b -> "Étape ${i + 1}" to b }
                if (events.isEmpty()) { drawBulletCards(canvas, inner, clip, p, accent); return }
                val lineY = inner.centerY() - 8f
                val lx = inner.left + 64f
                val rx = inner.right - 64f
                canvas.drawLine(lx, lineY, rx, lineY, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(50, 255, 255, 255); strokeWidth = 5f })
                val drawProg = easeOutCubic(p / 0.72f)
                canvas.drawLine(lx, lineY, lx + (rx - lx) * drawProg, lineY, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent; strokeWidth = 5f; strokeCap = Paint.Cap.ROUND })
                events.forEachIndexed { i, (dt, lbl) ->
                    val frac = if (events.size == 1) 0.5f else i.toFloat() / (events.size - 1)
                    val ex = lx + (rx - lx) * frac
                    val lit = drawProg >= frac - 0.04f
                    canvas.drawCircle(ex, lineY, if (lit) 13f else 9f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (lit) accent else 0xFF334155.toInt() })
                    canvas.drawCircle(ex, lineY, 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
                    val topTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, if (lit) 1f else 0.5f); textSize = 16f; textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
                    canvas.drawText(dt.take(14), ex, lineY - 28f, topTxt)
                    whiteP.textSize = 16.5f; whiteP.textAlign = Paint.Align.CENTER; whiteP.alpha = if (lit) 255 else 140
                    drawWrapped(canvas, lbl, ex, lineY + 38f, (inner.width() / events.size) - 18f, whiteP, 22f, maxLines = 2, center = true)
                }
                whiteP.textAlign = Paint.Align.LEFT
            }

            "hierarchy" -> {
                val centerLbl = vd.optString("center").ifBlank { clip.title }
                val bArr = vd.optJSONArray("branches") ?: JSONArray()
                val branches = if (bArr.length() > 0) (0 until min(4, bArr.length())).map { bArr.optString(it) } else clip.bullets.take(4)
                if (branches.isEmpty()) { drawBulletCards(canvas, inner, clip, p, accent); return }
                val rootRect = RectF(inner.centerX() - 150f, inner.top + 16f, inner.centerX() + 150f, inner.top + 74f)
                canvas.drawRoundRect(rootRect, 16f, 16f, accentFill)
                whiteP.textSize = 19f; whiteP.textAlign = Paint.Align.CENTER
                canvas.drawText(centerLbl.take(22), rootRect.centerX(), rootRect.centerY() + 7f, whiteP)
                val n = branches.size
                val gap = 18f
                val bw = (inner.width() - gap * (n - 1)) / n
                val by = inner.bottom - 108f
                branches.forEachIndexed { i, b ->
                    val be = easeOutCubic((p - i * 0.12f) / 0.35f)
                    val bx = inner.left + i * (bw + gap)
                    val bRect = RectF(bx, by + (1f - be) * 16f, bx + bw, by + 92f + (1f - be) * 16f)
                    val conn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, be * 0.7f); strokeWidth = 2.5f }
                    val path = Path().apply {
                        moveTo(rootRect.centerX(), rootRect.bottom)
                        cubicTo(rootRect.centerX(), rootRect.bottom + 36f, bRect.centerX(), bRect.top - 36f, bRect.centerX(), bRect.top)
                    }
                    canvas.drawPath(path, conn.apply { style = Paint.Style.STROKE })
                    canvas.drawRoundRect(bRect, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb((be * 34).toInt(), 255, 255, 255) })
                    canvas.drawRoundRect(bRect, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, be * 0.65f); style = Paint.Style.STROKE; strokeWidth = 1.6f })
                    whiteP.textSize = 16.5f; whiteP.alpha = (be * 255).toInt()
                    drawWrapped(canvas, b, bRect.centerX(), bRect.centerY() - 2f, bw - 20f, whiteP, 21f, maxLines = 2, center = true)
                }
                whiteP.textAlign = Paint.Align.LEFT
            }

            "quote" -> {
                val e = easeOutCubic(p / 0.45f)
                val qText = vd.optString("quote").ifBlank { clip.narration.take(120) }
                val author = vd.optString("author").ifBlank { clip.subtitle }
                val qMark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(accent, 0.55f * e); textSize = 110f
                    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                }
                canvas.drawText("“", inner.left + 12f, inner.top + 86f, qMark)
                val qp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(0xFFF8FAFC.toInt(), e); textSize = 27f
                    typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC); textAlign = Paint.Align.CENTER
                }
                val ny = drawWrapped(canvas, qText, inner.centerX(), inner.centerY() - 18f, inner.width() - 110f, qp, 38f, maxLines = 3, center = true)
                if (author.isNotBlank()) {
                    mutedP.textSize = 17f; mutedP.textAlign = Paint.Align.CENTER; mutedP.color = withAlpha(accent, e)
                    canvas.drawText("— $author", inner.centerX(), ny + 22f, mutedP)
                    mutedP.textAlign = Paint.Align.LEFT
                }
            }

            else -> drawBulletCards(canvas, inner, clip, p, accent)
        }
    }

    private fun drawBulletCards(canvas: Canvas, inner: RectF, clip: SceneClip, p: Float, accent: Int) {
        val list = clip.bullets.ifEmpty { listOf(clip.subtitle.ifBlank { clip.title }) }.take(4)
        val rowH = min(68f, (inner.height() - 16f) / max(1, list.size))
        val whiteP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF8FAFC.toInt(); textSize = 20f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        list.forEachIndexed { idx, txt ->
            val e = easeOutCubic((p - idx * 0.14f) / 0.35f)
            val top = inner.top + 10f + idx * (rowH + 10f) + (1f - e) * 14f
            val r = RectF(inner.left, top, inner.right, top + rowH - 8f)
            canvas.drawRoundRect(r, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb((e * 32).toInt(), 255, 255, 255) })
            canvas.drawRoundRect(RectF(r.left, r.top, r.left + 6f, r.bottom), 3f, 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accent, e) })
            whiteP.alpha = (e * 255).toInt()
            canvas.drawText(txt.take(62), r.left + 24f, r.centerY() + 7f, whiteP)
        }
    }
}

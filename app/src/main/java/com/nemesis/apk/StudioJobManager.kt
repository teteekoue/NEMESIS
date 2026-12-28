package com.nemesis.apk

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import com.chaquo.python.PyObject
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * Persistent, parallel, network-resilient Studio job coordinator.
 * - Runs up to 4 artifact generations concurrently (no single-instance lock).
 * - Survives tab switches, dialog closes, and temporary network interruptions.
 * - Auto-resumes waiting_network jobs when ConnectivityManager detects internet restored.
 * - Compiles video_explainer artifacts into real offline MP4 files via StudyVideoRenderer.
 */
internal object StudioJobManager {

    private val executor = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val activeJobIds = ConcurrentHashMap.newKeySet<String>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()
    private val listeners = CopyOnWriteArraySet<(String) -> Unit>()

    @Volatile private var pyRef: PyObject? = null
    @Volatile private var appCtx: Context? = null
    @Volatile private var cfgProvider: (() -> JSONObject)? = null
    @Volatile private var netCallbackRegistered = false

    fun init(context: Context, py: PyObject, engineCfgProvider: () -> JSONObject) {
        appCtx = context.applicationContext
        pyRef = py
        cfgProvider = engineCfgProvider
        registerNetworkWatcher(context.applicationContext)
    }

    fun updateConfigProvider(provider: () -> JSONObject) {
        cfgProvider = provider
    }

    fun addListener(listener: (notebookId: String) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (notebookId: String) -> Unit) {
        listeners.remove(listener)
    }

    @Volatile private var lastNotifyMs = 0L
    private val pendingNotify = ConcurrentHashMap.newKeySet<String>()
    private val flushNotify = Runnable {
        val batch = pendingNotify.toList()
        pendingNotify.clear()
        lastNotifyMs = System.currentTimeMillis()
        for (nb in batch) {
            for (l in listeners) {
                try { l(nb) } catch (_: Throwable) {}
            }
        }
    }

    private fun notifyChanged(notebookId: String) {
        pendingNotify.add(notebookId)
        val elapsed = System.currentTimeMillis() - lastNotifyMs
        main.removeCallbacks(flushNotify)
        if (elapsed >= 280L) {
            main.post(flushNotify)
        } else {
            main.postDelayed(flushNotify, 280L - elapsed)
        }
    }

    private fun registerNetworkWatcher(context: Context) {
        if (netCallbackRegistered) return
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    main.postDelayed({ resumeWaitingNetworkJobs() }, 1200L)
                }
            })
            netCallbackRegistered = true
        } catch (_: Throwable) {}
    }

    fun resetForScope() {
        for (id in activeJobIds) cancelledIds.add(id)
        try { pyRef?.callAttr("notebook_cancel_generation", "") } catch (_: Throwable) {}
        activeJobIds.clear()
        cancelledIds.clear()
    }

    fun listJobs(notebookId: String): JSONArray {
        val py = pyRef ?: return JSONArray()
        return try {
            JSONArray(py.callAttr("notebook_list_jobs", notebookId).toString())
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    fun isRunning(jobId: String): Boolean = activeJobIds.contains(jobId)

    fun launch(
        context: Context,
        py: PyObject,
        notebookId: String,
        kind: String,
        optionsJson: String,
        engineCfgProvider: () -> JSONObject,
        existingJobId: String? = null,
        onComplete: ((ok: Boolean, kind: String, artifactId: String, message: String) -> Unit)? = null
    ): String {
        init(context, py, engineCfgProvider)
        val jobId = existingJobId?.takeIf { it.isNotBlank() } ?: ("job_" + UUID.randomUUID().toString().take(10))
        if (!activeJobIds.add(jobId)) return jobId
        cancelledIds.remove(jobId)

        val ctx = context.applicationContext
        val cfgJson = try { engineCfgProvider().toString() } catch (_: Throwable) { "{}" }
        try { py.callAttr("notebook_upsert_job", jobId, notebookId, kind, optionsJson, "") } catch (_: Throwable) {}
        notifyChanged(notebookId)

        executor.submit {
            var ok = false
            var artifactId = ""
            var msg = ""
            var waitingNet = false
            try {
                val res = JSONObject(
                    py.callAttr("notebook_generate_artifact", notebookId, kind, optionsJson, cfgJson, jobId).toString()
                )
                if (cancelledIds.contains(jobId) || res.optBoolean("cancelled")) {
                    msg = "Annulé"
                } else if (res.optBoolean("waiting_network")) {
                    waitingNet = true
                    msg = res.optString("error", "Connexion interrompue — reprise automatique dès le retour du réseau.")
                } else if (!res.optBoolean("ok")) {
                    msg = res.optString("error", "Génération impossible.")
                } else {
                    val art = res.optJSONObject("artifact")
                    artifactId = art?.optString("id").orEmpty()
                    if (res.optBoolean("needs_render") && artifactId.isNotBlank()) {
                        val full = try {
                            JSONObject(py.callAttr("notebook_get_artifact", artifactId).toString()).optJSONObject("artifact")
                        } catch (_: Throwable) { null }
                        val payload = full?.optJSONObject("payload")
                        val artTitle = full?.optString("title") ?: art?.optString("title").orEmpty()
                        if (payload != null) {
                            val rendered = StudyVideoRenderer.renderToMp4(
                                context = ctx,
                                artifactId = artifactId,
                                title = artTitle,
                                payload = payload,
                                isCancelled = { cancelledIds.contains(jobId) },
                                onProgress = { pct, detail ->
                                    try { py.callAttr("notebook_update_job_render", jobId, pct, detail, "rendering") } catch (_: Throwable) {}
                                    notifyChanged(notebookId)
                                }
                            )
                            try {
                                py.callAttr("notebook_finish_video_artifact", jobId, artifactId, rendered.durationSec, rendered.sceneCount)
                            } catch (_: Throwable) {}
                            ok = true
                            msg = "Vidéo MP4 prête !"
                        } else {
                            msg = "Script vidéo introuvable pour le rendu MP4."
                            try { py.callAttr("notebook_mark_job_error", jobId, msg, false) } catch (_: Throwable) {}
                        }
                    } else {
                        ok = true
                        msg = "Prêt !"
                    }
                }
            } catch (_: InterruptedException) {
                msg = "Rendu annulé."
            } catch (e: Throwable) {
                msg = (e.message ?: "Erreur pendant la génération.").take(220)
                val isNet = msg.lowercase().let {
                    it.contains("network") || it.contains("timeout") || it.contains("connection") || it.contains("réseau")
                }
                waitingNet = isNet
                try { py.callAttr("notebook_mark_job_error", jobId, msg, isNet) } catch (_: Throwable) {}
            } finally {
                activeJobIds.remove(jobId)
                cancelledIds.remove(jobId)
                notifyChanged(notebookId)
                if (!waitingNet) {
                    main.post { onComplete?.invoke(ok, kind, artifactId, msg) }
                } else {
                    main.post { onComplete?.invoke(false, kind, "", msg) }
                }
            }
        }
        return jobId
    }

    fun resumeJob(context: Context, job: JSONObject) {
        val py = pyRef ?: return
        val provider = cfgProvider ?: return
        val jobId = job.optString("id")
        val nid = job.optString("notebook_id")
        val kind = job.optString("kind")
        val opts = job.optString("options_json", "{}")
        if (jobId.isBlank() || nid.isBlank() || kind.isBlank() || isRunning(jobId)) return
        launch(context, py, nid, kind, opts, provider, existingJobId = jobId)
    }

    fun resumeWaitingNetworkJobs() {
        val ctx = appCtx ?: return
        val py = pyRef ?: return
        val provider = cfgProvider ?: return
        executor.submit {
            val all = try { JSONArray(py.callAttr("notebook_list_jobs", "").toString()) } catch (_: Throwable) { JSONArray() }
            for (i in 0 until all.length()) {
                val job = all.optJSONObject(i) ?: continue
                val st = job.optString("status")
                if (st == "waiting_network" && !isRunning(job.optString("id"))) {
                    launch(ctx, py, job.optString("notebook_id"), job.optString("kind"), job.optString("options_json", "{}"), provider, existingJobId = job.optString("id"))
                }
            }
        }
    }

    fun cancel(jobId: String, notebookId: String) {
        cancelledIds.add(jobId)
        try { pyRef?.callAttr("notebook_cancel_job", jobId) } catch (_: Throwable) {}
        notifyChanged(notebookId)
    }

    fun dismiss(jobId: String, notebookId: String) {
        cancelledIds.add(jobId)
        try { pyRef?.callAttr("notebook_dismiss_job", jobId) } catch (_: Throwable) {}
        notifyChanged(notebookId)
    }
}

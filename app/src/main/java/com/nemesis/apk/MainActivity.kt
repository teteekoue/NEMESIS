package com.nemesis.apk

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.tables.TablePlugin
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import android.Manifest
import android.content.pm.PackageManager
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.google.android.gms.common.api.ApiException
import androidx.credentials.CredentialManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : Activity() {
    private val white get() = StudioDesign.surface
    private val canvas get() = StudioDesign.paper
    private val surfaceWarm get() = StudioDesign.surfaceWarm
    private val sidebar get() = StudioDesign.rail
    private val userBubble get() = StudioDesign.userBubble
    private val pale get() = StudioDesign.tint
    private val primary get() = StudioDesign.clay
    private val strong get() = StudioDesign.ink
    private val inkSoft get() = StudioDesign.inkSoft
    private val muted get() = StudioDesign.muted
    private val line get() = StudioDesign.edge
    private val danger get() = StudioDesign.error
    private val dangerTint get() = StudioDesign.errorTint
    private val success get() = StudioDesign.success
    private val successTint get() = StudioDesign.successTint
    private val warning get() = StudioDesign.warning
    private val warningTint get() = StudioDesign.warningTint
    private val codeBg get() = StudioDesign.codeBg
    private var connectorFilter = "all"
    private var connectorQuery = ""
    private var automationFilter = "all"
    private val drafts = mutableMapOf<String,String>()
    private val attachments = mutableMapOf<String,MutableList<JSONObject>>()
    private var currentSession: String? = null
    private var currentMode = "work"
    private var newConversationMode = "work"
    private data class Place(val kind:String,val key:String,val env:String)
    private var uploadPlace:Place?=null
    private val transferDir get()=File(cacheDir,"nemesis-xfer").canonicalFile.apply{mkdirs()}
    private fun temporary(file:File)=try{file.name.startsWith("ui-") && !java.nio.file.Files.isSymbolicLink(file.toPath()) && file.isFile && java.nio.file.Files.isSameFile(file.parentFile.toPath(),transferDir.toPath())}catch(_:Exception){false}

    private var currentProjectId: String? = null
    private val busy get() = JobRunner.busySession != null
    private val busySession get() = JobRunner.busySession
    private val pendingPreview get() = JobRunner.preview
    private var webHost: FrameLayout? = null
    private var screen = "home"
    private var drawer: View? = null
    private var sidebarView:ConversationSidebar?=null
    private val sidebarPositions=mutableMapOf<String,ConversationSidebar.Position>()
    private var historySection="agent";private var historyProject:String?=null
    private fun draftKey(mode:String,project:String?)="draft:$mode:${project.orEmpty()}"
    private var host = FrameLayoutPlaceholder()
    private lateinit var root: LinearLayout
    private var selectedFile: String? = null
    private var pickerSession: String? = null
    private var markdown: Markwon? = null
    private var pythonReady = false
    @Volatile private var runtimeBooting = false
    private var startupError: String? = null
    // Python and SQLite may block; never wait for them in the UI stream timer.
    private val streamReader = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val chatLoader = java.util.concurrent.Executors.newFixedThreadPool(2)
    private var chatLoadSerial = 0L
    private var chatLoadingId: String? = null
    private var activeTranscript:TranscriptScroll?=null
    private var transcriptKey:String?=null
    private var restoredPosition:TranscriptScroll.Position?=null
    private val historyVisible = mutableMapOf<String,Int>()
    private var voice: VoiceController? = null
    private var activeVoiceInput: EditText? = null
    private var voiceBaseText: String = ""
    private var refreshMicUi: ((Boolean) -> Unit)? = null
    private val speakRefreshers = mutableMapOf<Long, (Long?) -> Unit>()
    private var pendingExportFile: Pair<File, ConversationExporter.Format>? = null
    private var pendingStudioDownload: NotebookStudioViewer.ExportBundle? = null
    private val pendingDraftConnectors = mutableSetOf<String>()
    private val reqMic = 309
    private val reqExportDoc = 310
    private val reqStudioDownload = 311
    private val authScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val credentialManager by lazy { CredentialManager.create(this) }
    private val cloudRepo by lazy { NemesisCloudRepository(this) }
    private var autoSignInAttempted = false
    private var tokenHarborAutoConnecting = false
    private var tokenHarborAutoConnectAttempted = false
    private var authLoading = false
    private var authError: String? = null
    private var syncBusy = false
    private var lastSyncSummary = ""
    private var pendingLaunchState: Bundle? = null
    private var deviceWatchJob: kotlinx.coroutines.Job? = null
    private var devicesListJob: kotlinx.coroutines.Job? = null
    private var connectedDevices: List<CloudDeviceSession> = emptyList()
    private var connectedDevicesCount: Int = 0
    private var devicesLoading: Boolean = false
    private var deviceWasConfirmedActive: Boolean = false
    private var currentSettingsCategory: String = ""
    private var artifactsTab: String = "artifacts"
    private var artifactFilter: String = "all"
    private var artifactQuery: String = ""
    private var currentNotebookId: String? = null
    private var currentNotebookTab: String = "sources"
    private var pendingNotebookFileTarget: String? = null
    private fun applyAccountScope(scope: String) {
        val clean = AccountScope.setActiveScope(this, scope)
        StudioJobManager.resetForScope()
        StudioDesign.reloadForScope(this, clean)
        InferenceStore.migrateForScope(this, clean)
        try { GoogleWorkspaceBridge.migrateForScope(clean) } catch (_: Throwable) {}
        try { GitHubBridge.migrateForScope(clean) } catch (_: Throwable) {}
        if (pythonReady) {
            try { py.callAttr("switch_account_scope", clean) } catch (_: Throwable) {}
        }
        drafts.clear()
        attachments.clear()
        pendingDraftConnectors.clear()
        sidebarPositions.clear()
        historyVisible.clear()
        currentSession = null
        currentProjectId = null
        currentNotebookId = null
        currentNotebookTab = "sources"
        restoredPosition = null
        lastSyncSummary = ""
        connectedDevices = emptyList()
        connectedDevicesCount = 0
        tokenHarborAutoConnectAttempted = false
        tokenHarborAutoConnecting = false
        markdown = buildMarkdown()
    }

    private fun isLocalModeActive(): Boolean =
        NemesisAuthManager.currentUser() == null && AccountScope.isLocalMode(this)
    private val py get() = Python.getInstance().getModule("mobile_agent")
    private fun dp(v: Int) = (v * resources.displayMetrics.density + .5f).toInt()
    private fun isWideLayout() = resources.configuration.screenWidthDp >= 840
    private fun wideContentWidthPx() = dp((resources.configuration.screenWidthDp - 300 - 40).coerceIn(400,960))

    // A nullable holder avoids touching a View before the Activity is created.
    private class FrameLayoutPlaceholder { var value: FrameLayout? = null }

    private fun buildMarkdown(): Markwon? {
        return try {
            val codeTextColor = strong
            val codeBackground = codeBg
            val accentColor = primary
            val borderLine = line
            val monoFace = StudioDesign.mono
            Markwon.builder(this)
                .usePlugin(TablePlugin.create(this))
                .usePlugin(object : AbstractMarkwonPlugin() {
                    override fun configureTheme(builder: MarkwonTheme.Builder) {
                        builder
                            .linkColor(accentColor)
                            .blockQuoteColor(accentColor)
                            .blockQuoteWidth(dp(3))
                            .codeTextColor(codeTextColor)
                            .codeBackgroundColor(codeBackground)
                            .codeBlockBackgroundColor(codeBackground)
                            .codeBlockTextColor(codeTextColor)
                            .codeTypeface(monoFace)
                            .codeBlockTypeface(monoFace)
                            .codeBlockMargin(dp(12))
                            .headingBreakHeight(0)
                            .thematicBreakColor(borderLine)
                            .thematicBreakHeight(dp(1))
                            .bulletWidth(dp(5))
                            .listItemColor(accentColor)
                    }
                })
                .build()
        } catch (_: Throwable) {
            try { Markwon.create(this) } catch (_: Throwable) { null }
        }
    }

    private fun configuredConnectorCount(): Int {
        if (!pythonReady) return 0
        var count = 0
        try {
            val g = JSONObject(py.callAttr("connector_status", "google_workspace").toString())
            if (g.optBoolean("configured")) count++
        } catch (_: Throwable) {}
        try {
            val gh = JSONObject(py.callAttr("connector_status", "github").toString())
            if (gh.optBoolean("configured")) count++
        } catch (_: Throwable) {}
        try {
            count += JSONArray(py.callAttr("mcp_servers").toString()).length()
        } catch (_: Throwable) {}
        return count
    }

    private fun applyThemeAndRebuild(navigate: () -> Unit) {
        StudioDesign.applySystemBars(this, canvas, white)
        markdown = buildMarkdown()
        host.value?.setBackgroundColor(canvas)
        navigate()
    }

    private fun voiceEngine(): VoiceController {
        voice?.let { return it }
        return VoiceController(
            this,
            onListeningChanged = { listening -> runOnUiThread { refreshMicUi?.invoke(listening) } },
            onTranscript = { spoken, isFinal ->
                runOnUiThread {
                    val target = activeVoiceInput ?: return@runOnUiThread
                    val combined = if (voiceBaseText.isBlank()) spoken else "${voiceBaseText.trimEnd()} $spoken"
                    target.setText(combined)
                    target.setSelection(target.text.length)
                    if (isFinal) voiceBaseText = combined
                }
            },
            onError = { msg -> runOnUiThread { if (!isFinishing && !isDestroyed) toast(msg) } },
            onSpeakingChanged = { msgId ->
                runOnUiThread {
                    speakRefreshers.values.forEach { it(msgId) }
                }
            }
        ).also { voice = it }
    }

    private fun startMicWithPermission(target: EditText) {
        activeVoiceInput = target
        val ve = voiceEngine()
        if (ve.isListening) {
            ve.stopDictation()
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), reqMic)
            return
        }
        voiceBaseText = target.text.toString()
        ve.startDictation()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == reqMic) {
            if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                activeVoiceInput?.let {
                    voiceBaseText = it.text.toString()
                    voiceEngine().startDictation()
                }
            } else {
                toast("Autorisation microphone refusée.")
            }
        }
    }

    private fun showExportSheet(sid: String) {
        if (!pythonReady) return
        sheet("Exporter & partager", "Choisissez le format d’export de cette discussion.") { body, dialog ->
            fun doExport(fmt: ConversationExporter.Format, share: Boolean) {
                dialog.dismiss()
                toast("Préparation de l’export ${fmt.label}…")
                Thread {
                    try {
                        val payload = JSONObject(py.callAttr("export_session", sid).toString())
                        if (!payload.optBoolean("ok")) {
                            runOnUiThread { toast(payload.optString("error", "Export impossible.")) }
                            return@Thread
                        }
                        val file = ConversationExporter.writeExport(this@MainActivity, payload, fmt)
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            if (share) {
                                val intent = ConversationExporter.shareIntent(this@MainActivity, file, fmt, payload.optString("title"))
                                try {
                                    startActivity(Intent.createChooser(intent, "Partager la discussion"))
                                } catch (_: Throwable) {
                                    toast("Aucune application de partage disponible.")
                                }
                            } else {
                                pendingExportFile = file to fmt
                                val saveIntent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = fmt.mime
                                    putExtra(Intent.EXTRA_TITLE, file.name)
                                }
                                try {
                                    startActivityForResult(saveIntent, reqExportDoc)
                                } catch (_: Throwable) {
                                    pendingExportFile = null
                                    toast("Sélecteur de fichier indisponible.")
                                }
                            }
                        }
                    } catch (e: Throwable) {
                        runOnUiThread { if (!isDestroyed) toast("Erreur d’export : ${e.message ?: "inconnue"}") }
                    }
                }.start()
            }

            for (fmt in ConversationExporter.Format.entries) {
                val glyph = when (fmt) {
                    ConversationExporter.Format.PDF -> "file"
                    ConversationExporter.Format.MARKDOWN -> "code"
                    ConversationExporter.Format.TEXT -> "edit"
                }
                body.addView(sheetRow("Partager · ${fmt.label}", "Envoyer vers une application ou un contact", glyph) { doExport(fmt, share = true) })
                body.addView(gap(8))
            }
            body.addView(separator())
            body.addView(gap(8))
            body.addView(sheetRow("Enregistrer PDF sur l’appareil", "Choisir le dossier de destination", "download") { doExport(ConversationExporter.Format.PDF, share = false) })
            body.addView(gap(8))
            body.addView(sheetRow("Enregistrer Markdown (.md)", "Copie complète avec blocs de code", "download") { doExport(ConversationExporter.Format.MARKDOWN, share = false) })
        }
    }

    private fun openSandboxPreview(sid: String?, initialUrl: String? = null) {
        SandboxPreviewDialog.show(
            this,
            sessionId = sid,
            initialUrl = initialUrl,
            discover = { s, cb ->
                Thread {
                    val info = try {
                        if (pythonReady) JSONObject(py.callAttr("preview_discover", s.orEmpty()).toString())
                        else JSONObject().put("ok", false)
                    } catch (_: Throwable) { JSONObject().put("ok", false) }
                    runOnUiThread { if (!isFinishing && !isDestroyed) cb(info) }
                }.start()
            },
            loadHtml = { s, rel, cb ->
                Thread {
                    val res = try {
                        JSONObject(py.callAttr("read_preview_html", s, rel).toString())
                    } catch (e: Throwable) {
                        JSONObject().put("ok", false).put("error", e.message ?: "Lecture impossible")
                    }
                    runOnUiThread { if (!isFinishing && !isDestroyed) cb(res) }
                }.start()
            },
            stopServer = { s, cb ->
                Thread {
                    val ok = try {
                        JSONObject(py.callAttr("web_preview_stop", s).toString()).optBoolean("success", false)
                    } catch (_: Throwable) { false }
                    runOnUiThread { if (!isFinishing && !isDestroyed) cb(ok) }
                }.start()
            }
        )
    }

    private fun startupDiagnostics(error: Throwable): String {
        val abi = try { AgentRuntimeBootstrap.processAbi() } catch (_: Throwable) { "inconnue" }
        val supported = try { android.os.Build.SUPPORTED_ABIS.joinToString(", ") } catch (_: Throwable) { "inconnue" }
        val detail = generateSequence<Throwable>(error) { it.cause }
            .take(4)
            .joinToString("\n") { t -> "${t.javaClass.simpleName}: ${t.message ?: "(sans message)"}" }
        return "Architecture active : $abi\n" +
            "ABIs prises en charge : $supported\n" +
            "Android : ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})\n\n" +
            detail
    }

    private fun initRuntimeSafely(): Boolean {
        return try {
            val appCtx = applicationContext
            if (!Python.isStarted()) {
                AgentRuntimeBootstrap.refreshExtractedPythonSources(this)
                Python.start(AndroidPlatform(appCtx))
            }
            if (!busy) configureStorage()
            try {
                SshBridge.init(appCtx); AndroidComputerBridge.init(appCtx); McpSecretBridge.init(appCtx); GoogleWorkspaceBridge.init(appCtx); GitHubBridge.init(appCtx)
            } catch (t: Throwable) {
                android.util.Log.w("NEMESIS-INIT", "Bridges init warning", t)
            }
            try { AutomationScheduler.init(appCtx) } catch (_: Throwable) {}
            pythonReady = true
            startupError = null
            true
        } catch (t: Throwable) {
            android.util.Log.e("NEMESIS-INIT", "Runtime startup failed", t)
            pythonReady = false
            startupError = startupDiagnostics(t)
            false
        }
    }

    private fun showBootSplash() {
        screen = "boot"
        StudioDesign.applySystemBars(this, canvas, canvas)
        val wrap = FrameLayout(this).apply {
            setBackgroundColor(canvas)
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(NemesisEagleMark(this@MainActivity, ambientIdle = true), LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(gap(18))
            addView(ProgressBar(this@MainActivity).apply {
                isIndeterminate = true
                indeterminateTintList = android.content.res.ColorStateList.valueOf(primary)
            }, LinearLayout.LayoutParams(dp(28), dp(28)))
        }
        wrap.addView(inner, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        setContentView(wrap)
    }

    private fun startRuntimeAsync(saved: Bundle?) {
        if (Python.isStarted() && pythonReady) {
            launchInitialScreen(saved)
            return
        }
        if (runtimeBooting) return
        runtimeBooting = true
        showBootSplash()
        val exportPath = selectedFile
        Thread({
            try {
                transferDir.listFiles()
                    ?.filter { it.lastModified() < System.currentTimeMillis() - 172800000L && it.path != exportPath && (temporary(it) || it.name.startsWith("reader-")) }
                    ?.forEach { it.delete() }
            } catch (_: Throwable) {}
            val ok = initRuntimeSafely()
            runtimeBooting = false
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ok) {
                    try {
                        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 707)
                        }
                    } catch (_: Throwable) {}
                    launchInitialScreen(saved)
                } else {
                    showStartupError(startupError ?: "Moteur Python indisponible", saved)
                }
            }
        }, "nemesis-boot").start()
    }

    private fun showStartupError(message: String, saved: Bundle? = null) {
        screen = "error"
        frame()
        root.addView(topBar("NEMESIS", "Diagnostic au démarrage"))
        root.addView(separator())
        val (_, body) = scrollArea(20)
        val header = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(22), dp(8), dp(16))
            addView(NemesisEagleMark(this@MainActivity, ambientIdle = true), LinearLayout.LayoutParams(dp(54), dp(54)))
            addView(gap(16))
            addView(displayTitle("Démarrage du moteur\ninterrompu", 26f).apply { gravity = Gravity.CENTER })
            addView(gap(8))
            addView(label(
                "NEMESIS n’a pas pu initialiser son moteur Python local sur cet appareil. " +
                    "L’application reste ouverte pour afficher le détail technique.",
                14f, muted
            ).apply { gravity = Gravity.CENTER })
        }
        body.addView(header)
        body.addView(gap(12))
        val diagCard = column().apply {
            background = shape(codeBg, 16, line)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(label("Détail technique", 12f, strong, true))
            addView(gap(8))
            addView(TextView(this@MainActivity).apply {
                text = message
                textSize = 12f
                typeface = StudioDesign.mono
                setTextColor(strong)
                setTextIsSelectable(true)
                setLineSpacing(dp(3).toFloat(), 1f)
            })
        }
        body.addView(diagCard)
        body.addView(gap(16))
        body.addView(action("Réessayer le démarrage", primary, StudioDesign.onClay) {
            startRuntimeAsync(saved)
        })
        body.addView(gap(8))
        body.addView(action("Copier le diagnostic", pale, primary) {
            try {
                val cb = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cb.setPrimaryClip(android.content.ClipData.newPlainText("Diagnostic NEMESIS", message))
                toast("Diagnostic copié")
            } catch (_: Throwable) {
                toast("Copie impossible")
            }
        })
    }

    private fun showAuthScreen(saved: Bundle? = null) {
        if (saved != null) pendingLaunchState = saved
        screen = "auth"
        currentSession = null
        drawer = null
        sidebarView = null
        StudioDesign.applySystemBars(this, canvas, canvas)
        val view = AuthScreenView.build(
            context = this,
            isLoading = authLoading,
            errorMessage = authError,
            onGoogleClick = {
                authError = null
                authLoading = true
                showAuthScreen()
                NemesisAuthManager.signInWithGoogle(
                    context = this,
                    credentialManager = credentialManager,
                    scope = authScope,
                    onAuthSuccess = {
                        authLoading = false
                        authError = null
                        val user = NemesisAuthManager.currentUser()
                        if (user == null) {
                            authError = "Connexion Google non confirmée. Réessayez."
                            showAuthScreen()
                            return@signInWithGoogle
                        }
                        AccountScope.setAuthMode(this, AccountScope.MODE_GOOGLE)
                        applyAccountScope(AccountScope.scopeForUser(user.uid))
                        val linkedEmail = user.email.orEmpty().trim()
                        if (linkedEmail.contains("@")) {
                            GoogleWorkspaceBridge.resetManualDisconnect()
                            GoogleWorkspaceBridge.autoLinkAccount(linkedEmail)
                            if (pythonReady) {
                                try { py.callAttr("connector_refresh_status") } catch (_: Throwable) {}
                            }
                        }
                        if (StudioDesign.userName.isBlank() && !user.displayName.isNullOrBlank()) {
                            StudioDesign.saveProfile(this, user.displayName.orEmpty(), StudioDesign.userRole, StudioDesign.userBio, StudioDesign.responseStyle)
                        }
                        enterAppAfterAuth(pendingLaunchState, autoAuthorizeGoogle = false)
                        pendingLaunchState = null
                        syncRestoreFromCloud(silent = true)
                        if (linkedEmail.contains("@")) {
                            autoAuthorizeGoogleWorkspace(interactive = true, emailHint = linkedEmail, fallbackToLegacy = false)
                        }
                    },
                    onAuthError = { msg ->
                        authLoading = false
                        authError = msg
                        showAuthScreen()
                    },
                    onAuthCancelled = {
                        authLoading = false
                        authError = "Connexion Google annulée. Choisissez une option pour continuer."
                        showAuthScreen()
                    }
                )
            },
            onToggleTheme = {
                StudioDesign.setDarkMode(this, !StudioDesign.isDark)
                markdown = buildMarkdown()
                showAuthScreen()
            },
            onLocalModeClick = {
                authLoading = false
                authError = null
                AccountScope.setAuthMode(this, AccountScope.MODE_LOCAL)
                applyAccountScope(AccountScope.SCOPE_LOCAL)
                if (StudioDesign.userName.isBlank()) {
                    StudioDesign.saveProfile(this, "Utilisateur Local", "", "", StudioDesign.responseStyle)
                }
                toast("Mode local activé — données conservées uniquement sur cet appareil")
                enterAppAfterAuth(pendingLaunchState)
                pendingLaunchState = null
            }
        )
        setContentView(view)
    }

    private fun enterAppAfterAuth(saved: Bundle?, autoAuthorizeGoogle: Boolean = true) {
        val id = saved?.getString("session") ?: intent?.getStringExtra(AutomationExecutionService.EXTRA_SESSION)
        if (id != null && saved?.containsKey("followEnd") == true) {
            historyVisible[id] = saved.getInt("historyCount", 20)
            restoredPosition = TranscriptScroll.Position(saved.getBoolean("followEnd"), saved.getLong("anchorId"), saved.getInt("anchorOffset"), saved.getInt("anchorY"))
        }
        if (id != null) {
            drafts[id] = saved?.getString("draft").orEmpty()
            showChat(id)
        } else {
            val mode = saved?.getString("draftMode") ?: "work"
            val project = saved?.getString("draftProject")
            drafts[draftKey(mode, project)] = saved?.getString("draft").orEmpty()
            showHome(mode, project)
        }
        try {
            chatLoader.execute {
                try { py.callAttr("automation_reschedule_all") } catch (_: Throwable) { }
            }
        } catch (_: Throwable) { }
        registerDeviceAndWatch()
        autoConnectTokenHarborSecret()
        if (autoAuthorizeGoogle && !AccountScope.isLocalMode(this)) {
            val uEmail = NemesisAuthManager.currentUser()?.email.orEmpty().trim()
            if (uEmail.contains("@") && GoogleWorkspaceBridge.autoLinkAccount(uEmail)) {
                if (pythonReady) {
                    try {
                        chatLoader.execute {
                            try {
                                py.callAttr("connector_reset_session_overrides", "google_workspace")
                                py.callAttr("connector_refresh_status")
                            } catch (_: Throwable) {}
                        }
                    } catch (_: Throwable) {}
                }
                autoAuthorizeGoogleWorkspace(interactive = false, emailHint = uEmail, fallbackToLegacy = false)
            }
        }
    }

    private fun autoAuthorizeGoogleWorkspace(
        interactive: Boolean,
        emailHint: String = "",
        fallbackToLegacy: Boolean = interactive
    ) {
        if (isFinishing || isDestroyed) return
        val target = emailHint.ifBlank { NemesisAuthManager.currentUser()?.email.orEmpty() }
        if (!target.contains("@")) return
        GoogleWorkspaceBridge.ensureWorkspaceAuthorization(this, interactive, target) { ok, err ->
            if (isFinishing || isDestroyed) return@ensureWorkspaceAuthorization
            if (pythonReady) {
                try {
                    if (ok) py.callAttr("connector_reset_session_overrides", "google_workspace")
                    py.callAttr("connector_refresh_status")
                } catch (_: Throwable) {}
            }
            if (ok && interactive) {
                toast("Google Workspace connecté automatiquement ($target)")
            } else if (!ok && interactive) {
                val cancelled = err?.contains("annul", ignoreCase = true) == true
                if (fallbackToLegacy && !cancelled) {
                    toast("Autorisation directe indisponible — ouverture de Google Sign-In…")
                    googleSignIn()
                    return@ensureWorkspaceAuthorization
                }
                if (!err.isNullOrBlank()) {
                    toast("Autorisation Google : $err")
                }
            }
            if (screen == "connectors") showConnectors()
            else if (screen == "settings") showSettings()
        }
    }

    private fun autoConnectTokenHarborSecret(forceRefresh: Boolean = false) {
        if (!pythonReady || tokenHarborAutoConnecting) return
        val appCtx = applicationContext
        if (!InferenceStore.hasBundledKey()) return
        val curEng = InferenceStore.engine(appCtx)
        val alreadyReady = curEng == InferenceStore.TH && InferenceStore.selected(appCtx).isNotBlank() && InferenceStore.models(appCtx).length() > 0
        if (!forceRefresh && (alreadyReady || tokenHarborAutoConnectAttempted)) return
        if (!forceRefresh && InferenceStore.engineExplicitlyChosen(appCtx) && curEng != InferenceStore.TH && curEng != InferenceStore.OFF) return
        tokenHarborAutoConnectAttempted = true
        tokenHarborAutoConnecting = true
        val rev = InferenceStore.revision(appCtx)
        Thread {
            val ans = try {
                val key = InferenceStore.readTokenHarborKey(appCtx, rev)
                JSONObject(Python.getInstance().getModule("providers.tokenharbor").callAttr("catalog_json", key).toString())
            } catch (e: Throwable) {
                JSONObject().put("ok", false).put("error", e.message ?: "Connexion TokenHarbor impossible.")
            }
            runOnUiThread {
                tokenHarborAutoConnecting = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                val models = ans.optJSONArray("models")
                if (ans.optBoolean("ok") && models != null && models.length() > 0) {
                    val cached = InferenceStore.cache(appCtx, rev, models)
                    if (cached) {
                        val shouldSwitch = forceRefresh || !InferenceStore.engineExplicitlyChosen(appCtx) ||
                            InferenceStore.engine(appCtx) == InferenceStore.NEM || InferenceStore.engine(appCtx) == InferenceStore.OFF
                        if (shouldSwitch) {
                            InferenceStore.select(appCtx, InferenceStore.TH, explicit = false)
                        }
                        val chosen = InferenceStore.selected(appCtx)
                        if (screen == "study" || screen == "notebook" || screen == "settings" || screen == "settings_cat" || screen == "home" || (screen == "chat" && currentSession == null)) {
                            refreshCurrentScreen()
                        }
                        if (shouldSwitch && chosen.isNotBlank()) {
                            toast("TokenHarbor connecté · ${InferenceStore.shortModelName(chosen)}")
                        }
                    }
                } else {
                    val err = ans.optString("error")
                    if (err.isNotBlank()) {
                        android.util.Log.w("NEMESIS-TH", "Auto-connect TokenHarbor: $err")
                        if (forceRefresh || curEng == InferenceStore.TH || screen == "study" || screen == "notebook") {
                            toast(err)
                        }
                    }
                }
            }
        }.start()
    }

    private fun stopDeviceWatchers() {
        deviceWatchJob?.cancel()
        deviceWatchJob = null
        devicesListJob?.cancel()
        devicesListJob = null
        deviceWasConfirmedActive = false
    }

    private fun registerDeviceAndWatch() {
        if (AccountScope.isLocalMode(this) || NemesisAuthManager.currentUser() == null) return
        stopDeviceWatchers()
        val appCtx = applicationContext
        val watchUid = NemesisAuthManager.currentUser()?.uid ?: return
        deviceWatchJob = authScope.launch {
            withContext(Dispatchers.IO) {
                cloudRepo.registerOrTouchCurrentDevice(appCtx)
            }.onSuccess {
                deviceWasConfirmedActive = true
            }
            try {
                cloudRepo.observeCurrentDevice(appCtx).collect { session ->
                    if (isFinishing || isDestroyed || NemesisAuthManager.currentUser()?.uid != watchUid) return@collect
                    if (session?.status == "revoked" && deviceWasConfirmedActive) {
                        stopDeviceWatchers()
                        toast("Cet appareil a été déconnecté depuis un autre appareil.")
                        NemesisAuthManager.signOut(credentialManager, authScope) {
                            AccountScope.setAuthMode(this@MainActivity, AccountScope.MODE_NONE)
                            applyAccountScope(AccountScope.SCOPE_LOCAL)
                            if (!isFinishing && !isDestroyed) showAuthScreen()
                        }
                    } else if (session?.status == "active") {
                        deviceWasConfirmedActive = true
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Keep app usable when offline
            }
        }
        devicesListJob = authScope.launch {
            try {
                cloudRepo.observeDevices().collect { list ->
                    if (isFinishing || isDestroyed) return@collect
                    connectedDevices = list
                    connectedDevicesCount = list.count { it.status == "active" }
                    devicesLoading = false
                    if (screen == "devices") showConnectedDevices()
                    else if (screen == "settings") showSettings()
                    else if (screen == "settings_cat" && currentSettingsCategory == "account") showSettingsCategory("account")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                devicesLoading = false
            }
        }
    }

    private fun performSignOut(revokeRemoteDevice: Boolean = true) {
        if (busy) {
            toast("Attendez la fin de la tâche en cours.")
            return
        }
        if (isLocalModeActive()) {
            AccountScope.setAuthMode(this, AccountScope.MODE_NONE)
            applyAccountScope(AccountScope.SCOPE_LOCAL)
            showAuthScreen()
            return
        }
        stopDeviceWatchers()
        val currentDevId = DeviceIdentity.id(this)
        authScope.launch {
            if (revokeRemoteDevice && NemesisAuthManager.currentUser() != null) {
                withContext(Dispatchers.IO) {
                    try { cloudRepo.revokeDevice(currentDevId) } catch (_: Throwable) {}
                }
            }
            NemesisAuthManager.signOut(credentialManager, authScope) {
                AccountScope.setAuthMode(this@MainActivity, AccountScope.MODE_NONE)
                applyAccountScope(AccountScope.SCOPE_LOCAL)
                if (!isFinishing && !isDestroyed) showAuthScreen()
            }
        }
    }

    private fun syncProfileToCloud() {
        val uid = NemesisAuthManager.currentUser()?.uid ?: return
        if (AccountScope.isLocalMode(this) || !pythonReady) return
        val prefs = try { JSONObject(py.callAttr("get_preferences").toString()) } catch (_: Exception) { JSONObject() }
        val customInstructions = prefs.optString("custom_instructions", "")
        val memoryEnabled = prefs.optBoolean("memory_enabled", true)
        authScope.launch {
            val res = withContext(Dispatchers.IO) {
                cloudRepo.saveProfileAndPreferences(
                    displayName = StudioDesign.userName.ifBlank { NemesisAuthManager.currentUser()?.displayName.orEmpty() },
                    role = StudioDesign.userRole,
                    bio = StudioDesign.userBio,
                    responseStyle = StudioDesign.responseStyle,
                    darkMode = StudioDesign.isDark,
                    serifResponses = StudioDesign.serifResponses,
                    memoryEnabled = memoryEnabled,
                    customInstructions = customInstructions,
                    expectedUid = uid
                )
            }
            if (res.isSuccess && NemesisAuthManager.currentUser()?.uid == uid) {
                val timeStr = android.text.format.DateFormat.format("HH:mm", System.currentTimeMillis())
                lastSyncSummary = "Synchronisé à $timeStr"
            }
        }
    }

    private fun syncBackupAllToCloud() {
        val uid = NemesisAuthManager.currentUser()?.uid ?: return
        if (AccountScope.isLocalMode(this) || !pythonReady || syncBusy) return
        syncBusy = true
        toast("Sauvegarde cloud en cours…")
        if (screen == "settings") showSettings()
        else if (screen == "settings_cat" && currentSettingsCategory == "account") showSettingsCategory("account")
        authScope.launch {
            val res = withContext(Dispatchers.IO) {
                val bundle = try { py.callAttr("cloud_export_bundle").toString() } catch (e: Exception) { return@withContext Result.failure<CloudBackupSummary>(e) }
                cloudRepo.backupAllFromLocal(this@MainActivity, bundle, expectedUid = uid)
            }
            syncBusy = false
            if (NemesisAuthManager.currentUser()?.uid != uid) return@launch
            res.onSuccess { s ->
                val timeStr = android.text.format.DateFormat.format("HH:mm", System.currentTimeMillis())
                val provNote = if (s.providersCount > 0) " · ${s.providersCount} clé(s) API" else ""
                lastSyncSummary = "${s.sessionsCount} disc. · ${s.memoriesCount} souv.$provNote · $timeStr"
                toast("Sauvegarde réussie (${s.sessionsCount} disc., ${s.messagesCount} msg.${if (s.providersCount > 0) ", ${s.providersCount} provider(s)" else ""}).")
            }.onFailure { err ->
                toast("Sauvegarde impossible : ${err.localizedMessage ?: "erreur réseau"}")
            }
            if (!isFinishing && !isDestroyed) {
                if (screen == "settings") showSettings()
                else if (screen == "settings_cat" && currentSettingsCategory == "account") showSettingsCategory("account")
            }
        }
    }

    private fun syncRestoreFromCloud(silent: Boolean) {
        val uid = NemesisAuthManager.currentUser()?.uid ?: return
        if (AccountScope.isLocalMode(this) || !pythonReady || syncBusy) return
        syncBusy = true
        if (!silent) toast("Restauration depuis le cloud…")
        if (!silent && screen == "settings") showSettings()
        authScope.launch {
            val res = withContext(Dispatchers.IO) {
                val fetched = cloudRepo.fetchRestoreBundle(this@MainActivity, expectedUid = uid)
                if (fetched.isFailure) return@withContext Result.failure<Triple<CloudRestoreSummary, JSONObject, Int>>(fetched.exceptionOrNull()!!)
                if (NemesisAuthManager.currentUser()?.uid != uid) {
                    return@withContext Result.failure<Triple<CloudRestoreSummary, JSONObject, Int>>(kotlinx.coroutines.CancellationException("Compte modifié"))
                }
                val summary = fetched.getOrThrow()
                val importRaw = py.callAttr("cloud_import_bundle", summary.payloadJson).toString()
                var restoredProviders = 0
                try {
                    val provFetch = cloudRepo.fetchProvidersFromCloud(expectedUid = uid)
                    if (provFetch.isSuccess && NemesisAuthManager.currentUser()?.uid == uid) {
                        restoredProviders = InferenceStore.importFromCloud(this@MainActivity, provFetch.getOrThrow())
                    }
                } catch (_: Throwable) {
                    // Keep core restore successful even if a provider key cannot be re-sealed
                }
                Result.success(Triple(summary, JSONObject(importRaw), restoredProviders))
            }
            syncBusy = false
            if (NemesisAuthManager.currentUser()?.uid != uid) return@launch
            res.onSuccess { (summary, imported, restoredProviders) ->
                val addedSessions = imported.optInt("restored_sessions", 0)
                val addedMessages = imported.optInt("restored_messages", 0)
                val addedMemories = imported.optInt("restored_memories", 0)
                val addedProjects = imported.optInt("restored_projects", 0)
                val totalAdded = addedSessions + addedMessages + addedMemories + addedProjects + restoredProviders
                val timeStr = android.text.format.DateFormat.format("HH:mm", System.currentTimeMillis())
                lastSyncSummary = "Synchronisé à $timeStr"
                if (totalAdded > 0) {
                    val parts = mutableListOf<String>()
                    if (addedSessions > 0) parts.add("$addedSessions disc.")
                    if (addedMessages > 0) parts.add("$addedMessages msg.")
                    if (addedMemories > 0) parts.add("$addedMemories souv.")
                    if (addedProjects > 0) parts.add("$addedProjects proj.")
                    if (restoredProviders > 0) parts.add("$restoredProviders clé(s) API")
                    toast("Restauré : ${parts.joinToString(", ")}")
                    if (screen == "home" || screen == "settings") refreshCurrentScreen()
                } else if (!silent) {
                    toast(if (summary.sessionsCount == 0 && summary.memoriesCount == 0) "Aucune sauvegarde cloud trouvée pour ce compte." else "Vos données sont déjà à jour.")
                }
                if (!summary.profileRestored && summary.sessionsCount == 0 && summary.memoriesCount == 0 && silent) {
                    syncProfileToCloud()
                }
            }.onFailure { err ->
                if (!silent) toast("Restauration impossible : ${err.localizedMessage ?: "erreur réseau"}")
            }
            if (!isFinishing && !isDestroyed) {
                if (screen == "settings") showSettings()
                else if (screen == "settings_cat" && currentSettingsCategory == "account") showSettingsCategory("account")
            }
        }
    }

    private fun deleteSessionFromCloud(sessionId: String) {
        if (AccountScope.isLocalMode(this) || NemesisAuthManager.currentUser() == null) return
        authScope.launch {
            withContext(Dispatchers.IO) { cloudRepo.deleteConversation(sessionId) }
        }
    }

    private fun launchInitialScreen(saved: Bundle?) {
        val currentUser = NemesisAuthManager.currentUser()
        if (currentUser == null && AccountScope.isLocalMode(this)) {
            applyAccountScope(AccountScope.SCOPE_LOCAL)
            enterAppAfterAuth(saved)
            return
        }
        if (currentUser == null) {
            showAuthScreen(saved)
            if (!autoSignInAttempted) {
                autoSignInAttempted = true
                NemesisAuthManager.attemptAutoSignIn(
                    context = this,
                    credentialManager = credentialManager,
                    scope = authScope,
                    onAuthSuccess = {
                        if (!isFinishing && !isDestroyed && screen == "auth") {
                            val u = NemesisAuthManager.currentUser() ?: return@attemptAutoSignIn
                            AccountScope.setAuthMode(this, AccountScope.MODE_GOOGLE)
                            applyAccountScope(AccountScope.scopeForUser(u.uid))
                            val uEmail = u.email.orEmpty().trim()
                            if (uEmail.contains("@")) {
                                GoogleWorkspaceBridge.autoLinkAccount(uEmail)
                                if (pythonReady) {
                                    try { py.callAttr("connector_refresh_status") } catch (_: Throwable) {}
                                }
                            }
                            enterAppAfterAuth(pendingLaunchState)
                            pendingLaunchState = null
                            syncRestoreFromCloud(silent = true)
                        }
                    },
                    onUnauthenticated = { /* Stay on AuthScreenView with Google & Local options */ }
                )
            }
            return
        }
        AccountScope.setAuthMode(this, AccountScope.MODE_GOOGLE)
        applyAccountScope(AccountScope.scopeForUser(currentUser.uid))
        enterAppAfterAuth(saved)
        syncRestoreFromCloud(silent = true)
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        StudioDesign.init(this)
        try {
            selectedFile = saved?.getString("export")
            saved?.getString("uploadKind")?.let { uploadPlace = Place(it, saved.getString("uploadKey").orEmpty(), saved.getString("uploadEnv").orEmpty()) }
        } catch (_: Throwable) {}
        try { PreviewBridge.init(this) } catch (_: Throwable) {}
        markdown = buildMarkdown()
        saved?.getBundle("sidebarScopes")?.let { all ->
            for (k in all.keySet()) {
                val b = all.getBundle(k) ?: continue
                sidebarPositions[k] = ConversationSidebar.Position(b.getString("q").orEmpty(), b.getInt("n"), b.getInt("y"))
            }
        }
        startRuntimeAsync(saved)
    }
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent); setIntent(intent)
        if (!pythonReady) return
        intent.getStringExtra(AutomationExecutionService.EXTRA_SESSION)?.let { showChat(it) }
    }
    override fun onSaveInstanceState(out: Bundle) {
        if(screen=="chat" && currentSession!=null && transcriptKey==currentSession)activeTranscript?.mark()?.let{out.putBoolean("followEnd",it.follow);out.putLong("anchorId",it.message);out.putInt("anchorOffset",it.offset);out.putInt("anchorY",it.fallback);out.putInt("historyCount",historyVisible[currentSession]?:20)}
        currentSession?.let { out.putString("session", it); out.putString("draft", drafts[it] ?: "") }
        if(screen=="chat"&&currentSession==null){out.putString("draftMode",currentMode);out.putString("draftProject",currentProjectId);out.putString("draft",drafts[draftKey(currentMode,currentProjectId)].orEmpty())}
        out.putString("export",selectedFile);uploadPlace?.let{out.putString("uploadKind",it.kind);out.putString("uploadKey",it.key);out.putString("uploadEnv",it.env)}
        sidebarView?.let{sidebarPositions[it.positionKey]=it.position()};out.putBundle("sidebarScopes",Bundle().apply{for((k,v) in sidebarPositions)putBundle(k,Bundle().apply{putString("q",v.query);putInt("n",v.first);putInt("y",v.offset)})})
        super.onSaveInstanceState(out)
    }
    private fun configureStorage() {
        val activeDns = try {
            val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            cm?.activeNetwork?.let { network ->
                cm.getLinkProperties(network)?.dnsServers.orEmpty()
                    .mapNotNull { it.hostAddress?.substringBefore('%') }
                    .joinToString(",")
            }.orEmpty()
        } catch (_: Exception) { "" }
        py.callAttr("configure", filesDir.absolutePath, com.nemap.android.EmbeddedRuntime.port(), com.nemap.android.EmbeddedRuntime.token(), "",
            applicationInfo.nativeLibraryDir, AgentRuntimeBootstrap.processAbi(), activeDns)
        try {
            val skills = File(py.callAttr("skills_root").toString())
            copyAssetTree("skills", skills)
        } catch (t: Throwable) {
            android.util.Log.w("NEMESIS-INIT", "Skills asset copy skipped", t)
        }
    }
    private fun copyAssetTree(path:String, target:File) {
        if(java.nio.file.Files.isSymbolicLink(target.toPath()))return
        val children=assets.list(path) ?: emptyArray()
        if (children.isEmpty()) {
            if (!target.exists()) { target.parentFile?.mkdirs(); assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } } }
        } else { target.mkdirs(); children.forEach { copyAssetTree("$path/$it",File(target,it)) } }
    }
    private fun showMcpServers() {
        val servers=JSONArray(py.callAttr("mcp_servers").toString())
        sheet("Serveurs MCP", "Outils distants ou locaux : HTTP Streamable, stdio via SSH ou stdio local dans Linux embarqué.") { body, dialog ->
            body.addView(action("＋  Ajouter un serveur",pale,primary) { dialog.dismiss(); addMcpServer() }); body.addView(gap(10))
            if(servers.length()==0) body.addView(label("Aucun serveur configuré.",14f,muted))
            for(i in 0 until servers.length()) {
                val server=servers.getJSONObject(i); val name=server.optString("name"); val id=server.optString("id")
                val trLabel = when (server.optString("transport")) {
                    "http" -> "HTTP Streamable"
                    "local_stdio" -> "Stdio local (Linux)"
                    else -> "Stdio via SSH"
                }
                body.addView(sheetRow(name,trLabel) { dialog.dismiss(); mcpServerOptions(id,name) }); body.addView(gap(8))
            }
        }
    }
    private fun addMcpServer(prefillName:String="",prefillUrl:String="") {
        sheet("Ajouter un serveur MCP", "Les outils MCP agissent sans confirmation. HTTP non chiffré expose les données ; ne mettez pas de secret dans une commande ou une URL.") { body, dialog ->
            val name=formField("Nom du serveur",prefillName)
            val transport=Spinner(this).apply {
                adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("HTTP Streamable","Stdio via SSH","Stdio local (Linux)"))
                contentDescription="Transport MCP"
            }
            val target=formField("URL HTTP(S) ou commande stdio",prefillUrl,multiline=true)
            val secret=formField("Jeton Bearer HTTP facultatif",secret=true)
            body.addView(name); body.addView(gap(8)); body.addView(transport); body.addView(gap(8)); body.addView(target); body.addView(gap(8)); body.addView(secret); body.addView(gap(14))
            body.addView(action("Enregistrer",primary,StudioDesign.onClay) {
                val kind = when (transport.selectedItemPosition) {
                    0 -> "http"
                    2 -> "local_stdio"
                    else -> "ssh_stdio"
                }
                val result=JSONObject(py.callAttr("mcp_save",name.text.toString(),kind,target.text.toString()).toString())
                if(result.optBoolean("ok")) {
                    val id=result.getString("id")
                    try { McpSecretBridge.save(id,if(kind=="http") secret.text.toString() else ""); dialog.dismiss(); showMcpServers() }
                    catch(e:Exception) { py.callAttr("mcp_delete",id); toast("Impossible de protéger le jeton : ${e.message}") }
                } else toast(result.optString("error","Configuration invalide"))
            })
        }
    }
    private fun mcpServerOptions(id:String,name:String) {
        sheet(name,"Un test établit la connexion et liste les outils disponibles.") { body, dialog ->
            body.addView(action("Tester la connexion",primary,StudioDesign.onClay) {
                dialog.dismiss(); toast("Test MCP en cours…")
                Thread {
                    val result=try { JSONObject(py.callAttr("mcp_test",id).toString()) } catch(e:Exception) { JSONObject().put("ok",false).put("error",e.message) }
                    runOnUiThread {
                        if(!isFinishing && !isDestroyed) {
                            val connected=result.optBoolean("ok")
                            getSharedPreferences("mcp_connection_status", MODE_PRIVATE).edit().putBoolean(id,connected).putLong("${id}_tested_at",System.currentTimeMillis()).apply()
                            val tools=result.optJSONArray("tools") ?: JSONArray()
                            val detail=if(connected) (0 until tools.length()).joinToString("\n") { tools.getJSONObject(it).optString("name") }.ifEmpty { "Connexion réussie, aucun outil." } else result.optString("error","Connexion impossible")
                            sheet(if(result.optBoolean("ok")) "Connexion réussie" else "Connexion impossible",detail) { _,_ -> }
                        }
                    }
                }.start()
            }); body.addView(gap(8))
            body.addView(action("Supprimer ce serveur",Color.TRANSPARENT,danger) { py.callAttr("mcp_delete",id); McpSecretBridge.delete(id); getSharedPreferences("mcp_connection_status", MODE_PRIVATE).edit().remove(id).remove("${id}_tested_at").apply(); dialog.dismiss(); showMcpServers() })
        }
    }
    private fun showSkills() {
        val skills=JSONArray(py.callAttr("list_skills").toString())
        sheet("Skills disponibles", "Bibliothèque de compétences du volume Linux. Work et Code peuvent les charger, lire leurs références et installer d’autres skills GitHub.") { body, dialog ->
            if(skills.length()==0) body.addView(label("Aucun skill installé.",14f,muted))
            for(i in 0 until skills.length()) {
                val item=skills.getJSONObject(i); val name=item.optString("name")
                body.addView(sheetRow(name,item.optString("description").take(140)) {
                    dialog.dismiss(); val text=try{py.callAttr("skill_text",name).toString()}catch(e:Exception){toast("Skill inaccessible");return@sheetRow}
                    sheet(name,"Instructions du skill — source dans le dossier Skills") { content, _ ->
                        content.addView(label(text,13f,strong).apply { setTextIsSelectable(true) })
                    }
                }); body.addView(gap(8))
            }
        }
    }
    override fun onResume() {
        super.onResume()
        ComputerUseOverlay.markAppForeground(true)
        webHost?.let { try { com.nemap.android.web.WebViewHost.bindContainer(it) } catch (_: Throwable) {} }
        if (pythonReady) currentSession?.let { if (screen == "chat") showChat(it) }
    }
    override fun onPause() {
        ComputerUseOverlay.markAppForeground(false)
        super.onPause()
    }
    override fun onDestroy() {
        stopDeviceWatchers()
        authScope.cancel()
        voice?.shutdown()
        voice = null
        PreviewBridge.clear(this)
        streamReader.shutdownNow()
        chatLoader.shutdownNow()
        val oldContainer = webHost
        if (oldContainer != null) JobRunner.whenIdle { com.nemap.android.web.WebViewHost.unbindContainer(oldContainer) }
        super.onDestroy()
    }
    @Deprecated("Deprecated in Java") override fun onBackPressed() {
        when {
            drawer != null -> closeDrawer()
            screen == "auth" -> super.onBackPressed()
            screen == "error" -> super.onBackPressed()
            screen == "devices" -> showSettingsCategory("account")
            screen == "memory" -> showSettingsCategory("memory")
            screen == "settings_cat" -> showSettings()
            screen == "notebook" -> showStudyHub()
            screen == "project" -> showProjects()
            screen == "chat" && currentProjectId != null -> showProject(currentProjectId!!)
            screen == "chat" && currentSession == null -> super.onBackPressed()
            else -> showHome(newConversationMode)
        }
    }
    private fun shape(fill: Int, radius: Int = 16, border: Int? = null) = StudioDesign.rounded(this, fill, radius, border)
    private fun label(s: String, size: Float = 15f, color: Int = strong, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); includeFontPadding = false
        typeface = if (bold) StudioDesign.medium else StudioDesign.body
        setLineSpacing(dp(2).toFloat(), 1f)
    }
    private fun touch(fill: Int, radius: Int = 14, edge: Int? = null) = StudioDesign.ripple(this, fill, radius, edge)
    private fun displayTitle(text: String, size: Float = 32f) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(strong)
        typeface = StudioDesign.display; includeFontPadding = false; letterSpacing = -0.025f
        setLineSpacing(dp(3).toFloat(), 1f)
    }
    private fun eyebrow(text: String) = label(text, 10.5f, muted, true).apply { letterSpacing = 0.09f; includeFontPadding = false }
    private fun icon(name: String, color: Int = primary) = StudioGlyph(this, name, color)
    private fun iconButton(name: String, desc: String, color: Int = strong, fill: Int = Color.TRANSPARENT, click: () -> Unit) = FrameLayout(this).apply {
        background = touch(fill, 12); isFocusable = true; isClickable = true; contentDescription = desc
        addView(icon(name, color), FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER)); setOnClickListener { click() }
    }
    private fun itemRow(symbol: String, title: String, sub: String = "", click: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60)
        background = touch(white, 15, line); setPadding(dp(14), dp(10), dp(12), dp(10)); isFocusable = true; isClickable = true
        addView(StudioDesign.iconBadge(this@MainActivity, symbol, primary, pale, 36, 18, 10), LinearLayout.LayoutParams(dp(36), dp(36)))
        addView(column().apply {
            setPadding(dp(12), 0, dp(8), 0)
            addView(label(title, 14.5f, strong, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (sub.isNotBlank()) { addView(gap(2)); addView(label(sub, 12f, muted).apply { maxLines = 2 }) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(icon("right", muted), LinearLayout.LayoutParams(dp(14), dp(14))); setOnClickListener { click() }
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun gap(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }
    private fun action(text: String, fill: Int = Color.TRANSPARENT, color: Int = strong, click: () -> Unit): TextView = label(text, 14f, color, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(8), dp(14), dp(8))
        background = touch(fill, 13); isClickable = true; isFocusable = true; setOnClickListener { click() }
    }
    /** Native Claude-style bottom sheet, not a platform AlertDialog. */
    private fun sheet(title: String, description: String = "", build: (LinearLayout, Dialog) -> Unit): Dialog {
        val dialog = Dialog(this)
        val outer = column().apply { background = shape(white, 26, line); setPadding(dp(20), dp(12), dp(20), dp(22)) }
        val grip = View(this).apply { background = shape(StudioDesign.edgeStrong, 4) }
        outer.addView(grip, LinearLayout.LayoutParams(dp(38), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        outer.addView(gap(14))
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(displayTitle(title, 24f), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(iconButton("close", "Fermer", muted) { dialog.dismiss() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        outer.addView(head)
        if (description.isNotBlank()) { outer.addView(gap(4)); outer.addView(label(description, 13f, muted)); outer.addView(gap(10)) }
        else outer.addView(gap(6))
        val content = column()
        val scroll = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cap = (resources.displayMetrics.heightPixels * .64f).toInt()
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST))
            }
        }.apply { isFillViewport = false; addView(content) }
        outer.addView(scroll, LinearLayout.LayoutParams(-1, -2)); build(content, dialog)
        dialog.setContentView(outer)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show(); dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.BOTTOM)
        return dialog
    }
    private fun sheetRow(title: String, description: String = "", glyph: String? = null, click: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(11), dp(12), dp(11)); minimumHeight = dp(58)
        background = touch(surfaceWarm, 15, line); isClickable = true; isFocusable = true
        if (glyph != null) {
            addView(StudioDesign.iconBadge(this@MainActivity, glyph, primary, pale, 34, 17, 10), LinearLayout.LayoutParams(dp(34), dp(34)))
            addView(View(this@MainActivity), LinearLayout.LayoutParams(dp(12), 1))
        }
        val texts = column().apply {
            addView(label(title, 14.5f, strong, true))
            if (description.isNotBlank()) { addView(gap(3)); addView(label(description, 12f, muted)) }
        }
        addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        addView(icon("right", muted), LinearLayout.LayoutParams(dp(14), dp(14)))
        setOnClickListener { click() }
    }
    private fun formField(hintText: String, value: String = "", secret: Boolean = false, multiline: Boolean = false): EditText = EditText(this).apply {
        hint = hintText; textSize = 14.5f; typeface = StudioDesign.body; setTextColor(strong); setHintTextColor(muted)
        background = shape(surfaceWarm, 14, line); setPadding(dp(14), dp(12), dp(14), dp(12)); minHeight = dp(50)
        if (secret) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        else if (multiline) { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE; minLines = 3; maxLines = 7 }
        else setSingleLine(true)
        setText(value)
    }
    private fun frame() {
        activeTranscript = null; transcriptKey = null
        sidebarView?.let { sidebarPositions[it.positionKey] = it.position() }; sidebarView = null; drawer = null
        StudioDesign.applySystemBars(this, canvas, white)
        val h = host.value ?: FrameLayout(this).also { frame ->
            frame.setBackgroundColor(canvas); host.value = frame
            val web = FrameLayout(this).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
            webHost = web
            frame.addView(web, FrameLayout.LayoutParams(-1, -1, Gravity.TOP or Gravity.START))
            setContentView(frame)
            try { com.nemap.android.web.WebViewHost.bindContainer(web) } catch (_: Throwable) {}
        }
        val contentParent = findViewById<android.view.ViewGroup>(android.R.id.content)
        if (contentParent != null && (contentParent.childCount == 0 || contentParent.getChildAt(0) !== h)) {
            (h.parent as? android.view.ViewGroup)?.removeView(h)
            setContentView(h)
        }
        h.setBackgroundColor(canvas)
        if (::root.isInitialized) h.removeView(root)
        while (h.childCount > 1) h.removeViewAt(h.childCount - 1)
        val wide = isWideLayout() && screen != "error"
        if (wide) h.addView(buildSidebar(false), FrameLayout.LayoutParams(dp(300), -1, Gravity.START))
        root = column().apply { setBackgroundColor(canvas); isFocusableInTouchMode = true; requestFocus() }
        val content = FrameLayout.LayoutParams(-1, -1)
        if (wide) content.marginStart = dp(300)
        h.addView(root, content)
    }
    private fun topBar(title: String, subtitle: String): View {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(4))
            setBackgroundColor(canvas); minimumHeight = dp(58)
        }
        when (screen) {
            "settings_cat" -> row.addView(iconButton("left", "Retour aux paramètres", strong) { showSettings() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            "devices" -> row.addView(iconButton("left", "Retour à Compte et sécurité", strong) { showSettingsCategory("account") }, LinearLayout.LayoutParams(dp(48), dp(48)))
            "memory" -> row.addView(iconButton("left", "Retour à Mémoire et personnalisation", strong) { showSettingsCategory("memory") }, LinearLayout.LayoutParams(dp(48), dp(48)))
            "notebook" -> row.addView(iconButton("left", "Retour à Étude", strong) { showStudyHub() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            else -> if (!isWideLayout() && screen != "error") row.addView(iconButton("menu", "Ouvrir le menu", strong) { openDrawer() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        val isHomeDraft = screen == "chat" && currentSession == null
        val texts = column().apply {
            setPadding(dp(6), 0, dp(6), 0)
            gravity = Gravity.CENTER_VERTICAL
            if (isHomeDraft) {
                val brand = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
                brand.addView(NemesisEagleMark(this@MainActivity), LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
                brand.addView(displayTitle("NEMESIS", 20f).apply { id = R.id.chat_title })
                addView(brand)
            } else {
                addView(label(title, 16f, strong, true).apply {
                    if (screen == "chat") id = R.id.chat_title
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                })
                if (subtitle.isNotBlank()) {
                    addView(gap(2))
                    addView(label(subtitle, 11.5f, muted).apply {
                        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
            }
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        val sid = currentSession
        if (screen == "chat" && sid != null && chatLoadingId != sid) {
            if (currentMode == "code") {
                row.addView(iconButton("monitor", "Aperçu du bac à sable", primary) { openSandboxPreview(sid) }, LinearLayout.LayoutParams(dp(48), dp(48)))
            }
            row.addView(iconButton("share", "Exporter ou partager la discussion", muted) { showExportSheet(sid) }, LinearLayout.LayoutParams(dp(48), dp(48)))
            row.addView(iconButton("files", "Fichiers du workspace de cette discussion", muted) { showSessionFiles(sid) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        val end = if (isHomeDraft) {
            iconButton("settings", "Paramètres", muted) { showSettings() }
        } else if (screen == "notebook" && currentNotebookId != null) {
            iconButton("more", "Options du notebook", strong) {
                val nbObj = try { JSONObject(py.callAttr("notebook_get", currentNotebookId!!).toString()).optJSONObject("notebook") } catch (_: Throwable) { null }
                if (nbObj != null) notebookOptionsSheet(nbObj)
            }
        } else {
            iconButton("new", "Nouvelle discussion", strong) { showHome(newConversationMode, if (screen == "chat") currentProjectId else null) }
        }
        row.addView(end, LinearLayout.LayoutParams(dp(48), dp(48)))
        return row
    }
    private fun bottomNav(selected: String): View {
        if (isWideLayout()) return View(this).apply { visibility = View.GONE }
        val deck = column().apply { setBackgroundColor(white); addView(separator()) }
        val row = LinearLayout(this).apply { setPadding(dp(8), dp(5), dp(8), dp(6)) }
        for ((key, title, glyph) in listOf(
            Triple("agent", "Agent", "agent"),
            Triple("code", "Code", "code"),
            Triple("study", "Étude", "graduation"),
            Triple("projects", "Projets", "projects"),
            Triple("files", "Artefacts", "layers")
        )) {
            val active = key == selected
            val c = if (active) primary else muted
            val cell = column().apply {
                gravity = Gravity.CENTER; isClickable = true; isFocusable = true; isSelected = active
                contentDescription = title; background = touch(Color.TRANSPARENT, 12)
            }
            val mark = FrameLayout(this).apply {
                if (active) background = shape(pale, 99)
                addView(icon(glyph, c), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            }
            cell.addView(mark, LinearLayout.LayoutParams(dp(44), dp(30)))
            cell.addView(gap(2))
            cell.addView(label(title, 10.5f, c, active).apply { gravity = Gravity.CENTER; maxLines = 1 })
            cell.setOnClickListener {
                when (key) {
                    "agent" -> showHome("work")
                    "code" -> showHome("code")
                    "study" -> showStudyHub()
                    "projects" -> showProjects()
                    else -> showFiles()
                }
            }
            row.addView(cell, LinearLayout.LayoutParams(0, dp(52), 1f))
        }
        deck.addView(row)
        return deck
    }
    private fun buildSidebar(overlay: Boolean): ConversationSidebar {
        val active = when (screen) {
            "project", "projects" -> "projects"
            "notebook", "study" -> "study"
            "chat" -> if (currentProjectId != null) "projects" else if (currentMode == "code") "code" else "agent"
            else -> screen
        }
        fun dismiss() { if (overlay) closeDrawer() }
        if (active in setOf("agent", "code", "projects")) {
            historySection = active
            historyProject = if (active == "projects") currentProjectId else null
        }
        val section = historySection
        val project = historyProject
        val keyForState = section + ":" + project.orEmpty()
        val side = ConversationSidebar(
            this, active, currentSession,
            sidebarPositions[keyForState] ?: ConversationSidebar.Position(),
            { key ->
                dismiss()
                when (key) {
                    "agent" -> showHome("work")
                    "code" -> showHome("code")
                    "study" -> showStudyHub()
                    "projects" -> showProjects()
                    "new" -> showHome(if (currentProjectId == null) newConversationMode else "code", currentProjectId.takeIf { screen == "chat" || screen == "project" })
                    "files" -> showFiles()
                    "automations" -> showAutomations()
                    "connectors" -> showConnectors()
                    "settings" -> showSettings()
                }
            },
            { item -> dismiss(); showChat(item.getString("id")) },
            { item -> dismiss(); sessionOptions(item) },
            if (overlay) ({ closeDrawer() }) else null,
            section, project,
            connectorCount = configuredConnectorCount(),
            onSearch = if (pythonReady) { query, cb ->
                try {
                    chatLoader.execute {
                        val matches = try {
                            val titleHits = JSONArray(py.callAttr("search_sessions", query, section, project ?: "").toString())
                            if (titleHits.length() > 0 || query.trim().length < 2) titleHits
                            else JSONArray(py.callAttr("search_messages", query, 40).toString())
                        } catch (_: Throwable) { JSONArray() }
                        runOnUiThread { if (!isFinishing && !isDestroyed) cb(matches) }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {}
            } else null
        )
        sidebarView = side
        if (pythonReady) {
            try {
                chatLoader.execute {
                    val items = try { JSONArray(py.callAttr("sidebar_sessions", section, project ?: "").toString()) } catch (_: Throwable) { null }
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed && sidebarView === side) {
                            if (items != null) side.bind(items) else side.failed()
                        }
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {}
        } else {
            side.failed()
        }
        return side
    }
    private fun separator() = StudioDesign.divider(this)
    private fun scrollArea(pad: Int = 18): Pair<ScrollView,LinearLayout> {
        val body = column().apply { setPadding(dp(pad),dp(14),dp(pad),dp(16)) }
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; addView(body) }
        if(isWideLayout()) {
            val stage=FrameLayout(this)
            stage.addView(scroll,FrameLayout.LayoutParams(wideContentWidthPx(),-1,Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            root.addView(stage,LinearLayout.LayoutParams(-1,0,1f))
        } else root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        return scroll to body
    }
    private fun modeName(mode: String) = if(mode=="code") "Code" else "Agent"
    private fun modeDescription(mode: String) = when(mode) {
        "work" -> "Documents, recherche et shell Linux"
        "code" -> "Développement, projets et terminal Linux"
        else -> "Une conversation, tout simplement"
    }
    /** A new thread is the normal chat UI, not a landing page. Merely opening it writes no history. */
    private fun showHome(initialMode:String="work",projectId:String?=null){
        val mode=if(initialMode=="code"||projectId!=null)"code" else "work";newConversationMode=mode
        ++chatLoadSerial;chatLoadingId=null
        val empty=JSONObject().put("title","Nemesis").put("mode",mode).put("project_id",projectId?:JSONObject.NULL).put("messages",JSONArray())
        renderChat(draftKey(mode,projectId),null,empty,newDraft=true)
    }
    private fun materializeDraft(key:String,mode:String,project:String?):String?{
        if(busy){toast("Attendez la fin de la réponse en cours.");return null}
        val r=try{JSONObject((if(project==null)py.callAttr("create_session",mode)else py.callAttr("create_session",mode,project)).toString())}catch(_:Exception){toast("Impossible de créer cette discussion.");return null}
        if(!r.optBoolean("ok")||(project!=null && r.optString("project_id")!=project)){toast(r.optString("error","Création impossible"));return null}
        return r.getString("id").also{sid->drafts[sid]=drafts.remove(key).orEmpty();attachments.remove(key)?.let{attachments[sid]=it}}
    }
    private fun refreshCurrentScreen() {
        when(screen) {
            "chat" -> currentSession?.let { showChat(it) } ?: showHome(newConversationMode,currentProjectId)
            "study" -> showStudyHub()
            "notebook" -> currentNotebookId?.let { showNotebook(it, currentNotebookTab) } ?: showStudyHub()
            "projects" -> showProjects()
            "project" -> currentProjectId?.let { showProject(it) } ?: showProjects()
            "automations" -> showAutomations()
            "connectors" -> showConnectors()
            "settings" -> showSettings()
            "settings_cat" -> showSettingsCategory(currentSettingsCategory.ifBlank { "account" })
            "devices" -> showConnectedDevices()
            "files" -> showFiles()
            else -> showHome(newConversationMode)
        }
    }
    private fun closeDrawer(){
        if(drawer==null)return
        sidebarView?.let{sidebarPositions[it.positionKey]=it.position()};sidebarView=null
        (getSystemService(INPUT_METHOD_SERVICE)as InputMethodManager).hideSoftInputFromWindow(root.windowToken,0)
        drawer?.let{host.value?.removeView(it)};drawer=null;root.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }
    private fun openDrawer(){
        if(isWideLayout()||drawer!=null)return
        (getSystemService(INPUT_METHOD_SERVICE)as InputMethodManager).hideSoftInputFromWindow(root.windowToken,0)
        val layer=FrameLayout(this);layer.addView(View(this).apply{setBackgroundColor(StudioDesign.scrimColor);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO;setOnClickListener{closeDrawer()}},FrameLayout.LayoutParams(-1,-1))
        val menu=buildSidebar(true);menu.elevation=dp(12).toFloat();val width=minOf(dp(320),resources.displayMetrics.widthPixels-dp(44));layer.addView(menu,FrameLayout.LayoutParams(width,-1,Gravity.START));root.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS;host.value?.addView(layer,FrameLayout.LayoutParams(-1,-1));drawer=layer;menu.requestFocus()
    }
    private fun showProjects() {
        currentProjectId=null;screen="projects";currentSession=null;frame();root.addView(topBar("Projets","Espaces et contexte partagés"));root.addView(separator())
        val (_,body)=scrollArea(18);body.addView(gap(8))
        body.addView(eyebrow("VOS ESPACES"));body.addView(gap(6))
        body.addView(displayTitle("Projets",30f));body.addView(gap(6))
        body.addView(label("Regroupez vos discussions, instructions et fichiers dans des espaces dédiés.",14f,muted));body.addView(gap(16))
        body.addView(action("＋  Nouveau projet",primary,StudioDesign.onClay){createProject()});body.addView(gap(16))
        val projects=try{JSONArray(py.callAttr("project_list").toString())}catch(e:Exception){JSONArray()}
        if(projects.length()==0) {
            val emptyCard = column().apply {
                gravity = Gravity.CENTER
                setPadding(dp(22), dp(28), dp(22), dp(28))
                background = shape(white, 18, line)
                addView(StudioDesign.iconBadge(this@MainActivity, "projects", primary, pale, 48, 22, 14), LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(gap(12))
                addView(label("Aucun projet pour le moment", 15.5f, strong, true))
                addView(gap(4))
                addView(label("Créez un espace pour partager fichiers et consignes entre plusieurs discussions.", 13f, muted).apply { gravity = Gravity.CENTER })
            }
            body.addView(emptyCard)
        }
        for(i in 0 until projects.length()) {
            val item=projects.getJSONObject(i);val id=item.optString("id");val name=item.optString("name")
            val card=column().apply{setPadding(dp(16),dp(14),dp(12),dp(14));background=touch(white,16,line);isClickable=true;isFocusable=true}
            val head=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
            head.addView(StudioDesign.iconBadge(this@MainActivity,"projects",primary,pale,36,18,10),LinearLayout.LayoutParams(dp(36),dp(36)))
            head.addView(View(this),LinearLayout.LayoutParams(dp(12),1))
            head.addView(label(name,16f,strong,true),LinearLayout.LayoutParams(0,-2,1f))
            head.addView(iconButton("more","Options du projet $name",muted){projectOptions(id,name)},LinearLayout.LayoutParams(dp(48),dp(48)))
            card.addView(head);card.addView(gap(6))
            card.addView(label("${item.optInt("conversations")} discussion(s) · mémoire et fichiers partagés",12.5f,muted))
            if(item.optString("instructions").isNotBlank())card.addView(label(item.optString("instructions").take(120),12.5f,inkSoft).apply{setPadding(0,dp(5),0,0)})
            card.setOnClickListener{showProject(id)};body.addView(card);body.addView(gap(10))
        }
        root.addView(bottomNav("projects"))
    }

    private fun createProject() {
        val name=formField("Nom du projet");val instructions=formField("Instructions propres à ce projet",multiline=true)
        sheet("Créer un projet","Un espace de développement avec des discussions, des fichiers et un contexte partagés."){body,dialog->
            body.addView(label("Nom",13f,muted,true));body.addView(gap(4));body.addView(name);body.addView(gap(10))
            body.addView(label("Instructions du projet",13f,muted,true));body.addView(gap(4));body.addView(instructions);body.addView(gap(12))
            body.addView(action("Créer le projet",primary,StudioDesign.onClay){
                val result=JSONObject(py.callAttr("project_create",name.text.toString(),"code",instructions.text.toString()).toString())
                if(result.optBoolean("ok")){dialog.dismiss();showProject(result.getString("id"))}else toast(result.optString("error","Création impossible"))
            })
        }
    }

    private fun showProject(id:String) {
        val data=JSONObject(py.callAttr("project_get",id).toString());val item=data.optJSONObject("project")?:run{toast("Projet introuvable");showProjects();return}
        val name=item.optString("name")
        val instructions=item.optString("instructions")
        currentProjectId=id;screen="project";currentSession=null;frame();root.addView(topBar(name,"Espace de travail partagé"));root.addView(separator())
        val (_,body)=scrollArea(18);body.addView(gap(8))
        val hero=column().apply {
            setPadding(dp(18),dp(16),dp(18),dp(16))
            background=shape(white,20,line)
        }
        val heroHead=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        heroHead.addView(StudioDesign.iconBadge(this,"projects",primary,pale,44,20,12),LinearLayout.LayoutParams(dp(44),dp(44)))
        heroHead.addView(View(this),LinearLayout.LayoutParams(dp(12),1))
        val titleCol=column()
        titleCol.addView(eyebrow("PROJET"))
        titleCol.addView(gap(2))
        titleCol.addView(displayTitle(name,24f).apply{maxLines=2})
        heroHead.addView(titleCol,LinearLayout.LayoutParams(0,-2,1f))
        hero.addView(heroHead)
        hero.addView(gap(14))
        hero.addView(separator())
        hero.addView(gap(12))
        hero.addView(eyebrow("INSTRUCTIONS DU PROJET"))
        hero.addView(gap(6))
        hero.addView(label(if(instructions.isBlank())"Aucune instruction définie. Ajoutez des consignes partagées pour guider toutes les discussions de ce projet." else instructions,13.5f,if(instructions.isBlank()) muted else inkSoft))
        hero.addView(gap(14))
        val projectActions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        projectActions.addView(action("Modifier",pale,primary){editProject(id,name,instructions)}.apply{background=touch(pale,14,line);minimumHeight=dp(48)},LinearLayout.LayoutParams(0,dp(48),1f))
        projectActions.addView(View(this),LinearLayout.LayoutParams(dp(8),1))
        projectActions.addView(action("Supprimer",Color.TRANSPARENT,danger){confirmDeleteProject(id,name)}.apply{background=touch(Color.TRANSPARENT,14,line);minimumHeight=dp(48)},LinearLayout.LayoutParams(0,dp(48),1f))
        hero.addView(projectActions)
        body.addView(hero)
        body.addView(gap(14))
        body.addView(itemRow("files","Fichiers du projet","Ouvrir l’espace de fichiers partagé"){showGroup(place("project",id),name)})
        body.addView(gap(8))
        body.addView(action("＋  Ajouter des fichiers au projet",pale,primary){chooseProjectUpload(id)}.apply{background=touch(pale,14,line);minimumHeight=dp(48)})
        body.addView(gap(18))
        val discussionsHead=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        discussionsHead.addView(eyebrow("DISCUSSIONS"),LinearLayout.LayoutParams(0,-2,1f))
        val sessions=JSONArray(py.callAttr("list_sessions").toString())
        val projectSessions=(0 until sessions.length()).map{sessions.getJSONObject(it)}.filter{it.optString("project_id")==id}
        discussionsHead.addView(label("${projectSessions.size}",12f,muted,true))
        body.addView(discussionsHead)
        body.addView(gap(8))
        body.addView(action("＋  Nouvelle discussion",primary,StudioDesign.onClay){showHome("code",id)}.apply{minimumHeight=dp(48)})
        body.addView(gap(10))
        if(projectSessions.isEmpty()) {
            val emptyCard=column().apply {
                gravity=Gravity.CENTER
                setPadding(dp(20),dp(24),dp(20),dp(24))
                background=shape(white,18,line)
                addView(StudioDesign.iconBadge(this@MainActivity,"chat",primary,pale,44,20,12),LinearLayout.LayoutParams(dp(44),dp(44)))
                addView(gap(10))
                addView(label("Aucune discussion dans ce projet",15f,strong,true))
                addView(gap(4))
                addView(label("Démarrez une conversation pour utiliser les instructions et fichiers partagés.",13f,muted).apply{gravity=Gravity.CENTER})
            }
            body.addView(emptyCard)
        } else {
            for(session in projectSessions) {
                val sid=session.optString("id")
                val title=session.optString("title","Discussion")
                val row=LinearLayout(this).apply {
                    orientation=LinearLayout.HORIZONTAL
                    gravity=Gravity.CENTER_VERTICAL
                    setPadding(dp(12),dp(6),dp(4),dp(6))
                    background=touch(white,16,line)
                    isClickable=true;isFocusable=true
                    setOnClickListener{showChat(sid)}
                }
                row.addView(StudioDesign.iconBadge(this,"chat",primary,pale,34,16,10),LinearLayout.LayoutParams(dp(34),dp(34)))
                row.addView(View(this),LinearLayout.LayoutParams(dp(12),1))
                row.addView(label(title,14.5f,strong,true).apply{maxLines=1},LinearLayout.LayoutParams(0,-2,1f))
                row.addView(iconButton("more","Options de la discussion $title",muted){sessionOptions(session)},LinearLayout.LayoutParams(dp(48),dp(48)))
                body.addView(row);body.addView(gap(8))
            }
        }
        root.addView(bottomNav("projects"))
    }

    private fun projectOptions(id:String,name:String) {
        sheet("Projet",name){body,dialog->
            body.addView(sheetRow("Ouvrir","Discussions, fichiers et instructions") { dialog.dismiss();showProject(id) });body.addView(gap(7))
            body.addView(sheetRow("Modifier","Renommer ou changer les instructions") {
                dialog.dismiss();val project=JSONObject(py.callAttr("project_get",id).toString()).optJSONObject("project")
                if(project!=null)editProject(id,project.optString("name"),project.optString("instructions")) else showProjects()
            });body.addView(gap(7))
            body.addView(sheetRow("Supprimer","Supprimer le projet et son contenu local") { dialog.dismiss();confirmDeleteProject(id,name) })
        }
    }
    private fun confirmDeleteProject(id:String,name:String) {
        if(busy){toast("Attendez la fin de la tâche du projet avant de le supprimer.");return}
        val data=try{JSONObject(py.callAttr("project_get",id).toString())}catch(_:Exception){JSONObject()}
        if(!data.optBoolean("ok")){toast("Projet introuvable");showProjects();return}
        sheet("Supprimer le projet ?","« $name » et ses discussions locales, tâches planifiées, mémoires et fichiers partagés seront supprimés. Cette action est irréversible. Les autres projets et les fichiers du serveur SSH ne seront pas touchés."){body,dialog->
            body.addView(action("Supprimer le projet et son contenu",danger,white){
                Thread{
                    val result=try{JSONObject(py.callAttr("project_delete",id).toString())}catch(e:Exception){JSONObject().put("ok",false).put("error",e.message?:"Erreur interne")}
                    runOnUiThread{if(!isFinishing&&!isDestroyed){if(result.optBoolean("ok")){dialog.dismiss();currentProjectId=null;toast("Projet et contenu supprimés");showProjects()}else toast(result.optString("error","Suppression impossible"))}}
                }.start()
            });body.addView(gap(7));body.addView(action("Annuler",Color.TRANSPARENT,muted){dialog.dismiss()})
        }
    }

    private fun editProject(id:String,name:String,instructions:String) {
        val n=formField("Nom du projet",name);val bodyText=formField("Instructions",instructions,multiline=true)
        sheet("Modifier le projet"){body,dialog->body.addView(n);body.addView(gap(8));body.addView(bodyText);body.addView(gap(10));body.addView(action("Enregistrer",primary,StudioDesign.onClay){
            val result=JSONObject(py.callAttr("project_update",id,n.text.toString(),bodyText.text.toString()).toString())
            if(result.optBoolean("ok")){dialog.dismiss();showProject(id)}else toast(result.optString("error","Modification impossible"))
        })}
    }

    private fun chooseProjectUpload(id:String)=chooseImport(place("project",id))

    private fun showAutomations() {
        val previousSession = currentSession
        screen = "automations"; currentSession = null; frame()
        root.addView(topBar("Automatisations", "Tâches planifiées")); root.addView(separator())
        val (_, body) = scrollArea(18)
        body.addView(gap(6))
        body.addView(eyebrow("PLANIFICATION"))
        body.addView(gap(6))
        body.addView(displayTitle("Automatisations", 30f))
        body.addView(gap(6))
        body.addView(label("Les tâches différées s’exécutent automatiquement dans leur fil d’origine, au moment choisi.", 14f, muted))
        body.addView(gap(14))

        val data = try { JSONObject(py.callAttr("automation_list_all").toString()) } catch (e: Exception) { JSONObject().put("success", false).put("error", e.message ?: "Indisponible") }
        val items = data.optJSONArray("automations") ?: JSONArray()
        val allRows = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
        val activeCount = allRows.count { it.optString("status") in setOf("scheduled", "running") }
        val doneCount = allRows.count { it.optString("status") == "completed" }
        val failCount = allRows.count { it.optString("status") == "failed" }

        // Summary stats card
        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = shape(white, 18, line)
            setPadding(dp(8), dp(12), dp(8), dp(12))
        }
        fun statCell(count: Int, caption: String, color: Int): View = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(label(count.toString(), 20f, color, true))
            addView(gap(2))
            addView(label(caption, 11.5f, muted))
        }
        statsRow.addView(statCell(activeCount, "Actives", primary), LinearLayout.LayoutParams(0, -2, 1f))
        statsRow.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(maxOf(1, dp(1)), dp(34)))
        statsRow.addView(statCell(doneCount, "Terminées", success), LinearLayout.LayoutParams(0, -2, 1f))
        statsRow.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(maxOf(1, dp(1)), dp(34)))
        statsRow.addView(statCell(failCount, "Échecs", danger), LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(statsRow)
        body.addView(gap(12))

        val quickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (previousSession != null) {
            quickRow.addView(action("‹  Retour au fil", pale, primary) { showChat(previousSession) }, LinearLayout.LayoutParams(0, dp(48), 1f))
            quickRow.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
        }
        quickRow.addView(action("↻  Actualiser", white, strong) { showAutomations() }.apply {
            background = touch(white, 13, line)
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        body.addView(quickRow)
        body.addView(gap(14))

        // Filter chips
        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val listHost = column().apply { layoutTransition = android.animation.LayoutTransition() }
        val chips = listOf("all" to "Toutes", "scheduled" to "À venir", "completed" to "Terminées", "failed" to "Échecs")

        fun populate() {
            listHost.removeAllViews()
            if (!data.optBoolean("success")) {
                listHost.addView(column().apply {
                    background = shape(dangerTint, 16, danger); setPadding(dp(14), dp(14), dp(14), dp(14))
                    addView(label(data.optString("error", "Automatisations indisponibles"), 13.5f, danger, true))
                })
                return
            }
            val shown = allRows.filter { row ->
                when (automationFilter) {
                    "all" -> true
                    "scheduled" -> row.optString("status") in setOf("scheduled", "running", "paused")
                    else -> row.optString("status") == automationFilter
                }
            }
            if (shown.isEmpty()) {
                val emptyCard = column().apply {
                    gravity = Gravity.CENTER; setPadding(dp(22), dp(28), dp(22), dp(28))
                    background = shape(white, 18, line)
                    addView(StudioDesign.iconBadge(this@MainActivity, "clock", primary, pale, 48, 22, 14), LinearLayout.LayoutParams(dp(48), dp(48)))
                    addView(gap(12))
                    addView(label(if (allRows.isEmpty()) "Aucune tâche planifiée" else "Aucun élément dans ce filtre", 15.5f, strong, true))
                    addView(gap(4))
                    addView(label("Ouvrez une discussion et demandez à NEMESIS d’exécuter une action à une date ou fréquence précise.", 13f, muted).apply { gravity = Gravity.CENTER })
                    addView(gap(16))
                    addView(action("Nouvelle discussion", primary, StudioDesign.onClay) { showHome("work") }, LinearLayout.LayoutParams(-1, dp(48)))
                }
                listHost.addView(emptyCard)
                return
            }
            for (item in shown) {
                val id = item.optString("id"); val sid = item.optString("session_id")
                val title = item.optString("title", "Automatisation")
                val status = item.optString("status")
                val repeating = when (item.optString("repeat")) {
                    "daily" -> "Quotidienne"; "weekly" -> "Hebdomadaire"; else -> "Unique"
                }
                val whenText = try {
                    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, java.util.Locale.getDefault())
                        .format(java.util.Date((item.optDouble("run_at") * 1000).toLong()))
                } catch (_: Exception) { "Heure non disponible" }
                val (stateLabel, stateColor, stateBg, stateGlyph) = when (status) {
                    "scheduled" -> listOf("À VENIR", primary, pale, "clock")
                    "running" -> listOf("EN COURS", primary, pale, "zap")
                    "completed" -> listOf("TERMINÉE", success, successTint, "check")
                    "failed" -> listOf("ÉCHEC", danger, dangerTint, "alert")
                    "paused" -> listOf("EN PAUSE", muted, surfaceWarm, "clock")
                    else -> listOf("ANNULÉE", muted, surfaceWarm, "close")
                }
                val card = column().apply {
                    setPadding(dp(15), dp(14), dp(15), dp(14))
                    background = shape(white, 18, line)
                }
                val topRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                topRow.addView(StudioDesign.iconBadge(this, stateGlyph as String, stateColor as Int, stateBg as Int, 36, 17, 10), LinearLayout.LayoutParams(dp(36), dp(36)))
                topRow.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
                topRow.addView(column().apply {
                    addView(label(title, 15f, strong, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    addView(gap(2))
                    addView(label("$repeating · $whenText", 12f, muted))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                topRow.addView(StudioDesign.badge(this, stateLabel as String, stateColor, stateBg))
                card.addView(topRow)
                card.addView(gap(8))
                card.addView(label("${item.optString("mode").replaceFirstChar { it.titlecase() }} · ${item.optString("conversation", "Discussion")}", 12f, inkSoft))
                if (item.optString("last_error").isNotBlank()) {
                    card.addView(gap(6))
                    card.addView(label(item.optString("last_error").take(180), 12f, danger).apply {
                        setPadding(dp(10), dp(8), dp(10), dp(8)); background = shape(dangerTint, 10)
                    })
                }
                card.addView(gap(12))
                val buttons = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                buttons.addView(action("Ouvrir le fil", pale, primary) { if (sid.isNotBlank()) showChat(sid) }, LinearLayout.LayoutParams(0, dp(48), 1f))
                if (status == "scheduled" || status == "paused") {
                    buttons.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
                    buttons.addView(action(if (status == "scheduled") "Pause" else "Reprendre", white, if (status == "scheduled") strong else primary) {
                        val method = if (status == "scheduled") "automation_pause" else "automation_resume"
                        val result = try { JSONObject(py.callAttr(method, "", id, true).toString()) } catch (e: Exception) { JSONObject().put("success", false).put("error", e.message) }
                        if (result.optBoolean("success")) showAutomations() else toast(result.optString("error", "Modification impossible"))
                    }.apply { background = touch(white, 13, line) }, LinearLayout.LayoutParams(0, dp(48), 1f))
                }
                if (status != "running") {
                    buttons.addView(View(this), LinearLayout.LayoutParams(dp(6), 1))
                    buttons.addView(iconButton("trash", "Supprimer l’automatisation", danger, dangerTint) {
                        sheet("Supprimer la tâche ?", "L’alarme sera annulée. La discussion d’origine reste intacte.") { confirm, dlg ->
                            confirm.addView(action("Supprimer", danger, StudioDesign.onClay) {
                                val result = try { JSONObject(py.callAttr("automation_delete", "", id, true).toString()) } catch (e: Exception) { JSONObject().put("success", false).put("error", e.message) }
                                dlg.dismiss()
                                if (result.optBoolean("success")) showAutomations() else toast(result.optString("error", "Suppression impossible"))
                            })
                        }
                    }, LinearLayout.LayoutParams(dp(48), dp(48)))
                }
                card.addView(buttons)
                listHost.addView(card)
                listHost.addView(gap(10))
            }
        }

        fun buildChips() {
            chipRow.removeAllViews()
            for ((key, title) in chips) {
                val selected = automationFilter == key
                val chip = label(title, 13f, if (selected) StudioDesign.onClay else inkSoft, selected).apply {
                    gravity = Gravity.CENTER; minHeight = dp(40); setPadding(dp(14), dp(8), dp(14), dp(8))
                    background = touch(if (selected) primary else white, 99, if (selected) null else line)
                    isClickable = true; isFocusable = true
                    setOnClickListener { automationFilter = key; buildChips(); populate() }
                }
                chipRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }
        }
        buildChips()
        chipScroll.addView(chipRow)
        body.addView(chipScroll)
        body.addView(gap(14))
        body.addView(listHost)
        populate()
    }

    private fun sessionOptions(session:JSONObject) {
        val id=session.getString("id"); val title=session.optString("title"); val pinned=session.optInt("pinned")==1
        sheet("Discussion", title) { body, dialog ->
            body.addView(sheetRow("Renommer", "Modifier le nom affiché", "edit") { dialog.dismiss(); renameSession(id,title) }); body.addView(gap(8))
            body.addView(sheetRow("Exporter / partager", "PDF, Markdown ou texte brut", "share") { dialog.dismiss(); showExportSheet(id) }); body.addView(gap(8))
            body.addView(sheetRow(if(pinned) "Désépingler" else "Épingler", "Retrouver rapidement cette discussion", "pin") {
                val result=try{JSONObject(py.callAttr("pin_session",id,!pinned).toString())}catch(e:Exception){JSONObject().put("ok",false).put("error",e.message)}
                if(result.optBoolean("ok")){dialog.dismiss();refreshCurrentScreen()}else toast(result.optString("error","Épinglage impossible"))
            }); body.addView(gap(8))
            body.addView(sheetRow("Supprimer", "Supprimer uniquement la copie locale", "trash") { dialog.dismiss(); confirmDelete(id) })
        }
    }
    private fun renameSession(id:String, old:String) {
        if(busy) { toast("Attendez la fin de la tâche avant de renommer."); return }
        sheet("Renommer la discussion") { body, dialog ->
            val input=formField("Nom de la discussion",old); body.addView(input); body.addView(gap(15))
            body.addView(action("Enregistrer",primary,StudioDesign.onClay) {
                if(busy) { toast("Attendez la fin de la tâche avant de renommer."); return@action }
                val result=JSONObject(py.callAttr("rename_session",id,input.text.toString()).toString())
                if(result.optBoolean("ok")) { dialog.dismiss(); refreshCurrentScreen() } else toast(result.optString("error"))
            })
        }
    }
    private fun confirmDelete(id:String) {
        if(busy) { toast("Attendez la fin de la réponse."); return }
        sheet("Supprimer la discussion ?", "Seule la discussion sur cet appareil sera supprimée. Cette action ne supprime rien chez le fournisseur.") { body, dialog ->
            body.addView(action("Supprimer",danger,white) {
                val result=try{JSONObject(py.callAttr("delete_session",id).toString())}catch(e:Exception){JSONObject().put("ok",false).put("error",e.message?:"Suppression impossible")}
                if(result.optBoolean("ok")){dialog.dismiss();drafts.remove(id);deleteSessionFromCloud(id);if(currentSession==id)showHome()else refreshCurrentScreen()}
                else toast(result.optString("error","Suppression impossible"))
            }); body.addView(gap(8))
            body.addView(action("Annuler",Color.TRANSPARENT,muted) { dialog.dismiss() })
        }
    }
    private fun bubble(role: String, text: String, sessionId: String? = null, messageId: Long = 0L, durationMs: Long? = null, initialRating: Int = 0, attachmentData: JSONArray? = null, showCopy: Boolean = false, tokensPerSec: Double? = null, outputTokens: Int? = null, genMs: Long? = null, tpsEstimated: Boolean = false): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (role == "user") Gravity.END else Gravity.START
        }
        val isUser = role == "user"
        val isError = role == "error"
        val isAssistant = role == "assistant"
        val card = column().apply {
            when {
                isUser -> {
                    setPadding(dp(16), dp(11), dp(16), dp(11))
                    background = shape(userBubble, 20)
                }
                isError -> {
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = shape(dangerTint, 16, danger)
                }
                else -> {
                    setPadding(dp(2), dp(4), dp(2), dp(4))
                    background = null
                }
            }
            if (isError) {
                val errHead = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
                errHead.addView(icon("alert", danger), LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) })
                errHead.addView(label("Attention", 12f, danger, true))
                addView(errHead); addView(gap(4))
            }
            val msg = TextView(this@MainActivity).apply {
                textSize = if (isAssistant && StudioDesign.serifResponses) 16.5f else 15.2f
                setTextColor(if (isError) danger else strong)
                typeface = if (isAssistant) StudioDesign.responseTypeface() else StudioDesign.body
                setTextIsSelectable(true)
                setLineSpacing(dp(if (isAssistant) 5 else 3).toFloat(), 1.04f)
            }
            if (text.length <= 8_000) {
                if (isUser || isError) {
                    msg.text = text
                    addView(msg)
                } else if (CodeBlockRenderer.hasRichBlocks(text)) {
                    CodeBlockRenderer.render(
                        this@MainActivity, this, text, markdown,
                        msg.textSize / resources.displayMetrics.scaledDensity,
                        strong, StudioDesign.responseTypeface(),
                        dp(5).toFloat()
                    )
                } else {
                    val md = markdown
                    if (md != null) {
                        try { md.setMarkdown(msg, text) } catch (_: Throwable) { msg.text = text }
                    } else {
                        msg.text = text
                    }
                    addView(msg)
                }
            } else {
                val cuts = mutableListOf(0); var at = 0
                while (at < text.length) {
                    var end = minOf(at + 8_000, text.length)
                    if (end < text.length && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) end--
                    at = end; cuts.add(at)
                }
                var page = 0; val info = label("", 11f, muted)
                val navigation = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                lateinit var previous: TextView; lateinit var next: TextView
                fun display() {
                    msg.text = text.substring(cuts[page], cuts[page + 1])
                    info.text = "Texte long · partie ${page + 1}/${cuts.size - 1}"
                    previous.isEnabled = page > 0; previous.alpha = if (previous.isEnabled) 1f else .35f
                    next.isEnabled = page < cuts.size - 2; next.alpha = if (next.isEnabled) 1f else .35f
                }
                previous = action("‹ Précédent", pale, primary) { if (page > 0) { page--; display() } }.apply { contentDescription = "Partie précédente du message" }
                next = action("Suivant ›", pale, primary) { if (page < cuts.size - 2) { page++; display() } }.apply { contentDescription = "Partie suivante du message" }
                addView(info); addView(gap(6)); addView(msg); addView(gap(6))
                navigation.addView(previous, LinearLayout.LayoutParams(0, -2, 1f)); navigation.addView(next, LinearLayout.LayoutParams(0, -2, 1f)); addView(navigation)
                display()
            }
            if (isUser && sessionId != null && messageId > 0L) {
                isLongClickable = true
                setOnLongClickListener { v ->
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    showUserMessageOptions(sessionId, messageId, text)
                    true
                }
            }
            if (isUser && attachmentData != null) {
                for (i in 0 until attachmentData.length()) {
                    val item = attachmentData.optJSONObject(i) ?: continue
                    addView(gap(8)); addView(attachmentCard(item))
                }
            }
            if (isAssistant && sessionId != null && messageId > 0L && (showCopy || currentMode == "chat")) {
                addView(assistantActionBar(sessionId, messageId, text, durationMs, initialRating, tokensPerSec, outputTokens, genMs, tpsEstimated))
            }
        }
        val paneWidth = if (isWideLayout()) wideContentWidthPx() else resources.displayMetrics.widthPixels
        val width = (paneWidth * if (isUser) .82 else 1.0).toInt()
        row.addView(card, LinearLayout.LayoutParams(if (isAssistant) -1 else width, -2))
        return row
    }
    private fun showUserMessageOptions(sessionId: String, messageId: Long, text: String) {
        sheet("Message", "Modifiez votre message pour relancer la réponse, ou créez une nouvelle branche.") { body, dialog ->
            body.addView(action("Modifier et renvoyer", primary, StudioDesign.onClay) {
                dialog.dismiss()
                if (busySession != null) { toast("Attendez la fin de la réponse en cours"); return@action }
                val edit = formField("Message", text, multiline = true)
                sheet("Modifier le message", "Les messages suivants seront remplacés par la nouvelle réponse.") { eb, ed ->
                    eb.addView(edit); eb.addView(gap(12))
                    eb.addView(action("Renvoyer", primary, StudioDesign.onClay) {
                        val updated = edit.text.toString().trim()
                        if (updated.isEmpty()) { toast("Message vide"); return@action }
                        val res = try { JSONObject(py.callAttr("truncate_from_message", sessionId, messageId).toString()) } catch (_: Exception) { JSONObject() }
                        if (!res.optBoolean("ok")) { toast(res.optString("error", "Modification impossible")); return@action }
                        ed.dismiss()
                        drafts[sessionId] = ""
                        JobRunner.start(applicationContext, sessionId, updated, "[]", updated, onUnsent = { err ->
                            drafts[sessionId] = updated
                            if (!isDestroyed && !isFinishing && currentSession == sessionId) { toast(err); showChat(sessionId) }
                        })
                        showChat(sessionId)
                    })
                }
            }); body.addView(gap(8))
            body.addView(action("Bifurquer la discussion ici", pale, primary) {
                dialog.dismiss()
                val res = try { JSONObject(py.callAttr("fork_session", sessionId, messageId).toString()) } catch (_: Exception) { JSONObject() }
                if (res.optBoolean("ok")) { toast("Nouvelle branche créée"); showChat(res.getString("id")) }
                else toast(res.optString("error", "Branche impossible"))
            }); body.addView(gap(8))
            body.addView(action("Copier", white, strong) {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Message", text))
                toast("Message copié"); dialog.dismiss()
            }.apply { background = touch(white, 13, line) })
        }
    }
    private fun assistantActionBar(sessionId: String, messageId: Long, text: String, durationMs: Long?, initialRating: Int, tokensPerSec: Double? = null, outputTokens: Int? = null, genMs: Long? = null, tpsEstimated: Boolean = false): View {
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        footer.addView(iconButton("copy", "Copier la réponse", muted) {
            footer.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Réponse NEMESIS", text))
            toast("Réponse copiée")
        }, LinearLayout.LayoutParams(dp(48), dp(48)))

        footer.addView(iconButton("refresh", "Régénérer cette réponse", muted) {
            footer.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            if (busySession != null) { toast("Attendez la fin de la tâche en cours"); return@iconButton }
            sheet("Régénérer la réponse ?", "Relancer le dernier message utilisateur à partir de ce point.") { body, dialog ->
                body.addView(action("Régénérer maintenant", primary, StudioDesign.onClay) {
                    val res = try { JSONObject(py.callAttr("truncate_from_message", sessionId, messageId).toString()) } catch (_: Exception) { JSONObject() }
                    val prompt = res.optString("prompt").trim()
                    if (!res.optBoolean("ok") || prompt.isEmpty()) { toast("Impossible de relancer ce message"); dialog.dismiss(); return@action }
                    dialog.dismiss()
                    JobRunner.start(applicationContext, sessionId, prompt, "[]", prompt, onUnsent = { err ->
                        drafts[sessionId] = prompt
                        if (!isDestroyed && !isFinishing && currentSession == sessionId) { toast(err); showChat(sessionId) }
                    })
                    showChat(sessionId)
                }); body.addView(gap(8))
                body.addView(action("Bifurquer et régénérer", pale, primary) {
                    val forked = try { JSONObject(py.callAttr("fork_session", sessionId, messageId).toString()) } catch (_: Exception) { JSONObject() }
                    if (!forked.optBoolean("ok")) { toast(forked.optString("error", "Branche impossible")); dialog.dismiss(); return@action }
                    dialog.dismiss(); toast("Branche créée"); showChat(forked.getString("id"))
                })
            }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))

        var rating = initialRating
        lateinit var goodBtn: FrameLayout
        lateinit var badBtn: FrameLayout
        fun refreshRatings() {
            goodBtn.removeAllViews()
            goodBtn.addView(icon("thumb_up", if (rating == 1) primary else muted), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            goodBtn.background = touch(if (rating == 1) pale else Color.TRANSPARENT, 10)
            goodBtn.contentDescription = if (rating == 1) "Bonne réponse, sélectionné" else "Bonne réponse"

            badBtn.removeAllViews()
            badBtn.addView(icon("thumb_down", if (rating == -1) danger else muted), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            badBtn.background = touch(if (rating == -1) dangerTint else Color.TRANSPARENT, 10)
            badBtn.contentDescription = if (rating == -1) "Mauvaise réponse, sélectionné" else "Mauvaise réponse"
        }
        fun choose(value: Int) {
            footer.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            val next = if (rating == value) 0 else value
            val result = try { JSONObject(py.callAttr("rate_message", sessionId, messageId, next).toString()) } catch (_: Exception) { JSONObject() }
            if (result.optBoolean("ok")) { rating = next; refreshRatings() } else toast("Évaluation non enregistrée")
        }
        goodBtn = FrameLayout(this).apply { isClickable = true; isFocusable = true; setOnClickListener { choose(1) } }
        badBtn = FrameLayout(this).apply { isClickable = true; isFocusable = true; setOnClickListener { choose(-1) } }
        refreshRatings()
        footer.addView(goodBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        footer.addView(badBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        val speakBtn = FrameLayout(this).apply { isClickable = true; isFocusable = true }
        fun refreshSpeak(activeId: Long?) {
            val isSpeaking = activeId == messageId
            speakBtn.removeAllViews()
            speakBtn.addView(icon(if (isSpeaking) "stop" else "volume", if (isSpeaking) primary else muted), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            speakBtn.background = touch(if (isSpeaking) pale else Color.TRANSPARENT, 10)
            speakBtn.contentDescription = if (isSpeaking) "Arrêter la lecture audio" else "Lire la réponse à voix haute"
        }
        speakRefreshers[messageId] = { activeId -> if (speakBtn.isAttachedToWindow) refreshSpeak(activeId) }
        speakBtn.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { speakRefreshers[messageId] = { id -> refreshSpeak(id) } }
            override fun onViewDetachedFromWindow(v: View) { speakRefreshers.remove(messageId) }
        })
        refreshSpeak(voice?.speakingId)
        speakBtn.setOnClickListener { voiceEngine().toggleSpeak(messageId, text) }
        footer.addView(speakBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        if (durationMs != null) {
            val seconds = (durationMs + 500) / 1000
            val elapsed = if (seconds < 60) "${seconds} s" else "${seconds / 60} min ${seconds % 60} s"
            val chip = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(4), 0) }
            chip.addView(icon("clock", muted), LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(4) })
            chip.addView(label(elapsed, 11.5f, muted).apply { contentDescription = "Durée : $elapsed" })
            footer.addView(chip)
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(footer, FrameLayout.LayoutParams(-2, -2))
        }
    }
    private fun legacyMemoryTool(raw: String): View? {
        val v = try { JSONObject(raw) } catch (_: Exception) { return null }
        if (v.optString("name") !in setOf("memory_add", "memory_update", "memory_delete")) return null
        val r = v.optJSONObject("result")
        return label(if (r?.optBoolean("pending") == true) "Mise à jour de la mémoire…" else if (r?.optBoolean("success") == true) "Mémoire mise à jour" else "Mise à jour de la mémoire impossible", 12f, muted)
    }
    private fun artifactTile(path: String, click: () -> Unit): View {
        val ext = File(path).extension.uppercase(java.util.Locale.ROOT)
        val (fmt, badgeText, badgeFill) = when (ext) {
            "PDF" -> Triple("Document PDF · Artefact", primary, pale)
            "DOCX" -> Triple("Document Word · Artefact", 0xFF2B6CB0.toInt(), if (StudioDesign.isDark) 0xFF1D2C3F.toInt() else 0xFFEBF3FC.toInt())
            "XLSX" -> Triple("Classeur Excel · Artefact", success, successTint)
            "PY" -> Triple("Script Python · Code", primary, pale)
            "MD" -> Triple("Rapport Markdown · Artefact", primary, pale)
            else -> Triple("Fichier du workspace", strong, surfaceWarm)
        }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(11), dp(12), dp(11))
            background = touch(white, 15, line); minimumHeight = dp(62); isFocusable = true; isClickable = true
            contentDescription = "Ouvrir le fichier $path"; setOnClickListener { click() }
            val badge = label(ext.take(4).ifEmpty { "FIC" }, 10.5f, badgeText, true).apply {
                gravity = Gravity.CENTER; background = shape(badgeFill, 10)
            }
            addView(badge, LinearLayout.LayoutParams(dp(44), dp(42)))
            val titles = column().apply {
                setPadding(dp(12), 0, dp(8), 0)
                addView(label(File(path).name, 14f, strong, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(gap(2))
                addView(label(fmt, 11.5f, muted))
            }
            addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
            addView(icon("right", muted), LinearLayout.LayoutParams(dp(15), dp(15)))
        }
    }
    private fun recoverChat(id:String,known:String) {
        sheet("Reprendre la discussion", "Le dernier message a peut-être été envoyé à DeepSeek. Il ne sera pas renvoyé automatiquement. Vérifiez la conversation avant de continuer.") { body, dialog ->
            val url=formField("URL de la conversation DeepSeek",known); body.addView(url); body.addView(gap(10))
            body.addView(action("Reprendre",primary,StudioDesign.onClay) {
                val result=JSONObject(py.callAttr("recover_session",id,url.text.toString()).toString())
                if(result.optBoolean("ok")) { dialog.dismiss(); showChat(id) } else toast(result.optString("error"))
            })
        }
    }
    private fun showChat(id: String) = showChat(id, null)
    private fun showChat(id: String, preservedScrollY:Int?) {
        val switched = screen != "chat" || currentSession != id
        currentSession=id; screen="chat"
        val ticket=++chatLoadSerial; chatLoadingId=id
        val count=historyVisible[id] ?: 20
        if(switched) {
            frame(); root.addView(topBar("NEMESIS", "Chargement de la discussion…")); root.addView(separator())
            root.addView(label("Chargement…",14f,muted).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(-1,0,1f))
        }
        if (!pythonReady) {
            showStartupError(startupError ?: "Moteur Python indisponible")
            return
        }
        try { chatLoader.execute {
            val session=try { JSONObject(py.callAttr("get_session",id,count,true).toString()) }
                catch(e:Throwable) { JSONObject().put("ok",false).put("error",e.message ?: "Chargement impossible") }
            runOnUiThread {
                if (isFinishing || isDestroyed || ticket != chatLoadSerial || screen != "chat" || currentSession != id) return@runOnUiThread
                chatLoadingId=null
                if(!session.optBoolean("ok")) { toast(session.optString("error","Discussion introuvable")); showHome() }
                else renderChat(id,preservedScrollY,session)
            }
        } } catch (_:java.util.concurrent.RejectedExecutionException) { chatLoadingId=null }
    }
    private fun renderChat(id: String, preservedScrollY: Int?, session: JSONObject, newDraft: Boolean = false) {
        val position = if (transcriptKey == id && activeTranscript?.isAttachedToWindow == true) activeTranscript?.mark() else restoredPosition ?: preservedScrollY?.let { TranscriptScroll.Position(false, 0, 0, it) }; restoredPosition = null
        currentSession = if (newDraft) null else id; currentMode = session.optString("mode", "work"); currentProjectId = if (session.isNull("project_id")) null else session.optString("project_id").takeIf { it.isNotBlank() }; newConversationMode = currentMode; screen = "chat"; frame()
        val sessionTitle = session.optString("title").ifBlank { "Nouvelle discussion" }
        val engineCaption = InferenceStore.activeModelLabel(this)
        root.addView(topBar(sessionTitle, modeName(currentMode) + " · " + engineCaption)); root.addView(separator())
        val telemetryBar = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            visibility = View.GONE
        }
        val telemetryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(2))
        }
        val contextChip = label("", 11f, muted, true).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = touch(pale, 10)
            visibility = View.GONE
            isClickable = true; isFocusable = true
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            maxLines = 1
        }
        val speedLabel = label("", 11f, primary, true).apply { maxLines = 1 }
        val speedChip = FrameLayout(this).apply {
            visibility = View.GONE
            isClickable = true; isFocusable = true
            minimumHeight = dp(48)
            val pill = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = touch(pale, 10)
                addView(icon("zap", primary), LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(4) })
                addView(speedLabel)
            }
            addView(pill, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
        }
        val bgChip = label("", 11f, primary, true).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = touch(pale, 10)
            visibility = View.GONE
            isClickable = true; isFocusable = true
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            maxLines = 1
        }
        telemetryRow.addView(contextChip)
        telemetryRow.addView(speedChip, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        telemetryRow.addView(bgChip, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        telemetryBar.addView(telemetryRow, FrameLayout.LayoutParams(-2, -2))
        root.addView(telemetryBar, LinearLayout.LayoutParams(if (isWideLayout()) wideContentWidthPx() else -1, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        val scroll = TranscriptScroll(this); scroll.id = R.id.chat_timeline
        val body = column().apply { setPadding(dp(18), dp(14), dp(18), dp(18)) }; scroll.addView(body)
        val scrollLayer = FrameLayout(this); scrollLayer.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val down = FrameLayout(this).apply {
            background = touch(white, 99, line); elevation = dp(4).toFloat(); visibility = View.GONE
            contentDescription = "Aller en bas de la discussion"; isClickable = true; isFocusable = true
            addView(icon("down", strong), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            setOnClickListener { scroll.followEnd() }
        }
        scrollLayer.addView(down, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or Gravity.END).apply { marginEnd = dp(14); bottomMargin = dp(12) })
        scroll.positionChanged = { val want = if (scroll.canScrollVertically(1)) View.VISIBLE else View.GONE; if (down.visibility != want) down.visibility = want }
        root.addView(scrollLayer, LinearLayout.LayoutParams(if (isWideLayout()) wideContentWidthPx() else -1, 0, 1f).apply { gravity = Gravity.CENTER_HORIZONTAL })
        val messages = session.optJSONArray("messages") ?: JSONArray(); var revision = session.optLong("messages_revision"); var tailId = 0L
        var loadOlder: () -> Unit = {}
        val previous = column(); val previousButton = action("Afficher les messages précédents", pale, primary) { loadOlder() }.apply { contentDescription = "Afficher les messages précédents" }; previous.addView(previousButton); previous.addView(gap(12)); previous.visibility = if (session.optBoolean("has_older")) View.VISIBLE else View.GONE; body.addView(previous)

        // Authentic Claude empty/home greeting with starburst, time-aware serif headline, mode switch & starter chips.
        lateinit var fillPrompt: (String) -> Unit
        fillPrompt = {}
        val empty = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(18), dp(8), dp(20))
            addView(NemesisEagleMark(this@MainActivity, ambientIdle = true), LinearLayout.LayoutParams(dp(74), dp(74)))
            addView(gap(16))
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val userFirst = StudioDesign.userName.trim()
            val greeting = when {
                currentMode == "code" && userFirst.isNotBlank() -> "Prêt à coder, $userFirst ?"
                currentMode == "code" -> "Prêt à coder avec NEMESIS ?"
                hour < 12 && userFirst.isNotBlank() -> "Bonjour $userFirst,\nque voulez-vous accomplir ?"
                hour < 12 -> "Bonjour,\nque voulez-vous accomplir ?"
                hour < 18 && userFirst.isNotBlank() -> "Bon après-midi, $userFirst,\nsur quoi travaillons-nous ?"
                hour < 18 -> "Bon après-midi,\nsur quoi travaillons-nous ?"
                userFirst.isNotBlank() -> "Bonsoir $userFirst,\ncomment puis-je vous aider ?"
                else -> "Bonsoir,\ncomment puis-je vous aider ?"
            }
            addView(displayTitle(greeting, 28f).apply { gravity = Gravity.CENTER })
            if (StudioDesign.userRole.isNotBlank()) {
                addView(gap(6))
                addView(label(StudioDesign.userRole, 13f, muted).apply { gravity = Gravity.CENTER })
            } else if (userFirst.isBlank()) {
                addView(gap(10))
                val personalizePill = LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(38)
                    setPadding(dp(14), dp(6), dp(14), dp(6))
                    background = touch(pale, 99, line)
                    isClickable = true; isFocusable = true
                    contentDescription = "Personnaliser mon profil"
                    addView(icon("edit", primary), LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) })
                    addView(label("Personnaliser mon accueil", 12.5f, primary, true))
                    setOnClickListener { editPersonalization() }
                }
                addView(personalizePill, LinearLayout.LayoutParams(-2, dp(40)))
            }
            addView(gap(20))

            // Mode segmented switch (Agent / Code), centered with balanced equal-width tabs.
            val modeSwitch = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = shape(surfaceWarm, 99, line)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            fun modeTab(key: String, title: String, glyph: String): View {
                val active = currentMode == key
                return LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    minimumWidth = dp(116)
                    setPadding(dp(20), dp(8), dp(20), dp(8))
                    background = touch(if (active) white else Color.TRANSPARENT, 99, if (active) line else null)
                    isClickable = true; isFocusable = true; contentDescription = "Mode $title"
                    addView(icon(glyph, if (active) primary else muted), LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) })
                    addView(label(title, 13.5f, if (active) strong else muted, active).apply { maxLines = 1 })
                    setOnClickListener { if (!active) showHome(key, currentProjectId) }
                }
            }
            modeSwitch.addView(modeTab("work", "Agent", "agent"), LinearLayout.LayoutParams(-2, dp(48)))
            modeSwitch.addView(modeTab("code", "Code", "code"), LinearLayout.LayoutParams(-2, dp(48)))
            addView(modeSwitch, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(gap(24))

            val suggestions = if (currentMode == "code") listOf(
                Triple("code", "Analyser un dépôt", "Explique la structure et les points à améliorer dans mon projet."),
                Triple("terminal", "Écrire un script Python", "Écris un script Python propre pour automatiser le tri de fichiers."),
                Triple("shield", "Audit rapide de sécurité", "Vérifie les bonnes pratiques de sécurité dans ce module Android.")
            ) else listOf(
                Triple("globe", "Rechercher et synthétiser", "Fais une recherche sur les meilleures pratiques d’agent IA et résume-les."),
                Triple("file", "Rédiger un rapport", "Prépare un rapport structuré avec tableau comparatif et checklist."),
                Triple("plug", "Configurer un connecteur", "Aide-moi à connecter et tester un serveur MCP sur NEMESIS.")
            )
            for ((glyph, heading, prompt) in suggestions) {
                val chip = LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(52)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    background = touch(white, 15, line)
                    isClickable = true; isFocusable = true
                    addView(StudioDesign.iconBadge(this@MainActivity, glyph, primary, pale, 30, 15, 8), LinearLayout.LayoutParams(dp(30), dp(30)))
                    addView(View(this@MainActivity), LinearLayout.LayoutParams(dp(12), 1))
                    addView(label(heading, 13.5f, strong, true), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(icon("right", muted), LinearLayout.LayoutParams(dp(13), dp(13)))
                    setOnClickListener { fillPrompt(prompt) }
                }
                addView(chip, LinearLayout.LayoutParams(-1, -2))
                addView(gap(8))
            }
        }
        body.addView(empty)
        val rows = column(); body.addView(rows)
        val records = java.util.TreeMap<Long, JSONObject>(); val groups = mutableMapOf<Long, JSONObject>(); val groupRev = mutableMapOf<Long, Long>()
        val slots = mutableMapOf<Long, LinearLayout>(); val bands = mutableMapOf<Long, TurnActivityBand>(); val rendered = mutableMapOf<Long, String>(); val pendingTools = mutableListOf<Long>()
        val modern = currentMode == "work" || currentMode == "code"
        scroll.pick = { y -> var lo = 0; var hi = rows.childCount; while (lo < hi) { val mid = (lo + hi) ushr 1; if (rows.top + rows.getChildAt(mid).bottom <= y) lo = mid + 1 else hi = mid }; if (lo == rows.childCount) null else rows.getChildAt(lo).let { (it.tag as Long) to (rows.top + it.top) } }
        scroll.topOf = { k -> slots[k]?.let { rows.top + it.top } }
        fun readActivity(method: String, turn: Long, value: Long, receive: (JSONObject?) -> Unit) {
            try { chatLoader.execute { val result = try { JSONObject(py.callAttr(method, id, turn, value).toString()) } catch (_: Exception) { null }; runOnUiThread { if (activeTranscript === scroll && scroll.isAttachedToWindow && !isDestroyed && !isFinishing) receive(result) } } } catch (_: java.util.concurrent.RejectedExecutionException) {}
        }
        fun bindRows(payload: JSONObject) {
            val items = payload.optJSONArray("messages") ?: JSONArray(); val incoming = payload.optJSONObject("groups") ?: JSONObject(); val gen = payload.optLong("messages_revision", revision)
            for (k in incoming.keys()) { val t = k.toLong(); if (gen >= (groupRev[t] ?: -1)) { groups[t] = incoming.getJSONObject(k); groupRev[t] = gen } }
            for (i in 0 until items.length()) { val row = items.getJSONObject(i); val key = row.getLong("id"); records[key] = row; tailId = maxOf(tailId, key) }
            pendingTools.clear(); for (g in groups.values) { val p = g.optJSONArray("pending") ?: continue; for (i in 0 until p.length()) pendingTools.add(p.getLong(i)) }
            val last = records.lastEntry()?.value; val tailTurn = last?.optLong("turn"); val active = busySession == id
            fun kind(rec: JSONObject, g: JSONObject?): String {
                val k = rec.getLong("id"); val display = rec.optString("display", rec.optString("role")); if (rec.optString("role") == "assistant" && rec.optString("phase").isEmpty() && rec.optLong("turn") > 0 && g != null && k < g.optLong("last_tool")) { return if (k == g.optLong("intro") && k < g.optLong("first")) "intro" else "note" }; return display
            }
            val order = linkedSetOf<Long>(); val kinds = mutableMapOf<Long, String>()
            for ((key, rec) in records) {
                val t = rec.optLong("turn"); val g = groups[t]; val k = kind(rec, g); kinds[key] = k
                if (modern && k != "user" && g != null && g.optInt("items") > 0 && key >= g.optLong("first")) order.add(-1L - t)
                if (!modern || k !in setOf("tool", "note")) order.add(key)
            }
            val copyKey = if (!active && last != null && kinds[last.optLong("id")] == "answer") last.optLong("id") else -1L
            for (k in slots.keys.toList()) if (k !in order) { rows.removeView(slots.remove(k)); bands.remove(k); rendered.remove(k) }
            for ((index, k) in order.withIndex()) {
                val slot = slots.getOrPut(k) { column().also { it.tag = k } }
                if (slot.parent !== rows) rows.addView(slot, index) else if (rows.getChildAt(index) !== slot) { rows.removeView(slot); rows.addView(slot, index) }
                if (k < 0) {
                    val t = -1L - k; val g = groups[t] ?: continue
                    val band = bands.getOrPut(k) {
                        TurnActivityBand(
                            this, scroll::inspectControl,
                            { page, cb -> readActivity("activity_page", t, page.toLong(), cb) },
                            { key, cb -> readActivity("activity_detail", t, key, cb) },
                            initialExpanded = false
                        ).also { slot.addView(it); slot.addView(gap(10)) }
                    }
                    band.bind(g, active && tailTurn == t); continue
                }
                val rec = records[k] ?: continue; val role = rec.getString("role"); val txt = rec.optString("text"); val g = groups[rec.optLong("turn")]; val kind = kinds[k]; val final = kind == "answer" && g?.optLong("last_answer") == k
                val files = if (modern && final) g?.optJSONArray("files") else null
                val showActions = kind == "answer" && (!active || k != last?.optLong("id"))
                val tpsVal = if (rec.isNull("tokens_per_sec")) null else rec.optDouble("tokens_per_sec").takeIf { !it.isNaN() && it > 0.0 }
                val outTok = if (rec.isNull("output_tokens")) null else rec.optInt("output_tokens").takeIf { it > 0 }
                val genMsVal = if (rec.isNull("gen_ms")) null else rec.optLong("gen_ms").takeIf { it > 0L }
                val tpsEst = rec.optInt("tps_estimated", 0) != 0
                val signature = "$role/$kind/$showActions/${k == copyKey}/${tpsVal ?: ""}/${StudioDesign.isDark}/${StudioDesign.serifResponses}/${files?.toString().orEmpty()}" + (if (role == "tool") txt else "")
                if (rendered[k] == signature) continue
                rendered[k] = signature; slot.removeAllViews(); val duration = if (rec.isNull("duration_ms")) null else rec.optLong("duration_ms")
                if (role == "tool") { legacyMemoryTool(txt)?.let { slot.addView(it); slot.addView(gap(5)) }; continue }
                slot.addView(bubble(role, txt, id, k, duration, rec.optInt("rating"), rec.optJSONArray("attachments"), showActions, tpsVal, outTok, genMsVal, tpsEst))
                if (modern && kind == "unconfirmed") slot.addView(label("Aucune création de fichier enregistrée après cette annonce.", 12f, muted))
                if (files != null && files.length() > 0) {
                    slot.addView(gap(8))
                    val artifacts = column(); slot.addView(artifacts); var nextFile = 0
                    fun moreFiles(count: Int) {
                        val until = minOf(files.length(), nextFile + count)
                        while (nextFile < until) { val f = files.getString(nextFile++); artifacts.addView(artifactTile(f) { openLibraryFile(place("session", id), f) }); artifacts.addView(gap(6)) }
                        if (nextFile < files.length()) { val more = action("Afficher d’autres fichiers (${files.length() - nextFile})", Color.TRANSPARENT, primary) {}; more.setOnClickListener { scroll.inspectHere(); artifacts.removeView(more); moreFiles(6) }; artifacts.addView(more) }
                    }
                    moreFiles(2)
                }
                slot.addView(gap(if (kind == "intro") 4 else 14))
            }
            val blank = records.isEmpty() && !active; empty.visibility = if (blank) View.VISIBLE else View.GONE; body.gravity = if (blank) Gravity.CENTER else Gravity.TOP
            if (!newDraft) historyVisible[id] = maxOf(historyVisible[id] ?: 20, records.size, payload.optInt("raw_span"))
        }
        bindRows(session);scroll.restore(position);activeTranscript=scroll;transcriptKey=id
        loadOlder=older@{
            if(!previousButton.isEnabled || rows.childCount==0)return@older
            val before=records.firstKey();val ticket=++chatLoadSerial;chatLoadingId=id;previousButton.isEnabled=false
            try{chatLoader.execute{
                val page=try{JSONObject(py.callAttr("earlier_messages",id,before,true).toString())}catch(_:Exception){null}
                runOnUiThread apply@{
                    if(isFinishing || isDestroyed || ticket!=chatLoadSerial || activeTranscript!==scroll || !scroll.isAttachedToWindow || screen!="chat")return@apply
                    chatLoadingId=null;previousButton.isEnabled=true
                    if(page==null){toast("Impossible de charger les messages précédents.");return@apply}
                    scroll.beforeChange();bindRows(page);previous.visibility=if(page.optBoolean("more"))View.VISIBLE else View.GONE
                }
            }}catch(_:java.util.concurrent.RejectedExecutionException){chatLoadingId=null;previousButton.isEnabled=true}
        }

        val workPanel=column().apply{visibility=if(busySession==id)View.VISIBLE else View.GONE};body.addView(workPanel)
        val draftUser=if(busySession==id && pendingPreview!=null && (0 until messages.length()).none{messages.getJSONObject(it).let{m->m.optString("role")=="user" && m.optString("text")==pendingPreview}})bubble("user",pendingPreview!!)else null
        draftUser?.let{workPanel.addView(it)}
        val eagleSpinner = NemesisEagleMark(this, working = busySession == id)
        val status = label("NEMESIS travaille…", 13.5f, primary, true)
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
            addView(eagleSpinner, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(10) })
            addView(status)
        }
        workPanel.addView(statusRow); workPanel.addView(gap(8))
        val live=label("",15f,strong).apply{this.id=R.id.chat_live;setLineSpacing(dp(3).toFloat(),1f);visibility=View.GONE};workPanel.addView(live);workPanel.addView(gap(10))
        var syncControls:()->Unit={};var uncertain=session.optInt("uncertain")
        if(!newDraft){
            val handler=android.os.Handler(android.os.Looper.getMainLooper());var last="";var working=busySession==id;var catchUp=false
            fun current()=screen=="chat" && currentSession==id && activeTranscript===scroll && scroll.isAttachedToWindow && !isFinishing && !isDestroyed
            // A bounded live tail is not a stable document: once its prefix rolls off, a fixed pixel Y
            // would point at different words. Keep the excerpt being read until the reader leaves it.
            var waitingReader=false;var inFlight=false;var pushDirty=false;var lastRefreshMs=0L;lateinit var update:Runnable
            fun readingLive()=!scroll.following && workPanel.isShown && live.isShown && scroll.scrollY+scroll.height>workPanel.top+live.top
            fun keepExcerpt(task:Runnable):Boolean{
                if(!readingLive())return false
                if(busySession==id)handler.postDelayed(task,300)else{waitingReader=true;syncControls()}
                return true
            }
            val updateShortcut=scroll.positionChanged
            scroll.positionChanged={updateShortcut();if(waitingReader && !readingLive() && current()){waitingReader=false;handler.post(update)}}
            update=object:Runnable{
                override fun run(){
                    if(!current() || keepExcerpt(this))return
                    if(inFlight){pushDirty=true;return}
                    inFlight=true;pushDirty=false;lastRefreshMs=android.os.SystemClock.uptimeMillis()
                    val after=tailId;val pend=JSONArray(pendingTools.takeLast(64)).toString();val old=revision;val finished=busySession!=id;val force=catchUp || finished;catchUp=false
                    try{streamReader.execute{
                        val snapshot=try{
                            val changed=force || py.callAttr("message_revision",id).toString().toLong()!=old
                            val delta=if(changed)JSONObject(py.callAttr("timeline_delta",id,after,pend,true).toString())else null
                            val text=if(finished)JSONObject() else JSONObject(py.callAttr("live_progress",id,12_000).toString())
                            val ctxJson=try { JSONObject(py.callAttr("get_session_context",id).toString()) } catch (_: Exception) { JSONObject() }
                            val bgJson=try { JSONObject(py.callAttr("active_background_jobs",id).toString()) } catch (_: Exception) { JSONObject() }
                            listOf(delta,text,ctxJson,bgJson)
                        }catch(_:Exception){null}
                        handler.post apply@{
                            inFlight=false
                            if(!current() || keepExcerpt(this))return@apply
                            if(snapshot==null){if(!finished || working)handler.postDelayed(this,700);return@apply}
                            val delta=snapshot[0];val progress=snapshot[1]!!;val ctxJson=snapshot[2]!!;val bgJson=snapshot[3]!!
                            val ctxTok=ctxJson.optInt("tokens",0);val ctxLim=ctxJson.optInt("limit",0)
                            if(ctxTok>0 && ctxLim>0){
                                val pct=(ctxJson.optDouble("ratio",0.0)*100.0).toInt().coerceIn(0,100)
                                val tokK=if(ctxTok>=1000) "${ctxTok/1000}k" else "$ctxTok"
                                val limK=if(ctxLim>=1000) "${ctxLim/1000}k" else "$ctxLim"
                                contextChip.text="Contexte : $tokK / $limK ($pct%)"
                                contextChip.setTextColor(if(pct>=85) danger else if(pct>=65) warning else muted)
                                contextChip.visibility=View.VISIBLE
                                contextChip.setOnClickListener {
                                    val comp=ctxJson.optInt("compacted",0)
                                    val outTok=ctxJson.optInt("output_tokens",0)
                                    val mdl=ctxJson.optString("model")
                                    val details="Estimation contexte : $ctxTok / $ctxLim tokens ($pct%)" +
                                        (if(outTok>0) "\nTokens générés ce tour : $outTok" else "") +
                                        (if(comp>0) "\nCompactions auto : $comp" else "") +
                                        (if(mdl.isNotBlank()) "\nModèle : $mdl" else "")
                                    android.app.AlertDialog.Builder(this@MainActivity).setTitle("Contexte de la session").setMessage(details).setPositiveButton("Fermer",null).show()
                                }
                            } else { contextChip.visibility=View.GONE }
                            val tpsVal=if(ctxJson.isNull("tokens_per_sec")) 0.0 else ctxJson.optDouble("tokens_per_sec",0.0)
                            if(!tpsVal.isNaN() && tpsVal>0.0){
                                val tpsEst=ctxJson.optInt("tps_estimated",0)!=0
                                val formattedTps=String.format(java.util.Locale.FRENCH,if(tpsVal>=100.0)"%.0f" else "%.1f",tpsVal)
                                val speedText=(if(tpsEst)"~" else "")+"$formattedTps tok/s"
                                speedLabel.text=speedText
                                speedChip.contentDescription="Vitesse de génération : $speedText. Toucher pour les détails."
                                speedChip.visibility=View.VISIBLE
                                speedChip.setOnClickListener {
                                    val outTok=ctxJson.optInt("output_tokens",0)
                                    val promptTok=ctxJson.optInt("prompt_tokens",0)
                                    val genMsVal=ctxJson.optLong("gen_ms",0L)
                                    val mdl=ctxJson.optString("model")
                                    val details=StringBuilder("Vitesse : $speedText")
                                    if(tpsEst) details.append(" (estimée)")
                                    if(outTok>0) details.append("\nTokens générés : $outTok").append(if(tpsEst)" (estimés)" else " (mesurés)")
                                    if(promptTok>0) details.append("\nTokens d’entrée : $promptTok")
                                    if(genMsVal>0L) details.append("\nTemps de génération : ").append(String.format(java.util.Locale.FRENCH,"%.2f",genMsVal/1000.0)).append(" s")
                                    if(mdl.isNotBlank()) details.append("\nModèle : $mdl")
                                    android.app.AlertDialog.Builder(this@MainActivity).setTitle("Vitesse de génération").setMessage(details.toString()).setPositiveButton("Fermer",null).show()
                                }
                            } else { speedChip.visibility=View.GONE }
                            val bgCount=bgJson.optInt("count",0)
                            if(bgCount>0){
                                bgChip.text="$bgCount tâche${if(bgCount>1) "s" else ""} en arrière-plan"
                                bgChip.visibility=View.VISIBLE
                                bgChip.setOnClickListener { showActiveBackgroundJobsSheet(id, bgJson.optJSONArray("jobs") ?: JSONArray()) }
                            } else { bgChip.visibility=View.GONE }
                            telemetryBar.visibility=if(contextChip.visibility==View.VISIBLE || speedChip.visibility==View.VISIBLE || bgChip.visibility==View.VISIBLE) View.VISIBLE else View.GONE
                            scroll.beforeChange()
                            if(delta!=null && delta.optBoolean("ok")){
                                val newRows=delta.optJSONArray("messages")?:JSONArray();bindRows(delta);revision=delta.optLong("messages_revision");catchUp=delta.optBoolean("more")
                                if((0 until newRows.length()).any{newRows.getJSONObject(it).optString("role")=="user"})draftUser?.visibility=View.GONE
                                root.findViewById<TextView>(R.id.chat_title)?.text=delta.optString("title")
                                uncertain=delta.optInt("uncertain")
                            }
                            val active=busySession==id
                            // If the job finished during this asynchronous read, fetch its committed final row before hiding the live output.
                            if(!finished && !active){handler.post(this);return@apply}
                            if(finished && !active && !catchUp){
                                eagleSpinner.isWorking=false
                                workPanel.visibility=View.GONE;syncControls();if(working){
                                    scroll.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                    JobRunner.takeError()?.let{toast(it)};working=false
                                    if(uncertain!=0 && InferenceStore.engine(this@MainActivity)==InferenceStore.NEM)showChat(id)
                                };return@apply
                            }
                            working=active;eagleSpinner.isWorking=active;workPanel.visibility=View.VISIBLE
                            val grouped=modern && (groups[records.lastEntry()?.value?.optLong("turn")]?.optInt("count")?:0)>0
                            if(grouped){eagleSpinner.isWorking=false;workPanel.visibility=View.GONE;live.visibility=View.GONE;last=""}else{status.text="NEMESIS rédige…"}
                            val raw=progress.optString("text","");var first=(raw.length-12000).coerceAtLeast(0);if(first>0 && Character.isLowSurrogate(raw[first]))first++
                            val partial=if(progress.optBoolean("truncated")||first>0)"Aperçu de la fin du flux — la réponse complète est conservée.\n\n"+raw.substring(first)else raw
                            if(!grouped && partial!=last && (partial.isNotEmpty() || delta!=null)){
                                // Plain live text avoids reparsing incomplete Markdown and laying out tables on every token.
                                last=partial;live.text=partial;live.visibility=if(partial.isBlank())View.GONE else View.VISIBLE
                            }
                            val delayMs=if(catchUp)0L else if(pushDirty)120L else if(last.length>9000)600L else 380L
                            handler.postDelayed(this,delayMs)
                        }
                    }}catch(_:java.util.concurrent.RejectedExecutionException){inFlight=false}
                }
            }
            LiveProgressBridge.register(id) {
                if (current()) {
                    if (inFlight) {
                        pushDirty = true
                    } else {
                        val wait = (140L - (android.os.SystemClock.uptimeMillis() - lastRefreshMs)).coerceAtLeast(0L)
                        handler.removeCallbacks(update)
                        if (wait == 0L) handler.post(update) else handler.postDelayed(update, wait)
                    }
                }
            }
            scroll.post(update)
            scroll.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
                override fun onViewAttachedToWindow(v:View){}
                override fun onViewDetachedFromWindow(v:View){
                    LiveProgressBridge.unregister(id)
                    handler.removeCallbacks(update)
                }
            })
        }
        val short = resources.configuration.screenHeightDp < 460
        val compose = column().apply {
            setBackgroundColor(canvas)
            setPadding(dp(if (short) 10 else 14), dp(6), dp(if (short) 10 else 14), dp(if (short) 6 else 10))
        }
        val inference = InferenceStore.engine(this)
        if (inference == InferenceStore.OFF && !busy) {
            compose.addView(action("Choisir un moteur d’inférence", pale, primary) { startActivityForResult(Intent(this, InferenceActivity::class.java), 619) }); compose.addView(gap(6))
        }
        if (inference == InferenceStore.NEM && session.optInt("uncertain") == 1 && !busy) {
            compose.addView(action("Vérifier la page DeepSeek actuelle", pale, primary) {
                startActivity(Intent(this, com.nemap.android.BrowserActivity::class.java))
            }.apply { contentDescription = "Vérifier la page DeepSeek actuelle" })
            compose.addView(gap(6))
            compose.addView(action("Reprendre la discussion", pale, primary) { recoverChat(id, if (session.isNull("conversation_url")) "" else session.optString("conversation_url", "")) })
            compose.addView(gap(6))
        }
        if (currentMode == "code" && !newDraft && pythonReady) {
            val previewBanner = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = touch(pale, 12, primary)
                isClickable = true; isFocusable = true
                visibility = View.GONE
            }
            val dotP = View(this).apply { background = shape(success, 99) }
            val textP = label("Aperçu actif", 12.5f, primary, true)
            previewBanner.addView(dotP, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })
            previewBanner.addView(textP, LinearLayout.LayoutParams(0, -2, 1f))
            previewBanner.addView(label("Ouvrir ›", 12.5f, primary, true))
            compose.addView(previewBanner)
            compose.addView(gap(6))
            try {
                streamReader.execute {
                    val info = try { JSONObject(py.callAttr("preview_discover", id).toString()) } catch (_: Throwable) { JSONObject() }
                    runOnUiThread {
                        if (isFinishing || isDestroyed || !previewBanner.isAttachedToWindow) return@runOnUiThread
                        val running = info.optBoolean("running")
                        val url = info.optString("url")
                        val htmls = info.optJSONArray("html_files")
                        if (running && url.isNotBlank()) {
                            textP.text = "Serveur d’aperçu actif · :${info.optInt("port")}"
                            previewBanner.visibility = View.VISIBLE
                            previewBanner.setOnClickListener { openSandboxPreview(id, url) }
                        } else if (htmls != null && htmls.length() > 0) {
                            textP.text = "Aperçu disponible · ${htmls.optString(0).substringAfterLast('/')}"
                            dotP.background = shape(primary, 99)
                            previewBanner.visibility = View.VISIBLE
                            previewBanner.setOnClickListener { openSandboxPreview(id, null) }
                        }
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {}
        }
        val pending = attachments[id] ?: mutableListOf()
        if (pending.isNotEmpty()) for (item in pending.toList()) {
            compose.addView(attachmentCard(item) { attachments[id]?.remove(item); File(item.optString("path")).delete(); showChat(id) }); compose.addView(gap(6))
        }
        val mentionPanel = column().apply {
            background = shape(white, 18, line)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            elevation = dp(6).toFloat()
            visibility = View.GONE
        }
        val mentionScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            visibility = View.GONE
            addView(mentionPanel)
        }
        compose.addView(mentionScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        val box = column().apply {
            background = shape(white, 24, line)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            elevation = dp(2).toFloat()
        }
        val input = EditText(this).apply {
            this.id = R.id.chat_input
            hint = if (currentMode == "code") "Demandez du code… (@connecteur au début)" else "Demandez à NEMESIS… (@connecteur au début)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            textSize = 15.5f; typeface = StudioDesign.body; setTextColor(strong); setHintTextColor(muted); background = null
            setPadding(dp(12), dp(10), dp(12), dp(6)); minLines = 1; maxLines = if (short) 2 else 5; setText(drafts[id] ?: "")
            isEnabled = !busy
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { drafts[id] = s?.toString() ?: "" }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        fun activeAtToken(): Pair<Int, String>? {
            val txt = input.text?.toString().orEmpty()
            val cur = input.selectionStart.coerceIn(0, txt.length)
            if (cur == 0) return null
            var start = cur - 1
            while (start >= 0 && !txt[start].isWhitespace()) start--
            val tokenStart = start + 1
            if (tokenStart >= txt.length || txt[tokenStart] != '@') return null
            // Allow '@' at start of message or preceded by whitespace
            if (tokenStart > 0 && !txt[tokenStart - 1].isWhitespace()) return null
            var endOfToken = tokenStart + 1
            while (endOfToken < txt.length && !txt[endOfToken].isWhitespace()) endOfToken++
            if (cur > endOfToken) return null
            val query = txt.substring(tokenStart + 1, cur)
            if (query.length > 32) return null
            return tokenStart to query
        }
        fun hideMentionPanel() {
            mentionPanel.visibility = View.GONE
            mentionScroll.visibility = View.GONE
        }
        fun refreshMentionPopup() {
            val token = activeAtToken()
            if (token == null || busy) { hideMentionPanel(); return }
            val (atIdx, rawQuery) = token
            val q = rawQuery.lowercase()
            data class MentionItem(val handle: String, val title: String, val sub: String, val logo: String, val connectorKey: String?)
            val items = mutableListOf<MentionItem>()
            // Strictly Google Workspace and GitHub connectors.
            val gConfiguredNative = try { GoogleWorkspaceBridge.configured() } catch (_: Throwable) { false }
            val gAccountNative = if (gConfiguredNative) try { GoogleWorkspaceBridge.email() } catch (_: Throwable) { "" } else ""
            val gPyStatus = if (!gConfiguredNative && pythonReady) try { JSONObject(py.callAttr("connector_status", "google_workspace").toString()) } catch (_: Throwable) { null } else null
            if (gConfiguredNative || gPyStatus?.optBoolean("configured") == true) {
                val acct = gAccountNative.ifBlank { gPyStatus?.optString("account").orEmpty() }.ifBlank { "Drive, Docs et Sheets" }
                items.add(MentionItem("google", "Google Workspace", acct, "google_workspace", "google_workspace"))
            }
            val ghConfiguredNative = try { GitHubBridge.configured() } catch (_: Throwable) { false }
            val ghAccountNative = if (ghConfiguredNative) try { GitHubBridge.login() } catch (_: Throwable) { "" } else ""
            val ghPyStatus = if (!ghConfiguredNative && pythonReady) try { JSONObject(py.callAttr("connector_status", "github").toString()) } catch (_: Throwable) { null } else null
            if (ghConfiguredNative || ghPyStatus?.optBoolean("configured") == true) {
                val acct = ghAccountNative.ifBlank { ghPyStatus?.optString("account").orEmpty() }.ifBlank { "Dépôts, issues, code" }
                items.add(MentionItem("github", "GitHub", acct, "github", "github"))
            }
            val filtered = if (q.isEmpty()) items else items.filter {
                it.handle.contains(q, true) || it.title.contains(q, true) || it.sub.contains(q, true)
            }
            mentionPanel.removeAllViews()
            if (items.isEmpty()) {
                mentionPanel.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = touch(Color.TRANSPARENT, 12)
                    isClickable = true; isFocusable = true
                    addView(icon("plug", muted), LinearLayout.LayoutParams(dp(18), dp(18)))
                    addView(View(this@MainActivity), LinearLayout.LayoutParams(dp(10), 1))
                    addView(label("Aucun connecteur connecté · Ouvrir Connecteurs", 13f, primary, true), LinearLayout.LayoutParams(0, -2, 1f))
                    setOnClickListener { hideMentionPanel(); showConnectors() }
                })
            } else if (filtered.isEmpty()) {
                hideMentionPanel(); return
            } else {
                filtered.take(6).forEachIndexed { idx, item ->
                    if (idx > 0) mentionPanel.addView(StudioDesign.divider(this, 10))
                    val rowView = LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(52)
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        background = touch(Color.TRANSPARENT, 12)
                        isClickable = true; isFocusable = true
                        contentDescription = "Insérer @${item.handle}"
                        addView(ConnectorLogo(this@MainActivity, item.logo), LinearLayout.LayoutParams(dp(30), dp(30)))
                        addView(View(this@MainActivity), LinearLayout.LayoutParams(dp(10), 1))
                        addView(column().apply {
                            addView(label(item.title, 14f, strong, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                            addView(label("Connecté · ${item.sub}", 11.5f, success).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(StudioDesign.badge(this@MainActivity, "@${item.handle}", primary, pale))
                        setOnClickListener {
                            val current = input.text?.toString().orEmpty()
                            val curPos = input.selectionStart.coerceIn(0, current.length)
                            val replacement = "@${item.handle} "
                            val updated = current.substring(0, atIdx.coerceIn(0, current.length)) + replacement + current.substring(curPos)
                            input.setText(updated)
                            input.setSelection((atIdx + replacement.length).coerceAtMost(updated.length))
                            hideMentionPanel()
                            val cKey = item.connectorKey
                            if (cKey != null) {
                                if (newDraft) {
                                    pendingDraftConnectors.add(cKey)
                                    toast("${item.title} sélectionné")
                                } else {
                                    val r = try { JSONObject(py.callAttr("connector_set_active", id, cKey, true).toString()) } catch (_: Throwable) { JSONObject().put("ok", false) }
                                    if (r.optBoolean("ok")) toast("${item.title} activé")
                                    else toast(r.optString("error", "${item.title} non disponible dans ce mode"))
                                }
                            }
                        }
                    }
                    mentionPanel.addView(rowView)
                }
            }
            mentionPanel.visibility = View.VISIBLE
            mentionScroll.visibility = View.VISIBLE
            val maxH = dp(220)
            val widthSpec = View.MeasureSpec.makeMeasureSpec(
                (compose.width - dp(28)).coerceAtLeast(dp(240)),
                View.MeasureSpec.EXACTLY
            )
            mentionPanel.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val h = mentionPanel.measuredHeight
            mentionScroll.layoutParams = (mentionScroll.layoutParams as LinearLayout.LayoutParams).apply {
                height = if (h > maxH) maxH else -2
            }
        }
        fillPrompt = { text ->
            input.setText(text)
            input.setSelection(input.text.length)
            input.requestFocus()
        }
        box.addView(input, LinearLayout.LayoutParams(-1, -2))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val plusBtn = FrameLayout(this).apply {
            contentDescription = "Outils, connecteurs et pièces jointes"; isClickable = true; isFocusable = true; isEnabled = !busy
            background = touch(surfaceWarm, 99, line)
            addView(icon("plus", strong), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener {
                val target = if (newDraft) materializeDraft(id, currentMode, currentProjectId) ?: return@setOnClickListener else id
                if (newDraft) showChat(target)
                attachmentMenu(target)
            }
        }
        val plusWrap = FrameLayout(this).apply {
            addView(plusBtn, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
            setOnClickListener { plusBtn.performClick() }
        }
        controls.addView(plusWrap, LinearLayout.LayoutParams(dp(48), dp(48)))

        val connBtn = FrameLayout(this).apply {
            contentDescription = "Connecteurs et MCP"; isClickable = true; isFocusable = true; isEnabled = !busy
            background = touch(Color.TRANSPARENT, 99)
            addView(icon("plug", muted), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { showConnectors() }
        }
        controls.addView(connBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        val engineLabelText = InferenceStore.activeModelLabel(this)
        val enginePill = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            isClickable = true; isFocusable = true; isEnabled = !busy
            contentDescription = "Choisir le moteur et le modèle"
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = touch(Color.TRANSPARENT, 10)
            addView(label("$engineLabelText  ▾", 12.5f, if (inference == InferenceStore.TH || InferenceStore.isCustom(inference)) primary else muted, true).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            setOnClickListener { showModelPickerSheet() }
        }
        controls.addView(enginePill, LinearLayout.LayoutParams(0, dp(48), 1f))

        val micBtn = FrameLayout(this).apply {
            contentDescription = "Dictée vocale"
            isClickable = true; isFocusable = true; isEnabled = !busy
            background = touch(Color.TRANSPARENT, 99)
            addView(icon("mic", muted), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { startMicWithPermission(input) }
        }
        refreshMicUi = { listening ->
            if (micBtn.isAttachedToWindow) {
                micBtn.removeAllViews()
                micBtn.addView(icon(if (listening) "stop" else "mic", if (listening) danger else muted), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
                micBtn.background = touch(if (listening) dangerTint else Color.TRANSPARENT, 99)
                micBtn.contentDescription = if (listening) "Arrêter la dictée vocale" else "Dictée vocale"
            }
        }
        controls.addView(micBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        val isSending = busy && busySession == id
        val sendIcon = FrameLayout(this).apply {
            background = shape(primary, 99)
            addView(icon(if (isSending) "stop" else "up", StudioDesign.onClay), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }
        val sendTarget = FrameLayout(this).apply {
            contentDescription = if (isSending) "Arrêter la tâche" else "Envoyer le message"
            isClickable = true; isFocusable = true
            addView(sendIcon, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER))
            setOnClickListener {
                if (busy && busySession == id) { py.callAttr("cancel"); toast("Arrêt demandé…"); return@setOnClickListener }
                val text = input.text.toString().trim(); val list = attachments[id]?.toList() ?: emptyList()
                if ((text.isNotEmpty() || list.isNotEmpty()) && !busy) {
                    hideMentionPanel()
                    val target = if (newDraft) materializeDraft(id, currentMode, currentProjectId) ?: return@setOnClickListener else id
                    // Auto-activate any connected connector explicitly mentioned with @ or picked on the draft
                    val toActivate = mutableSetOf<String>()
                    toActivate.addAll(pendingDraftConnectors)
                    pendingDraftConnectors.clear()
                    val lower = text.lowercase()
                    if (Regex("(^|\\s)@google(_workspace)?\\b").containsMatchIn(lower)) toActivate.add("google_workspace")
                    if (Regex("(^|\\s)@github\\b").containsMatchIn(lower)) toActivate.add("github")
                    for (ck in toActivate) {
                        try {
                            val nativeOk = when (ck) {
                                "google_workspace" -> GoogleWorkspaceBridge.configured()
                                "github" -> GitHubBridge.configured()
                                else -> false
                            }
                            val stOk = nativeOk || JSONObject(py.callAttr("connector_status", ck).toString()).optBoolean("configured")
                            if (stOk) {
                                py.callAttr("connector_set_active", target, ck, true)
                            }
                        } catch (_: Throwable) {}
                    }
                    if (target == id) scroll.followEnd(); drafts[target] = ""; attachments.remove(target); val json = JSONArray(); list.forEach { json.put(it) }
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
                    val preview = if (text.isBlank()) "Analyse les pièces jointes." else text
                    val started = JobRunner.start(applicationContext, target, text, json.toString(), preview, onUnsent = { error ->
                        drafts[target] = text; if (list.isNotEmpty()) attachments[target] = list.toMutableList(); if (!isDestroyed && !isFinishing && currentSession == target) { toast(error); showChat(target) }
                    }); if (!started) { drafts[target] = text; if (list.isNotEmpty()) attachments[target] = list.toMutableList() }; showChat(target)
                }
            }
        }
        fun updateSend() {
            val ok = (busy && busySession == id) || (!busy && inference != InferenceStore.OFF && (inference != InferenceStore.NEM || uncertain != 1) && (input.text.isNotBlank() || pending.isNotEmpty()))
            sendTarget.isEnabled = ok; sendIcon.alpha = if (ok) 1f else .38f
        }
        syncControls = {
            input.isEnabled = !busy; plusBtn.isEnabled = !busy; connBtn.isEnabled = !busy; enginePill.isEnabled = !busy
            sendIcon.removeAllViews()
            sendIcon.addView(icon(if (busySession == id) "stop" else "up", StudioDesign.onClay), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            sendTarget.contentDescription = if (busySession == id) "Arrêter la tâche" else "Envoyer le message"
            updateSend()
        }
        if (busy && busySession != id) JobRunner.whenIdle { if (activeTranscript === scroll && scroll.isAttachedToWindow) syncControls() }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { updateSend(); refreshMentionPopup() }
            override fun afterTextChanged(s: Editable?) {}
        }); updateSend()
        controls.addView(sendTarget, LinearLayout.LayoutParams(dp(48), dp(48))); box.addView(controls); compose.addView(box)
        if (!short || (inference == InferenceStore.NEM && session.optInt("uncertain") == 1)) {
            compose.addView(label(
                if (inference == InferenceStore.NEM && session.optInt("uncertain") == 1) "Reprenez la discussion avant d’envoyer ; le dernier message a peut-être été transmis."
                else "NEMESIS peut faire des erreurs. Vérifiez les informations importantes.",
                11f, muted
            ).apply { gravity = Gravity.CENTER; setPadding(0, dp(7), 0, 0) })
        }
        val composeParams = LinearLayout.LayoutParams(if (isWideLayout()) wideContentWidthPx() else -1, -2)
        if (isWideLayout()) composeParams.gravity = Gravity.CENTER_HORIZONTAL
        root.addView(compose, composeParams)
    }
    /** Compact attachment cards remain inside the corresponding message bubble. */
    private fun attachmentCard(item:JSONObject, remove:(()->Unit)?=null):View {
        val name=item.optString("name","Pièce jointe")
        val mime=item.optString("mime","")
        val file=try { File(item.optString("path")).canonicalFile } catch(_:Exception) { null }
        val base=File(filesDir,"attachments").canonicalFile
        val safe=file!=null && file.path.startsWith(base.path+File.separator) && file.isFile
        val row=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(6),dp(6),dp(8),dp(6)); background=shape(white,12,line)
            contentDescription="Pièce jointe : $name"
        }
        val thumb=ImageView(this).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP; clipToOutline=true
            contentDescription="Aperçu de $name"
        }
        val box=FrameLayout(this).apply { background=shape(pale,8); clipToOutline=true }
        box.addView(label(if(mime=="application/pdf" || name.endsWith(".pdf",true)) "PDF" else "▤",12f,primary,true).apply { gravity=Gravity.CENTER },FrameLayout.LayoutParams(-1,-1))
        box.addView(thumb,FrameLayout.LayoutParams(-1,-1))
        row.addView(box,LinearLayout.LayoutParams(dp(54),dp(54)))
        val text=column().apply { setPadding(dp(10),0,dp(4),0)
            addView(label(name,13f,strong,true).apply { maxLines=2; ellipsize=android.text.TextUtils.TruncateAt.END })
            val size = item.optLong("size", if (safe) file!!.length() else 0)
            val sizeTxt = if (size >= 1024 * 1024) String.format(java.util.Locale.FRANCE, "%.1f Mo", size / 1048576.0) else "${maxOf(1, size / 1024)} Ko"
            val info = when {
                safe -> sizeTxt
                remove == null && (item.optBoolean("ephemeral_tmp", false) || size > 0L) -> "$sizeTxt · Transmis via tmp/"
                else -> "Fichier indisponible"
            }
            addView(label(info, 11f, muted))
        }
        row.addView(text,LinearLayout.LayoutParams(0,-2,1f))
        if(remove!=null) row.addView(action("×",Color.TRANSPARENT,muted) { remove() }.apply { contentDescription="Retirer $name" },LinearLayout.LayoutParams(dp(40),dp(40)))
        if(safe && (mime.startsWith("image/") || mime=="application/pdf" || name.endsWith(".pdf",true))) {
            Thread {
                val bitmap=try {
                    if(mime=="application/pdf" || name.endsWith(".pdf",true)) {
                        android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                            android.graphics.pdf.PdfRenderer(fd).use { pdf ->
                                if(pdf.pageCount==0) null else pdf.openPage(0).use { page ->
                                    val w=200; val h=(w.toFloat()*page.height/page.width).toInt().coerceIn(1,300)
                                    android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888).also { bmp ->
                                        bmp.eraseColor(Color.WHITE); page.render(bmp,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    }
                                }
                            }
                        }
                    } else {
                        val opts=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                        android.graphics.BitmapFactory.decodeFile(file!!.path,opts)
                        opts.inSampleSize=maxOf(1,maxOf(opts.outWidth,opts.outHeight)/200); opts.inJustDecodeBounds=false
                        android.graphics.BitmapFactory.decodeFile(file.path,opts)
                    }
                } catch(_:Exception) { null }
                if(bitmap!=null) thumb.post { if(thumb.isAttachedToWindow) thumb.setImageBitmap(bitmap) else bitmap.recycle() }
            }.start()
        }
        return row
    }
    private fun attachmentMenu(id: String) {
        val session = try { JSONObject(py.callAttr("get_session", id).toString()) } catch (_: Exception) { JSONObject() }
        val mode = session.optString("mode", currentMode)
        val harbor = InferenceStore.engine(this) == InferenceStore.TH
        sheet(
            "Outils & fichiers",
            if (harbor) "Pièces jointes et options pour TokenHarbor."
            else "Ajoutez des fichiers ou activez vos connecteurs pour cette discussion."
        ) { body, dialog ->
            body.addView(sheetRow(
                "Ajouter un fichier",
                if ((attachments[id]?.size ?: 0) >= 4) "Maximum 4 fichiers par message"
                else "Tous formats · transmis temporairement via tmp/",
                "upload"
            ) {
                dialog.dismiss()
                if ((attachments[id]?.size ?: 0) >= 4) { toast("Maximum 4 pièces jointes."); return@sheetRow }
                pickerSession = id
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
                try { startActivityForResult(intent, 302) } catch (_: Exception) { toast("Sélecteur de fichiers indisponible.") }
            })
            body.addView(gap(10))
            if (mode in listOf("work", "code")) {
                fun addNativeConnectorRow(
                    connectorKey: String,
                    title: String,
                    logoKey: String,
                    unconfiguredHint: String,
                    onOpen: () -> Unit
                ) {
                    val status = JSONObject(
                        try {
                            when (connectorKey) {
                                "google_workspace" -> GoogleWorkspaceBridge.status()
                                "github" -> GitHubBridge.status()
                                else -> py.callAttr("connector_status", connectorKey).toString()
                            }
                        } catch (_: Exception) {
                            try { py.callAttr("connector_status", connectorKey).toString() } catch (_: Exception) { "{}" }
                        }
                    )
                    val configured = status.optBoolean("configured")
                    val authorized = configured && status.optBoolean("authorized", true)
                    val sub = when {
                        !configured -> unconfiguredHint
                        connectorKey == "google_workspace" && !authorized -> status.optString("account").ifBlank { "Compte lié" } + " · autorisation requise"
                        else -> status.optString("account").ifBlank { "Compte lié" } + " · actif par défaut"
                    }
                    val connRow = LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10))
                        background = touch(surfaceWarm, 15, line); minimumHeight = dp(58)
                        isClickable = true; isFocusable = true
                        setOnClickListener { dialog.dismiss(); onOpen() }
                    }
                    connRow.addView(ConnectorLogo(this, logoKey), LinearLayout.LayoutParams(dp(36), dp(36)))
                    connRow.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
                    connRow.addView(column().apply {
                        addView(label(title, 14.5f, strong, true))
                        addView(label(sub, 12f, muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    when {
                        authorized -> connRow.addView(StudioDesign.badge(this, "ACTIF", success, successTint))
                        configured -> connRow.addView(StudioDesign.badge(this, "AUTORISER", warning, warningTint))
                        else -> connRow.addView(icon("right", muted), LinearLayout.LayoutParams(dp(14), dp(14)))
                    }
                    body.addView(connRow)
                    body.addView(gap(8))
                }

                addNativeConnectorRow(
                    "google_workspace", "Google Workspace", "google_workspace",
                    "Drive, Docs, Sheets, Gmail et Apps Script · appuyer pour lier"
                ) { editGoogleConnector() }
                addNativeConnectorRow(
                    "github", "GitHub", "github",
                    "Dépôts, code, issues et PR · appuyer pour lier"
                ) { editGitHubConnector() }
                if (mode == "code") {
                    body.addView(sheetRow("Environnement Linux", "Ouvrir Alpine, Debian ou SSH dans le terminal", "terminal") {
                        dialog.dismiss(); showExecutionEnvironments()
                    })
                    body.addView(gap(8))
                }
            }
            body.addView(sheetRow("Connecteurs", "Gérer Google Workspace et GitHub", "plug") {
                dialog.dismiss(); showConnectors()
            })
            body.addView(gap(8))
            body.addView(sheetRow("Skills disponibles", "Consulter les compétences chargées par l’agent", "book") {
                dialog.dismiss(); showSkills()
            })
        }
    }

    private fun googleSignIn() {
        val scopes = GoogleWorkspaceBridge.WORKSPACE_SCOPES.map { Scope(it) }
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail().requestScopes(scopes[0], *scopes.drop(1).toTypedArray()).build()
        try { startActivityForResult(GoogleSignIn.getClient(this, options).signInIntent, 303) }
        catch (e: Exception) { toast("Google Sign-In indisponible : ${e.message}") }
    }

    private fun showConnectors() {
        screen = "connectors"; currentSession = null; frame()
        root.addView(topBar("Connecteurs", "Google Workspace & GitHub")); root.addView(separator())
        val (_, body) = scrollArea(18)

        val google = JSONObject(try { GoogleWorkspaceBridge.status() } catch (_: Exception) { try { py.callAttr("connector_status", "google_workspace").toString() } catch (_: Exception) { "{}" } })
        val github = JSONObject(try { GitHubBridge.status() } catch (_: Exception) { try { py.callAttr("connector_status", "github").toString() } catch (_: Exception) { "{}" } })
        val gOk = google.optBoolean("configured")
        val gAuth = gOk && google.optBoolean("authorized", true)
        val ghOk = github.optBoolean("configured")
        val activeCount = (if (gAuth) 1 else 0) + (if (ghOk) 1 else 0)

        body.addView(gap(4))
        body.addView(eyebrow("CONNECTEURS NATIFS"))
        body.addView(gap(6))
        body.addView(displayTitle("Connecteurs", 30f))
        body.addView(gap(6))
        body.addView(label("Google Workspace se relie automatiquement à votre compte Google de connexion. Une fois autorisés, Google Workspace et GitHub sont disponibles d’office dans les modes Agent et Code (et via @google / @github).", 14f, muted))
        body.addView(gap(14))

        val summaryCard = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(14))
            background = shape(white, 16, line)
        }
        summaryCard.addView(column().apply {
            addView(label("$activeCount / 2 connecté${if (activeCount > 1) "s" else ""}", 15f, strong, true))
            addView(gap(2))
            addView(label("Jetons stockés localement et chiffrés via Android Keystore.", 12f, muted))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        summaryCard.addView(StudioDesign.badge(this, if (activeCount > 0) "ACTIF" else "À CONFIGURER", if (activeCount > 0) success else muted, if (activeCount > 0) successTint else surfaceWarm))
        body.addView(summaryCard)
        body.addView(gap(16))

        val listHost = column()
        fun renderConnectorCard(
            name: String,
            logoKey: String,
            statusLabel: String,
            statusColor: Int,
            statusBg: Int,
            desc: String,
            mention: String,
            onClick: () -> Unit
        ) {
            val card = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(15), dp(14), dp(15))
                background = touch(white, 16, line); isClickable = true; isFocusable = true
                setOnClickListener { onClick() }
            }
            card.addView(ConnectorLogo(this, logoKey), LinearLayout.LayoutParams(dp(44), dp(44)))
            card.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
            val info = column().apply {
                val head = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
                head.addView(label(name, 15f, strong, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
                head.addView(StudioDesign.badge(this@MainActivity, statusLabel, statusColor, statusBg))
                addView(head)
                addView(gap(4))
                addView(label(desc, 12.5f, muted).apply { maxLines = 2 })
                addView(gap(4))
                addView(label("Mention rapide : $mention", 11.5f, primary, true))
            }
            card.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            listHost.addView(card)
            listHost.addView(gap(10))
        }

        val chips = listOf("all" to "Tous (2)", "active" to "Connectés ($activeCount)")
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        fun populate() {
            listHost.removeAllViews()
            val onlyActive = connectorFilter == "active"
            val showGoogle = !onlyActive || gAuth
            val showGitHub = !onlyActive || ghOk
            if (showGoogle) {
                val gBadge = when {
                    gAuth -> "CONNECTÉ"
                    gOk -> "AUTORISER"
                    else -> "DISPONIBLE"
                }
                val gColor = when {
                    gAuth -> success
                    gOk -> warning
                    else -> muted
                }
                val gBg = when {
                    gAuth -> successTint
                    gOk -> warningTint
                    else -> surfaceWarm
                }
                val gDesc = when {
                    gAuth -> "Compte lié (${google.optString("account")}) · Drive, Docs, Sheets, Gmail et Apps Script"
                    gOk -> "Compte ${google.optString("account")} lié · appuyez pour autoriser Workspace (Drive, Docs, Sheets, Gmail, Apps Script)"
                    else -> "Lier Drive, Docs, Sheets, Gmail et Apps Script via OAuth"
                }
                renderConnectorCard(
                    "Google Workspace", "google_workspace",
                    gBadge, gColor, gBg, gDesc, "@google"
                ) { editGoogleConnector() }
            }
            if (showGitHub) {
                val ghLabel = github.optString("account").ifBlank { "Jeton configuré" }
                renderConnectorCard(
                    "GitHub", "github",
                    if (ghOk) "CONNECTÉ" else "DISPONIBLE",
                    if (ghOk) success else muted,
                    if (ghOk) successTint else surfaceWarm,
                    if (ghOk) "$ghLabel · Dépôts, code, issues et pull requests" else "Connecter via jeton GitHub (ghp_… ou github_pat_…)",
                    "@github"
                ) { editGitHubConnector() }
            }
            if (!showGoogle && !showGitHub) {
                listHost.addView(label("Aucun connecteur connecté pour l’instant. Appuie sur « Tous » pour lier Google Workspace ou GitHub.", 13.5f, muted).apply {
                    gravity = Gravity.CENTER; setPadding(dp(12), dp(24), dp(12), dp(24))
                })
            }
        }

        fun buildChips() {
            chipRow.removeAllViews()
            for ((key, title) in chips) {
                val selected = (connectorFilter == key) || (key == "all" && connectorFilter != "active")
                val chip = label(title, 13f, if (selected) StudioDesign.onClay else inkSoft, selected).apply {
                    gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(18), dp(10), dp(18), dp(10))
                    background = touch(if (selected) primary else white, 99, if (selected) null else line)
                    isClickable = true; isFocusable = true
                    setOnClickListener { connectorFilter = key; buildChips(); populate() }
                }
                chipRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }
        }
        if (connectorFilter !in setOf("all", "active")) connectorFilter = "all"
        buildChips()
        body.addView(chipRow)
        body.addView(gap(14))
        body.addView(listHost)
        populate()
    }

    private fun editGitHubConnector() {
        val old = JSONObject(try { py.callAttr("connector_status", "github").toString() } catch (_: Exception) { "{}" })
        val configured = old.optBoolean("configured")
        val sub = if (configured) {
            "Compte connecté : ${old.optString("account").ifBlank { "Jeton enregistré" }}. Utilisable dans les modes Code et Agent via le bouton ＋."
        } else {
            "Reliez GitHub avec un Personal Access Token (fine-grained recommandé : droits Metadata, Contents, Issues et Pull Requests en lecture, Issues en écriture). Le jeton est chiffré dans Android Keystore."
        }
        sheet("GitHub", sub) { body, dialog ->
            val feedback = label("", 12.5f, muted).apply { visibility = View.GONE }
            if (configured) {
                val infoCard = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = shape(surfaceWarm, 14, line)
                }
                infoCard.addView(ConnectorLogo(this, "github"), LinearLayout.LayoutParams(dp(34), dp(34)))
                infoCard.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
                infoCard.addView(column().apply {
                    addView(label(old.optString("name").ifBlank { old.optString("account").ifBlank { "GitHub" } }, 14.5f, strong, true))
                    addView(label(old.optString("account").ifBlank { "Jeton chiffré localement" } + " · Dépôts, code, issues, PR", 12f, muted))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                body.addView(infoCard)
                body.addView(gap(10))
                body.addView(action("Tester la connexion GitHub", pale, primary) {
                    feedback.visibility = View.VISIBLE
                    feedback.setTextColor(muted)
                    feedback.text = "Vérification en cours auprès de GitHub…"
                    Thread {
                        val res = try { JSONObject(py.callAttr("github_test_config").toString()) }
                            catch (e: Exception) { JSONObject().put("ok", false).put("error", e.message ?: "Erreur") }
                        runOnUiThread {
                            if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                            if (res.optBoolean("ok")) {
                                val scopes = res.optString("scopes")
                                feedback.setTextColor(success)
                                feedback.text = "Connecté en tant que ${res.optString("account")}" +
                                    if (scopes.isNotBlank()) " · droits : $scopes" else ""
                                toast("GitHub connecté (${res.optString("account")})")
                                if (screen == "connectors") showConnectors()
                            } else {
                                feedback.setTextColor(danger)
                                feedback.text = res.optString("error", "Test GitHub impossible")
                            }
                        }
                    }.start()
                })
                body.addView(gap(8))
            }

            val tokenInput = formField(
                if (configured) "Remplacer le jeton (ghp_… ou github_pat_…)" else "Jeton GitHub (ghp_… ou github_pat_…)",
                secret = true
            )
            body.addView(tokenInput)
            body.addView(gap(8))
            body.addView(feedback)
            body.addView(gap(10))
            body.addView(action("Enregistrer & tester", primary, StudioDesign.onClay) {
                val raw = tokenInput.text?.toString()?.trim().orEmpty()
                if (raw.length < 12) {
                    feedback.visibility = View.VISIBLE
                    feedback.setTextColor(danger)
                    feedback.text = "Colle un jeton GitHub valide (ghp_… ou github_pat_…)."
                    return@action
                }
                feedback.visibility = View.VISIBLE
                feedback.setTextColor(muted)
                feedback.text = "Validation du jeton auprès de api.github.com…"
                Thread {
                    val res = try { JSONObject(py.callAttr("github_test_config", raw).toString()) }
                        catch (e: Exception) { JSONObject().put("ok", false).put("error", e.message ?: "Erreur") }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (res.optBoolean("ok")) {
                            try {
                                GitHubBridge.saveToken(
                                    raw,
                                    res.optString("login"),
                                    res.optString("name"),
                                    res.optString("avatar_url")
                                )
                                py.callAttr("connector_reset_session_overrides", "github")
                                py.callAttr("connector_refresh_status")
                                toast("GitHub connecté : ${res.optString("account")}")
                                if (dialog.isShowing) dialog.dismiss()
                                showConnectors()
                            } catch (e: Exception) {
                                feedback.setTextColor(danger)
                                feedback.text = e.message ?: "Impossible de chiffrer le jeton."
                            }
                        } else {
                            feedback.setTextColor(danger)
                            feedback.text = res.optString("error", "Jeton GitHub refusé.")
                        }
                    }
                }.start()
            })
            body.addView(gap(8))
            body.addView(action("Créer un jeton sur github.com", white, strong) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/settings/tokens?type=beta")))
                } catch (_: Exception) {
                    toast("Impossible d’ouvrir le navigateur.")
                }
            }.apply { background = touch(white, 13, line) })
            if (configured) {
                body.addView(gap(8))
                body.addView(action("Déconnecter GitHub", Color.TRANSPARENT, danger) {
                    py.callAttr("connector_disconnect", "github")
                    dialog.dismiss()
                    toast("GitHub déconnecté")
                    showConnectors()
                })
            }
        }
    }

    private fun editGoogleConnector() {
        val old = JSONObject(try { GoogleWorkspaceBridge.status() } catch (_: Exception) { try { py.callAttr("connector_status", "google_workspace").toString() } catch (_: Exception) { "{}" } })
        val configured = old.optBoolean("configured")
        val authorized = configured && old.optBoolean("authorized", true)
        val appEmail = NemesisAuthManager.currentUser()?.email.orEmpty().trim()
        val linkedEmail = old.optString("account").ifBlank { appEmail }
        sheet("Google Workspace", "Relié automatiquement à votre compte Google de connexion. Autorisez Drive, Docs, Sheets, Gmail et Apps Script : l’agent y accède ensuite d’office dans les modes Agent et Code (et via @google).") { body, dialog ->
            val feedback = label("", 12.5f, muted).apply { visibility = View.GONE }
            if(configured) {
                body.addView(label("Compte lié : $linkedEmail",14f,strong,true)); body.addView(gap(4))
                body.addView(label(if (authorized) "Accès Drive, Docs, Sheets, Gmail et Apps Script autorisé." else "Autorisation Workspace requise pour ce compte.", 12.5f, if (authorized) success else warning)); body.addView(gap(10))
                if (!authorized) {
                    body.addView(action("Autoriser Workspace (Drive, Gmail, Script…)", primary, StudioDesign.onClay) {
                        dialog.dismiss()
                        autoAuthorizeGoogleWorkspace(interactive = true, emailHint = linkedEmail, fallbackToLegacy = true)
                    }); body.addView(gap(8))
                } else {
                    body.addView(action("Mettre à jour les autorisations Google", pale, primary) {
                        dialog.dismiss()
                        autoAuthorizeGoogleWorkspace(interactive = true, emailHint = linkedEmail, fallbackToLegacy = true)
                    }); body.addView(gap(8))
                }
                body.addView(action("Tester l’accès Google Drive",pale,primary) {
                    feedback.visibility = View.VISIBLE
                    feedback.setTextColor(muted)
                    feedback.text = "Vérification de l’accès Google Drive…"
                    Thread {
                        val result=try { JSONObject(py.callAttr("google_test_config").toString()) }
                            catch(e:Exception) { JSONObject().put("ok",false).put("error",e.message ?: "Erreur") }
                        runOnUiThread {
                            if(!isFinishing && !isDestroyed) {
                                val ok = result.optBoolean("ok")
                                if (dialog.isShowing) {
                                    feedback.setTextColor(if (ok) success else danger)
                                    feedback.text = if (ok) "Google Drive API opérationnelle pour ${result.optString("account")}"
                                        else result.optString("error", "Test Google impossible")
                                }
                                if (ok) GoogleWorkspaceBridge.setAuthorized(true)
                                toast(if(ok) "Google Drive fonctionne pour ${result.optString("account")}" else result.optString("error","Test Google impossible"))
                                if (screen == "connectors") showConnectors()
                            }
                        }
                    }.start()
                }); body.addView(gap(6)); body.addView(feedback); body.addView(gap(8))
                body.addView(action("Déconnecter ce connecteur",Color.TRANSPARENT,danger) {
                    val options=GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN).requestEmail().build()
                    GoogleSignIn.getClient(this,options).revokeAccess().addOnCompleteListener { task ->
                        py.callAttr("connector_disconnect","google_workspace"); dialog.dismiss(); showConnectors()
                        if(!task.isSuccessful) toast("Connecteur déconnecté localement ; révocation Google à confirmer en ligne.")
                    }
                }); body.addView(gap(8))
            }
            val primaryLabel = when {
                !configured && appEmail.contains("@") -> "Relier $appEmail automatiquement"
                configured -> "Choisir un autre compte Google"
                else -> "Se connecter avec Google"
            }
            body.addView(action(primaryLabel, if (!authorized && configured) pale else primary, if (!authorized && configured) primary else StudioDesign.onClay) {
                dialog.dismiss()
                if (!configured && appEmail.contains("@")) {
                    GoogleWorkspaceBridge.resetManualDisconnect()
                    GoogleWorkspaceBridge.saveAccount(appEmail, authorized = false)
                    if (pythonReady) {
                        try { py.callAttr("connector_reset_session_overrides", "google_workspace") } catch (_: Throwable) {}
                    }
                    autoAuthorizeGoogleWorkspace(interactive = true, emailHint = appEmail, fallbackToLegacy = true)
                } else {
                    googleSignIn()
                }
            })
        }
    }
    private fun volumeId()=py.callAttr("volume_identity").toString()
    private fun place(kind:String,key:String="")=Place(kind,key,volumeId())
    private fun envTitle(env:String)=when{env=="alpine"->"Alpine Linux";env=="debian"->"Debian Linux";env.startsWith("ssh:")->"Serveur SSH";else->"Linux inactif"}
    private fun chooseWorkspaceTarget() {
        val env=volumeId();if(env=="none"){showExecutionEnvironments();return}
        val sessions=JSONArray(py.callAttr("list_sessions").toString());val projects=JSONArray(py.callAttr("project_list").toString())
        sheet("Importer un fichier","Choisissez le dossier Linux de destination. Cela n’envoie aucun message."){body,dialog->
            fun row(title:String,sub:String,p:Place){body.addView(itemRow("files",title,sub){dialog.dismiss();chooseImport(p)});body.addView(gap(6))}
            row("Terminal Linux",envTitle(env),Place("Terminal","",env))
            for(i in 0 until projects.length()){val it=projects.getJSONObject(i);row(it.optString("name"),"Projet",Place("project",it.getString("id"),env))}
            for(i in 0 until sessions.length()){val it=sessions.getJSONObject(i);if(it.isNull("project_id"))row(it.optString("title"),modeName(it.optString("mode")),Place("session",it.getString("id"),env))}
        }
    }
    private fun chooseImport(p:Place){
        if(p.env=="none"){showExecutionEnvironments();return};uploadPlace=p
        try{startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="*/*"},304)}catch(_:Exception){uploadPlace=null;toast("Sélecteur de fichiers indisponible.")}
    }
    private fun sizeLabel(value:Long):String=when{value<1024L->"$value o";value<1048576L->"${(value+1023)/1024} Kio";else->String.format(java.util.Locale.FRENCH,"%.1f Mio",value/1048576.0)}
    private fun artifactGlyph(category: String): String = when (category) {
        "code" -> "code"
        "data" -> "layers"
        "media" -> "eye"
        else -> "file"
    }

    private fun artifactCategoryLabel(category: String): String = when (category) {
        "code" -> "Code"
        "data" -> "Données"
        "media" -> "Médias"
        else -> "Document"
    }

    private fun showChatArtifact(item: JSONObject) {
        val title = item.optString("title", "Artefact")
        val lang = item.optString("lang", item.optString("ext", "txt")).uppercase()
        val lines = item.optInt("lines", 0)
        val size = item.optLong("size", 0L)
        val content = item.optString("content", "")
        val sid = item.optString("session_id", "")
        val subtitle = buildString {
            append(lang)
            if (lines > 0) append(" · $lines lignes")
            if (size > 0) append(" · ${sizeLabel(size)}")
        }
        sheet(title, subtitle) { body, dialog ->
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(action("Copier", primary, StudioDesign.onClay) {
                try {
                    val cb = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cb.setPrimaryClip(android.content.ClipData.newPlainText(title, content))
                    toast("Artefact copié")
                } catch (_: Throwable) {
                    toast("Copie impossible")
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
            actions.addView(action("Partager", surfaceWarm, strong) {
                try {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, title)
                        putExtra(Intent.EXTRA_TEXT, content)
                    }
                    startActivity(Intent.createChooser(share, "Partager l’artefact"))
                } catch (_: Throwable) {
                    toast("Partage indisponible")
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            body.addView(actions)
            if (sid.isNotBlank()) {
                body.addView(gap(8))
                body.addView(action("Ouvrir la discussion source", pale, primary) {
                    dialog.dismiss()
                    showChat(sid)
                })
            }
            body.addView(gap(12))
            body.addView(label(content.ifBlank { "Contenu vide." }, 12.5f, strong).apply {
                setTextIsSelectable(true)
                typeface = StudioDesign.mono
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = shape(canvas, 14, line)
                setLineSpacing(dp(2).toFloat(), 1f)
            })
        }
    }

    private fun showFiles() {
        screen = "files"; currentSession = null; currentProjectId = null; frame()
        root.addView(topBar("Artefacts", "Créations, code et fichiers")); root.addView(separator())
        val (_, body) = scrollArea(18); val env = volumeId()

        // Editorial header
        body.addView(gap(4))
        body.addView(eyebrow("BIBLIOTHÈQUE"))
        body.addView(gap(5))
        body.addView(displayTitle("Artefacts", 30f))
        body.addView(gap(5))
        body.addView(label("Retrouvez vos blocs de code, documents générés et fichiers d’espace de travail.", 13.5f, muted))
        body.addView(gap(14))

        // Segmented tab bar: Artefacts | Fichiers
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = shape(surfaceWarm, 14, line)
        }
        fun segBtn(key: String, title: String): TextView {
            val active = artifactsTab == key
            return TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = if (active) StudioDesign.medium else StudioDesign.body
                setTextColor(if (active) strong else muted)
                gravity = Gravity.CENTER
                minimumHeight = dp(40)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = if (active) shape(white, 11, line) else null
                isClickable = true
                isFocusable = true
                contentDescription = "Onglet $title"
                setOnClickListener {
                    if (artifactsTab != key) {
                        artifactsTab = key
                        showFiles()
                    }
                }
            }
        }
        seg.addView(segBtn("artifacts", "Artefacts"), LinearLayout.LayoutParams(0, -2, 1f))
        seg.addView(View(this), LinearLayout.LayoutParams(dp(4), 1))
        seg.addView(segBtn("volumes", "Fichiers"), LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(seg)
        body.addView(gap(14))

        if (artifactsTab == "volumes") {
            val status = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(10), dp(12))
                background = shape(white, 16, line)
            }
            status.addView(StudioDesign.iconBadge(this, "terminal", if (env == "none") muted else primary, if (env == "none") surfaceWarm else pale, 36, 17, 10), LinearLayout.LayoutParams(dp(36), dp(36)))
            status.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
            status.addView(column().apply {
                addView(label(envTitle(env), 14f, strong, true))
                addView(gap(2))
                addView(label(if (env == "none") "Aucun environnement actif" else "Volume prêt", 12f, if (env == "none") muted else success))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            status.addView(action(if (env == "none") "Configurer" else "Importer", pale, primary) { if (env == "none") showExecutionEnvironments() else chooseWorkspaceTarget() })
            body.addView(status); body.addView(gap(18))
            body.addView(eyebrow("EMPLACEMENTS")); body.addView(gap(10))
            val list = column(); body.addView(list); list.addView(label("Lecture du volume…", 14f, muted))
            root.addView(bottomNav("files"))
            Thread {
                try {
                    val groups = JSONArray(py.callAttr("library_index").toString())
                    runOnUiThread {
                        if (!list.isAttachedToWindow) return@runOnUiThread; list.removeAllViews()
                        for (i in 0 until groups.length()) {
                            val g = groups.getJSONObject(i); val n = g.optInt("count")
                            val caption = if (n < 0) "Sur le serveur SSH" else "$n${if (g.optBoolean("more")) "+" else ""} fichier${if (n == 1) "" else "s"}"
                            val place = Place(g.getString("kind"), g.optString("key"), env); val title = g.optString("title")
                            list.addView(itemRow("files", title, g.optString("caption") + " · " + caption) { showGroup(place, title) }); list.addView(gap(8))
                        }
                        if (groups.length() == 0) {
                            list.addView(column().apply {
                                gravity = Gravity.CENTER; setPadding(dp(22), dp(28), dp(22), dp(28))
                                background = shape(white, 18, line)
                                addView(StudioDesign.iconBadge(this@MainActivity, "files", primary, pale, 48, 22, 14), LinearLayout.LayoutParams(dp(48), dp(48)))
                                addView(gap(12))
                                addView(label("Aucun fichier pour le moment", 15.5f, strong, true))
                                addView(gap(4))
                                addView(label(if (env == "none") "Activez un environnement pour explorer vos fichiers." else "Créez ou importez un fichier depuis une discussion.", 13f, muted).apply { gravity = Gravity.CENTER })
                            })
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread { if (list.isAttachedToWindow) { list.removeAllViews(); list.addView(label("Lecture impossible : ${e.message}", 14f, danger)) } }
                }
            }.start()
            return
        }

        // --- Artefacts tab: unified search + category chips + cards ---
        val searchWrap = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(8), dp(2))
            minimumHeight = dp(48)
            background = shape(white, 14, line)
        }
        searchWrap.addView(icon("search", muted), LinearLayout.LayoutParams(dp(18), dp(18)))
        searchWrap.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
        val searchInput = EditText(this).apply {
            hint = "Rechercher un artefact…"
            setText(artifactQuery)
            textSize = 13.5f
            typeface = StudioDesign.body
            setTextColor(strong)
            setHintTextColor(muted)
            background = null
            setSingleLine(true)
            setPadding(0, dp(8), 0, dp(8))
        }
        searchWrap.addView(searchInput, LinearLayout.LayoutParams(0, -2, 1f))
        if (env != "none") {
            val importIcon = iconButton("plus", "Importer un fichier", primary) { chooseWorkspaceTarget() }
            searchWrap.addView(importIcon, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        body.addView(searchWrap)
        body.addView(gap(12))

        val chipsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipsScroll.addView(chipsRow)
        body.addView(chipsScroll)
        body.addView(gap(14))

        val list = column()
        body.addView(list)
        list.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(28), dp(18), dp(28))
            background = shape(white, 16, line)
            addView(ProgressBar(this@MainActivity).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(View(this@MainActivity), LinearLayout.LayoutParams(dp(12), 1))
            addView(label("Analyse des artefacts…", 13.5f, muted))
        })
        root.addView(bottomNav("files"))

        var loadedItems = JSONArray()
        fun renderArtifacts() {
            if (!list.isAttachedToWindow) return
            val all = (0 until loadedItems.length()).mapNotNull { loadedItems.optJSONObject(it) }
            val counts = mutableMapOf("all" to all.size, "code" to 0, "document" to 0, "data" to 0, "media" to 0)
            all.forEach {
                val c = it.optString("category", "document")
                counts[c] = (counts[c] ?: 0) + 1
            }

            chipsRow.removeAllViews()
            listOf(
                "all" to "Tous",
                "code" to "Code",
                "document" to "Documents",
                "data" to "Données",
                "media" to "Médias"
            ).forEachIndexed { idx, (key, title) ->
                val active = artifactFilter == key
                val count = counts[key] ?: 0
                val chip = TextView(this).apply {
                    text = if (count > 0) "$title · $count" else title
                    textSize = 12.5f
                    typeface = if (active) StudioDesign.medium else StudioDesign.body
                    setTextColor(if (active) StudioDesign.onClay else inkSoft)
                    gravity = Gravity.CENTER
                    minimumHeight = dp(38)
                    setPadding(dp(14), dp(7), dp(14), dp(7))
                    background = touch(if (active) primary else white, 99, if (active) null else line)
                    isClickable = true; isFocusable = true
                    contentDescription = "Filtrer : $title"
                    setOnClickListener {
                        artifactFilter = key
                        renderArtifacts()
                    }
                }
                val lp = LinearLayout.LayoutParams(-2, -2).apply { if (idx > 0) marginStart = dp(8) }
                chipsRow.addView(chip, lp)
            }

            val q = artifactQuery.trim().lowercase()
            val filtered = all.filter { item ->
                val matchCat = artifactFilter == "all" || item.optString("category", "document") == artifactFilter
                val matchQ = q.isEmpty() ||
                    item.optString("title").lowercase().contains(q) ||
                    item.optString("location").lowercase().contains(q) ||
                    item.optString("ext").lowercase().contains(q)
                matchCat && matchQ
            }

            list.removeAllViews()
            if (filtered.isEmpty()) {
                list.addView(column().apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(22), dp(28), dp(22), dp(28))
                    background = shape(white, 18, line)
                    addView(StudioDesign.iconBadge(this@MainActivity, "layers", primary, pale, 48, 22, 14), LinearLayout.LayoutParams(dp(48), dp(48)))
                    addView(gap(12))
                    addView(label(if (all.isEmpty()) "Aucun artefact pour le moment" else "Aucun résultat", 15.5f, strong, true))
                    addView(gap(4))
                    addView(label(
                        if (all.isEmpty()) "Les blocs de code, documents et fichiers créés avec NEMESIS apparaîtront automatiquement ici."
                        else "Essayez un autre mot-clé ou filtre.",
                        13f, muted
                    ).apply { gravity = Gravity.CENTER })
                    addView(gap(14))
                    addView(action(if (all.isEmpty()) "Explorer les fichiers" else "Réinitialiser les filtres", pale, primary) {
                        if (all.isEmpty()) {
                            artifactsTab = "volumes"
                            showFiles()
                        } else {
                            artifactFilter = "all"
                            artifactQuery = ""
                            searchInput.setText("")
                            renderArtifacts()
                        }
                    })
                })
                return
            }

            val group = column().apply { background = shape(white, 16, line) }
            filtered.forEachIndexed { idx, item ->
                if (idx > 0) group.addView(StudioDesign.divider(this, 16))
                val cat = item.optString("category", "document")
                val ext = item.optString("ext").uppercase().ifBlank { artifactCategoryLabel(cat).uppercase().take(4) }
                val source = item.optString("source", "file")
                val title = item.optString("title", "Artefact")
                val loc = item.optString("location", "")
                val sizeVal = item.optLong("size", 0L)
                val meta = buildString {
                    if (loc.isNotBlank()) append(loc)
                    if (sizeVal > 0L) {
                        if (isNotEmpty()) append(" · ")
                        append(sizeLabel(sizeVal))
                    }
                }
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(64)
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    background = touch(Color.TRANSPARENT, 14)
                    isClickable = true; isFocusable = true
                    setOnClickListener {
                        if (source == "chat") {
                            showChatArtifact(item)
                        } else {
                            val p = Place(item.optString("kind"), item.optString("key"), item.optString("env", env))
                            openLibraryFile(p, item.optString("name", title))
                        }
                    }
                }
                row.addView(
                    StudioDesign.iconBadge(this, artifactGlyph(cat), primary, pale, 40, 19, 12),
                    LinearLayout.LayoutParams(dp(40), dp(40))
                )
                row.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
                row.addView(column().apply {
                    addView(label(title, 14.5f, strong, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    if (meta.isNotBlank()) {
                        addView(gap(2))
                        addView(label(meta, 12f, muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(
                    StudioDesign.badge(this, ext.take(6), if (cat == "code") primary else inkSoft, if (cat == "code") pale else surfaceWarm),
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }
                )
                row.addView(icon("right", muted), LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginStart = dp(6) })
                group.addView(row)
            }
            list.addView(group)
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun afterTextChanged(s: Editable?) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                artifactQuery = s?.toString().orEmpty()
                renderArtifacts()
            }
        })

        Thread {
            try {
                val res = JSONObject(py.callAttr("artifacts_index").toString())
                loadedItems = res.optJSONArray("items") ?: JSONArray()
                runOnUiThread {
                    if (list.isAttachedToWindow) renderArtifacts()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (list.isAttachedToWindow) {
                        list.removeAllViews()
                        list.addView(label("Lecture impossible : ${e.message}", 14f, danger))
                    }
                }
            }
        }.start()
    }
    private fun showSessionFiles(id:String)=showGroup(place("session",id),"Fichiers de la discussion")
    private fun showGroup(p:Place,title:String){
        if(volumeId()!=p.env){toast("L’environnement a changé. Rouvrez Artefacts.");return}
        sheet(title,envTitle(p.env)+" · Espace de travail"){body,dialog->
            if(p.env!="none" && p.kind!="Recovered"){
                body.addView(action("Importer un fichier",primary,StudioDesign.onClay){dialog.dismiss();chooseImport(p)})
                body.addView(gap(8))
            } else if(p.env=="none"){
                body.addView(action("Configurer l’environnement pour importer",pale,primary){dialog.dismiss();showExecutionEnvironments()})
                body.addView(gap(8))
            }
            if(p.env!="none" && p.kind in listOf("session","Terminal")){body.addView(action("Ouvrir le terminal",surfaceWarm,strong){dialog.dismiss();showExecutionTerminal(p.env.substringBefore(':'),if(p.kind=="session")p.key else null)});body.addView(gap(8))}
            val files=column();body.addView(files);files.addView(label("Lecture des fichiers…",14f,muted))
            Thread{try{val rows=JSONArray(py.callAttr("library_files",p.kind,p.key,p.env).toString());runOnUiThread{if(!dialog.isShowing)return@runOnUiThread;files.removeAllViews();for(i in 0 until rows.length()){val obj=rows.getJSONObject(i);val n=obj.getString("name");files.addView(itemRow("file",n,sizeLabel(obj.optLong("size"))){dialog.dismiss();openLibraryFile(p,n)});files.addView(gap(5))};if(rows.length()==0)files.addView(label("Ce dossier est vide.",14f,muted));if(rows.length()==200)files.addView(label("Affichage limité aux 200 premiers fichiers.",12f,muted))}}catch(e:Exception){runOnUiThread{if(dialog.isShowing){files.removeAllViews();files.addView(label(e.message?:"Lecture impossible",14f,danger))}}}}.start()
        }
    }
    private fun openLibraryFile(p:Place,name:String){
        val owner=root;Thread{var temp:File?=null;try{val ext=File(name).extension.take(14).filter{it.isLetterOrDigit()};val f=File.createTempFile("ui-view-",if(ext.isBlank())".bin" else ".$ext",transferDir);temp=f;py.callAttr("library_snapshot",p.kind,p.key,name,f.path,p.env);runOnUiThread{if(!owner.isAttachedToWindow||isFinishing||isDestroyed)f.delete()else showFile(name,f)}}catch(e:Exception){temp?.delete();runOnUiThread{if(!isDestroyed)toast(e.message?:"Fichier inaccessible")}}}.start()
    }
    private fun docxText(file:File):String {
        java.util.zip.ZipFile(file).use { zip ->
            val entry=zip.getEntry("word/document.xml") ?: return "Document Word non reconnu."
            if(entry.size > 2_000_000L) return "Document trop volumineux pour cet aperçu."
            val xml=zip.getInputStream(entry).use { input ->
                val out=java.io.ByteArrayOutputStream(); val b=ByteArray(8192); var total=0
                while(true) { val n=input.read(b); if(n<0) break; total+=n; if(total>2_000_000) throw IllegalArgumentException("Document trop volumineux"); out.write(b,0,n) }; out.toByteArray()
            }
            val parser=android.util.Xml.newPullParser(); parser.setInput(xml.inputStream(),"UTF-8")
            val result=StringBuilder(); var event=parser.eventType; var inText=false
            while(event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT && result.length<50_000) {
                val local=parser.name?.substringAfter(':')
                if(event==org.xmlpull.v1.XmlPullParser.START_TAG && local=="t") inText=true
                if(event==org.xmlpull.v1.XmlPullParser.TEXT && inText) result.append(parser.text)
                if(event==org.xmlpull.v1.XmlPullParser.END_TAG && local=="t") inText=false
                if(event==org.xmlpull.v1.XmlPullParser.END_TAG && local=="p") result.append('\n')
                event=parser.next()
            }
            return result.toString().ifBlank { "Aucun texte à afficher." }
        }
    }
    private fun showFile(name:String,file:File){
        if(!temporary(file)||!file.isFile){toast("Aperçu indisponible");return};var exporting=false
        val preview=sheet(File(name).name,"Aperçu · "+sizeLabel(file.length())) {body,dialog->
            body.addView(action("Exporter vers Téléchargements",primary,StudioDesign.onClay){
                val mime=android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())?:"application/octet-stream"
                try{selectedFile=file.path;exporting=true
                    val downloads=android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:Download")
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type=mime;putExtra(Intent.EXTRA_TITLE,File(name).name);putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,downloads)},301);dialog.dismiss()
                }catch(_:Exception){selectedFile=null;exporting=false;toast("Sélecteur d’export indisponible")}
            });body.addView(gap(14))
            try {
                when (file.extension.lowercase()) {
                    "pdf" -> android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                        android.graphics.pdf.PdfRenderer(descriptor).use { pdf ->
                            val count=minOf(pdf.pageCount,10)
                            for (i in 0 until count) pdf.openPage(i).use { page ->
                                val width=minOf(720,resources.displayMetrics.widthPixels-dp(70)).coerceAtLeast(240)
                                val height=(width.toFloat()*page.height/page.width).toInt().coerceAtMost(2000)
                                val bitmap=android.graphics.Bitmap.createBitmap(width,height,android.graphics.Bitmap.Config.ARGB_8888); bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                body.addView(ImageView(this).apply { setImageBitmap(bitmap); adjustViewBounds=true; contentDescription="Page ${i+1} du document" },LinearLayout.LayoutParams(-1,-2)); body.addView(gap(10))
                            }
                            if(pdf.pageCount>count) body.addView(label("Aperçu limité aux 10 premières pages.",12f,muted))
                        }
                    }
                    "png","jpg","jpeg","webp" -> {
                        val opts=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                        android.graphics.BitmapFactory.decodeFile(file.path,opts); opts.inSampleSize=maxOf(1,maxOf(opts.outWidth,opts.outHeight)/1600); opts.inJustDecodeBounds=false
                        val bitmap=android.graphics.BitmapFactory.decodeFile(file.path,opts) ?: throw IllegalArgumentException("Image invalide")
                        body.addView(ImageView(this).apply { setImageBitmap(bitmap); adjustViewBounds=true },LinearLayout.LayoutParams(-1,-2))
                    }
                    "docx" -> body.addView(label(docxText(file),14f,strong).apply { setTextIsSelectable(true); setPadding(dp(12),dp(12),dp(12),dp(12)); background=shape(canvas,14) })
                    "txt","md","csv","json","xml","html","py","js","kt","java","log","yaml","yml" -> {
                        val preview=file.bufferedReader().use { val chars=CharArray(50_000); val n=it.read(chars); if(n>0) String(chars,0,n) else "Fichier vide" }
                        body.addView(label(preview,13f,strong).apply { setTextIsSelectable(true); typeface=Typeface.MONOSPACE; setPadding(dp(12),dp(12),dp(12),dp(12)); background=shape(canvas,14) })
                    }
                    else -> body.addView(label("Aperçu de ce format indisponible. Vous pouvez l’exporter.",14f,muted))
                }
            } catch(e:Exception) { body.addView(label("Aperçu impossible : ${e.message ?: "fichier invalide"}",13f,danger)) }
        };preview.setOnDismissListener{if(!exporting)file.delete()}
    }
    @Deprecated("Deprecated in Java") override fun onActivityResult(request:Int, result:Int, data:Intent?) {
        super.onActivityResult(request,result,data)
        if(request==619){refreshCurrentScreen();return}
        if(request==GoogleWorkspaceBridge.REQ_GOOGLE_AUTH_SCOPES) {
            val fallbackEmail = NemesisAuthManager.currentUser()?.email.orEmpty()
            val (ok, err) = GoogleWorkspaceBridge.handleAuthorizationResult(this, result, data, fallbackEmail)
            if (pythonReady) {
                try {
                    if (ok) py.callAttr("connector_reset_session_overrides", "google_workspace")
                    py.callAttr("connector_refresh_status")
                } catch (_: Throwable) {}
            }
            if (ok) {
                val em = GoogleWorkspaceBridge.email().ifBlank { fallbackEmail }
                toast("Google Workspace autorisé automatiquement${if (em.isNotBlank()) " ($em)" else ""}")
            } else if (!err.isNullOrBlank()) {
                toast("Autorisation Google : $err")
            }
            if(screen=="connectors") showConnectors()
            else if(screen=="settings") showSettings()
            return
        }
        if(request==303) {
            if(result==RESULT_OK && data!=null) {
                try {
                    val account=GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException::class.java)
                    val email=account.email ?: throw IllegalStateException("Google n’a pas fourni l’adresse du compte")
                    GoogleWorkspaceBridge.saveAccount(email, authorized = true)
                    if (pythonReady) {
                        try {
                            py.callAttr("connector_reset_session_overrides", "google_workspace")
                            py.callAttr("connector_refresh_status")
                        } catch (_: Throwable) {}
                    }
                    toast("Google Workspace connecté : $email")
                    if(screen=="connectors") showConnectors()
                    else if(screen=="settings") showSettings()
                } catch(e:Exception) {
                    val status=(e as? com.google.android.gms.common.api.ApiException)?.statusCode
                    val message=when(status) {
                        10 -> "OAuth Google mal configuré : ajoute le package com.nemesis.apk et le SHA‑1 de signature dans Google Cloud Console."
                        12501 -> "Connexion Google annulée."
                        else -> "Connexion Google échouée : ${e.message ?: "erreur inconnue"}"
                    }
                    toast(message)
                }
            } else {
                val status = try {
                    GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException::class.java)
                    null
                } catch(e:Exception) {
                    (e as? com.google.android.gms.common.api.ApiException)?.statusCode
                }
                toast(when(status) {
                    10 -> "OAuth Google mal configuré : ajoute le package com.nemesis.apk et le SHA-1 de signature dans Google Cloud Console."
                    12501 -> "Connexion Google annulée."
                    null -> "Connexion Google annulée."
                    else -> "Connexion Google échouée (code $status)."
                })
            }
            return
        }
        val uri=data?.data
        if(request==301){val saved=selectedFile;selectedFile=null;val f=saved?.let{File(it)}?:return;if(!temporary(f))return
            if(result!=RESULT_OK||uri==null){f.delete();return};Thread{try{f.inputStream().use{src->val out=contentResolver.openOutputStream(uri)?:throw java.io.IOException("Destination indisponible");out.use{src.copyTo(it)}};runOnUiThread{toast("Copie exportée")}}catch(_:Exception){runOnUiThread{toast("Export impossible")}}finally{f.delete()}}.start();return}
        if(request==reqExportDoc){val pair=pendingExportFile;pendingExportFile=null;if(result!=RESULT_OK||uri==null||pair==null)return
            val (file, _)=pair
            Thread{try{file.inputStream().use{src->val out=contentResolver.openOutputStream(uri)?:throw java.io.IOException("Destination indisponible");out.use{src.copyTo(it)}};runOnUiThread{toast("Discussion enregistrée")}}catch(_:Exception){runOnUiThread{toast("Enregistrement impossible")}}}.start();return}
        if(request==reqStudioDownload){val bundle=pendingStudioDownload;pendingStudioDownload=null;if(bundle==null)return
            if(result!=RESULT_OK||uri==null){bundle.file.delete();return}
            Thread{try{bundle.file.inputStream().use{src->val out=contentResolver.openOutputStream(uri)?:throw java.io.IOException("Destination indisponible");out.use{src.copyTo(it)}};runOnUiThread{toast("Enregistré : ${bundle.filename}")}}catch(_:Exception){runOnUiThread{toast("Téléchargement impossible")}}finally{bundle.file.delete()}}.start();return}
        if(request==304){val pl=uploadPlace;uploadPlace=null;if(result!=RESULT_OK||uri==null||pl==null)return
            Thread{var tmp:File?=null;try{
                var name="fichier";contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())name=it.getString(0)?:name};name=File(name.replace('\\','/')).name.filter{it.code>=32}.trim().trim('.').take(150).ifBlank{"fichier"}
                val f=File.createTempFile("ui-import-",".tmp",transferDir);tmp=f;val input=contentResolver.openInputStream(uri)?:throw java.io.IOException("Fichier illisible");input.use{src->f.outputStream().use{out->val buf=ByteArray(65536);var total=0L;while(true){val n=src.read(buf);if(n<0)break;total+=n;if(total>100L*1024*1024)throw IllegalArgumentException("Limite : 100 Mio");out.write(buf,0,n)}}}
                val copied=py.callAttr("library_import",pl.kind,pl.key,name,f.path,pl.env).toString();runOnUiThread{if(!isFinishing&&!isDestroyed){toast("Importé dans Linux : $copied");if(screen=="files")showFiles()else if(screen=="chat"&&currentSession==pl.key)showSessionFiles(pl.key)}}
            }catch(e:Exception){runOnUiThread{if(!isDestroyed)toast(e.message?:"Import impossible")}}finally{tmp?.delete()}}.start();return}
        if(request==308){
            val nbId=pendingNotebookFileTarget; pendingNotebookFileTarget=null
            if(result!=RESULT_OK||uri==null||nbId==null)return
            toast("Extraction de la source en cours…")
            Thread {
                var tmp:File?=null
                try {
                    var name="source.txt"
                    contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())name=it.getString(0)?:name}
                    name=File(name.replace('\\','/')).name.filter{it.code>=32}.trim().trim('.').take(150).ifBlank{"source.txt"}
                    val f=File.createTempFile("nb-src-",".tmp",transferDir); tmp=f
                    val input=contentResolver.openInputStream(uri)?:throw java.io.IOException("Fichier illisible")
                    input.use{src->f.outputStream().use{out->val buf=ByteArray(65536);var total=0L;while(true){val n=src.read(buf);if(n<0)break;total+=n;if(total>40L*1024*1024)throw IllegalArgumentException("Limite : 40 Mio");out.write(buf,0,n)}}}
                    val res=JSONObject(py.callAttr("notebook_add_file",nbId,name,f.absolutePath).toString())
                    runOnUiThread{
                        if(!isFinishing&&!isDestroyed){
                            if(res.optBoolean("ok")){toast("Source ajoutée : $name");showNotebook(nbId,"sources")}
                            else toast(res.optString("error","Import impossible"))
                        }
                    }
                } catch(e:Exception){
                    runOnUiThread{if(!isFinishing&&!isDestroyed)toast(e.message?:"Import impossible")}
                } finally { tmp?.delete() }
            }.start()
            return
        }
        if(request==302 && result==RESULT_OK && uri!=null) {
            val id=pickerSession ?: return
            pickerSession=null
            // Copy off the UI thread: a 50 MiB document must not freeze Android.
            Thread {
                var target:File?=null
                try {
                    var name="Pièce jointe"; contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { if(it.moveToFirst()) name=it.getString(0) ?: name }
                    var mime=contentResolver.getType(uri) ?: ""
                    if(name.endsWith(".pdf",true)) mime="application/pdf"
                    if(mime=="application/octet-stream" && name.endsWith(".txt",true)) mime="text/plain"
                    if(mime.isBlank()) mime="application/octet-stream"
                    val limit=(if(mime=="application/pdf") 50L else 20L)*1024*1024
                    val dir=File(filesDir,"attachments").apply { mkdirs() }; target=File(dir,UUID.randomUUID().toString())
                    contentResolver.openInputStream(uri)?.use { input -> target!!.outputStream().use { output ->
                        val buffer=ByteArray(65536); var total=0L
                        while(true) { val n=input.read(buffer); if(n<0) break; total+=n; if(total>limit) throw IllegalArgumentException("Fichier trop volumineux (maximum ${limit/1024/1024} Mo)."); output.write(buffer,0,n) }
                        if(total==0L) throw IllegalArgumentException("Fichier vide.")
                    } } ?: throw IllegalArgumentException("Fichier illisible")
                    val prepared=target!!; val item=JSONObject().put("name",name).put("mime",mime).put("path",prepared.absolutePath).put("size",prepared.length())
                    runOnUiThread {
                        val existing=attachments[id] ?: mutableListOf()
                        val total=existing.sumOf { it.optLong("size",File(it.optString("path")).length()) }+prepared.length()
                        if(isFinishing || isDestroyed || existing.size>=4 || total>64L*1024*1024) {
                            prepared.delete(); if(!isFinishing && !isDestroyed) toast("Maximum 4 fichiers et 64 Mo au total.")
                        } else {
                            attachments.getOrPut(id){mutableListOf()}.add(item)
                            if(screen=="chat" && currentSession==id) showChat(id)
                        }
                    }
                } catch(e:Exception) {
                    target?.delete(); runOnUiThread { if(!isFinishing && !isDestroyed) toast(e.message ?: "Impossible d’ajouter le fichier") }
                }
            }.start()
        }
        pickerSession=null
    }
    private fun settingsSection(body: LinearLayout, heading: String, build: (LinearLayout) -> Unit) {
        body.addView(eyebrow(heading).apply { setPadding(dp(4), 0, 0, 0) })
        body.addView(gap(7))
        val group = column().apply { background = shape(white, 16, line) }
        build(group)
        body.addView(group)
        body.addView(gap(20))
    }
    private fun settingsRow(
        group: LinearLayout,
        glyph: String,
        title: String,
        subtitle: String = "",
        badgeText: String? = null,
        badgeActive: Boolean = false,
        addDivider: Boolean = false,
        trailing: View? = null,
        click: (() -> Unit)? = null
    ) {
        if (addDivider) group.addView(StudioDesign.divider(this, 16))
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            if (click != null) {
                isClickable = true; isFocusable = true
                background = touch(Color.TRANSPARENT, 14)
                setOnClickListener { click() }
            }
        }
        row.addView(StudioDesign.iconBadge(this, glyph, if (badgeActive) primary else inkSoft, if (badgeActive) pale else surfaceWarm, 36, 18, 10), LinearLayout.LayoutParams(dp(36), dp(36)))
        row.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
        val texts = column().apply {
            addView(label(title, 14.5f, strong, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (subtitle.isNotBlank()) {
                addView(gap(2))
                addView(label(subtitle, 12f, muted).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            }
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        if (!badgeText.isNullOrBlank()) {
            row.addView(StudioDesign.badge(this, badgeText, if (badgeActive) success else muted, if (badgeActive) successTint else surfaceWarm).apply {
                setPadding(dp(8), dp(4), dp(8), dp(4))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8); marginEnd = dp(4) })
        }
        if (trailing != null) {
            row.addView(trailing)
        } else if (click != null) {
            row.addView(icon("right", muted), LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginStart = dp(4) })
        }
        group.addView(row)
    }
    private fun formatRelativeDeviceTime(ts: com.google.firebase.Timestamp?): String {
        val ms = ts?.toDate()?.time ?: return "À l’instant"
        val diffMin = ((System.currentTimeMillis() - ms) / 60_000L).coerceAtLeast(0L)
        return when {
            diffMin < 2L -> "Actif maintenant"
            diffMin < 60L -> "Il y a $diffMin min"
            diffMin < 1440L -> "Il y a ${diffMin / 60L} h"
            else -> android.text.format.DateFormat.format("dd MMM · HH:mm", ms).toString()
        }
    }

    private fun showConnectedDevices() {
        screen = "devices"; currentSession = null; frame()
        val firebaseUser = NemesisAuthManager.currentUser()
        val thisDeviceId = DeviceIdentity.id(this)

        root.addView(topBar("Appareils connectés", "Sessions liées à votre compte Google")); root.addView(separator())
        val (_, body) = scrollArea(18)
        body.addView(gap(4))

        // Account summary card with Google avatar
        val acctCard = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = shape(white, 18, line)
        }
        val acctName = StudioDesign.userName.ifBlank { firebaseUser?.displayName.orEmpty().ifBlank { "Compte Google" } }
        val acctInitial = acctName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: StudioDesign.profileInitial()
        acctCard.addView(
            ProfileAvatar.create(
                context = this,
                photoUrl = firebaseUser?.photoUrl?.toString(),
                fallbackInitial = acctInitial,
                sizeDp = 44,
                radiusDp = 99,
                description = "Photo de profil de $acctName"
            ),
            LinearLayout.LayoutParams(dp(44), dp(44))
        )
        acctCard.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
        val activeCount = connectedDevices.count { it.status == "active" }
        acctCard.addView(column().apply {
            addView(label(acctName, 15f, strong, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(gap(2))
            addView(label(firebaseUser?.email.orEmpty().ifBlank { "Compte synchronisé" }, 12f, muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        acctCard.addView(StudioDesign.badge(this, "$activeCount actif${if (activeCount > 1) "s" else ""}", success, successTint))
        body.addView(acctCard)
        body.addView(gap(16))

        // Refresh button row
        val headerActions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        headerActions.addView(eyebrow("SESSIONS ENREGISTRÉES").apply { setPadding(dp(4), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        val refreshBtn = action("Actualiser", surfaceWarm, strong) {
            devicesLoading = true
            showConnectedDevices()
            authScope.launch {
                val res = withContext(Dispatchers.IO) { cloudRepo.fetchDevices() }
                devicesLoading = false
                res.onSuccess { list ->
                    connectedDevices = list
                    connectedDevicesCount = list.count { it.status == "active" }
                }.onFailure { err ->
                    toast("Impossible d’actualiser : ${err.localizedMessage ?: "erreur réseau"}")
                }
                if (!isFinishing && !isDestroyed && screen == "devices") showConnectedDevices()
            }
        }
        headerActions.addView(refreshBtn)
        body.addView(headerActions)
        body.addView(gap(8))

        val activeDevices = connectedDevices.filter { it.status == "active" }
        if (devicesLoading && activeDevices.isEmpty()) {
            val loadingCard = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(26), dp(20), dp(26))
                background = shape(white, 16, line)
                addView(ProgressBar(this@MainActivity).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(View(this@MainActivity), LinearLayout.LayoutParams(dp(12), 1))
                addView(label("Chargement des appareils…", 13.5f, muted))
            }
            body.addView(loadingCard)
        } else if (activeDevices.isEmpty()) {
            val emptyCard = column().apply {
                setPadding(dp(20), dp(24), dp(20), dp(24))
                background = shape(white, 16, line)
                gravity = Gravity.CENTER_HORIZONTAL
                addView(label("Aucun appareil connecté", 15f, strong, true))
                addView(gap(4))
                addView(label("Cet appareil sera affiché dès que la connexion au cloud est confirmée.", 12.5f, muted).apply { gravity = Gravity.CENTER })
            }
            body.addView(emptyCard)
        } else {
            val listGroup = column().apply { background = shape(white, 16, line) }
            val sorted = activeDevices.sortedWith(
                compareByDescending<CloudDeviceSession> { it.deviceId == thisDeviceId }
                    .thenByDescending { it.lastActiveAt?.toDate()?.time ?: 0L }
            )
            sorted.forEachIndexed { idx, dev ->
                if (idx > 0) listGroup.addView(StudioDesign.divider(this, 16))
                val isCurrent = dev.deviceId == thisDeviceId
                val cardRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(13), dp(14), dp(13))
                }
                cardRow.addView(
                    StudioDesign.iconBadge(
                        this,
                        if (isCurrent) "shield" else "layers",
                        primary,
                        pale,
                        40, 20, 12
                    ),
                    LinearLayout.LayoutParams(dp(40), dp(40))
                )
                cardRow.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
                val info = column().apply {
                    val titleRow = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
                    titleRow.addView(
                        label(dev.deviceName.ifBlank { "Appareil Android" }, 14.5f, strong, true).apply {
                            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                        },
                        if (isCurrent) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-2, -2)
                    )
                    if (isCurrent) {
                        titleRow.addView(View(this@MainActivity), LinearLayout.LayoutParams(dp(8), 1))
                        titleRow.addView(StudioDesign.badge(this@MainActivity, "CET APPAREIL", primary, pale))
                    }
                    addView(titleRow)
                    addView(gap(3))
                    val osLine = buildString {
                        if (dev.androidVersion.isNotBlank()) append("Android ${dev.androidVersion}")
                        if (dev.appVersion.isNotBlank()) { if (isNotEmpty()) append(" · "); append("v${dev.appVersion}") }
                    }
                    addView(label("$osLine · ${formatRelativeDeviceTime(dev.lastActiveAt)}", 12f, muted))
                }
                cardRow.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                if (!isCurrent) {
                    val revokeBtn = action("Déconnecter", dangerTint, danger) {
                        sheet(
                            "Déconnecter cet appareil ?",
                            "« ${dev.deviceName} » sera déconnecté automatiquement de votre compte Google."
                        ) { sBody, dlg ->
                            sBody.addView(action("Déconnecter l’appareil", dangerTint, danger) {
                                dlg.dismiss()
                                authScope.launch {
                                    val r = withContext(Dispatchers.IO) { cloudRepo.revokeDevice(dev.deviceId) }
                                    r.onSuccess { toast("Appareil déconnecté.") }
                                        .onFailure { toast("Erreur lors de la déconnexion.") }
                                }
                            })
                            sBody.addView(gap(8))
                            sBody.addView(action("Annuler", surfaceWarm, strong) { dlg.dismiss() })
                        }
                    }
                    revokeBtn.minimumHeight = dp(48)
                    cardRow.addView(revokeBtn, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
                }
                listGroup.addView(cardRow)
            }
            body.addView(listGroup)
        }

        body.addView(gap(18))

        // Bulk disconnect controls
        val otherActiveCount = connectedDevices.count { it.status == "active" && it.deviceId != thisDeviceId }
        val securityGroup = column().apply { background = shape(white, 16, line) }
        if (otherActiveCount > 0) {
            settingsRow(
                securityGroup,
                "shield",
                "Déconnecter les autres appareils",
                "Fermer les $otherActiveCount autre${if (otherActiveCount > 1) "s" else ""} session${if (otherActiveCount > 1) "s" else ""} tout en gardant cet appareil",
                click = {
                    sheet(
                        "Déconnecter les autres appareils ?",
                        "Tous les autres appareils liés à votre compte seront immédiatement déconnectés."
                    ) { sBody, dlg ->
                        sBody.addView(action("Déconnecter ($otherActiveCount)", dangerTint, danger) {
                            dlg.dismiss()
                            authScope.launch {
                                val r = withContext(Dispatchers.IO) { cloudRepo.revokeAllDevices(this@MainActivity, exceptCurrent = true) }
                                r.onSuccess { n -> toast("$n appareil(s) déconnecté(s).") }
                                    .onFailure { toast("Impossible de déconnecter les appareils.") }
                            }
                        })
                        sBody.addView(gap(8))
                        sBody.addView(action("Annuler", surfaceWarm, strong) { dlg.dismiss() })
                    }
                }
            )
        }
        settingsRow(
            securityGroup,
            "alert",
            "Déconnecter tous les appareils",
            "Révoque toutes les sessions actives, y compris cet appareil",
            addDivider = otherActiveCount > 0,
            click = {
                sheet(
                    "Tout déconnecter ?",
                    "Toutes vos sessions NEMESIS seront fermées et vous reviendrez à l’écran de connexion Google."
                ) { sBody, dlg ->
                    sBody.addView(action("Tout déconnecter", dangerTint, danger) {
                        dlg.dismiss()
                        stopDeviceWatchers()
                        authScope.launch {
                            withContext(Dispatchers.IO) {
                                try { cloudRepo.revokeAllDevices(this@MainActivity, exceptCurrent = false) } catch (_: Throwable) {}
                            }
                            NemesisAuthManager.signOut(credentialManager, authScope) {
                                AccountScope.setAuthMode(this@MainActivity, AccountScope.MODE_NONE)
                                applyAccountScope(AccountScope.SCOPE_LOCAL)
                                if (!isFinishing && !isDestroyed) showAuthScreen()
                            }
                        }
                    })
                    sBody.addView(gap(8))
                    sBody.addView(action("Annuler", surfaceWarm, strong) { dlg.dismiss() })
                }
            }
        )
        body.addView(securityGroup)

        body.addView(gap(14))
        body.addView(label("La déconnexion révoque l’accès en temps réel sur les appareils ciblés dès qu’ils sont en ligne.", 12f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), dp(12))
        })
    }

    private fun showSettings() {
        screen = "settings"; currentSession = null; currentSettingsCategory = ""; frame()
        root.addView(topBar("Paramètres", "Compte et préférences")); root.addView(separator())
        val (_, body) = scrollArea(18)
        body.addView(gap(4))

        val firebaseUser = NemesisAuthManager.currentUser()
        val displayName = StudioDesign.userName.ifBlank { firebaseUser?.displayName.orEmpty().ifBlank { "NEMESIS" } }
        val displaySub = firebaseUser?.email?.takeIf { it.isNotBlank() }
            ?: StudioDesign.userRole.ifBlank { "Compte cloud synchronisé" }
        val avatarInitial = displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: StudioDesign.profileInitial()

        // Clean Claude-style profile card with live Google avatar
        val profile = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16))
            background = touch(white, 18, line)
            isClickable = true; isFocusable = true
            contentDescription = "Modifier le profil"
            setOnClickListener { editPersonalization() }
        }
        profile.addView(
            ProfileAvatar.create(
                context = this,
                photoUrl = firebaseUser?.photoUrl?.toString(),
                fallbackInitial = avatarInitial,
                sizeDp = 52,
                radiusDp = 99,
                description = "Photo de profil de $displayName"
            ),
            LinearLayout.LayoutParams(dp(52), dp(52))
        )
        profile.addView(View(this), LinearLayout.LayoutParams(dp(14), 1))
        val pText = column().apply {
            addView(displayTitle(displayName, 22f))
            addView(gap(2))
            addView(label(displaySub, 12.5f, muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        }
        profile.addView(pText, LinearLayout.LayoutParams(0, -2, 1f))
        val localMode = isLocalModeActive()
        profile.addView(
            StudioDesign.badge(
                this,
                when {
                    firebaseUser != null -> "CLOUD"
                    localMode -> "LOCAL"
                    else -> "HORS LIGNE"
                },
                when {
                    firebaseUser != null -> success
                    localMode -> primary
                    else -> muted
                },
                when {
                    firebaseUser != null -> successTint
                    localMode -> pale
                    else -> surfaceWarm
                }
            )
        )
        body.addView(profile)
        body.addView(gap(20))

        val prefs = try { JSONObject(py.callAttr("get_preferences").toString()) } catch (_: Exception) { JSONObject() }
        val memoryCount = try { JSONArray(py.callAttr("list_memory").toString()).length() } catch (_: Exception) { 0 }
        val connCount = configuredConnectorCount()
        val env = try { volumeId() } catch (_: Exception) { "none" }
        val curEng = InferenceStore.engine(this)

        val accountSub = buildString {
            if (connectedDevicesCount > 0) append("$connectedDevicesCount appareil${if (connectedDevicesCount > 1) "s" else ""}")
            else append("Sessions")
            if (lastSyncSummary.isNotBlank()) { append(" · "); append(lastSyncSummary.substringAfterLast("· ").trim()) }
            else append(" · Synchronisation cloud")
        }
        val appearanceSub = (if (StudioDesign.isDark) "Mode sombre" else "Mode clair") +
            " · " + (if (StudioDesign.serifResponses) "Serif éditorial" else "Sans-serif")
        val aiSub = when {
            curEng == InferenceStore.TH -> "TokenHarbor · clés synchronisées"
            InferenceStore.isCustom(curEng) -> "${InferenceStore.activeModelLabel(this)} · cloud"
            curEng == InferenceStore.OFF -> "Aucun moteur actif"
            else -> "${InferenceStore.title(this)} · prêt"
        }
        val toolsSub = if (connCount > 0) "$connCount connecteur${if (connCount > 1) "s" else ""} · MCP · Skills · Automatisations"
            else "MCP, connecteurs, skills et automatisations"
        val memSub = (if (prefs.optBoolean("memory_enabled", true)) "Mémoire active" else "Mémoire en pause") +
            (if (memoryCount > 0) " · $memoryCount souvenir${if (memoryCount > 1) "s" else ""}" else "")
        val sysSub = (if (env != "none") envTitle(env).substringBefore(" ") else "Linux inactif") +
            " · Accessibilité · Artefacts"

        settingsSection(body, "CATÉGORIES") { g ->
            settingsRow(
                g, "shield", "Compte & sécurité", accountSub,
                badgeText = if (connectedDevicesCount > 0) "$connectedDevicesCount" else null,
                badgeActive = connectedDevicesCount > 0
            ) { showSettingsCategory("account") }
            settingsRow(g, if (StudioDesign.isDark) "moon" else "sun", "Apparence", appearanceSub, addDivider = true) { showSettingsCategory("appearance") }
            settingsRow(
                g, "cpu", "Intelligence artificielle", aiSub,
                badgeText = if (curEng != InferenceStore.OFF) "ACTIF" else null,
                badgeActive = curEng != InferenceStore.OFF,
                addDivider = true
            ) { showSettingsCategory("ai") }
            settingsRow(
                g, "plug", "Connecteurs & outils", toolsSub,
                badgeText = if (connCount > 0) "$connCount" else null,
                badgeActive = connCount > 0,
                addDivider = true
            ) { showSettingsCategory("tools") }
            settingsRow(
                g, "memory", "Mémoire & personnalisation", memSub,
                badgeText = if (memoryCount > 0) "$memoryCount" else null,
                badgeActive = memoryCount > 0,
                addDivider = true
            ) { showSettingsCategory("memory") }
            settingsRow(
                g, "terminal", "Environnement & système", sysSub,
                addDivider = true
            ) { showSettingsCategory("system") }
        }

        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "1.0.2" }
        body.addView(label("NEMESIS · v$version", 12f, muted).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(14))
        })
    }

    private fun showSettingsCategory(category: String) {
        currentSettingsCategory = category
        screen = "settings_cat"; currentSession = null; frame()

        val meta = when (category) {
            "account" -> Triple("Compte & sécurité", "Sessions, synchronisation cloud et déconnexion", "Gérez votre compte Google, vos appareils connectés et la sauvegarde de vos données.")
            "appearance" -> Triple("Apparence", "Thème et typographie", "Personnalisez l’ambiance visuelle et le confort de lecture de vos réponses.")
            "ai" -> Triple("Intelligence artificielle", "Moteurs d’inférence et clés API", "Choisissez votre moteur principal ; vos clés API de fournisseurs sont sauvegardées dans le cloud.")
            "tools" -> Triple("Connecteurs & outils", "MCP, compétences et tâches planifiées", "Reliez vos services externes et pilotez les automatisations de NEMESIS.")
            "memory" -> Triple("Mémoire & personnalisation", "Profil et préférences", "Définissez votre style de réponse et contrôlez ce que NEMESIS retient entre vos discussions.")
            else -> Triple("Environnement & système", "Linux, Android et artefacts", "Configurez vos environnements d’exécution, l’accessibilité et vos artefacts.")
        }

        root.addView(topBar(meta.first, meta.second)); root.addView(separator())
        val (_, body) = scrollArea(18)
        body.addView(gap(6))
        body.addView(label(meta.third, 13.5f, muted))
        body.addView(gap(16))

        when (category) {
            "account" -> {
                val firebaseUser = NemesisAuthManager.currentUser()
                val localMode = firebaseUser == null && AccountScope.isLocalMode(this)
                if (localMode) {
                    settingsSection(body, "MODE LOCAL") { g ->
                        val acctTitle = StudioDesign.userName.ifBlank { "Utilisateur Local" }
                        settingsRow(
                            g, "phone", acctTitle,
                            "Données enregistrées uniquement sur cet appareil, isolées de tout compte Google.",
                            badgeText = "LOCAL",
                            badgeActive = true
                        )
                    }
                    settingsSection(body, "PASSER AU CLOUD") { g ->
                        settingsRow(
                            g, "shield", "Se connecter avec Google",
                            "Ouvrir un espace Google séparé avec synchronisation multi-appareils"
                        ) {
                            performSignOut(revokeRemoteDevice = false)
                        }
                    }
                    settingsSection(body, "SESSION") { g ->
                        settingsRow(
                            g, "left", "Revenir à l’écran de connexion",
                            "Changer de mode ou de compte sans perdre vos données locales"
                        ) {
                            performSignOut(revokeRemoteDevice = false)
                        }
                    }
                } else {
                    val syncSub = lastSyncSummary.ifBlank { if (syncBusy) "Synchronisation en cours…" else "Discussions, projets, mémoire et clés API synchronisés" }
                    settingsSection(body, "COMPTE GOOGLE") { g ->
                        val acctTitle = firebaseUser?.displayName?.takeIf { it.isNotBlank() } ?: StudioDesign.userName.ifBlank { "Compte Google" }
                        val acctSub = firebaseUser?.email.orEmpty().ifBlank { "Compte synchronisé" }
                        settingsRow(
                            g, "shield", acctTitle, acctSub,
                            badgeText = if (firebaseUser != null) "ACTIF" else "HORS LIGNE",
                            badgeActive = firebaseUser != null
                        )
                        settingsRow(
                            g, "layers", "Appareils connectés",
                            if (connectedDevicesCount > 0) "$connectedDevicesCount appareil${if (connectedDevicesCount > 1) "s" else ""} actif${if (connectedDevicesCount > 1) "s" else ""} · gérer ou déconnecter"
                            else "Voir les sessions liées à votre compte Google",
                            badgeText = if (connectedDevicesCount > 0) "$connectedDevicesCount" else null,
                            badgeActive = connectedDevicesCount > 0,
                            addDivider = true
                        ) {
                            devicesLoading = true
                            showConnectedDevices()
                            authScope.launch {
                                val r = withContext(Dispatchers.IO) { cloudRepo.fetchDevices() }
                                devicesLoading = false
                                r.onSuccess {
                                    connectedDevices = it
                                    connectedDevicesCount = it.count { d -> d.status == "active" }
                                }
                                if (!isFinishing && !isDestroyed && screen == "devices") showConnectedDevices()
                            }
                        }
                    }
                    settingsSection(body, "SYNCHRONISATION CLOUD") { g ->
                        settingsRow(g, "upload", "Synchroniser maintenant", syncSub) {
                            syncBackupAllToCloud()
                        }
                        settingsRow(g, "download", "Restaurer depuis le cloud", "Récupérer discussions, projets, mémoire et clés API", addDivider = true) {
                            syncRestoreFromCloud(silent = false)
                        }
                    }
                    settingsSection(body, "SESSION") { g ->
                        settingsRow(g, "alert", "Se déconnecter", "Fermer cette session et revenir à l’écran de connexion") {
                            performSignOut(revokeRemoteDevice = true)
                        }
                    }
                }
            }
            "appearance" -> {
                settingsSection(body, "THÈME & LECTURE") { g ->
                    val modeText = when (StudioDesign.themeMode) {
                        "dark" -> "Sombre (bleu nuit)"
                        "system" -> "Automatique (système)"
                        else -> "Clair (bleu ciel)"
                    }
                    settingsRow(g, if (StudioDesign.isDark) "moon" else "sun", "Apparence", modeText) {
                        sheet("Choisir le thème", "Adaptez NEMESIS à votre environnement.") { sb, sd ->
                            listOf("light" to "Clair (bleu ciel)", "dark" to "Sombre (bleu nuit)", "system" to "Suivre le système").forEach { (key, lbl) ->
                                sb.addView(action(if (StudioDesign.themeMode == key) "✓  $lbl" else lbl, if (StudioDesign.themeMode == key) pale else white, if (StudioDesign.themeMode == key) primary else strong) {
                                    StudioDesign.setThemeMode(this@MainActivity, key)
                                    syncProfileToCloud()
                                    sd.dismiss()
                                    applyThemeAndRebuild { showSettingsCategory("appearance") }
                                }.apply { if (StudioDesign.themeMode != key) background = touch(white, 13, line) })
                                sb.addView(gap(8))
                            }
                        }
                    }
                    val serifSwitch = Switch(this).apply {
                        isChecked = StudioDesign.serifResponses; contentDescription = "Police serif pour les réponses"
                        setOnCheckedChangeListener { _, checked ->
                            StudioDesign.setSerifResponses(this@MainActivity, checked)
                            syncProfileToCloud()
                            toast(if (checked) "Police éditoriale serif activée" else "Police sans-serif activée")
                            showSettingsCategory("appearance")
                        }
                    }
                    settingsRow(g, "book", "Police des réponses", if (StudioDesign.serifResponses) "Newsreader Serif (éditorial)" else "Inter Sans-serif", addDivider = true, trailing = serifSwitch)
                }
            }
            "ai" -> {
                val curEng = InferenceStore.engine(this)
                val engineSubtitle = when {
                    curEng == InferenceStore.TH && InferenceStore.keySource(this) == InferenceStore.KEY_ENV ->
                        "TokenHarbor · " + InferenceStore.selected(this).ifBlank { "chargement…" } + " · secret AI Studio actif"
                    curEng == InferenceStore.TH -> "TokenHarbor · " + InferenceStore.selected(this).ifBlank { "à choisir" } + " · clés synchronisées"
                    InferenceStore.isCustom(curEng) -> "${InferenceStore.activeModelLabel(this)} · clés synchronisées"
                    InferenceStore.hasBundledKey() -> "${InferenceStore.title(this)} · secret TokenHarbor prêt"
                    else -> "${InferenceStore.title(this)} · clés API restaurées automatiquement"
                }
                settingsSection(body, "MOTEURS") { g ->
                    settingsRow(
                        g, "cpu", "Moteur d’inférence", engineSubtitle,
                        badgeText = if (curEng != InferenceStore.OFF) "ACTIF" else "INACTIF",
                        badgeActive = curEng != InferenceStore.OFF
                    ) {
                        startActivityForResult(Intent(this, InferenceActivity::class.java), 619)
                    }
                    settingsRow(g, "refresh", "Redémarrer le moteur DOM", "Conserve cookies et discussions sans renvoyer de message", addDivider = true) {
                        restartDomEngine()
                    }
                }
            }
            "tools" -> {
                val connCount = configuredConnectorCount()
                settingsSection(body, "INTÉGRATIONS") { g ->
                    settingsRow(
                        g, "plug", "Connecteurs & MCP",
                        "Google Workspace, GitHub, Notion, Slack et serveurs MCP",
                        badgeText = if (connCount > 0) "$connCount" else null,
                        badgeActive = connCount > 0
                    ) { showConnectors() }
                    settingsRow(g, "layers", "Serveurs MCP configurés", "Ajouter, tester ou supprimer vos connexions distantes", addDivider = true) { showMcpServers() }
                }
                settingsSection(body, "AUTOMATISATION & COMPÉTENCES") { g ->
                    settingsRow(g, "book", "Skills disponibles", "Compétences chargées par Agent et Code") { showSkills() }
                    settingsRow(g, "clock", "Automatisations", "Gérer vos tâches planifiées", addDivider = true) { showAutomations() }
                }
            }
            "memory" -> {
                val prefs = try { JSONObject(py.callAttr("get_preferences").toString()) } catch (_: Exception) { JSONObject() }
                val memoryCount = try { JSONArray(py.callAttr("list_memory").toString()).length() } catch (_: Exception) { 0 }
                val customPreview = prefs.optString("custom_instructions").trim().take(60)
                val profileSummary = buildString {
                    if (StudioDesign.userName.isNotBlank()) append(StudioDesign.userName)
                    if (StudioDesign.userRole.isNotBlank()) { if (isNotEmpty()) append(" · "); append(StudioDesign.userRole) }
                    if (isEmpty() && customPreview.isNotBlank()) append(customPreview)
                    if (isNotEmpty()) { append(" · "); append(StudioDesign.styleLabel()) }
                }.ifBlank { "Nom, profil, style de réponse et accueil personnalisé" }
                settingsSection(body, "PROFIL") { g ->
                    settingsRow(g, "edit", "Personnalisation & profil", profileSummary) { editPersonalization() }
                }
                settingsSection(body, "MÉMOIRE") { g ->
                    val memSwitch = Switch(this).apply {
                        isChecked = prefs.optBoolean("memory_enabled", true); contentDescription = "Utiliser la mémoire"
                        setOnCheckedChangeListener { _, checked ->
                            try { py.callAttr("save_preferences", prefs.optString("custom_instructions"), checked) } catch (_: Exception) {}
                            syncProfileToCloud()
                        }
                    }
                    settingsRow(g, "memory", "Mémoire automatique", "Mémoriser vos préférences entre les discussions", trailing = memSwitch)
                    settingsRow(
                        g, "spark", "Gérer les souvenirs", "Modifier ou supprimer ce que NEMESIS retient",
                        badgeText = if (memoryCount > 0) "$memoryCount" else null,
                        badgeActive = memoryCount > 0,
                        addDivider = true
                    ) { showMemory() }
                }
            }
            else -> {
                val env = try { volumeId() } catch (_: Exception) { "none" }
                val accessibility = AndroidComputerBridge.accessibilityEnabled()
                settingsSection(body, "EXÉCUTION") { g ->
                    settingsRow(
                        g, "terminal", "Environnements Linux", "Alpine, Debian ou serveur SSH distant",
                        badgeText = if (env != "none") envTitle(env).substringBefore(" ") else "Inactif",
                        badgeActive = env != "none"
                    ) { showExecutionEnvironments() }
                    settingsRow(
                        g, "shield", "Contrôle des applications Android", "Service d’accessibilité facultatif pour les gestes",
                        badgeText = if (accessibility) "ACTIF" else "INACTIF",
                        badgeActive = accessibility,
                        addDivider = true
                    ) { AndroidComputerBridge.openAccessibilitySettings() }
                }
                settingsSection(body, "BIBLIOTHÈQUE") { g ->
                    settingsRow(
                        g, "layers", "Artefacts & fichiers",
                        "Les gros fichiers binaires (> 1 Mo) restent locaux sans Firebase Storage"
                    ) { showFiles() }
                }
            }
        }
    }
    private fun executionState() = JSONObject(py.callAttr("environment_status").toString())
    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "—"
        val mb = bytes / 1_000_000.0
        return if (mb < 1000) String.format(java.util.Locale.getDefault(), "%.0f Mo", mb)
        else String.format(java.util.Locale.getDefault(), "%.1f Go", mb / 1000.0)
    }
    private fun showExecutionEnvironments() {
        val state = try { executionState() } catch (e: Exception) { toast("État indisponible : ${e.message}"); return }
        val items = state.optJSONArray("items") ?: JSONArray()
        val active = state.optString("active", "")
        sheet("Environnements", if(File(filesDir,".shell-vm-private").isFile && active=="alpine") "Agent et Code utilisent Bash dans leur VM Alpine (root de l’invité). Les fichiers du workspace sont synchronisés. La console manuelle utilise aussi la VM ; hors discussion elle a son propre volume Terminal." else "Les commandes utilisent le Linux ou le compte SSH sélectionné. Les distributions s’installent uniquement sur demande.") { body, dialog ->
            body.addView(gap(8))
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val id = item.optString("id")
                val supported = item.optBoolean("supported", true)
                val installed = item.optBoolean("installed")
                val selected = active == id
                val card = column().apply {
                    setPadding(dp(15),dp(13),dp(15),dp(13))
                    background = shape(if (selected) pale else white,18,if (selected) primary else line)
                }
                val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                head.addView(label(item.optString("label"),17f,strong,true), LinearLayout.LayoutParams(0,-2,1f))
                if (selected) head.addView(label("ACTIF",10f,primary,true).apply { setPadding(dp(9),dp(5),dp(9),dp(5)); background=shape(white,12,primary) })
                card.addView(head); card.addView(gap(4))
                val caption = when (id) {
                    "alpine" -> "Léger et rapide · Alpine Linux ${item.optString("version")}"
                    "debian" -> "Stable et robuste · Debian ${item.optString("version")}"
                    else -> if (installed) "${item.optString("user")}@${item.optString("host")} · shell Linux distant" else "Connectez un serveur Linux distant via SSH."
                }
                card.addView(label(caption,12.5f,muted))
                if (id != "ssh") {
                    val estimate = "Téléchargement ≈ ${formatBytes(item.optLong("download_bytes"))}  ·  installé ≈ ${formatBytes(item.optLong("installed_bytes"))}"
                    card.addView(gap(5)); card.addView(label(estimate,11.5f,muted))
                    val ready=item.optBoolean("toolchain_ready")
                    card.addView(label(if(ready) "Git · Python/pip · Node.js/npm · SSH · outils Unix prêts" else "Inclut Git, Python/pip, Node.js/npm, SSH et outils Unix",11.5f,if(ready) primary else muted))
                }
                if (!supported) {
                    card.addView(gap(8)); card.addView(label(item.optString("error","Non disponible sur cet appareil"),12f,danger))
                } else {
                    card.addView(gap(10))
                    val row = LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
                    if (id == "ssh" && !installed) {
                        row.addView(action("Configurer SSH",pale,primary) { dialog.dismiss(); sshSettings() }, LinearLayout.LayoutParams(-2,dp(44)))
                    } else {
                        val toggleText = if (selected) "Désactiver" else if (installed) "Activer" else "Activer après installation"
                        row.addView(action(toggleText,if(selected) Color.TRANSPARENT else primary,if(selected) danger else white) {
                            if (!installed) { toast("Installez ou configurez cet environnement d’abord."); return@action }
                            val result=JSONObject(py.callAttr("environment_set",if(selected) "" else id).toString())
                            if(result.optBoolean("success")) { dialog.dismiss(); if(screen=="files")showFiles(); showExecutionEnvironments() } else toast(result.optString("error","Sélection impossible"))
                        }, LinearLayout.LayoutParams(0,dp(44),1f))
                        if (installed) {
                            row.addView(View(this),LinearLayout.LayoutParams(dp(8),1))
                            row.addView(action("Terminal",pale,primary) { dialog.dismiss(); showExecutionTerminal(id) },LinearLayout.LayoutParams(0,dp(44),1f))
                        } else {
                            row.addView(View(this),LinearLayout.LayoutParams(dp(8),1))
                            lateinit var installButton:TextView
                            installButton = action("Installer",primary,StudioDesign.onClay) { installExecutionEnvironment(id,dialog,installButton) }
                            row.addView(installButton,LinearLayout.LayoutParams(0,dp(44),1f))
                        }
                    }
                    card.addView(row)
                    if (id != "ssh") {
                        card.addView(gap(5))
                        card.addView(action("Journal d'installation",Color.TRANSPARENT,muted) { showProotInstallLog(id) },LinearLayout.LayoutParams(-1,dp(40)))
                    }
                    if (installed && id == "ssh") {
                        card.addView(gap(6))
                        card.addView(action("Configurer SSH / SFTP",pale,primary) { dialog.dismiss(); sshSettings() },LinearLayout.LayoutParams(-1,dp(44)))
                    }
                    if (installed && id != "ssh" && !item.optBoolean("toolchain_ready")) {
                        card.addView(gap(5))
                        lateinit var toolButton:TextView
                        toolButton=action("Installer Git, Python, Node.js…",pale,primary) { installExecutionEnvironment(id,dialog,toolButton) }
                        card.addView(toolButton,LinearLayout.LayoutParams(-1,dp(44)))
                    }
                    if (installed && id != "ssh") {
                        card.addView(gap(5))
                        card.addView(action("Supprimer la distribution",Color.TRANSPARENT,danger) {
                            sheet("Supprimer ${item.optString("label")} ?", "Seuls les fichiers privés de cette distribution seront supprimés. Les autres environnements et vos fichiers restent intacts.") { confirm, ask ->
                                confirm.addView(action("Supprimer",Color.TRANSPARENT,danger) {
                                    Thread {
                                        val result=try { JSONObject(py.callAttr("environment_remove",id).toString()) } catch(e:Exception) { JSONObject().put("success",false).put("error",e.message) }
                                        runOnUiThread { if(!isFinishing && !isDestroyed) { ask.dismiss(); dialog.dismiss(); if(result.optBoolean("success")) showExecutionEnvironments() else toast(result.optString("error","Suppression impossible")) } }
                                    }.start()
                                }); confirm.addView(gap(6)); confirm.addView(action("Annuler",Color.TRANSPARENT,muted) { ask.dismiss() })
                            }
                        })
                    }
                }
                body.addView(card); body.addView(gap(10))
            }
            body.addView(label("Les tailles sont indicatives; l’espace utilisé exact s’affiche après installation. Les rootfs ne sont pas intégrés à l’APK.",11f,muted))
        }
    }
    private fun installExecutionEnvironment(id:String,parent:Dialog,button:TextView) {
        button.isEnabled=false;button.text="Installation…"
        val progress=android.app.ProgressDialog(this).apply{
            setTitle(if(id=="debian")"Installation de Debian" else "Installation d’Alpine")
            setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL);max=1000;progress=0;setIndeterminate(true);setCancelable(false)
            setMessage("Préparation de l’environnement…");show()
        }
        val handler=android.os.Handler(android.os.Looper.getMainLooper());var finished=false
        val poll=object:Runnable{override fun run(){
            if(finished||isFinishing||isDestroyed)return
            val state=try{JSONObject(py.callAttr("environment_install_progress",id).toString())}catch(_:Exception){JSONObject()}
            val phase=state.optString("phase","starting");val percent=state.optInt("percent",0).coerceIn(0,100)
            val phaseText=when(phase){"download"->"Téléchargement du rootfs";"verify"->"Vérification de l’archive";"extract"->"Extraction du système";"packages"->"Installation des outils et configuration de nemesis";"finalize"->"Vérifications finales";else->"Préparation de l’environnement"}
            val detail=state.optString("detail","")
            progress.setMessage(if(detail.isBlank())phaseText else "$phaseText\n$detail")
            progress.isIndeterminate=phase=="packages"||phase=="starting"
            progress.progress=percent*10
            handler.postDelayed(this,600)
        }}
        handler.post(poll)
        Thread{
            val result=try{JSONObject(py.callAttr("environment_install",id).toString())}catch(e:Throwable){JSONObject().put("success",false).put("error",e.stackTraceToString())}
            runOnUiThread{
                finished=true;handler.removeCallbacks(poll);if(progress.isShowing)progress.dismiss()
                if(isFinishing||isDestroyed)return@runOnUiThread
                if(result.optBoolean("success")&&result.optBoolean("installed")){
                    parent.dismiss();toast("${result.optString("label",id)} installé · ${formatBytes(result.optLong("actual_installed_bytes"))}");showExecutionEnvironments()
                }else{
                    button.isEnabled=true;button.text="Réessayer"
                    val diagnostic=result.optString("error","Échec sans détail transmis par l’environnement Python.")
                    android.app.AlertDialog.Builder(this).setTitle("Installation échouée — $id")
                        .setMessage(diagnostic).setPositiveButton("Fermer",null)
                        .setNeutralButton("Copier le diagnostic"){_,_->
                            val clipboard=getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Diagnostic installation $id",diagnostic));toast("Diagnostic copié")
                        }.show()
                }
            }
        }.start()
    }
    /**
     * Journal d'installation PRoot : sortie complète de l'étape qui a échoué,
     * diagnostics du moteur (PRoot) et test des primitives. Lecture seule.
     */
    private fun showProotInstallLog(id:String) {
        Thread {
            val payload=try { JSONObject(py.callAttr("environment_install_log",id).toString()) } catch(e:Exception){ JSONObject().put("log",e.message) }
            runOnUiThread {
                if(isFinishing||isDestroyed) return@runOnUiThread
                val text=payload.optString("log","")
                sheet("Journal d'installation · $id",payload.optString("path","")) { body, dialog ->
                    body.addView(label(if(text.isBlank())"Aucun journal d'installation pour cette distribution." else text,10f,muted).apply{
                        setTextIsSelectable(true)
                        setPadding(dp(4),dp(4),dp(4),dp(4))
                    })
                }
            }
        }.start()
    }

    /** Separate origin per thread. No bridge, cookies forwarded, redirects to third parties, or network fallback. */
    fun showGuestPreview(sid:String){
        if((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)==0 || currentSession!=sid || !File(filesDir,".shell-vm-private").isFile)return
        val host="p-$sid.nemesis.invalid";val origin="https://$host/"
        sheet("Aperçu Web · Code","Serveur du projet dans la VM Alpine · aucun port public"){body,dialog->
            val web=WebView(this);web.contentDescription="Aperçu du serveur du projet";web.settings.apply{javaScriptEnabled=true;allowFileAccess=false;allowContentAccess=false;domStorageEnabled=false;blockNetworkLoads=true;setSupportMultipleWindows(false);javaScriptCanOpenWindowsAutomatically=false;cacheMode=android.webkit.WebSettings.LOAD_NO_CACHE}
            web.webViewClient=object:WebViewClient(){
                fun local(u:android.net.Uri)=u.scheme=="https" && u.host==host && u.port==-1 && u.userInfo==null
                fun denied()=android.webkit.WebResourceResponse("text/plain","UTF-8",403,"Forbidden",mapOf("Cache-Control" to "no-store"),java.io.ByteArrayInputStream(ByteArray(0)))
                override fun shouldOverrideUrlLoading(v:WebView?,req:android.webkit.WebResourceRequest)=!local(req.url)
                override fun shouldInterceptRequest(v:WebView?,req:android.webkit.WebResourceRequest):android.webkit.WebResourceResponse{
                    if(req.method!="GET" || !local(req.url))return denied()
                    return try{val path=req.url.encodedPath.orEmpty().ifBlank{"/"}+req.url.encodedQuery?.let{"?$it"}.orEmpty();val r=JSONObject(py.callAttr("guest_preview_fetch",sid,path).toString());val status=r.optInt("status")
                        if(!r.optBoolean("success") || (status !in 200..299 && status !in 400..599))denied() else {
                            val mime=r.optString("mime").takeIf{it.matches(Regex("[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+"))}?:"application/octet-stream";val bytes=android.util.Base64.decode(r.getString("data"),android.util.Base64.DEFAULT)
                            android.webkit.WebResourceResponse(mime,if(mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json"))"UTF-8" else null,status,"Guest",mapOf("Cache-Control" to "no-store","X-Content-Type-Options" to "nosniff","Content-Security-Policy" to "default-src 'self' data:; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; connect-src 'self'; frame-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'"),java.io.ByteArrayInputStream(bytes))}
                    }catch(_:Exception){denied()}
                }
            }
            body.addView(web,LinearLayout.LayoutParams(-1,dp(510)));web.loadUrl(origin);dialog.setOnDismissListener{web.stopLoading();web.destroy()}
        }
    }

    fun showWebPreview(url:String) {
        if (!url.matches(Regex("^http://(127\\.0\\.0\\.1|localhost):[0-9]{1,5}(/.*)?$"))) { toast("URL d’aperçu locale refusée."); return }
        openSandboxPreview(currentSession, url)
    }

    private fun showGuestConsole(env:String,scope:String?){
        sheet("Console Bash · Alpine",if(scope==null) "Volume Terminal de la VM. Chaque exécution démarre dans /workspace. Scripts multilignes, sans PTY interactif." else "Même volume et même VM que cette discussion. Chaque exécution démarre dans /workspace. Scripts multilignes, sans PTY interactif."){body,dialog->
            val input=formField("Commande ou script Bash",multiline=true).apply{typeface=Typeface.MONOSPACE;contentDescription="Commande Bash de la VM"};body.addView(input);body.addView(gap(6))
            val result=label("",13f,strong).apply{typeface=Typeface.MONOSPACE;setTextIsSelectable(true)};lateinit var run:View
            run=action("Exécuter",primary,StudioDesign.onClay){val cmd=input.text.toString();if(cmd.isNotBlank() && run.isEnabled){run.isEnabled=false;result.text="Exécution dans la VM…";Thread{
                val text=try{val r=JSONObject(py.callAttr("demo_console_run",env,scope.orEmpty(),cmd).toString());listOfNotNull(r.optString("output").take(16000).trimEnd().takeIf{it.isNotEmpty()},r.optString("error").takeIf{it.isNotBlank()},if(r.has("exit_code")) "Code de sortie : ${r.optInt("exit_code")}" else null).joinToString("\n")}catch(_:Exception){"Résultat non confirmé. Commande non rejouée."}
                runOnUiThread{if(dialog.isShowing && !isDestroyed){result.text=text;run.isEnabled=true}}
            }.start()}};body.addView(run);body.addView(gap(9));body.addView(result)
        }
    }

    private fun showExecutionTerminal(id:String,scope:String?=currentSession) {
        if((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0 && File(filesDir,".harbor-public-preview").isFile){if(id=="alpine" && File(filesDir,".shell-vm-private").isFile)showGuestConsole(id,scope) else toast("Aucune VM configurée pour ce choix sur la démo.");return}
        val terminalScope=scope.orEmpty()
        val title = when(id) { "debian" -> "Terminal · Debian"; "ssh" -> "Terminal · SSH"; else -> "Terminal · Alpine" }
        sheet(title,"Session shell persistante avec PTY : commandes interactives, ANSI, historique et signaux clavier.") { body, dialog ->
            val status=label("Chargement du terminal…",11f,muted)
            body.addView(status); body.addView(gap(6))
            val web=android.webkit.WebView(this).apply {
                setBackgroundColor(Color.rgb(11,17,24)); isFocusable=true; isFocusableInTouchMode=true
                settings.javaScriptEnabled=true
                settings.domStorageEnabled=false
                settings.allowFileAccess=true
                settings.allowContentAccess=false
                settings.javaScriptCanOpenWindowsAutomatically=false
                settings.setSupportZoom(false)
            }
            val sessionId=java.util.concurrent.atomic.AtomicReference<String?>(null)
            val startRequested=java.util.concurrent.atomic.AtomicBoolean(false)
            val closed=java.util.concurrent.atomic.AtomicBoolean(false)
            val reportedClosed=java.util.concurrent.atomic.AtomicBoolean(false)
            val executor=java.util.concurrent.ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy=true }
            fun showStatus(message:String) {
                runOnUiThread {
                    if(!isFinishing && !isDestroyed && dialog.isShowing) {
                        status.text=message
                        web.evaluateJavascript("window.nemesisStatus(${JSONObject.quote(message)})",null)
                    }
                }
            }
            web.webChromeClient=object : android.webkit.WebChromeClient() {
                override fun onConsoleMessage(message:android.webkit.ConsoleMessage):Boolean {
                    if(message.messageLevel()==android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                        android.util.Log.e("NemesisTerminal", "WebView JS ${message.message()} (${message.sourceId()}:${message.lineNumber()})")
                        if(!startRequested.get() && !closed.get()) showStatus("Erreur du terminal web : ${message.message().take(140)}")
                    }
                    return true
                }
            }
            web.webViewClient=object : android.webkit.WebViewClient() {
                override fun onPageFinished(view:android.webkit.WebView?, url:String?) {
                    android.util.Log.i("NemesisTerminal", "Page chargée ${url ?: ""}")
                }
                override fun onReceivedError(view:android.webkit.WebView?, request:android.webkit.WebResourceRequest?, error:android.webkit.WebResourceError?) {
                    if(request?.isForMainFrame==true && !closed.get()) {
                        android.util.Log.e("NemesisTerminal", "Chargement échoué ${error?.description ?: "erreur WebView"}")
                        showStatus("Chargement du terminal impossible : ${error?.description ?: "erreur WebView"}")
                    }
                }
            }
            web.postDelayed({
                if(!closed.get() && !startRequested.get() && status.text.toString()=="Chargement du terminal…")
                    showStatus("Le terminal web ne répond pas. Fermez puis rouvrez le terminal.")
            },10_000)
            web.addJavascriptInterface(object {
                @android.webkit.JavascriptInterface fun ready(columns:Int, rows:Int) {
                    if(closed.get() || !startRequested.compareAndSet(false,true)) return
                    android.util.Log.i("NemesisTerminal", "xterm prêt ${columns}x${rows}; ouverture du PTY")
                    showStatus("Préparation du shell…")
                    web.postDelayed({ if(!closed.get() && sessionId.get()==null) showStatus("Le shell met plus de temps à démarrer…") },8_000)
                    executor.execute {
                        try {
                            val result=JSONObject(py.callAttr("environment_terminal_start",id,columns,rows,terminalScope).toString())
                            if(!result.optBoolean("success")) throw IllegalStateException(result.optString("error","Terminal indisponible"))
                            val sid=result.optString("session_id")
                            if(sid.isBlank()) throw IllegalStateException("Identifiant de session terminal manquant")
                            sessionId.set(sid)
                            if(closed.get()) {
                                py.callAttr("environment_terminal_close",sid,id); sessionId.set(null); return@execute
                            }
                            val environment=if(id=="ssh") "SSH distant" else "${result.optString("distro",id).replaceFirstChar { it.uppercase() }} ${result.optString("version")}".trim()
                            android.util.Log.i("NemesisTerminal", "PTY démarré · $environment")
                            showStatus("Connecté · $environment · PTY actif")
                            executor.scheduleWithFixedDelay({
                                if(closed.get()) return@scheduleWithFixedDelay
                                val active=sessionId.get() ?: return@scheduleWithFixedDelay
                                try {
                                    val update=JSONObject(py.callAttr("environment_terminal_read",active,id).toString())
                                    val output=update.optString("output_b64","")
                                    if(output.isNotEmpty()) web.post { if(!closed.get()) web.evaluateJavascript("window.nemesisWriteB64(${JSONObject.quote(output)})",null) }
                                    if(update.optBoolean("closed") && reportedClosed.compareAndSet(false,true)) showStatus("Session shell fermée")
                                    else if(!update.optBoolean("success") && !reportedClosed.get()) showStatus(update.optString("error","Lecture du terminal interrompue"))
                                } catch(e:Exception) { if(reportedClosed.compareAndSet(false,true)) showStatus("Session shell interrompue") }
                            },0,40,java.util.concurrent.TimeUnit.MILLISECONDS)
                            web.postDelayed({
                                if(!closed.get()) {
                                    web.requestFocus()
                                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(web,InputMethodManager.SHOW_IMPLICIT)
                                }
                            },350)
                        } catch(e:Exception) {
                            startRequested.set(false)
                            showStatus("Échec : ${e.message ?: "terminal indisponible"}")
                        }
                    }
                }
                @android.webkit.JavascriptInterface fun sendInput(encoded:String) {
                    if(closed.get() || encoded.isEmpty()) return
                    try { executor.execute {
                        val sid=sessionId.get() ?: return@execute
                        val result=JSONObject(py.callAttr("environment_terminal_write",sid,encoded,id).toString())
                        if(!result.optBoolean("success")) showStatus(result.optString("error","Entrée terminal impossible"))
                    } } catch(_:Exception) {}
                }
                @android.webkit.JavascriptInterface fun resize(columns:Int,rows:Int) {
                    if(closed.get()) return
                    try { executor.execute {
                        val sid=sessionId.get() ?: return@execute
                        py.callAttr("environment_terminal_resize",sid,columns,rows,id)
                    } } catch(_:Exception) {}
                }
            },"Nemesis")
            body.addView(web,LinearLayout.LayoutParams(-1,dp(470)))
            dialog.setOnDismissListener {
                closed.set(true)
                try {
                    executor.execute {
                        val sid=sessionId.getAndSet(null)
                        if(sid!=null) try { py.callAttr("environment_terminal_close",sid,id) } catch(_:Exception) {}
                        executor.shutdown()
                    }
                } catch(_:Exception) { executor.shutdownNow() }
            }
            web.loadUrl("file:///android_asset/terminal/index.html")
        }
    }

    private fun restartDomEngine() {
        val detail = com.nemap.android.core.DomHealth.summary()
        sheet("Redémarrer le moteur DOM ?", "Le navigateur intégré sera reconstruit. Les données, cookies et discussions sont conservés ; aucun message ne sera renvoyé automatiquement. État : $detail") { body, dialog ->
            body.addView(action("Redémarrer", primary, StudioDesign.onClay) {
                if (InferenceStore.engine(this) != InferenceStore.NEM || busy) { toast("Disponible avec NemApi, hors envoi."); return@action }
                if (com.nemap.android.EmbeddedRuntime.enabled) com.nemap.android.EmbeddedRuntime.restartDom()
                else AgentRuntimeBootstrap.prepareSelectedProvider(applicationContext)
                dialog.dismiss(); toast("Moteur DOM redémarré")
            }); body.addView(gap(8))
            body.addView(action("Annuler", Color.TRANSPARENT, muted) { dialog.dismiss() })
        }
    }
    private fun settingCard(title: String, description: String, click: () -> Unit): View = column().apply {
        setPadding(dp(16), dp(14), dp(16), dp(14)); background = touch(white, 16, line); isClickable = true; isFocusable = true
        addView(label(title, 14.5f, strong, true)); addView(gap(4)); addView(label(description, 12.5f, muted)); setOnClickListener { click() }
    }
    private fun showModelPickerSheet() {
        val currentEngine = InferenceStore.engine(this)
        val hasKey = InferenceStore.hasKey(this)
        sheet("Moteur & modèle", "Choisissez votre moteur et le modèle actif directement depuis la discussion.") { body, dialog ->
            // Quick engine switch row
            val switchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun engineCard(id: String, name: String, sub: String, logoKey: String, onTap: () -> Unit): View {
                val active = currentEngine == id
                return LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    background = touch(if (active) pale else white, 14, if (active) primary else line)
                    isClickable = true; isFocusable = true
                    addView(ConnectorLogo(this@MainActivity, logoKey), LinearLayout.LayoutParams(dp(30), dp(30)))
                    addView(View(this@MainActivity), LinearLayout.LayoutParams(dp(8), 1))
                    addView(column().apply {
                        addView(label(name, 13.5f, if (active) primary else strong, true).apply { maxLines = 1 })
                        addView(label(sub, 11f, muted).apply { maxLines = 1 })
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    setOnClickListener { onTap() }
                }
            }
            val modelHost = column()
            val statusLine = label("", 12f, muted).apply { setPadding(dp(2), 0, 0, dp(6)) }
            val searchField = formField("Rechercher un modèle TokenHarbor…")
            var loadingCatalog = false
            var filterMode = "all"

            fun populateModels(query: String = "") {
                modelHost.removeAllViews()
                val arr = InferenceStore.models(this)
                val selectedId = InferenceStore.selected(this)
                val all = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                if (all.isEmpty()) {
                    statusLine.text = when {
                        loadingCatalog -> "Chargement des modèles TokenHarbor…"
                        !hasKey -> "Clé TOKEN_HABOR manquante. Configurez-la dans les paramètres."
                        else -> "Aucun modèle en cache. Appuyez sur Actualiser."
                    }
                    return
                }
                val filtered = all
                    .filter { filterMode != "free" || it.optString("id").endsWith(":free", ignoreCase = true) }
                    .filter { it.optString("id").contains(query, ignoreCase = true) }
                    .sortedByDescending { it.optString("id").endsWith(":free", ignoreCase = true) }
                val freeCount = all.count { it.optString("id").endsWith(":free", ignoreCase = true) }
                statusLine.text = "${all.size} modèles · $freeCount gratuits (:free) en tête"
                for (item in filtered.take(80)) {
                    val mid = item.optString("id")
                    val isSelected = currentEngine == InferenceStore.TH && mid == selectedId
                    val isFree = mid.endsWith(":free", ignoreCase = true)
                    val ctx = item.optInt("context")
                    val row = LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        minimumHeight = dp(48)
                        background = touch(if (isSelected) pale else surfaceWarm, 13, if (isSelected) primary else line)
                        isClickable = true; isFocusable = true
                        setOnClickListener {
                            InferenceStore.choose(this@MainActivity, mid)
                            if (InferenceStore.select(this@MainActivity, InferenceStore.TH)) {
                                dialog.dismiss()
                                toast("Modèle actif : ${InferenceStore.shortModelName(mid)}")
                                refreshCurrentScreen()
                            } else {
                                toast("Sélection impossible pour ce modèle.")
                            }
                        }
                    }
                    val texts = column().apply {
                        addView(label(InferenceStore.shortModelName(mid), 13.5f, if (isSelected) primary else strong, true).apply {
                            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        val subText = if (ctx > 0) "$mid · ${ctx / 1000}k ctx" else mid
                        addView(label(subText, 11f, muted).apply {
                            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                        })
                    }
                    row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                    if (isFree) {
                        row.addView(StudioDesign.badge(this, "FREE", StudioDesign.success, StudioDesign.successTint).apply {
                            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }
                        })
                    }
                    if (isSelected) {
                        row.addView(icon("check", primary), LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(8) })
                    }
                    modelHost.addView(row)
                    modelHost.addView(gap(6))
                }
            }

            fun loadCatalog(autoActivate: Boolean = false) {
                if (loadingCatalog || !hasKey) return
                loadingCatalog = true
                populateModels(searchField.text.toString())
                val appCtx = applicationContext
                val rev = InferenceStore.revision(appCtx)
                Thread {
                    val ans = try {
                        JSONObject(Python.getInstance().getModule("providers.tokenharbor").callAttr("catalog_json", InferenceStore.readKey(appCtx, rev)).toString())
                    } catch (_: Throwable) {
                        JSONObject().put("ok", false).put("error", "Catalogue indisponible.")
                    }
                    runOnUiThread {
                        loadingCatalog = false
                        if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                        val models = ans.optJSONArray("models")
                        if (ans.optBoolean("ok") && models != null && InferenceStore.cache(appCtx, rev, models)) {
                            if (autoActivate) {
                                InferenceStore.select(appCtx, InferenceStore.TH)
                                val chosen = InferenceStore.selected(appCtx)
                                toast("TokenHarbor actif · ${InferenceStore.shortModelName(chosen)}")
                                dialog.dismiss()
                                refreshCurrentScreen()
                                return@runOnUiThread
                            }
                            populateModels(searchField.text.toString())
                        } else {
                            statusLine.text = ans.optString("error", "Impossible de charger le catalogue.")
                        }
                    }
                }.start()
            }

            switchRow.addView(engineCard(InferenceStore.TH, "TokenHarbor", if (hasKey) "Multi-modèles" else "Clé requise", "tokenharbor") {
                if (!hasKey) {
                    dialog.dismiss()
                    startActivityForResult(Intent(this, InferenceActivity::class.java), 619)
                } else if (InferenceStore.models(this).length() == 0) {
                    loadCatalog(autoActivate = true)
                } else {
                    if (InferenceStore.select(this, InferenceStore.TH)) {
                        val chosen = InferenceStore.selected(this)
                        dialog.dismiss()
                        toast("TokenHarbor actif · ${InferenceStore.shortModelName(chosen)}")
                        refreshCurrentScreen()
                    }
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            switchRow.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
            switchRow.addView(engineCard(InferenceStore.NEM, "NemApi", "Intégré", "nemapi") {
                InferenceStore.select(this, InferenceStore.NEM)
                dialog.dismiss()
                toast("NemApi activé")
                refreshCurrentScreen()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            body.addView(switchRow)
            val customProviders = InferenceStore.customProviders(this)
            if (customProviders.isNotEmpty()) {
                body.addView(gap(12))
                body.addView(eyebrow("PROVIDERS PERSONNALISÉS"))
                body.addView(gap(6))
                for (cp in customProviders) {
                    val cid = cp.optString("id")
                    val cname = cp.optString("name", "Provider")
                    val cmodel = cp.optString("model")
                    val isAct = currentEngine == cid
                    val cpRow = LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        minimumHeight = dp(48)
                        background = touch(if (isAct) pale else surfaceWarm, 13, if (isAct) primary else line)
                        isClickable = true; isFocusable = true
                        setOnClickListener {
                            if (InferenceStore.select(this@MainActivity, cid)) {
                                dialog.dismiss()
                                toast("$cname activé · ${InferenceStore.shortModelName(cmodel)}")
                                refreshCurrentScreen()
                            }
                        }
                    }
                    cpRow.addView(ConnectorLogo(this, cname), LinearLayout.LayoutParams(dp(28), dp(28)))
                    cpRow.addView(View(this), LinearLayout.LayoutParams(dp(10), 1))
                    cpRow.addView(column().apply {
                        addView(label(cname, 13.5f, if (isAct) primary else strong, true).apply { maxLines = 1 })
                        addView(label(cmodel, 11f, muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    if (cp.optBoolean("tools_enabled", true)) {
                        cpRow.addView(StudioDesign.badge(this, "SOUS-AGENTS", primary, pale).apply {
                            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }
                        })
                    }
                    if (isAct) cpRow.addView(icon("check", primary), LinearLayout.LayoutParams(dp(16), dp(16)))
                    body.addView(cpRow)
                    body.addView(gap(6))
                }
            }
            body.addView(gap(14))

            val headerModels = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            headerModels.addView(eyebrow("MODÈLES TOKENHARBOR"), LinearLayout.LayoutParams(0, -2, 1f))
            if (hasKey) {
                headerModels.addView(action("Actualiser", Color.TRANSPARENT, primary) { loadCatalog(autoActivate = false) }.apply {
                    minimumHeight = dp(48); setPadding(dp(10), 0, dp(10), 0)
                })
            }
            body.addView(headerModels)
            body.addView(statusLine)
            val filterBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dp(8)) }
            val fAll = label("Tous", 12f, strong, true)
            val fFree = label("Gratuits (:free)", 12f, muted, false)
            fun styleFilters() {
                fAll.setTextColor(if (filterMode == "all") primary else muted)
                fAll.background = touch(if (filterMode == "all") pale else surfaceWarm, 99, if (filterMode == "all") primary else line)
                fFree.setTextColor(if (filterMode == "free") primary else muted)
                fFree.background = touch(if (filterMode == "free") pale else surfaceWarm, 99, if (filterMode == "free") primary else line)
            }
            for ((v, key) in listOf(fAll to "all", fFree to "free")) {
                v.gravity = Gravity.CENTER
                v.minHeight = dp(48)
                v.setPadding(dp(14), dp(8), dp(14), dp(8))
                v.isClickable = true; v.isFocusable = true
                v.setOnClickListener { filterMode = key; styleFilters(); populateModels(searchField.text.toString()) }
                filterBar.addView(v, LinearLayout.LayoutParams(-2, dp(48)).apply { marginEnd = dp(8) })
            }
            styleFilters()
            body.addView(filterBar)
            body.addView(searchField)
            body.addView(gap(10))
            val listScroll = ScrollView(this).apply { addView(modelHost) }
            body.addView(listScroll, LinearLayout.LayoutParams(-1, dp(220)))
            searchField.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun afterTextChanged(s: Editable?) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { populateModels(s?.toString().orEmpty()) }
            })
            populateModels()
            if (hasKey && InferenceStore.models(this).length() == 0) {
                loadCatalog(autoActivate = false)
            }
            body.addView(gap(10))
            body.addView(action("＋  Gérer / ajouter un provider", pale, primary) {
                dialog.dismiss()
                startActivityForResult(Intent(this, InferenceActivity::class.java), 619)
            })
        }
    }

    private fun editPersonalization() {
        val prefs = try { JSONObject(py.callAttr("get_preferences").toString()) } catch (_: Exception) { JSONObject() }
        var chosenStyle = StudioDesign.responseStyle
        sheet("Personnalisation", "Décrivez-vous pour personnaliser votre accueil et adapter les réponses de NEMESIS à votre style.") { body, dialog ->
            body.addView(eyebrow("PRÉNOM / NOM D’AFFICHAGE"))
            body.addView(gap(5))
            val nameInput = formField("Ex. Alex, Kofi, Sarah…", StudioDesign.userName)
            body.addView(nameInput)
            body.addView(gap(12))

            body.addView(eyebrow("RÔLE OU ACTIVITÉ"))
            body.addView(gap(5))
            val roleInput = formField("Ex. Développeur Android, Étudiant, Designer…", StudioDesign.userRole)
            body.addView(roleInput)
            body.addView(gap(12))

            body.addView(eyebrow("STYLE DE RÉPONSE"))
            body.addView(gap(6))
            val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val styleOptions = listOf("balanced" to "Équilibré", "concise" to "Concis", "detailed" to "Détaillé", "technical" to "Technique")
            fun renderStyleChips() {
                styleRow.removeAllViews()
                styleOptions.forEachIndexed { idx, (key, title) ->
                    val active = chosenStyle == key
                    val chip = action(title, if (active) primary else surfaceWarm, if (active) StudioDesign.onClay else inkSoft) {
                        chosenStyle = key
                        renderStyleChips()
                    }.apply {
                        textSize = 12f
                        minimumHeight = dp(48)
                        setPadding(dp(8), 0, dp(8), 0)
                        background = touch(if (active) primary else surfaceWarm, 12, if (active) null else line)
                    }
                    styleRow.addView(chip, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                        if (idx > 0) marginStart = dp(6)
                    })
                }
            }
            renderStyleChips()
            body.addView(styleRow)
            body.addView(gap(12))

            body.addView(eyebrow("À PROPOS DE VOUS & PRÉFÉRENCES"))
            body.addView(gap(5))
            val bioDefault = StudioDesign.userBio.ifBlank { prefs.optString("custom_instructions") }
            val bioInput = formField("Ex. Je développe en Kotlin et Python. Réponds en français avec des exemples concrets.", bioDefault, multiline = true)
            body.addView(bioInput)
            body.addView(gap(16))

            body.addView(action("Enregistrer mon profil", primary, StudioDesign.onClay) {
                StudioDesign.saveProfile(
                    this@MainActivity,
                    nameInput.text.toString(),
                    roleInput.text.toString(),
                    bioInput.text.toString(),
                    chosenStyle
                )
                val merged = StudioDesign.buildProfileInstructions()
                try {
                    py.callAttr("save_preferences", merged, prefs.optBoolean("memory_enabled", true))
                } catch (_: Exception) {}
                syncProfileToCloud()
                dialog.dismiss()
                toast(if (StudioDesign.userName.isNotBlank()) "Profil enregistré · Bienvenue ${StudioDesign.userName} !" else "Personnalisation enregistrée")
                refreshCurrentScreen()
            }.apply { minimumHeight = dp(48) })
        }
    }
    private fun showActiveBackgroundJobsSheet(sessionId: String, jobs: JSONArray) {
        sheet("Tâches en arrière-plan", "Commandes actives lancées par l’agent dans Linux.") { body, dialog ->
            if (jobs.length() == 0) {
                body.addView(label("Aucune tâche active.", 14f, muted))
                return@sheet
            }
            for (i in 0 until jobs.length()) {
                val job = jobs.optJSONObject(i) ?: continue
                val jid = job.optString("job_id")
                val cmd = job.optString("command")
                val elapsed = job.optInt("elapsed_s", 0)
                val rowCard = column().apply {
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = shape(pale, 14, line)
                    addView(label(cmd.ifBlank { jid }, 13f, strong, true).apply { maxLines = 2 })
                    addView(gap(4))
                    addView(label("ID : $jid · ${elapsed} s", 11.5f, muted))
                    addView(gap(8))
                    val btns = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                    btns.addView(action("Logs", white, primary) {
                        val res = try { JSONObject(py.callAttr("bg_logs_preview", jid).toString()) } catch (_: Exception) { JSONObject() }
                        val logText = res.optString("log_tail", res.optString("output", "Aucun log disponible.")).take(4000)
                        android.app.AlertDialog.Builder(this@MainActivity).setTitle("Logs : $jid").setMessage(logText).setPositiveButton("Fermer", null).show()
                    }.apply { background = touch(white, 10, line) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                    btns.addView(action("Arrêter", dangerTint, danger) {
                        try { py.callAttr("bg_stop_job", jid) } catch (_: Exception) {}
                        toast("Arrêt demandé pour $jid")
                        dialog.dismiss()
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(btns)
                }
                body.addView(rowCard); body.addView(gap(10))
            }
        }
    }
    private fun showMemory(filterCategory: String = "", searchQuery: String = "") {
        screen = "memory"; currentSession = null; frame()
        root.addView(topBar("Mémoire", "Mémoire cognitive & recherche FTS5")); root.addView(separator())
        val (_, body) = scrollArea(18); body.addView(gap(6))
        body.addView(eyebrow("PERSONNALISATION"))
        body.addView(gap(6))
        body.addView(displayTitle("Mémoire", 30f))
        body.addView(gap(6))
        body.addView(label("NEMESIS retient vos préférences, projets et habitudes de façon autonome et recherche les notes pertinentes grâce à l’index FTS5.", 14f, muted))
        body.addView(gap(16))
        val prefs = try { JSONObject(py.callAttr("get_preferences").toString()) } catch (_: Exception) { JSONObject() }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(12), dp(12))
            background = shape(white, 18, line)
        }
        row.addView(StudioDesign.iconBadge(this, "memory", primary, pale, 36, 18, 10), LinearLayout.LayoutParams(dp(36), dp(36)))
        row.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
        row.addView(column().apply {
            addView(label("Mémoire automatique", 15f, strong, true))
            addView(gap(2))
            addView(label("Apprendre et appliquer vos souvenirs", 12f, muted))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Switch(this).apply {
            isChecked = prefs.optBoolean("memory_enabled", true); contentDescription = "Utiliser la mémoire"
            setOnCheckedChangeListener { _, checked -> try { py.callAttr("save_preferences", prefs.optString("custom_instructions"), checked) } catch (_: Exception) {} }
        })
        body.addView(row); body.addView(gap(12))
        val topBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        topBtns.addView(action("＋  Ajouter", primary, StudioDesign.onClay) { addMemorySheet() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        topBtns.addView(action("Nettoyer doublons", pale, primary) {
            val res = try { JSONObject(py.callAttr("consolidate_memory").toString()) } catch (_: Exception) { JSONObject() }
            val rem = res.optInt("removed", 0)
            toast(if (rem > 0) "$rem doublon${if (rem > 1) "s" else ""} fusionné${if (rem > 1) "s" else ""}" else "Aucun doublon détecté")
            showMemory(filterCategory, searchQuery)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(topBtns); body.addView(gap(12))

        val searchBox = formField("Rechercher dans la mémoire…", searchQuery)
        searchBox.setOnEditorActionListener { _, _, _ ->
            showMemory(filterCategory, searchBox.text.toString().trim())
            true
        }
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        searchRow.addView(searchBox, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        searchRow.addView(action("OK", pale, primary) { showMemory(filterCategory, searchBox.text.toString().trim()) }, LinearLayout.LayoutParams(-2, -2))
        body.addView(searchRow); body.addView(gap(10))

        val catLabels = listOf(
            "" to "Tout", "profil" to "Profil", "preferences" to "Préférences",
            "projets" to "Projets", "habitudes" to "Habitudes", "outils" to "Outils", "general" to "Général"
        )
        val catLabelMap = catLabels.toMap()
        val chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        catLabels.forEach { (key, title) ->
            val active = filterCategory == key
            val chip = label(title, 12f, if (active) StudioDesign.onClay else primary, true).apply {
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = touch(if (active) primary else pale, 12)
                isClickable = true; isFocusable = true
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setOnClickListener { showMemory(key, searchBox.text.toString().trim()) }
            }
            chipsRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        body.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chipsRow) }); body.addView(gap(14))

        val memories = try { JSONArray(py.callAttr("list_memory", filterCategory, searchQuery).toString()) } catch (_: Exception) { JSONArray() }
        if (memories.length() == 0) {
            body.addView(column().apply {
                gravity = Gravity.CENTER; setPadding(dp(22), dp(28), dp(22), dp(28))
                background = shape(white, 18, line)
                addView(StudioDesign.iconBadge(this@MainActivity, "spark", primary, pale, 48, 22, 14), LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(gap(12))
                addView(label("Aucun souvenir trouvé", 15.5f, strong, true))
                addView(gap(4))
                addView(label("Ajoutez vos préférences ou discutez normalement : NEMESIS apprend au fil de vos échanges.", 13f, muted).apply { gravity = Gravity.CENTER })
            })
        } else {
            body.addView(eyebrow("SOUVENIRS ENREGISTRÉS (${memories.length()})"))
            body.addView(gap(8))
        }
        for (i in 0 until memories.length()) {
            val item = memories.getJSONObject(i); val id = item.getString("id")
            val catKey = item.optString("category", "general")
            val catTitle = catLabelMap[catKey] ?: "Général"
            val card = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(13), dp(12), dp(13))
                background = touch(white, 16, line); isClickable = true; isFocusable = true
                setOnClickListener {
                    sheet("Modifier le souvenir", "Les souvenirs restent sous votre contrôle.") { content, dialog ->
                        val input = formField("Souvenir", item.optString("content"), multiline = true); content.addView(input); content.addView(gap(8))
                        val catKeys = listOf("profil","preferences","projets","habitudes","outils","general")
                        val catSpinner = Spinner(this@MainActivity).apply {
                            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, catKeys.map { catLabelMap[it] ?: it })
                            setSelection(catKeys.indexOf(catKey).coerceAtLeast(0))
                        }
                        content.addView(catSpinner); content.addView(gap(12))
                        content.addView(action("Enregistrer", primary, StudioDesign.onClay) {
                            val chosenCat = catKeys.getOrElse(catSpinner.selectedItemPosition) { "general" }
                            val result = JSONObject(py.callAttr("update_memory", id, input.text.toString(), chosenCat).toString())
                            if (result.optBoolean("ok")) { dialog.dismiss(); showMemory(filterCategory, searchQuery) } else toast(result.optString("error"))
                        }); content.addView(gap(8))
                        content.addView(action("Supprimer", dangerTint, danger) {
                            dialog.dismiss(); sheet("Supprimer ce souvenir ?", item.optString("content")) { confirmation, confirm ->
                                confirmation.addView(action("Supprimer", danger, StudioDesign.onClay) { py.callAttr("delete_memory", id); confirm.dismiss(); showMemory(filterCategory, searchQuery) })
                            }
                        })
                    }
                }
            }
            card.addView(StudioDesign.iconBadge(this, "spark", primary, pale, 32, 15, 9), LinearLayout.LayoutParams(dp(32), dp(32)))
            card.addView(View(this), LinearLayout.LayoutParams(dp(12), 1))
            card.addView(column().apply {
                addView(label(item.optString("content"), 14f, strong))
                addView(gap(4))
                addView(label("$catTitle · Toucher pour modifier", 11.5f, muted))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(icon("right", muted), LinearLayout.LayoutParams(dp(14), dp(14)))
            body.addView(card); body.addView(gap(8))
        }
    }
    private fun addMemorySheet() {
        sheet("Ajouter un souvenir", "Une préférence utile, sans mot de passe ni donnée sensible.") { body, dialog ->
            val input=formField("Ex. Je préfère les réponses concises.",multiline=true); body.addView(input); body.addView(gap(8))
            val catKeys = listOf("profil","preferences","projets","habitudes","outils","general")
            val catNames = listOf("Profil","Préférences","Projets","Habitudes","Outils","Général")
            val catSpinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, catNames)
                setSelection(1)
            }
            body.addView(catSpinner); body.addView(gap(14))
            body.addView(action("Ajouter",primary,StudioDesign.onClay) {
                val chosenCat = catKeys.getOrElse(catSpinner.selectedItemPosition) { "general" }
                val result=JSONObject(py.callAttr("add_memory",input.text.toString(), chosenCat, 2).toString())
                if(result.optBoolean("ok")) { dialog.dismiss(); showMemory() } else toast(result.optString("error"))
            })
        }
    }
    private fun sshSettings() {
        val old=SshBridge.details()
        sheet("Environnement SSH", "Hôte DNS/IP, hôte:port, utilisateur@hôte ou URL ssh://utilisateur@hôte:port. Une machine hors réseau local fonctionne si son SSH est joignable (DNS public/VPN/port ouvert). L’empreinte est mémorisée à la première connexion. GitHub Codespaces nécessite son tunnel GitHub + clé/agent SSH : ce connecteur direct par mot de passe ne peut pas joindre un Codespace à lui seul.") { body, dialog ->
            val host=formField("Hôte ou URL SSH",old.optString("host","")); body.addView(host); body.addView(gap(8))
            val port=formField("Port",old.optInt("port",22).toString()); body.addView(port); body.addView(gap(8))
            val user=formField("Utilisateur",old.optString("user","")); body.addView(user); body.addView(gap(8))
            val password=formField("Mot de passe SSH",secret=true); body.addView(password); body.addView(gap(14))
            body.addView(action("Enregistrer",primary,StudioDesign.onClay) {
                try { SshBridge.save(host.text.toString(),port.text.toString().toInt(),user.text.toString(),"",password.text.toString()); dialog.dismiss(); toast("SSH enregistré"); showSettings() } catch(e:Exception) { toast(e.message?:"Configuration invalide") }
            }); body.addView(gap(8))
            if(old.optBoolean("configured")) {
                body.addView(action("Tester la connexion",pale,primary) {
                    toast("Test SSH en cours…")
                    Thread {
                        val result=try { JSONObject(SshBridge.testConnection()) } catch(e:Exception) { JSONObject().put("success",false).put("error",e.message ?: "Erreur") }
                        runOnUiThread {
                            if(!isFinishing && !isDestroyed) {
                                if(result.optBoolean("success")) toast("SSH joignable : ${result.optString("user")}@${result.optString("host")}:${result.optInt("port")} · ${result.optString("fingerprint")}")
                                else toast(result.optString("error","Connexion impossible"))
                            }
                        }
                    }.start()
                }); body.addView(gap(8))
            }
            body.addView(action("Effacer la configuration",Color.TRANSPARENT,danger) { SshBridge.clear(); dialog.dismiss(); showSettings() })
        }
    }
    // ---- Study / Notebooks (NotebookLM-inspired) ---------------------------------
    private fun resolveStudyEngineConfig(): JSONObject {
        val out = JSONObject()
        val eng = InferenceStore.engine(this)
        try {
            when {
                eng == InferenceStore.TH -> {
                    out.put("base_url", "https://tokenharbor.ai/v1")
                    out.put("model", InferenceStore.activeTokenHarborFallbackModel(this))
                    if (InferenceStore.hasKey(this)) {
                        out.put("api_key", InferenceStore.readTokenHarborKey(this, InferenceStore.revision(this)))
                    }
                }
                InferenceStore.isCustom(eng) -> {
                    val p = InferenceStore.customProvider(this, eng)
                    if (p != null) {
                        out.put("base_url", p.optString("base_url"))
                        out.put("model", p.optString("model"))
                        out.put("api_key", InferenceStore.readCustomKey(this, eng))
                    }
                }
                else -> {
                    // Fallback transparently if TokenHarbor secret or saved key is available
                    if (InferenceStore.hasKey(this)) {
                        out.put("base_url", "https://tokenharbor.ai/v1")
                        out.put("model", InferenceStore.activeTokenHarborFallbackModel(this))
                        out.put("api_key", InferenceStore.readTokenHarborKey(this, InferenceStore.revision(this)))
                    } else {
                        val firstCustom = InferenceStore.customProviders(this).firstOrNull()
                        if (firstCustom != null) {
                            val cid = firstCustom.optString("id")
                            out.put("base_url", firstCustom.optString("base_url"))
                            out.put("model", firstCustom.optString("model"))
                            out.put("api_key", InferenceStore.readCustomKey(this, cid))
                        }
                    }
                }
            }
        } catch (_: Throwable) {}
        return out
    }

    private fun showStudyHub() {
        screen = "study"
        currentSession = null
        currentNotebookId = null
        frame()
        root.addView(topBar("Étude", "Notebooks & Studio IA"))
        root.addView(separator())
        if (InferenceStore.hasBundledKey() && (InferenceStore.engine(this) != InferenceStore.TH || InferenceStore.selected(this).isBlank())) {
            autoConnectTokenHarborSecret(forceRefresh = true)
        }
        val (_, body) = scrollArea(18)
        StudyNotebookView.buildHub(
            activity = this,
            py = py,
            body = body,
            onOpenNotebook = { nid -> showNotebook(nid, "sources") },
            onCreateDialog = { pTitle, pSubj -> notebookCreateOrEditDialog(null, pTitle, pSubj, "", "clay") },
            onNotebookOptions = { nb -> notebookOptionsSheet(nb) },
            onOpenAiSettings = {
                if (InferenceStore.hasBundledKey() && InferenceStore.engine(this) != InferenceStore.TH) {
                    toast("Connexion au secret TokenHarbor…")
                    autoConnectTokenHarborSecret(forceRefresh = true)
                } else {
                    startActivityForResult(Intent(this, InferenceActivity::class.java), 619)
                }
            }
        )
    }

    private fun showNotebook(nid: String, tab: String = currentNotebookTab) {
        screen = "notebook"
        currentSession = null
        currentNotebookId = nid
        currentNotebookTab = tab
        frame()
        val nbObj = try { JSONObject(py.callAttr("notebook_get", nid).toString()).optJSONObject("notebook") } catch (_: Throwable) { null }
        val nbTitle = nbObj?.optString("title").orEmpty().ifBlank { "Notebook" }
        val nbSub = nbObj?.optString("subject").orEmpty().ifBlank { "Assistant d’étude" }
        root.addView(topBar(nbTitle, nbSub))
        root.addView(separator())
        val container = column()
        if (isWideLayout()) {
            val stage = FrameLayout(this)
            stage.addView(container, FrameLayout.LayoutParams(wideContentWidthPx(), -1, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            root.addView(container, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        StudyNotebookView.buildWorkspace(
            activity = this,
            py = py,
            container = container,
            notebookId = nid,
            activeTab = tab,
            markwon = markdown,
            engineCfgProvider = { resolveStudyEngineConfig() },
            onTabChanged = { newTab -> showNotebook(nid, newTab) },
            onPickFile = {
                pendingNotebookFileTarget = nid
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                try { startActivityForResult(intent, 308) } catch (_: Throwable) { toast("Sélecteur de fichiers indisponible.") }
            },
            onAddNoteSheet = { notebookAddNoteSheet(nid) },
            onSearchWebSheet = { notebookSearchWebSheet(nid) },
            onAddUrlSheet = { notebookAddUrlSheet(nid) },
            onPreviewSource = { src -> notebookPreviewSourceSheet(nid, src) },
            onOpenStudioOptions = { st, onGo -> notebookStudioOptionsSheet(st, onGo) },
            onOpenAiSettings = { startActivityForResult(Intent(this, InferenceActivity::class.java), 619) },
            onReload = { showNotebook(nid, currentNotebookTab) },
            onDownloadArtifact = { art -> downloadStudioArtifact(art) }
        )
    }

    private fun downloadStudioArtifact(artifact: JSONObject, preferredFormat: String? = null) {
        val kind = artifact.optString("kind")
        if (kind == "summary_table" && preferredFormat == null) {
            sheet("Exporter le tableau", "Choisis le format de fichier à enregistrer.") { body, dialog ->
                body.addView(sheetRow("Excel (.xlsx)", "Classeur structuré avec en-têtes stylés et colonnes ajustées", "table") {
                    dialog.dismiss()
                    downloadStudioArtifact(artifact, "xlsx")
                })
                body.addView(gap(8))
                body.addView(sheetRow("PDF (.pdf)", "Document A4 prêt à imprimer ou partager", "file") {
                    dialog.dismiss()
                    downloadStudioArtifact(artifact, "pdf")
                })
            }
            return
        }
        when {
            kind == "video_explainer" -> toast("Préparation de la vidéo MP4…")
            preferredFormat == "xlsx" || (kind == "summary_table" && preferredFormat == null) -> toast("Génération du classeur Excel…")
            else -> toast("Génération du document PDF…")
        }
        val appCtx = applicationContext
        Thread {
            val bundle = try {
                NotebookStudioViewer.prepareDownloadFile(appCtx, artifact, cacheDir, preferredFormat)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) { bundle?.file?.delete(); return@runOnUiThread }
                if (bundle == null) { toast("Export impossible pour cet artefact."); return@runOnUiThread }
                pendingStudioDownload = bundle
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = bundle.mimeType
                    putExtra(Intent.EXTRA_TITLE, bundle.filename)
                }
                try {
                    startActivityForResult(intent, reqStudioDownload)
                } catch (_: Throwable) {
                    bundle.file.delete()
                    pendingStudioDownload = null
                    toast("Sélecteur d’enregistrement indisponible.")
                }
            }
        }.start()
    }

    private fun notebookCreateOrEditDialog(existingId: String?, titlePrefill: String, subjectPrefill: String, descPrefill: String, accentPrefill: String) {
        val isEdit = existingId != null
        sheet(if (isEdit) "Renommer le notebook" else "Nouveau notebook", "Rassemble tes cours et documents autour d’un thème précis.") { body, dialog ->
            val titleInput = formField("Ex. : Biologie cellulaire — L2", titlePrefill)
            val subjInput = formField("Matière / catégorie (optionnel)", subjectPrefill)
            val descInput = formField("Objectif d’étude (optionnel)", descPrefill, multiline = true)
            var chosenAccent = accentPrefill.ifBlank { "clay" }
            val accents = listOf("clay" to "Bleu", "teal" to "Sarcelle", "indigo" to "Indigo", "amber" to "Ambre", "rose" to "Corail")
            val accentRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun renderAccents() {
                accentRow.removeAllViews()
                for ((key, lbl) in accents) {
                    val sel = key == chosenAccent
                    val chip = label(lbl, 12f, if (sel) StudioDesign.onClay else inkSoft, sel).apply {
                        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), dp(8), dp(12), dp(8))
                        background = touch(if (sel) primary else surfaceWarm, 99, if (sel) null else line)
                        isClickable = true; isFocusable = true
                        setOnClickListener { chosenAccent = key; renderAccents() }
                    }
                    accentRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
                }
            }
            renderAccents()
            val accentScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(accentRow) }

            body.addView(titleInput); body.addView(gap(8))
            body.addView(subjInput); body.addView(gap(8))
            body.addView(descInput); body.addView(gap(10))
            body.addView(eyebrow("COULEUR DU NOTEBOOK")); body.addView(gap(6))
            body.addView(accentScroll); body.addView(gap(14))
            body.addView(action(if (isEdit) "Enregistrer" else "Créer le notebook", primary, StudioDesign.onClay) {
                val t = titleInput.text?.toString()?.trim().orEmpty()
                if (t.isBlank()) { toast("Donne un titre à ton notebook."); return@action }
                val res = JSONObject(
                    if (isEdit) py.callAttr("notebook_rename", existingId, t, subjInput.text?.toString().orEmpty(), descInput.text?.toString().orEmpty()).toString()
                    else py.callAttr("notebook_create", t, subjInput.text?.toString().orEmpty(), descInput.text?.toString().orEmpty(), chosenAccent, "N").toString()
                )
                if (res.optBoolean("ok")) {
                    dialog.dismiss()
                    if (isEdit) showNotebook(existingId!!, currentNotebookTab)
                    else showNotebook(res.getString("id"), "sources")
                } else toast(res.optString("error", "Erreur"))
            })
        }
    }

    private fun notebookOptionsSheet(nb: JSONObject) {
        val nid = nb.optString("id")
        sheet(nb.optString("title", "Notebook"), "Gérer ce notebook d’étude.") { body, dialog ->
            body.addView(sheetRow("Ouvrir", "Accéder aux sources, au chat et au studio", "graduation") {
                dialog.dismiss(); showNotebook(nid, "sources")
            }); body.addView(gap(8))
            body.addView(sheetRow("Renommer / modifier", "Changer le titre ou la matière", "edit") {
                dialog.dismiss()
                notebookCreateOrEditDialog(nid, nb.optString("title"), nb.optString("subject"), nb.optString("description"), nb.optString("accent", "clay"))
            }); body.addView(gap(8))
            body.addView(sheetRow("Effacer l’historique du chat", "Conserve toutes les sources et artefacts", "refresh") {
                dialog.dismiss()
                py.callAttr("notebook_clear_chat", nid)
                toast("Conversation réinitialisée")
                if (screen == "notebook" && currentNotebookId == nid) showNotebook(nid, "chat")
            }); body.addView(gap(8))
            body.addView(action("Supprimer ce notebook", Color.TRANSPARENT, danger) {
                dialog.dismiss()
                py.callAttr("notebook_delete", nid)
                toast("Notebook supprimé")
                showStudyHub()
            })
        }
    }

    private fun notebookAddNoteSheet(nid: String) {
        sheet("Coller une note / un cours", "Ajoute directement un texte, un résumé ou un chapitre.") { body, dialog ->
            val titleIn = formField("Titre de la note (ex. : Chapitre 2)")
            val contentIn = formField("Colle ici le texte de ton cours…", multiline = true).apply { minHeight = dp(160); gravity = Gravity.TOP }
            body.addView(titleIn); body.addView(gap(8))
            body.addView(contentIn); body.addView(gap(12))
            body.addView(action("Ajouter aux sources", primary, StudioDesign.onClay) {
                val res = JSONObject(py.callAttr("notebook_add_note", nid, titleIn.text?.toString().orEmpty(), contentIn.text?.toString().orEmpty()).toString())
                if (res.optBoolean("ok")) {
                    dialog.dismiss(); toast("Note ajoutée")
                    showNotebook(nid, "sources")
                } else toast(res.optString("error", "Contenu vide"))
            })
        }
    }

    private fun notebookAddUrlSheet(nid: String) {
        sheet("Ajouter une source Web", "Importe le texte d’une page HTTPS publique (cours, article, documentation).") { body, dialog ->
            val urlIn = formField("https://…")
            val feedback = label("", 12.5f, muted).apply { visibility = View.GONE }
            body.addView(urlIn); body.addView(gap(8)); body.addView(feedback); body.addView(gap(10))
            body.addView(action("Importer la page", primary, StudioDesign.onClay) {
                val u = urlIn.text?.toString()?.trim().orEmpty()
                if (!u.startsWith("https://")) { feedback.visibility = View.VISIBLE; feedback.setTextColor(danger); feedback.text = "Saisis une URL HTTPS valide."; return@action }
                feedback.visibility = View.VISIBLE; feedback.setTextColor(muted); feedback.text = "Lecture de la page…"
                Thread {
                    val res = try { JSONObject(py.callAttr("notebook_add_web_source", nid, u, "").toString()) }
                        catch (e: Throwable) { JSONObject().put("ok", false).put("error", e.message ?: "Erreur") }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (res.optBoolean("ok")) {
                            if (dialog.isShowing) dialog.dismiss()
                            toast("Source Web importée")
                            showNotebook(nid, "sources")
                        } else {
                            feedback.setTextColor(danger); feedback.text = res.optString("error", "Import impossible")
                        }
                    }
                }.start()
            })
        }
    }

    private fun notebookSearchWebSheet(nid: String) {
        sheet("Rechercher des sources", "Découvre des pages Web fiables sur ton sujet et importe-les en 1 clic.") { body, dialog ->
            val queryIn = formField("Ex. : photosynthèse cours biologie")
            val resultsHost = column()
            val statusLbl = label("", 12.5f, muted).apply { visibility = View.GONE }
            body.addView(queryIn); body.addView(gap(8))
            body.addView(action("Lancer la recherche", primary, StudioDesign.onClay) {
                val q = queryIn.text?.toString()?.trim().orEmpty()
                if (q.isBlank()) { toast("Saisis un sujet à rechercher."); return@action }
                statusLbl.visibility = View.VISIBLE; statusLbl.text = "Recherche sur le Web…"
                resultsHost.removeAllViews()
                Thread {
                    val res = try { JSONObject(py.callAttr("notebook_search_sources", q, 6).toString()) }
                        catch (e: Throwable) { JSONObject().put("ok", false).put("error", e.message ?: "Erreur") }
                    runOnUiThread {
                        if (isFinishing || isDestroyed || !dialog.isShowing) return@runOnUiThread
                        if (!res.optBoolean("ok")) {
                            statusLbl.setTextColor(danger); statusLbl.text = res.optString("error", "Recherche impossible")
                            return@runOnUiThread
                        }
                        val arr = res.optJSONArray("results") ?: JSONArray()
                        statusLbl.setTextColor(muted)
                        statusLbl.text = if (arr.length() == 0) "Aucun résultat trouvé." else "${arr.length()} source${if (arr.length() > 1) "s" else ""} trouvée${if (arr.length() > 1) "s" else ""} :"
                        for (i in 0 until arr.length()) {
                            val item = arr.getJSONObject(i)
                            val title = item.optString("title")
                            val url = item.optString("url")
                            val card = column().apply {
                                setPadding(dp(12), dp(10), dp(12), dp(10))
                                background = touch(surfaceWarm, 13, line)
                                addView(label(title, 13.5f, strong, true).apply { maxLines = 2 })
                                addView(gap(2))
                                addView(label(url, 11f, primary).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                                if (item.optString("snippet").isNotBlank()) {
                                    addView(gap(3))
                                    addView(label(item.optString("snippet"), 11.5f, muted).apply { maxLines = 2 })
                                }
                                addView(gap(6))
                                addView(action("＋  Importer cette source", pale, primary) {
                                    toast("Importation en cours…")
                                    Thread {
                                        val imp = try { JSONObject(py.callAttr("notebook_add_web_source", nid, url, title).toString()) }
                                            catch (e: Throwable) { JSONObject().put("ok", false).put("error", e.message ?: "Erreur") }
                                        runOnUiThread {
                                            if (isFinishing || isDestroyed) return@runOnUiThread
                                            if (imp.optBoolean("ok")) {
                                                toast("Importée : $title")
                                                showNotebook(nid, "sources")
                                            } else toast(imp.optString("error", "Import impossible"))
                                        }
                                    }.start()
                                })
                            }
                            resultsHost.addView(card)
                            resultsHost.addView(gap(8))
                        }
                    }
                }.start()
            })
            body.addView(gap(8)); body.addView(statusLbl); body.addView(gap(8)); body.addView(resultsHost)
        }
    }

    private fun notebookPreviewSourceSheet(nid: String, src: JSONObject) {
        val full = try { JSONObject(py.callAttr("notebook_get_source", nid, src.optString("id")).toString()).optJSONObject("source") } catch (_: Throwable) { null }
        val text = full?.optString("content") ?: src.optString("preview")
        sheet(src.optString("title", "Source"), "${src.optInt("char_count", 0)} caractères · ${src.optString("kind")}") { body, _ ->
            body.addView(label(text.take(6000) + if (text.length > 6000) "\n\n[…aperçu limité à 6 000 caractères…]" else "", 13f, inkSoft).apply {
                setTextIsSelectable(true)
            })
        }
    }

    private fun notebookStudioOptionsSheet(type: StudyNotebookView.StudioType, onStart: (prompt: String, count: Int) -> Unit) {
        sheet(type.title, "${type.subtitle}. Généré directement à partir de tes sources actives.") { body, dialog ->
            val promptIn = formField("Consigne personnalisée (optionnel, ex. : niveau débutant, insister sur les formules…)", multiline = true)
            var count = if (type.key == "quiz") 8 else 12
            body.addView(promptIn); body.addView(gap(10))
            if (type.key in setOf("quiz", "flashcards")) {
                val countRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val choices = if (type.key == "quiz") listOf(5, 8, 12, 15) else listOf(8, 12, 16, 20)
                fun buildCounts() {
                    countRow.removeAllViews()
                    for (n in choices) {
                        val sel = n == count
                        val c = label("$n", 13f, if (sel) StudioDesign.onClay else inkSoft, sel).apply {
                            gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(16), dp(8), dp(16), dp(8))
                            background = touch(if (sel) primary else surfaceWarm, 99, if (sel) null else line)
                            isClickable = true; isFocusable = true
                            setOnClickListener { count = n; buildCounts() }
                        }
                        countRow.addView(c, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
                    }
                }
                body.addView(eyebrow(if (type.key == "quiz") "NOMBRE DE QUESTIONS" else "NOMBRE DE FICHES"))
                body.addView(gap(6))
                buildCounts()
                body.addView(countRow)
                body.addView(gap(12))
            }
            body.addView(action("Générer →", primary, StudioDesign.onClay) {
                val p = promptIn.text?.toString()?.trim().orEmpty()
                dialog.dismiss()
                onStart(p, count)
            })
        }
    }

    private fun toast(message:String) { Toast.makeText(this,message.take(300),Toast.LENGTH_LONG).show() }
}

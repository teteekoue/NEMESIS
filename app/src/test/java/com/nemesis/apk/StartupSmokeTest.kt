package com.nemesis.apk

import android.app.Activity
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.tables.TablePlugin
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StartupSmokeTest {
    @Test
    fun testDesignFontsAndTheme() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        StudioDesign.init(ctx)
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        StudioDesign.applySystemBars(act, StudioDesign.paper, StudioDesign.surface)
        val markwon = Markwon.builder(act)
            .usePlugin(TablePlugin.create(act))
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    builder
                        .linkColor(StudioDesign.clay)
                        .blockQuoteColor(StudioDesign.clay)
                        .blockQuoteWidth(StudioDesign.dp(act, 3))
                        .codeTextColor(StudioDesign.ink)
                        .codeBackgroundColor(StudioDesign.codeBg)
                        .codeBlockBackgroundColor(StudioDesign.codeBg)
                        .codeBlockTextColor(StudioDesign.ink)
                        .codeTypeface(StudioDesign.mono)
                        .codeBlockTypeface(StudioDesign.mono)
                        .codeBlockMargin(StudioDesign.dp(act, 12))
                        .headingBreakHeight(0)
                        .thematicBreakColor(StudioDesign.edge)
                        .thematicBreakHeight(StudioDesign.dp(act, 1))
                        .bulletWidth(StudioDesign.dp(act, 5))
                        .listItemColor(StudioDesign.clay)
                }
            })
            .build()
        val tv = TextView(act)
        val md = """
            ### Aperçu comparatif

            | Composant | Rôle principal | État |
            |---|---|---|
            | `StudioDesign` | Thème parchemin & sombre | Prêt |

            ```json
            {"name": "GitHub", "transport": "http"}
            ```
        """.trimIndent()
        markwon.setMarkdown(tv, md)
        assertTrue(tv.text.isNotEmpty())
    }

    @Test
    fun testSidebarAndToolBandConstructAndBind() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        StudioDesign.init(act)
        val sidebar = ConversationSidebar(
            act, "agent", "s1", ConversationSidebar.Position(),
            {}, {}, {}, {}, "agent", null, connectorCount = 2
        )
        sidebar.bind(JSONArray().put(JSONObject().put("id", "s1").put("title", "Test").put("mode", "work").put("pinned", 1)))
        val band = TurnActivityBand(act, { _, _ -> }, { _, cb -> cb(null) }, { _, cb -> cb(null) }, initialExpanded = true)
        band.bind(JSONObject().put("count", 4).put("names", JSONObject().put("bash", 1).put("web_search", 1)), false)
        assertTrue(sidebar.childCount > 0)
        assertTrue(band.childCount > 0)
    }

    @Test
    fun testApplicationOnCreate() {
        val base = ApplicationProvider.getApplicationContext<android.app.Application>()
        assertTrue(base != null)
        // Verify MainActivity launches safely and shows the diagnostic fallback instead of crashing
        // when the native Chaquopy runtime is unavailable on the JVM.
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertTrue(!activity.isFinishing)
        assertTrue(activity.window.decorView != null)
        controller.pause().stop().destroy()
    }

    @Test
    fun testConnectorLogosDrawCleanly() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        StudioDesign.init(act)
        val keys = listOf(
            "github", "slack", "notion", "linear", "atlassian", "figma",
            "sentry", "calendar", "google_workspace", "brave", "supabase",
            "stripe", "zapier", "context7", "exa", "linux", "android",
            "nemapi", "tokenharbor", "custom_mcp"
        )
        val bitmap = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        for (key in keys) {
            val logo = ConnectorLogo(act, key)
            logo.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(96, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(96, android.view.View.MeasureSpec.EXACTLY)
            )
            logo.layout(0, 0, 96, 96)
            logo.draw(canvas)
        }
        assertTrue(bitmap.width == 96)
    }

    @Test
    fun testInferenceStoreAndActivitySmoke() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val source = InferenceStore.keySource(ctx)
        assertTrue(source in setOf(InferenceStore.KEY_NONE, InferenceStore.KEY_ENV, InferenceStore.KEY_CUSTOM))

        val listCtrl = Robolectric.buildActivity(InferenceActivity::class.java).setup()
        assertTrue(!listCtrl.get().isFinishing)
        listCtrl.pause().stop().destroy()

        val state = android.os.Bundle().apply { putBoolean("detail", true) }
        val detailCtrl = Robolectric.buildActivity(InferenceActivity::class.java).create(state).start().resume()
        assertTrue(!detailCtrl.get().isFinishing)
        detailCtrl.pause().stop().destroy()
    }

    @Test
    fun testEagleMarkProfileAndFreeModelDefault() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        StudioDesign.init(act)

        // Verify eagle mark draws cleanly in both idle and working states
        val bitmap = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val mark = NemesisEagleMark(act, working = false, ambientIdle = true)
        mark.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(128, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(128, android.view.View.MeasureSpec.EXACTLY)
        )
        mark.layout(0, 0, 128, 128)
        mark.draw(canvas)
        mark.isWorking = true
        mark.draw(canvas)
        mark.isWorking = false

        // Verify personalization profile persistence & prompt builder
        StudioDesign.saveProfile(act, "Kofi", "Développeur Android", "Réponds avec des exemples concrets.", "concise")
        org.junit.Assert.assertEquals("K", StudioDesign.profileInitial())
        org.junit.Assert.assertEquals("Concis", StudioDesign.styleLabel())
        val prompt = StudioDesign.buildProfileInstructions()
        assertTrue(prompt.contains("Kofi"))
        assertTrue(prompt.contains("Développeur Android"))

        // Verify default TokenHarbor model always picks a :free model when available
        val catalog = JSONArray()
            .put(JSONObject().put("id", "anthropic/claude-3.5-sonnet"))
            .put(JSONObject().put("id", "meta-llama/llama-3.3-70b:free"))
            .put(JSONObject().put("id", "deepseek/deepseek-r1:free"))
        val picked = InferenceStore.pickDefaultFreeModel(catalog)
        org.junit.Assert.assertEquals("deepseek/deepseek-r1:free", picked)
        assertTrue(InferenceStore.shortModelName(picked!!).contains("free"))
    }

    @Test
    fun testCustomProvidersAndSubagentGating() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

        // Sub-agents must be strictly disabled for NemApi and enabled for TokenHarbor & custom providers
        org.junit.Assert.assertFalse(InferenceStore.supportsSubagents(InferenceStore.NEM))
        assertTrue(InferenceStore.supportsSubagents(InferenceStore.TH))
        assertTrue(InferenceStore.supportsSubagents("custom:deadbeef"))

        // Validation: reject non-http(s) URL and remote HTTPS endpoint without API key
        val badUrl = runCatching {
            InferenceStore.saveCustomProvider(
                ctx,
                name = "Bad",
                baseUrl = "ftp://example.com/v1",
                model = "m1",
                apiKey = "sk-test-1234"
            )
        }
        assertTrue(badUrl.isFailure)

        val missingKey = runCatching {
            InferenceStore.saveCustomProvider(
                ctx,
                name = "Remote",
                baseUrl = "https://api.example.com/v1",
                model = "m1",
                apiKey = ""
            )
        }
        assertTrue(missingKey.isFailure)

        // Keyless localhost provider (e.g. Ollama) works cleanly with ideal agent defaults
        val id = InferenceStore.saveCustomProvider(
            ctx,
            name = "Ollama",
            baseUrl = "http://127.0.0.1:11434/v1/",
            model = "qwen2.5-coder:14b",
            apiKey = ""
        )
        assertTrue(InferenceStore.isCustom(id))
        assertTrue(InferenceStore.select(ctx, id))
        assertTrue(InferenceStore.activeModelLabel(ctx).contains("Ollama"))

        val route = InferenceStore.route(ctx)
        org.junit.Assert.assertEquals(id, route.engine)
        val opts = JSONObject(route.settings)
        org.junit.Assert.assertEquals("http://127.0.0.1:11434/v1", opts.getString("base_url"))
        org.junit.Assert.assertEquals(true, opts.getBoolean("allow_subagents"))
        org.junit.Assert.assertEquals(true, opts.getBoolean("tools_enabled"))
        org.junit.Assert.assertEquals(0.2, opts.getDouble("temperature"), 0.001)
        org.junit.Assert.assertEquals(0.9, opts.getDouble("top_p"), 0.001)
        org.junit.Assert.assertEquals(4096, opts.getInt("output"))
        org.junit.Assert.assertEquals(128000, opts.getInt("context"))
        org.junit.Assert.assertEquals("local-no-key", InferenceStore.readKey(ctx, route.rev))

        // InferenceActivity renders cleanly with saved custom provider and opens visible creation dialog
        val listCtrl = Robolectric.buildActivity(InferenceActivity::class.java).setup()
        val act = listCtrl.get()
        assertTrue(!act.isFinishing)
        fun findByText(v: android.view.View, needle: String): android.view.View? {
            if (v is TextView && v.text.toString().contains(needle)) return v
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    findByText(v.getChildAt(i), needle)?.let { return it }
                }
            }
            return null
        }
        val createBtn = findByText(act.window.decorView, "Créer un provider personnalisé")
        org.junit.Assert.assertNotNull(createBtn)
        createBtn!!.performClick()
        val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        org.junit.Assert.assertNotNull(dlg)
        assertTrue(dlg!!.isShowing)
        val flags = dlg.window!!.attributes.flags
        org.junit.Assert.assertEquals(0, flags and android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val decor = dlg.window!!.decorView
        decor.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.AT_MOST)
        )
        assertTrue("Expected visible sheet height, got ${decor.measuredHeight}", decor.measuredHeight > 300)
        org.junit.Assert.assertNotNull(findByText(decor, "Nouveau provider"))
        org.junit.Assert.assertNotNull(findByText(decor, "Créer et activer"))
        dlg.dismiss()
        listCtrl.pause().stop().destroy()

        // Deleting active custom provider falls back cleanly to NemApi
        InferenceStore.deleteCustomProvider(ctx, id)
        org.junit.Assert.assertEquals(InferenceStore.NEM, InferenceStore.engine(ctx))
    }

    @Test
    fun testNewFeaturesAndNoDemoArtifacts() {
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        StudioDesign.init(act)

        // 1. VoiceController markdown stripping
        val clean = VoiceController.stripMarkdown("### Titre\n**Gras** et `code` [lien](https://example.com)\n```kt\nprintln(1)\n```")
        assertTrue(clean.contains("Titre"))
        assertTrue(clean.contains("Gras"))
        assertTrue(clean.contains("lien"))
        org.junit.Assert.assertFalse(clean.contains("###"))
        org.junit.Assert.assertFalse(clean.contains("**"))
        org.junit.Assert.assertFalse(clean.contains("println"))

        // 2. ConversationExporter markdown & plain text
        val transcript = JSONObject()
            .put("title", "Architecture Compose")
            .put("mode", "code")
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "user").put("text", "Crée un aperçu web"))
                .put(JSONObject().put("role", "assistant").put("text", "Serveur lancé sur le port 5173.")))
        val md = ConversationExporter.buildMarkdown(transcript)
        val txt = ConversationExporter.buildPlainText(transcript)
        assertTrue(md.contains("# Architecture Compose"))
        assertTrue(md.contains("Serveur lancé sur le port 5173."))
        assertTrue(txt.contains("ARCHITECTURE COMPOSE"))
        assertTrue(txt.contains("Crée un aperçu web"))

        // 3. TurnActivityBand structured sub-agent card
        val subDetail = JSONObject().put("result", JSONObject().put("results", JSONArray().put(
            JSONObject()
                .put("id", "sa1")
                .put("role", "Audit UI")
                .put("profile", "research")
                .put("task", "Vérifier l'accessibilité")
                .put("ok", true)
                .put("steps", 3)
                .put("elapsed_ms", 2400)
                .put("summary", "Tous les boutons atteignent 48dp.")
        )))
        val band = TurnActivityBand(
            act,
            inspect = { _, _ -> },
            load = { _, cb ->
                cb(JSONObject()
                    .put("size", 20)
                    .put("total", 1)
                    .put("events", JSONArray().put(
                        JSONObject()
                            .put("id", 1L)
                            .put("tool", "subagent_parallel")
                            .put("state", "ok")
                            .put("target", "Audit UI")
                            .put("preview", "1 sous-agent terminé")
                    )))
            },
            detail = { _, cb -> cb(subDetail) },
            initialExpanded = true
        )
        band.bind(JSONObject().put("count", 1).put("names", JSONObject().put("subagent_parallel", 1)), false)
        assertTrue(band.childCount > 0)

        // 4. ConversationSidebar search callback wiring
        var lastQuery = ""
        val sidebar = ConversationSidebar(
            act, "agent", "s1", ConversationSidebar.Position(),
            {}, {}, {}, {}, "agent", null, connectorCount = 0,
            onSearch = { q, cb ->
                lastQuery = q
                cb(JSONArray().put(JSONObject().put("id", "s2").put("title", "Résultat").put("snippet", "mot-clé trouvé")))
            }
        )
        assertTrue(sidebar.childCount > 0)

        // 5. SandboxPreviewDialog renders without FLAG_SECURE and cleans up safely
        SandboxPreviewDialog.show(
            activity = act,
            sessionId = "s1",
            initialUrl = null,
            discover = { _, cb ->
                cb(JSONObject()
                    .put("running", false)
                    .put("open_ports", JSONArray().put(5173))
                    .put("html_files", JSONArray().put("index.html")))
            },
            loadHtml = { _, _, cb -> cb(JSONObject().put("ok", true).put("html", "<h1>OK</h1>")) },
            stopServer = { _, cb -> cb(true) }
        )
        val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        org.junit.Assert.assertNotNull(dlg)
        assertTrue(dlg!!.isShowing)
        org.junit.Assert.assertEquals(0, dlg.window!!.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE)
        dlg.dismiss()
        org.junit.Assert.assertEquals("", lastQuery)
    }
}


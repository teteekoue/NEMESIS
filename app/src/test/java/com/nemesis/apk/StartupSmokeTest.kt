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
}

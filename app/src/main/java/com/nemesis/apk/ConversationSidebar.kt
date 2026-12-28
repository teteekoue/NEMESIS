package com.nemesis.apk

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

/**
 * Claude-style navigation drawer (phone) and permanent rail (tablet).
 * Clean header, primary navigation rows, scrollable history taking remaining height,
 * and pinned connectors/automations/settings footer.
 */
internal class ConversationSidebar(
    ctx: Context,
    private val selected: String,
    private val sid: String?,
    private val previous: Position,
    private val go: (String) -> Unit,
    private val open: (JSONObject) -> Unit,
    private val options: (JSONObject) -> Unit,
    close: (() -> Unit)?,
    private val sectionKey: String = selected,
    private val project: String? = null,
    private val connectorCount: Int = 0,
    private val onSearch: ((String, (JSONArray) -> Unit) -> Unit)? = null
) : LinearLayout(ctx) {

    data class Position(val query: String = "", val first: Int = 0, val offset: Int = 0)

    val positionKey = "$sectionKey:${project.orEmpty()}"
    private val ui = StudioDesign
    private val source = mutableListOf<JSONObject>()
    private var visible = listOf<JSONObject>()
    private var loaded = false
    private val searchHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingSearch: Runnable? = null
    private var searchSerial = 0

    private val search = EditText(ctx)
    private val clearSearchBtn = FrameLayout(ctx)
    private val threads = ListView(ctx)
    private val countBadge = TextView(ctx)
    private val empty = text("Chargement…", 13.5f, ui.muted)

    private fun dp(n: Int) = ui.dp(context, n)
    private fun lp(w: Int = -1, h: Int = -2, weight: Float = 0f) =
        LayoutParams(if (w < 0) w else dp(w), if (h < 0) h else dp(h), weight)

    private fun col() = LinearLayout(context).apply { orientation = VERTICAL }
    private fun row() = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun text(s: String, size: Float, c: Int, bold: Boolean = false, serif: Boolean = false) =
        TextView(context).apply {
            text = s
            textSize = size
            setTextColor(c)
            includeFontPadding = false
            typeface = when {
                serif -> ui.displayMedium
                bold -> ui.medium
                else -> ui.body
            }
        }

    private fun gap(n: Int) = View(context).apply { layoutParams = lp(1, n) }
    private fun hideIme() {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(windowToken, 0)
    }

    private fun navChip(key: String, title: String, glyph: String): View {
        val active = key == selected
        val iconColor = if (active) ui.clay else ui.muted
        val textColor = if (active) ui.clay else ui.muted
        return col().apply {
            isFocusable = true
            isClickable = true
            isSelected = active
            contentDescription = title
            gravity = Gravity.CENTER
            minimumHeight = dp(52)
            setPadding(dp(2), dp(6), dp(2), dp(6))
            background = ui.ripple(context, if (active) ui.tint else Color.TRANSPARENT, 11, if (active) ui.edge else null)
            addView(StudioGlyph(context, glyph, iconColor), lp(18, 18))
            addView(gap(3))
            addView(
                text(title, 10f, textColor, bold = active).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                }
            )
            setOnClickListener {
                hideIme()
                go(key)
            }
        }
    }

    private fun footerChip(key: String, title: String, glyph: String, trailingBadge: String? = null): View {
        val active = key == selected
        val iconColor = if (active) ui.clay else ui.muted
        val textColor = if (active) ui.ink else ui.inkSoft
        return row().apply {
            isFocusable = true
            isClickable = true
            isSelected = active
            contentDescription = title
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = ui.ripple(context, if (active) ui.tint else ui.surface, 11, ui.edge)
            addView(StudioGlyph(context, glyph, iconColor), lp(16, 16))
            addView(View(context), lp(6, 1))
            addView(
                text(title, 11.5f, textColor, bold = active).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
            )
            if (!trailingBadge.isNullOrBlank()) {
                addView(View(context), lp(5, 1))
                addView(ui.badge(context, trailingBadge, if (active) ui.clay else ui.muted, if (active) ui.surface else ui.surfaceWarm, ui.edge))
            }
            setOnClickListener {
                hideIme()
                go(key)
            }
        }
    }

    private data class Holder(
        val name: TextView,
        val tag: TextView,
        val pinIcon: View,
        val main: LinearLayout,
        val more: FrameLayout
    )

    private val adapter = object : BaseAdapter() {
        override fun getCount() = visible.size
        override fun getItem(i: Int) = visible[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, convert: View?, parent: ViewGroup): View {
            val shell = convert as? LinearLayout ?: row().apply {
                minimumHeight = dp(48)
                setPadding(dp(2), dp(1), dp(2), dp(1))
                val pinIcon = StudioGlyph(context, "pin", ui.clay)
                val name = text("", 14f, ui.ink, bold = false).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val tag = text("", 11.5f, ui.muted).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val topRow = row().apply {
                    addView(pinIcon, lp(13, 13).apply { marginEnd = dp(5) })
                    addView(name, lp(0, -2, 1f))
                }
                val titles = col().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    isFocusable = true
                    isClickable = true
                    setPadding(dp(10), dp(7), dp(4), dp(7))
                    background = ui.ripple(context, Color.TRANSPARENT, 10)
                    addView(topRow)
                    addView(gap(2))
                    addView(tag)
                }
                val more = FrameLayout(context).apply {
                    isFocusable = true
                    isClickable = true
                    background = ui.ripple(context, Color.TRANSPARENT, 10)
                    addView(StudioGlyph(context, "more", ui.muted), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                }
                addView(titles, lp(0, -2, 1f).apply { minimumHeight = dp(48) })
                addView(more, lp(48, 48))
                this.tag = Holder(name, tag, pinIcon, titles, more)
            }
            val h = shell.tag as Holder
            val t = getItem(i)
            val title = t.optString("title").ifBlank { "Nouvelle discussion" }
            val active = t.optString("id") == sid
            val pinned = t.optInt("pinned") == 1
            h.name.text = title
            h.name.setTextColor(if (active) ui.clay else ui.ink)
            h.name.typeface = if (active) ui.medium else ui.body
            h.pinIcon.visibility = if (pinned) View.VISIBLE else View.GONE
            val snippet = t.optString("snippet").trim()
            val subtitleParts = buildList {
                add(
                    when {
                        sectionKey == "projects" -> t.optString("project_name").ifBlank { "Projet" }
                        t.optString("mode") == "code" -> "Code"
                        else -> "Agent"
                    }
                )
                if (pinned) add("Épinglée")
                if (t.optInt("uncertain") == 1) add("À vérifier")
            }
            h.tag.text = if (snippet.isNotBlank() && search.text.isNotBlank()) "« $snippet »" else subtitleParts.joinToString(" · ")
            shell.background = ui.rounded(context, if (active) ui.tint else Color.TRANSPARENT, 11)
            h.main.contentDescription = "$title, ${h.tag.text}"
            h.main.setOnClickListener { hideIme(); open(t) }
            h.main.setOnLongClickListener { hideIme(); options(t); true }
            h.more.contentDescription = "Options de la discussion $title"
            h.more.setOnClickListener { hideIme(); options(t) }
            return shell
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(ui.rail)
        isFocusableInTouchMode = true
        isClickable = true

        // 1. Compact Header: Logo + Wordmark + New Chat button + optional Close button.
        val header = row().apply {
            setPadding(dp(14), dp(8), dp(6), dp(4))
            minimumHeight = dp(52)
        }
        header.addView(NemesisEagleMark(context), lp(26, 26))
        header.addView(View(context), lp(8, 1))
        header.addView(text("NEMESIS", 19.5f, ui.ink, serif = true).apply { letterSpacing = -0.02f }, lp(0, -2, 1f))
        val newBtn = FrameLayout(context).apply {
            isFocusable = true
            isClickable = true
            contentDescription = "Nouvelle discussion"
            background = ui.ripple(context, ui.tint, 12, ui.edge)
            addView(StudioGlyph(context, "new", ui.clay), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            setOnClickListener { hideIme(); go("new") }
        }
        header.addView(newBtn, lp(48, 48).apply { if (close != null) marginEnd = dp(4) })
        if (close != null) {
            val closeBtn = FrameLayout(context).apply {
                isFocusable = true
                isClickable = true
                contentDescription = "Fermer le menu"
                background = ui.ripple(context, Color.TRANSPARENT, 12)
                addView(StudioGlyph(context, "close", ui.muted), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
                setOnClickListener { hideIme(); close() }
            }
            header.addView(closeBtn, lp(48, 48))
        }
        addView(header)

        // 2. Compact Top Controls: Search pill + 1 horizontal 5-item nav strip.
        val top = col().apply { setPadding(dp(10), dp(2), dp(10), dp(6)) }

        val searchBox = row().apply {
            setPadding(dp(11), 0, dp(4), 0)
            background = ui.rounded(context, ui.surface, 12, ui.edge)
            minimumHeight = dp(48)
        }
        searchBox.addView(StudioGlyph(context, "search", ui.muted), lp(16, 16))
        searchBox.addView(View(context), lp(7, 1))
        search.apply {
            id = R.id.sidebar_search
            hint = "Rechercher…"
            contentDescription = "Rechercher une discussion"
            textSize = 13.5f
            typeface = ui.body
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setTextColor(ui.ink)
            setHintTextColor(ui.muted)
            background = null
            setPadding(0, dp(6), 0, dp(6))
            setText(previous.query)
            setSelection(length())
            setOnEditorActionListener { _, a, _ ->
                if (a == EditorInfo.IME_ACTION_SEARCH) { hideIme(); true } else false
            }
        }
        searchBox.addView(search, lp(0, 48, 1f))
        clearSearchBtn.apply {
            contentDescription = "Effacer la recherche"
            isClickable = true
            isFocusable = true
            background = ui.ripple(context, Color.TRANSPARENT, 99)
            visibility = if (previous.query.isNotEmpty()) View.VISIBLE else View.GONE
            addView(StudioGlyph(context, "close", ui.muted), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
            setOnClickListener { search.setText("") }
        }
        searchBox.addView(clearSearchBtn, lp(40, 48))
        top.addView(searchBox)
        top.addView(gap(6))

        val navGroup = row().apply {
            id = R.id.sidebar_quick
            gravity = Gravity.CENTER_VERTICAL
        }
        navGroup.addView(navChip("agent", "Agent", "agent"), lp(0, -2, 1f))
        navGroup.addView(navChip("code", "Code", "code"), lp(0, -2, 1f).apply { marginStart = dp(2) })
        navGroup.addView(navChip("study", "Étude", "graduation"), lp(0, -2, 1f).apply { marginStart = dp(2) })
        navGroup.addView(navChip("projects", "Projets", "projects"), lp(0, -2, 1f).apply { marginStart = dp(2) })
        navGroup.addView(navChip("files", "Fichiers", "layers"), lp(0, -2, 1f).apply { marginStart = dp(2) })
        top.addView(navGroup)
        addView(top)

        addView(ui.divider(context, 12))

        // 3. Scrollable History Section (takes ALL remaining vertical space).
        val mid = col().apply {
            id = R.id.sidebar_history
            setPadding(dp(10), dp(10), dp(10), dp(4))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val histHead = row().apply { setPadding(dp(8), 0, dp(6), dp(6)) }
        val histLabel = when (sectionKey) {
            "code" -> "RÉCENTS · CODE"
            "projects" -> if (project != null) "DISCUSSIONS DU PROJET" else "PROJETS"
            else -> "RÉCENTS"
        }
        histHead.addView(text(histLabel, 10.5f, ui.muted, bold = true).apply { letterSpacing = 0.08f }, lp(0, -2, 1f))
        countBadge.apply {
            textSize = 10.5f
            typeface = ui.medium
            setTextColor(ui.muted)
            includeFontPadding = false
        }
        histHead.addView(countBadge)
        mid.addView(histHead)

        val stage = FrameLayout(context)
        threads.apply {
            id = R.id.sidebar_threads
            divider = null
            dividerHeight = dp(2)
            isVerticalScrollBarEnabled = true
            isFastScrollEnabled = true
            selector = ColorDrawable(Color.TRANSPARENT)
            this.adapter = this@ConversationSidebar.adapter
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        }
        stage.addView(threads, FrameLayout.LayoutParams(-1, -1))
        empty.apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        stage.addView(empty, FrameLayout.LayoutParams(-1, -1))
        threads.emptyView = empty
        mid.addView(stage, lp(-1, 0, 1f))
        addView(mid, lp(-1, 0, 1f))

        addView(ui.divider(context, 14))

        // 4. Compact Footer: Connecteurs + Automatisations side-by-side + profile row.
        val foot = col().apply {
            id = R.id.sidebar_tools
            setPadding(dp(10), dp(6), dp(10), dp(8))
        }
        val toolRow = row().apply {
            addView(
                footerChip("connectors", "Connecteurs", "plug", if (connectorCount > 0) connectorCount.toString() else null),
                lp(0, -2, 1f).apply { marginEnd = dp(3) }
            )
            addView(
                footerChip("automations", "Tâches auto", "clock"),
                lp(0, -2, 1f).apply { marginStart = dp(3) }
            )
        }
        foot.addView(toolRow)
        foot.addView(gap(6))

        val profileRow = row().apply {
            minimumHeight = dp(50)
            setPadding(dp(8), dp(5), dp(4), dp(5))
            background = ui.ripple(context, ui.surface, 13, ui.edge)
            isFocusable = true
            isClickable = true
            contentDescription = "Paramètres de NEMESIS"
            setOnClickListener { hideIme(); go("settings") }
        }
        val fbUser = NemesisAuthManager.currentUser()
        val isLocalMode = fbUser == null && AccountScope.isLocalMode(context)
        val displayUser = ui.userName.ifBlank { fbUser?.displayName.orEmpty().ifBlank { if (isLocalMode) "Utilisateur Local" else "NEMESIS" } }
        val displaySub = if (isLocalMode) "Mode local · sans cloud" else ui.userRole.ifBlank { fbUser?.email.orEmpty().ifBlank { "Compte Google actif" } }
        val avatarInitial = displayUser.trim().firstOrNull()?.uppercaseChar()?.toString() ?: ui.profileInitial()
        profileRow.addView(
            ProfileAvatar.create(
                context = context,
                photoUrl = fbUser?.photoUrl?.toString(),
                fallbackInitial = avatarInitial,
                sizeDp = 32,
                radiusDp = 99,
                description = "Photo de profil de $displayUser"
            ),
            lp(32, 32)
        )
        profileRow.addView(View(context), lp(9, 1))
        val profileTexts = col().apply {
            addView(text(displayUser, 13.5f, ui.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            addView(text(displaySub, 11f, ui.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        }
        profileRow.addView(profileTexts, lp(0, -2, 1f))
        val settingsIcon = FrameLayout(context).apply {
            addView(StudioGlyph(context, "settings", ui.muted), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }
        profileRow.addView(settingsIcon, lp(40, 40))
        foot.addView(profileRow)
        addView(foot)

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun afterTextChanged(s: Editable?) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {
                val q = s?.toString().orEmpty()
                clearSearchBtn.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                filter()
                threads.setSelection(0)
                pendingSearch?.let { searchHandler.removeCallbacks(it) }
                val cb = onSearch
                if (cb != null && q.trim().length >= 2) {
                    val ticket = ++searchSerial
                    val run = Runnable {
                        cb(q.trim()) { matches ->
                            if (ticket != searchSerial || !isAttachedToWindow) return@cb
                            val list = mutableListOf<JSONObject>()
                            for (i in 0 until matches.length()) {
                                matches.optJSONObject(i)?.let { list.add(it) }
                            }
                            visible = list
                            countBadge.text = if (visible.isNotEmpty()) visible.size.toString() else ""
                            empty.text = if (visible.isEmpty()) "Aucun résultat pour « ${q.trim()} »." else ""
                            adapter.notifyDataSetChanged()
                        }
                    }
                    pendingSearch = run
                    searchHandler.postDelayed(run, 220L)
                }
            }
        })
    }

    override fun onDetachedFromWindow() {
        pendingSearch?.let { searchHandler.removeCallbacks(it) }
        super.onDetachedFromWindow()
    }

    fun bind(items: JSONArray) {
        source.clear()
        for (i in 0 until items.length()) {
            val t = items.optJSONObject(i) ?: continue
            val own = when (sectionKey) {
                "projects" -> !t.isNull("project_id") && (project == null || t.optString("project_id") == project)
                "code" -> t.isNull("project_id") && t.optString("mode") == "code"
                else -> t.isNull("project_id") && t.optString("mode") in setOf("work", "chat")
            }
            if (own) source.add(t)
        }
        loaded = true
        filter()
        if (previous.query == search.text.toString() && visible.isNotEmpty()) {
            threads.setSelectionFromTop(previous.first.coerceIn(0, visible.lastIndex), previous.offset)
        }
    }

    fun failed() {
        loaded = true
        source.clear()
        filter()
        empty.text = "Historique indisponible. Rouvrez le menu."
    }

    private fun filter() {
        val q = search.text.toString().trim()
        visible = if (q.isEmpty()) source.toList() else source.filter {
            it.optString("title").contains(q, true) || it.optString("snippet").contains(q, true)
        }
        countBadge.text = if (loaded && visible.isNotEmpty()) visible.size.toString() else ""
        empty.text = when {
            !loaded -> "Chargement…"
            q.isEmpty() -> "Aucune discussion pour le moment."
            else -> "Aucune discussion trouvée."
        }
        adapter.notifyDataSetChanged()
    }

    fun position() = if (loaded) {
        Position(search.text.toString(), threads.firstVisiblePosition.coerceAtLeast(0), threads.getChildAt(0)?.top ?: 0)
    } else {
        previous.copy(query = search.text.toString())
    }
}

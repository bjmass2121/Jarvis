package com.bhupendra.jarvis

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Coder: a panel of its own, separate from AI Chat. It has the GitHub connection, numbered projects (Project 1, Project 2, ...)
 * and, inside every project, its own Agent, Run code, Preview and APK / Link. Nothing is shared between projects.
 */
class CoderPanel(private val act: Activity) : FrameLayout(act) {
    /** The project agent: the chat with mic, + button, model picker and send. Coding models only. */
    val agent = AiChatPanel(act, true)

    private val BG = 0xFFFAFAFA.toInt(); private val TEXT = 0xFF13343B.toInt(); private val DIM = 0xFF6B7B80.toInt()
    private val LINE = 0xFFE4E4E0.toInt(); private val ACCENT = 0xFF20808D.toInt()
    private val prefs = act.getSharedPreferences("coder", 0)

    private fun dp(n: Int) = (n * act.resources.displayMetrics.density).toInt()
    private fun round(fill: Int, stroke: Int, r: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke) }
    private fun dlg() = AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
    private fun toast(s: String) = Toast.makeText(act, s, Toast.LENGTH_LONG).show()
    private fun ui(f: () -> Unit) { android.os.Handler(android.os.Looper.getMainLooper()).post { f() } }
    private fun txt(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(act).apply {
        this.text = s; textSize = size; setTextColor(color); typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }
    private fun pill(s: String, primary: Boolean = false, f: () -> Unit) = TextView(act).apply {
        this.text = s; textSize = 13.5f; typeface = Typeface.create("sans-serif", if (primary) Typeface.BOLD else Typeface.NORMAL)
        setTextColor(if (primary) 0xFFFFFFFF.toInt() else TEXT); gravity = Gravity.CENTER; setPadding(dp(14), dp(10), dp(14), dp(10))
        background = round(if (primary) ACCENT else 0xFFFFFFFF.toInt(), if (primary) 0 else LINE, 20); isClickable = true; setOnClickListener { f() }
    }

    private val home = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
    private val ghStatus = txt("", 12.5f, DIM)
    private val listCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private val projScreen = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(4), dp(10), dp(2)); visibility = View.GONE }
    private val nameTv = txt("", 17f, TEXT, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val subTv = txt("", 11f, DIM).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val stateTv = txt("", 12f, 0xFF8A5A00.toInt()).apply { visibility = View.GONE; setPadding(dp(10), dp(4), dp(10), dp(4)) }
    private val tabRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
    private val tabViews = ArrayList<TextView>()
    private val content = FrameLayout(act)
    private var cur: RunnerStore.Proj? = null
    private var tab = 0
    private var connecting = false

    init {
        isClickable = true; isFocusable = true; fitsSystemWindows = true
        setBackgroundColor(BG)

        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(pill("Close") { close() })
        val tt = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        tt.addView(txt("Coder", 22f, TEXT, true)); tt.addView(txt("Projects, agent, run, preview and APK", 11.5f, DIM))
        head.addView(tt, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        home.addView(head)

        val gh = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; background = round(0xFFFFFFFF.toInt(), LINE, 16); setPadding(dp(14), dp(12), dp(14), dp(12)) }
        gh.addView(txt("GitHub", 15f, TEXT, true))
        gh.addView(ghStatus, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        gh.addView(pill("GitHub token") { tokenDialog() }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        home.addView(gh, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        home.addView(pill("+ Create project", true) { createProject() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        home.addView(txt("Projects", 13f, DIM, true), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })
        home.addView(ScrollView(act).apply { addView(listCol) }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(6) })
        addView(home, FrameLayout.LayoutParams(-1, -1))

        val ph = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        ph.addView(pill("Back") { showHome() }.apply { textSize = 12.5f; setPadding(dp(12), dp(6), dp(12), dp(6)) })
        val pt = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        nameTv.setOnClickListener { renameDialog() }
        pt.addView(nameTv); pt.addView(subTv)
        ph.addView(pt, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12); rightMargin = dp(8) })
        ph.addView(pill("Name") { renameDialog() }.apply { textSize = 12.5f; setPadding(dp(12), dp(6), dp(12), dp(6)) })
        projScreen.addView(ph)
        projScreen.addView(stateTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        val names = listOf("AI Panel", "Run code", "Preview", "APK / Link")
        for ((i, n) in names.withIndex()) {
            val v = pill(n) { select(i) }.apply { textSize = 12f; setPadding(dp(2), dp(7), dp(2), dp(7)) }
            tabViews.add(v)
            tabRow.addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i < names.size - 1) rightMargin = dp(6) })
        }
        projScreen.addView(tabRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        content.addView(agent, FrameLayout.LayoutParams(-1, -1))
        projScreen.addView(content, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(4) })
        addView(projScreen, FrameLayout.LayoutParams(-1, -1))

        agent.onBuilt = { p -> ui { afterBuild(p) } }
        visibility = View.GONE
        refreshGh()
    }

    /** The agent finished: show the result straight away (programs run, apps and websites open in Preview). The user then decides: change something, or ask for the APK. */
    private fun afterBuild(p: RunnerStore.Proj) {
        if (cur?.id != p.id || tab != 0) return
        val program = RunnerStore.webEntry(p) == null && !RunnerStore.isAndroidProject(p)
        if (program) { select(1); agent.runProgram() } else select(2)
    }

    fun isOpen() = visibility == View.VISIBLE

    fun open() {
        refreshGh(); refreshHome(); showHome()
        visibility = View.VISIBLE; bringToFront(); alpha = 0f; translationY = dp(24).toFloat(); animate().alpha(1f).translationY(0f).setDuration(200).start()
    }

    /** From a notification: open that project directly. */
    fun openById(id: String) {
        val p = RunnerStore.proj(id) ?: return
        if (!isOpen()) { visibility = View.VISIBLE; bringToFront() }
        openProject(p)
    }

    fun close() {
        visibility = View.GONE
        (act.getSystemService(Activity.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0)
    }

    fun onBack(): Boolean {
        if (!isOpen()) return false
        if (projScreen.visibility == View.VISIBLE) {
            if (tab != 0) select(0) else showHome()
            return true
        }
        close(); return true
    }

    // ---------- home ----------
    private fun showHome() {
        agent.showAgent()
        cur = null
        projScreen.visibility = View.GONE; home.visibility = View.VISIBLE
        refreshHome()
    }

    private fun refreshGh() {
        val tok = ApkBuilder.token
        if (connecting) { ghStatus.text = "Connecting..."; ghStatus.setTextColor(DIM); return }
        if (tok.isBlank()) { ghStatus.text = "Not connected. The token is used only when you ask for an APK: then the project gets its own repository and GitHub builds it."; ghStatus.setTextColor(DIM) }
        else {
            val login = prefs.getString("login", "") ?: ""
            ghStatus.text = "Connected" + (if (login.isNotBlank()) " as $login" else "") + ". A project gets its own repository only when you build its APK."
            ghStatus.setTextColor(0xFF1B5E20.toInt())
        }
    }

    private fun looksLikeToken(s: String) = Regex("^(ghp_|github_pat_|gho_|ghu_|ghs_|ghr_)[A-Za-z0-9_]{20,}$").matches(s)

    private fun tokenDialog() {
        val e = EditText(act).apply {
            hint = "ghp_... or github_pat_..."; setSingleLine(true); setTextColor(0xFF000000.toInt()); setHintTextColor(DIM); textSize = 15f
            background = round(0xFFF6F6F3.toInt(), LINE, 12); setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val box = FrameLayout(act).apply { setPadding(dp(20), dp(8), dp(20), dp(4)); addView(e, FrameLayout.LayoutParams(-1, -2)) }
        val d = dlg().setTitle("GitHub token")
            .setMessage("Paste a token with 'repo' and 'workflow' access. Coder connects the moment a valid token is pasted. It is stored only on this phone.")
            .setView(box)
            .setPositiveButton("Connect") { _, _ -> val s = e.text.toString().trim(); if (s.length >= 20) connect(s) else toast("That does not look like a GitHub token") }
            .setNeutralButton("Create token") { _, _ -> try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/tokens/new?scopes=repo,workflow&description=Jarvis%20Coder"))) } catch (_: Exception) { } }
            .setNegativeButton("Cancel", null).create()
        var fired = false
        e.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val v = s?.toString()?.trim().orEmpty()
                if (!fired && looksLikeToken(v)) { fired = true; d.dismiss(); connect(v) }
            }
        })
        d.show()
    }

    private fun connect(tok: String) {
        if (connecting) return
        connecting = true; refreshGh()
        Thread {
            try {
                val r = ApkBuilder.connect(tok) { }
                val login = Regex("connected as ([A-Za-z0-9-]+)").find(r)?.groupValues?.get(1) ?: ""
                prefs.edit().putString("login", login).apply()
                ui { connecting = false; refreshGh(); toast(r) }
            } catch (ex: Exception) {
                ui { connecting = false; refreshGh(); toast("The token was not accepted: " + (ex.message ?: "unknown error")) }
            }
        }.start()
    }

    private fun createProject() {
        val n = RunnerStore.nextNum()
        val p = RunnerStore.create("Project $n")
        RunnerStore.rename(p, "Project $n")
        openProject(p)
    }

    private fun refreshHome() {
        listCol.removeAllViews()
        val list = RunnerStore.list().sortedBy { RunnerStore.num(it) }
        if (list.isEmpty()) { listCol.addView(txt("No projects yet. Tap Create project.", 14f, DIM).apply { setPadding(0, dp(20), 0, 0) }); return }
        for (p in list) {
            val m = RunnerStore.meta(p)
            val running = JobCenter.isRunning(p.id)
            val state = if (running) "In progress" else when (m.optString("state")) { "done" -> "Ready"; "failed" -> "Needs attention"; else -> "" }
            val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = round(0xFFFFFFFF.toInt(), LINE, 14); setPadding(dp(14), dp(10), dp(8), dp(10)); isClickable = true; setOnClickListener { openProject(p) } }
            val tx = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            tx.addView(txt(p.name, 15f, TEXT, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            tx.addView(txt(RunnerStore.kindOf(p) + "  \u2022  " + RunnerStore.files(p).size + " files" + (if (state.isNotEmpty()) "  \u2022  $state" else ""), 11.5f, DIM))
            row.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(pill("Delete") {
                dlg().setTitle("Delete " + p.name + "?").setMessage("Its files and chat are removed and anything still running for it is stopped. Its GitHub repository is not deleted.")
                    .setPositiveButton("Delete") { _, _ -> agent.deleteProject(p); refreshHome() }.setNegativeButton("Cancel", null).show()
            }.apply { setTextColor(0xFFB3261E.toInt()); textSize = 12.5f; setPadding(dp(10), dp(8), dp(10), dp(8)) })
            listCol.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    // ---------- one project ----------
    private fun openProject(p: RunnerStore.Proj) {
        cur = p
        nameTv.text = p.name
        home.visibility = View.GONE; projScreen.visibility = View.VISIBLE
        agent.bind(p)
        select(0)
        refreshInfo()
        removeCallbacks(poll); postDelayed(poll, 2500)
    }

    private val poll: Runnable = object : Runnable {
        override fun run() { if (isOpen() && cur != null) { refreshInfo(); postDelayed(this, 2500) } }
    }

    private fun refreshInfo() {
        val p = cur ?: return
        val repo = RunnerStore.repoOf(p)
        subTv.text = if (repo.isNotBlank()) "Repository: $repo" else "Repository: created when you build the APK"
        val m = RunnerStore.meta(p)
        val tx = m.optString("stext")
        val running = JobCenter.isRunning(p.id)
        when {
            running -> stateTv.visibility = View.GONE // the Agent tab already shows the live progress
            m.optString("state") == "failed" -> { stateTv.text = "Needs attention: $tx"; stateTv.setTextColor(0xFFB3261E.toInt()); stateTv.background = round(0xFFFBE4E1.toInt(), 0, 10); stateTv.visibility = View.VISIBLE }
            else -> stateTv.visibility = View.GONE
        }
    }

    private fun renameDialog() {
        val p = cur ?: return
        val e = EditText(act).apply {
            setText(p.name); setSelection(p.name.length); setSingleLine(true); setTextColor(0xFF000000.toInt()); textSize = 15f
            background = round(0xFFF6F6F3.toInt(), LINE, 12); setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val box = FrameLayout(act).apply { setPadding(dp(20), dp(8), dp(20), dp(4)); addView(e, FrameLayout.LayoutParams(-1, -2)) }
        dlg().setTitle("Project name").setView(box)
            .setPositiveButton("Save") { _, _ -> val s = e.text.toString().trim(); if (s.isNotEmpty()) { RunnerStore.rename(p, s); nameTv.text = p.name } }
            .setNegativeButton("Cancel", null).show()
    }

    private fun select(i: Int) {
        val p = cur ?: return
        tab = i
        for ((k, v) in tabViews.withIndex()) {
            val on = k == i
            v.background = round(if (on) ACCENT else 0xFFFFFFFF.toInt(), if (on) 0 else LINE, 20)
            v.setTextColor(if (on) 0xFFFFFFFF.toInt() else TEXT)
        }
        (act.getSystemService(Activity.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0)
        if (i == 0) agent.showAgent() else agent.showRunner(p, i)
    }

    // ---------- what Jarvis (voice / typed commands) can see and do ----------
    private val tabNames = listOf("AI Panel", "Run code", "Preview", "APK / Link")
    fun hasProject() = cur != null && projScreen.visibility == View.VISIBLE
    fun describe(): String {
        if (!isOpen()) return "Coder is closed"
        val gh = if (ApkBuilder.token.isBlank()) "GitHub not connected" else "GitHub connected"
        val p = cur
        if (p == null || projScreen.visibility != View.VISIBLE) {
            val list = RunnerStore.list().sortedBy { RunnerStore.num(it) }
            return "Coder home; $gh; projects: " + (if (list.isEmpty()) "none" else list.joinToString(", ") { it.name + (if (JobCenter.isRunning(it.id)) " (in progress)" else "") })
        }
        return "Coder > ${p.name} > ${tabNames.getOrElse(tab) { "AI Panel" }} tab; $gh; ${agent.describe()}" +
            (if (JobCenter.isRunning(p.id)) "; project work in progress: " + RunnerStore.meta(p).optString("stext") else "")
    }
    fun newProjectNow() { createProject() }
    fun openProjectNum(n: Int): String {
        val p = RunnerStore.list().firstOrNull { RunnerStore.num(it) == n } ?: return "Project $n nahi mila."
        openProject(p); return p.name + " khol diya."
    }
    fun pickTab(i: Int): Boolean { if (!hasProject()) return false; select(i); return true }
    fun askToken() { tokenDialog() }
    fun buildApkNow(): String { if (!hasProject()) return "Pehle koi project kholiye."; select(3); agent.uiBuildApk(); return "APK build shuru kar rahe hain; confirm karne ka box khula hai." }
    fun renameCurrent(name: String): String {
        val p = cur ?: return "Pehle koi project kholiye."
        RunnerStore.rename(p, name); nameTv.text = p.name; return "Project ka naam ${p.name} rakh diya."
    }
    fun sendToAgent(text: String): Boolean { if (!hasProject()) return false; select(0); agent.submit(text); return true }
}

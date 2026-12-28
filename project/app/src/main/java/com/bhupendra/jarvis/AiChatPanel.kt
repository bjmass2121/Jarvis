package com.bhupendra.jarvis

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.webkit.MimeTypeMap
import android.widget.HorizontalScrollView
import android.graphics.drawable.ColorDrawable
import android.view.Window
import android.graphics.BitmapFactory
import android.graphics.LinearGradient
import android.graphics.Shader
import android.view.ViewOutlineProvider
import android.graphics.Outline
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.ImageView
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.text.Layout
import android.text.InputType
import android.text.Selection
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.AlignmentSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.util.Linkify
import android.util.Base64
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection

/** A normal AI chat screen (like ChatGPT): attach, model, mic, send, saved history, edit/retry, PDF of the whole chat. */
class AiChatPanel(private val act: Activity, private val coder: Boolean = false) : FrameLayout(act) {
    companion object {
        const val REQ_PICK = 4421; const val REQ_VOICE = 4422
        /** Chats that still have a build running (kept outside any one screen, so a re-created screen still knows). */
        val activeChats = java.util.concurrent.ConcurrentHashMap<String, Int>()
        const val CODER_HINT = "Coding, apps and websites are now built in **Coder** (a separate panel next to AI Chat). Open Coder on the home screen, tap Create project, and give the prompt to that project's Agent. AI Chat is only for conversation, questions, study and research."
    }
    private fun ui(f: () -> Unit) { android.os.Handler(android.os.Looper.getMainLooper()).post { f() } }
    private fun curModel(): String = if (coder) AiChatEngine.codingModelSpec() else Prefs.chatModel

    private val BG = 0xFFFAFAFA.toInt(); private val TEXT = 0xFF13343B.toInt(); private val DIM = 0xFF6B7B80.toInt()
    private val BUBBLE = 0xFFEEEEEA.toInt(); private val LINE = 0xFFE4E4E0.toInt(); private val ACCENT = 0xFF20808D.toInt()
    private val FLAG = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE

    private fun dlg() = AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)

    /** Clean white rounded menu (instead of the black system list). */
    private fun sheet(title: String?, items: List<String>, onPick: (Int) -> Unit) {
        val d = android.app.Dialog(act)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; background = round(0xFFFFFFFF.toInt(), LINE, 22); setPadding(dp(8), dp(12), dp(8), dp(8)) }
        if (title != null) card.addView(TextView(act).strong().apply { text = title; textSize = 16f; setTextColor(TEXT); setPadding(dp(14), dp(4), dp(14), dp(10)) })
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        items.forEachIndexed { i, t ->
            if (t.startsWith("\u00A7")) {
                col.addView(TextView(act).strong().apply { text = t.removePrefix("\u00A7"); textSize = 12.5f; setTextColor(ACCENT); setPadding(dp(14), dp(14), dp(14), dp(4)) })
                return@forEachIndexed
            }
            if (i > 0 && !items[i - 1].startsWith("\u00A7")) col.addView(View(act).apply { setBackgroundColor(0xFFF0F0EC.toInt()) }, LinearLayout.LayoutParams(-1, dp(1)).apply { leftMargin = dp(14); rightMargin = dp(14) })
            col.addView(TextView(act).plain().apply {
                text = t; textSize = 15.5f; setTextColor(TEXT); setPadding(dp(14), dp(14), dp(14), dp(14)); isClickable = true
                setOnClickListener { d.dismiss(); onPick(i) }
            })
        }
        card.addView(ScrollView(act).apply { addView(col) }, LinearLayout.LayoutParams(-1, -2))
        d.setContentView(card)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            val dm = act.resources.displayMetrics
            setLayout((dm.widthPixels * 0.9f).toInt(), if (items.size > 8) (dm.heightPixels * 0.75f).toInt() else -2)
            setGravity(Gravity.CENTER); setDimAmount(0.3f)
        }
        d.show()
    }

    private fun dp(n: Int) = (n * act.resources.displayMetrics.density).toInt()
    private fun round(fill: Int, stroke: Int, r: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke) }
    private fun circle(fill: Int, stroke: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill); if (stroke != 0) setStroke(dp(1), stroke) }
    private fun <T : TextView> T.plain(): T { typeface = Typeface.create("sans-serif", Typeface.NORMAL); return this }
    private fun <T : TextView> T.strong(): T { typeface = Typeface.create("sans-serif", Typeface.BOLD); return this }

    private inner class Icon(var kind: String, val col: Int) : View(act) {
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.STROKE; strokeWidth = w * 0.09f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            when (kind) {
                "plus" -> { c.drawLine(w * .5f, h * .18f, w * .5f, h * .82f, p); c.drawLine(w * .18f, h * .5f, w * .82f, h * .5f, p) }
                "close" -> { c.drawLine(w * .24f, h * .24f, w * .76f, h * .76f, p); c.drawLine(w * .76f, h * .24f, w * .24f, h * .76f, p) }
                "clock" -> { c.drawCircle(w * .5f, h * .5f, w * .38f, p); c.drawLine(w * .5f, h * .5f, w * .5f, h * .28f, p); c.drawLine(w * .5f, h * .5f, w * .66f, h * .6f, p) }
                "mic" -> { c.drawRoundRect(RectF(w * .36f, h * .08f, w * .64f, h * .58f), w * .14f, w * .14f, p); c.drawArc(RectF(w * .22f, h * .3f, w * .78f, h * .78f), 0f, 180f, false, p); c.drawLine(w * .5f, h * .78f, w * .5f, h * .92f, p) }
                "send" -> { c.drawLine(w * .5f, h * .82f, w * .5f, h * .2f, p); c.drawLine(w * .5f, h * .2f, w * .26f, h * .44f, p); c.drawLine(w * .5f, h * .2f, w * .74f, h * .44f, p) }
                "stop" -> { p.style = Paint.Style.FILL; c.drawRoundRect(RectF(w * .25f, h * .25f, w * .75f, h * .75f), w * .08f, w * .08f, p) }
                "back" -> { c.drawLine(w * .7f, h * .2f, w * .3f, h * .5f, p); c.drawLine(w * .3f, h * .5f, w * .7f, h * .8f, p) }
                "trash" -> { c.drawLine(w * .2f, h * .26f, w * .8f, h * .26f, p); c.drawRoundRect(RectF(w * .28f, h * .3f, w * .72f, h * .85f), w * .06f, w * .06f, p); c.drawLine(w * .4f, h * .14f, w * .6f, h * .14f, p) }
                "play" -> { p.style = Paint.Style.FILL; val pa = Path(); pa.moveTo(w * .36f, h * .24f); pa.lineTo(w * .76f, h * .5f); pa.lineTo(w * .36f, h * .76f); pa.close(); c.drawPath(pa, p) }
                "pdf" -> {
                    c.drawRoundRect(RectF(w * .2f, h * .08f, w * .8f, h * .92f), w * .08f, w * .08f, p)
                    val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; textSize = w * 0.26f; typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.CENTER }
                    c.drawText("PDF", w * .5f, h * .58f, t)
                }
            }
        }
    }

    private fun iconBtn(kind: String, size: Int, fill: Int, stroke: Int, col: Int, f: () -> Unit): FrameLayout {
        val b = FrameLayout(act)
        b.background = circle(fill, stroke); b.isClickable = true; b.contentDescription = kind
        b.setOnClickListener { f() }
        b.addView(Icon(kind, col), FrameLayout.LayoutParams(dp(size / 2), dp(size / 2), Gravity.CENTER))
        return b
    }

    private fun pill(label: String, f: () -> Unit) = TextView(act).plain().apply {
        text = label; setTextColor(TEXT); textSize = 12.5f; setPadding(dp(12), dp(7), dp(12), dp(7))
        background = round(0xFFFFFFFF.toInt(), LINE, 16); isClickable = true; setOnClickListener { f() }
    }

    private class Attach(val name: String, val mime: String, val b64: String?, val text: String?, val fileUri: String? = null, val key: String? = null,
                         val kind: String = "file", val size: Long = 0, val thumb: Bitmap? = null, val durMs: Long = 0, val uri: Uri? = null, val viewMime: String = "*/*")

    private var chat = ChatStore.newChat()
    private val attach = ArrayList<Attach>()
    private var generating = false
    private var cancelFlag = false
    private var runId = 0
    private var usedModel = ""
    private var imageMode = false
    private var uploads = 0
    private var uploadMsg = ""
    private val bitmapUris = HashMap<String, Uri>()
    @Volatile private var conn: HttpURLConnection? = null
    private var streamBody: LinearLayout? = null
    private var latest = ""
    private var uiScheduled = false

    private val dotHandler = Handler(Looper.getMainLooper())
    private var dotTv: TextView? = null
    private var dotStep = 0
    private val dotTask = object : Runnable {
        override fun run() {
            val tv = dotTv ?: return
            val sp = SpannableStringBuilder("\u25CF \u25CF \u25CF")
            for (k in 0..2) sp.setSpan(ForegroundColorSpan(if (k == dotStep % 3) TEXT else 0xFFC9C9C3.toInt()), k * 2, k * 2 + 1, FLAG)
            tv.text = sp; dotStep++
            dotHandler.postDelayed(this, 260)
        }
    }
    private fun startDots(tv: TextView) { dotTv = tv; dotStep = 0; dotHandler.removeCallbacks(dotTask); dotHandler.post(dotTask) }
    private fun stopDots() { dotTv = null; dotHandler.removeCallbacks(dotTask) }

    private val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(8), dp(4), dp(12)) }
    private val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false; visibility = View.GONE }
    private val empty = LinearLayout(act)
    private val previewRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
    private val previewScroll = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; visibility = View.GONE }
    private val attachTv = TextView(act).plain().apply { setTextColor(ACCENT); textSize = 12.5f; visibility = View.GONE; setPadding(dp(8), dp(4), dp(8), dp(4)) }
    private val input = EditText(act).plain().apply {
        hint = "Ask anything..."; setHintTextColor(0xFF7A8A8F.toInt()); setTextColor(TEXT); textSize = 17f; background = null
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; maxLines = 6; minLines = 1
        setPadding(dp(6), dp(6), dp(6), dp(6))
    }
    private val modelBtn = TextView(act).plain().apply { setTextColor(TEXT); textSize = 13f; setPadding(dp(12), dp(9), dp(12), dp(9)); background = round(0xFFF1F1EE.toInt(), 0, 18); isClickable = true; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = (act.resources.displayMetrics.widthPixels - dp(232)).coerceAtLeast(dp(110)) }
    private val subTv = TextView(act).plain().apply { setTextColor(DIM); textSize = 11f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private lateinit var sendIcon: Icon
    private val runner = CodeRunnerView(act) { p -> openProjectChat(p) }
    private val pending = HashMap<ChatStore.Msg, Asst>()
    private var builderJob: java.util.concurrent.atomic.AtomicBoolean? = null
    private var builderOwner: ChatStore.Chat? = null
    private val jobsByChat = HashMap<String, MutableList<java.util.concurrent.atomic.AtomicBoolean>>()

    /** Deleting a chat stops whatever was still being built or answered for it. */
    private fun cancelChatWork(id: String) {
        jobsByChat.remove(id)?.forEach { it.set(true) }
        if (chat.id == id) stopGen()
    }

    private fun removeProject(p: RunnerStore.Proj) {
        RunnerStore.deleteProject(p)
        runner.forget(p.id)
        if (chat.projectId == p.id) newChat()
    }
    private lateinit var projBar: LinearLayout
    private lateinit var projTv: TextView
    private var historyTab = 0
    private lateinit var newBtn: TextView
    private lateinit var delAllTv: TextView
    private lateinit var tabChats: TextView
    private lateinit var tabProjects: TextView
    private lateinit var history: FrameLayout
    private val historyList = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(14)) }

    init {
        isClickable = true; isFocusable = true; fitsSystemWindows = true
        setBackgroundColor(BG)
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
        val bar = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconBtn("clock", 46, 0xFFFFFFFF.toInt(), LINE, TEXT) { showHistory() }, LinearLayout.LayoutParams(dp(46), dp(46)))
        val titles = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(TextView(act).strong().apply { text = "AI Chat"; setTextColor(TEXT); textSize = 21f })
        titles.addView(subTv)
        bar.addView(titles, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        bar.addView(iconBtn("pdf", 46, 0xFFFFFFFF.toInt(), LINE, TEXT) { exportPdf() }, LinearLayout.LayoutParams(dp(46), dp(46)))
        bar.addView(iconBtn("close", 46, 0xFFFFFFFF.toInt(), LINE, TEXT) { close() }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(8) })
        col.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        projBar = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = round(0xFFE9F3F4.toInt(), 0, 14); setPadding(dp(12), dp(6), dp(8), dp(6)); visibility = View.GONE }
        projTv = TextView(act).plain().apply { setTextColor(TEXT); textSize = 12.5f; maxLines = 2 }
        projBar.addView(projTv, LinearLayout.LayoutParams(0, -2, 1f))
        projBar.addView(pill("Open in Runner") { RunnerStore.proj(chat.projectId)?.let { runner.openProject(it, null, false) } }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        col.addView(projBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val body = FrameLayout(act)
        empty.orientation = LinearLayout.VERTICAL; empty.gravity = Gravity.CENTER
        empty.addView(TextView(act).strong().apply { text = "AI"; setTextColor(0xFFC9C9C3.toInt()); textSize = 64f; gravity = Gravity.CENTER; letterSpacing = 0.1f })
        empty.addView(TextView(act).plain().apply { text = "Ask a question, write code, research, or attach a file"; setTextColor(DIM); textSize = 13f; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val chipRow1 = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val chipRow2 = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun chip(label: String, fill: String, row: LinearLayout) = row.addView(pill(label) { input.setText(fill); input.setSelection(fill.length); input.requestFocus(); (act.getSystemService(Activity.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, 0) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4); rightMargin = dp(4) })
        chip("Generate image", "Generate image: ", chipRow1); chip("Code likho", "Code likho: ", chipRow1)
        chip("Padhai help", "Mujhe samjhao: ", chipRow2); chip("Today's news", "Show me today's latest news", chipRow2)
        empty.addView(chipRow1, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(18) })
        empty.addView(chipRow2, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        body.addView(empty, FrameLayout.LayoutParams(-1, -1))
        scroll.addView(list)
        body.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        col.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(attachTv, LinearLayout.LayoutParams(-1, -2))

        val composer = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; background = round(0xFFFFFFFF.toInt(), LINE, 28); setPadding(dp(14), dp(10), dp(12), dp(10)) }
        previewScroll.addView(previewRow)
        composer.addView(previewScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        composer.addView(input, LinearLayout.LayoutParams(-1, -2))
        val actions = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        actions.addView(iconBtn("plus", 44, 0xFFF1F1EE.toInt(), 0, TEXT) { plusMenu() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        modelBtn.setOnClickListener { if (coder) coderModelMenu() else modelMenu() }
        actions.addView(modelBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        actions.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
        actions.addView(iconBtn("mic", 44, 0xFFF1F1EE.toInt(), 0, TEXT) { voice() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val sendWrap = FrameLayout(act)
        sendWrap.background = circle(ACCENT, 0); sendWrap.isClickable = true
        sendIcon = Icon("send", 0xFFFFFFFF.toInt()); sendWrap.addView(sendIcon, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        sendWrap.setOnClickListener { if (generating) stopEverything() else send() }
        actions.addView(sendWrap, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(8) })
        composer.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        col.addView(composer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        addView(col, FrameLayout.LayoutParams(-1, -1))
        buildHistory()
        addView(runner, FrameLayout.LayoutParams(-1, -1))
        refreshHeader()
        if (coder) {
            bar.visibility = View.GONE; fitsSystemWindows = false; runner.embed(); col.setPadding(0, dp(2), 0, dp(4))
            input.hint = "Ask anything, or tell me what to build or change..."
            empty.removeAllViews()
            empty.addView(TextView(act).strong().apply { text = "AI Panel"; setTextColor(0xFFC9C9C3.toInt()); textSize = 44f; gravity = Gravity.CENTER; letterSpacing = 0.1f })
            empty.addView(TextView(act).plain().apply { text = "Describe the app, website or program. The agent writes the code, runs it, finds and fixes bugs, and keeps everything inside this project."; setTextColor(DIM); textSize = 13f; gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            visibility = View.VISIBLE
        } else visibility = View.GONE
    }

    // ---------- Coder hooks ----------
    /** Coder: show this project's own agent chat. */
    fun bind(p: RunnerStore.Proj) {
        val c = projectChat(p, true) ?: return
        runner.onBack()
        stopGen(); runId++; stopDots(); generating = false; sendIcon.kind = "send"; sendIcon.invalidate()
        chat = c; attach.clear(); refreshAttach(); input.setText("")
        renderAll()
        if (builderJob != null && builderOwner?.id == c.id) { generating = true; sendIcon.kind = "stop"; sendIcon.invalidate() }
        refreshHeader()
    }
    fun showAgent() { runner.onBack() }
    /** Coder: called when the agent has finished writing / changing a project successfully. */
    var onBuilt: ((RunnerStore.Proj) -> Unit)? = null
    fun runProgram() { runner.runNow() }

    /** What this panel is showing right now (Jarvis reads this to know where things are). */
    fun describe(): String {
        val view = if (coder) (if (runner.isOpen()) "a project's code / preview / APK screen" else "agent chat")
            else if (!isOpen()) "closed" else if (history.visibility == View.VISIBLE) "history list" else if (runner.isOpen()) "code runner" else "chat"
        return "$view; chat '" + chat.title.ifBlank { "new chat" } + "' with " + chat.msgs.size + " messages" + (if (generating) "; a reply or build is in progress" else "")
    }
    fun uiNewChat() { newChat() }
    fun uiHistory() { showHistory() }
    fun uiBuildApk() { runner.apkNow() }
    fun showRunner(p: RunnerStore.Proj, tab: Int) { runner.openProject(p, null, false); runner.embedTab(tab) }
    /** Deleting a project stops everything still working for it (builds, runs) before its files and repo link are removed. */
    fun deleteProject(p: RunnerStore.Proj) {
        val cid = RunnerStore.meta(p).optString("pchat")
        if (cid.isNotBlank()) cancelChatWork(cid)
        removeProject(p)
    }

    fun isOpen() = visibility == View.VISIBLE

    fun open() { try { Brain.warm() } catch (_: Exception) { }; try { Catalog.refreshAll() } catch (_: Exception) { }; refreshHeader(); visibility = View.VISIBLE; bringToFront(); alpha = 0f; translationY = dp(24).toFloat(); animate().alpha(1f).translationY(0f).setDuration(200).start() }

    fun close() {
        visibility = View.GONE
        (act.getSystemService(Activity.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0)
    }

    fun onBack(): Boolean {
        if (!isOpen()) return false
        if (runner.isOpen()) { runner.onBack(); return true }
        if (history.visibility == View.VISIBLE) { history.visibility = View.GONE; return true }
        close(); return true
    }

    private fun refreshProjBar() {
        if (coder) { projBar.visibility = View.GONE; return }
        val p = if (chat.projectId.isNotBlank()) RunnerStore.proj(chat.projectId) else null
        if (p == null) { projBar.visibility = View.GONE; return }
        val m = RunnerStore.meta(p)
        val st = if (JobCenter.isRunning(p.id)) "in progress" else when (m.optString("state")) { "done" -> "ready"; "failed" -> "needs attention"; else -> "" }
        projTv.text = "Project ${RunnerStore.label(p)}" + (if (st.isNotEmpty()) "  \u2022  $st" else "") + "\nAsk a question or request a change for this project"
        projBar.visibility = View.VISIBLE
    }

    /** Each project has its own chat (its own history). Created on first use with the original request and current status. */
    private fun projectChat(p: RunnerStore.Proj, create: Boolean): ChatStore.Chat? {
        val m = RunnerStore.meta(p)
        var c = m.optString("pchat").takeIf { it.isNotBlank() }?.let { ChatStore.load(it) }
        if (c == null && create) {
            c = ChatStore.newChat(); c.projectId = p.id; c.title = RunnerStore.label(p)
            val orig = m.optString("desc")
            if (!coder) c.msgs.add(ChatStore.Msg("model", "Project chat: **${RunnerStore.label(p)}**\n\n" + (if (orig.isNotBlank()) "Original request: $orig\n\n" else "") +
                "Everything you ask or change here applies only to this project; other projects are not affected. You can ask questions (\"How does this work?\") or request changes (\"Add dark mode\", \"Fix the error\").\n\n" + JobCenter.statusText(p)))
            ChatStore.save(c)
            m.put("pchat", c.id); RunnerStore.saveMeta(p, m)
        }
        return c
    }

    /** A job that was cut off and then finished by itself: tell the project's chat what happened. */
    private fun recordResumed(p: RunnerStore.Proj, req: String, r: BuilderAgent.Result?) {
        if (RunnerStore.proj(p.id) == null) return
        val msg = ChatStore.Msg("model", if (r != null) builderText(r) else "The task could not be completed after retrying. See Runner for status.")
        if (r != null) msg.links = r.links.map { ChatStore.Link(it.first, it.second) }
        recordInProjectChat(p, req.ifBlank { "(resumed interrupted task)" }, msg)
        refreshProjBar()
    }

    /** A change or answer for a project that happened in some other chat is also written into the project's own history. */
    private fun recordInProjectChat(p: RunnerStore.Proj, userText: String, reply: ChatStore.Msg) {
        if (RunnerStore.proj(p.id) == null) return
        val c = projectChat(p, true) ?: return
        if (c.msgs.any { it === reply }) return
        val um = ChatStore.Msg("user", userText); um.prompt = userText
        val rm = ChatStore.Msg("model", reply.text); rm.project = p.id; rm.links = reply.links
        c.msgs.add(um); c.msgs.add(rm); ChatStore.save(c)
        if (chat.id == c.id) { chat.msgs.clear(); chat.msgs.addAll(c.msgs); renderAll() }
    }

    /** The project's own AI chat: the same AI panel, but it knows this project's files and can change them. */
    private fun openProjectChat(p: RunnerStore.Proj) {
        val c = projectChat(p, true) ?: return
        runner.onBack()
        stopGen(); runId++; stopDots(); generating = false; sendIcon.kind = "send"; sendIcon.invalidate()
        chat = c; attach.clear(); refreshAttach(); history.visibility = View.GONE
        if (!isOpen()) open()
        renderAll()
    }

    fun openProjectPreview(id: String) {
        val p = RunnerStore.proj(id) ?: return
        if (!isOpen()) open()
        runner.openProject(p, null, false); runner.previewNow()
    }

    private fun shortModel(): String {
        val m = curModel()
        if (m.isBlank()) return "Auto"
        val r = AiChatEngine.findRoute(m)
        return (r?.model ?: m.substringAfter('|')).substringAfterLast('/').removePrefix("gemini-").removeSuffix(":free").take(18)
    }

    private fun refreshHeader() {
        modelBtn.text = shortModel() + "  \u25BE"
        val cur = curModel()
        val base = if (cur.isBlank()) "Auto model" + (if (usedModel.isNotBlank()) " \u2022 " + usedModel else "") else (AiChatEngine.findRoute(cur)?.label ?: cur)
        subTv.text = base + (if (Prefs.chatSearch) "  \u2022  Web search ON" else "") + (if (imageMode) "  \u2022  Image mode" else "")
    }

    // ---------- menus ----------
    private fun plusMenu() {
        sheet("Upload", listOf("File ya photo", "Audio", "Video")) { w -> pick(when (w) { 0 -> "*/*"; 1 -> "audio/*"; else -> "video/*" }) }
    }

    /** What Jarvis has learned (shared by AI Chat and voice): view it, delete single facts, pause learning, or wipe everything. */
    private fun memoryMenu() {
        dlg().setTitle("Jarvis ne kya seekha").setMessage(UserModel.summary())
            .setPositiveButton("Clear memory") { _, _ -> factsDialog() }
            .setNeutralButton(if (UserModel.enabled) "Seekhna band" else "Seekhna chalu") { _, _ ->
                UserModel.enabled = !UserModel.enabled
                Toast.makeText(act, if (UserModel.enabled) "Jarvis ab seekhega" else "Jarvis will no longer learn new preferences", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Clear all memory") { _, _ ->
                dlg().setTitle("Clear all memory?").setMessage("Seekhi hui pasand aur yaad rakhi saari baatein hat jayengi.")
                    .setPositiveButton("Clear") { _, _ -> UserModel.resetAll(); Toast.makeText(act, "Memory cleared", Toast.LENGTH_SHORT).show() }
                    .setNegativeButton("Cancel", null).show()
            }.show()
    }

    private fun factsDialog() {
        val facts = Prefs.memories
        if (facts.isEmpty()) { Toast.makeText(act, "No saved memories", Toast.LENGTH_SHORT).show(); return }
        val checked = BooleanArray(facts.size)
        dlg().setTitle("What would you like to delete?").setMultiChoiceItems(facts.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Delete selected") { _, _ -> Prefs.memories = facts.filterIndexed { i, _ -> !checked[i] } }
            .setNegativeButton("Cancel", null).show()
    }

    /** Coder: only coding models are offered (best first); Auto picks the strongest one that works. */
    private fun coderModelMenu() {
        val items = ArrayList<String>(); val acts = ArrayList<(() -> Unit)?>()
        val cur = AiChatEngine.codingModelSpec()
        items.add((if (cur.isBlank()) "\u2713 " else "") + "Auto: best coding model"); acts.add { AiChatEngine.setCodingModel(""); refreshHeader() }
        val list = AiChatEngine.codingList()
        items.add(if (list.isEmpty()) "\u00A7No coding model is available. Add an AI key in Setup." else "\u00A7Coding models (best first)"); acts.add(null)
        for (r in list) { items.add((if (cur == r.id) "\u2713 " else "") + r.model.substringAfterLast('/').removeSuffix(":free") + "  \u2022 " + r.prov.name + " \u2026" + r.key.takeLast(4)); acts.add { AiChatEngine.setCodingModel(r.id); refreshHeader() } }
        sheet("Coding model", items) { w -> acts.getOrNull(w)?.invoke() }
    }

    private fun modelMenu() {
        val items = ArrayList<String>(); val acts = ArrayList<(() -> Unit)?>()
        val cur = Prefs.chatModel
        items.add((if (cur.isBlank()) "\u2713 " else "") + "Auto: sabse achha + tez, quota khatam to agla turant"); acts.add { Prefs.chatModel = ""; refreshHeader() }
        val secs = AiChatEngine.menuSections()
        if (secs.isEmpty()) { items.add("\u00A7No AI key has been added. Add one in Setup."); acts.add(null) }
        for (sec in secs) {
            items.add("\u00A7" + sec.title); acts.add(null)
            for (r in sec.routes) {
                items.add((if (cur == r.id) "\u2713 " else "") + r.model.substringAfterLast('/').removeSuffix(":free"))
                acts.add { Prefs.chatModel = r.id; refreshHeader() }
            }
        }
        items.add("\u00A7Tools"); acts.add(null)
        items.add(if (imageMode) "Turn off image mode" else "Generate image (the next message creates an image)")
        acts.add { imageMode = !imageMode; refreshHeader(); Toast.makeText(act, if (imageMode) "Ab jo likhenge uski image banegi" else "Image mode band", Toast.LENGTH_SHORT).show() }
        items.add(if (Prefs.chatSearch) "Always turn web search off" else "Web search hamesha chalu rakho")
        acts.add { Prefs.chatSearch = !Prefs.chatSearch; refreshHeader(); Toast.makeText(act, if (Prefs.chatSearch) "Web search on (via Gemini)" else "Web search off (runs automatically when needed)", Toast.LENGTH_SHORT).show() }
        items.add("Jarvis ne kya seekha (yaaddasht)"); acts.add { memoryMenu() }
        sheet("AI model aur tools", items) { w -> acts.getOrNull(w)?.invoke() }
    }

    // ---------- chat flow ----------
    private fun newChat() {
        stopGen(); runId++; stopDots(); generating = false; sendIcon.kind = "send"; sendIcon.invalidate()
        chat = ChatStore.newChat(); attach.clear(); refreshAttach(); input.setText("")
        list.removeAllViews(); scroll.visibility = View.GONE; empty.visibility = View.VISIBLE; history.visibility = View.GONE
        refreshProjBar()
    }

    private fun openChat(c: ChatStore.Chat) {
        stopGen(); runId++; stopDots(); generating = false; sendIcon.kind = "send"; sendIcon.invalidate()
        chat = c; attach.clear(); refreshAttach(); history.visibility = View.GONE
        renderAll()
    }

    private fun renderAll() {
        refreshProjBar()
        list.removeAllViews()
        if (chat.msgs.isEmpty()) { scroll.visibility = View.GONE; empty.visibility = View.VISIBLE; return }
        empty.visibility = View.GONE; scroll.visibility = View.VISIBLE
        for (m in chat.msgs) {
            if (m.role == "user") addUser(m)
            else if (m.image.isNotBlank()) { val a = addAssistant(); showSavedImage(a, m) }
            else if (m.project.isNotBlank()) { val a = addAssistant(); showBuilderMsg(a, m) }
            else if (m.text.isBlank()) {
                val a = addAssistant()
                if (pending.containsKey(m)) { pending[m] = a; a.body.addView(newText().apply { setTextColor(DIM); text = "Running in the background. You will be notified here when it completes. (Status: History > Projects, or Runner.)" }) }
                else if (activeChats.containsKey(chat.id) || (chat.projectId.isNotBlank() && JobCenter.isRunning(chat.projectId))) { a.body.addView(newText().apply { setTextColor(DIM); text = bgText(); watchTv = this }); watchChat() }
                else a.body.addView(newText().apply { setTextColor(0xFFB3261E.toInt()); text = "This task was interrupted (the app was closed). Send the request again to restart it." })
            }
            else { val a = addAssistant(); renderInto(a.body, m.text, m.sources, true); fillActions(a, m) }
        }
        toBottom(true)
    }

    private fun addUser(m: ChatStore.Msg): TextView {
        val wrap = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        if (m.atts.isNotEmpty()) {
            val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
            for (a in m.atts) {
                val th = if (a.thumb.isNotBlank()) BitmapFactory.decodeFile(ChatStore.imageFile(a.thumb).path) else null
                row.addView(previewCard(a.kind, a.name, a.size, a.durMs, th, { openSaved(a) }, null), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
            }
            wrap.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(row) }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END; bottomMargin = dp(4) })
        }
        val tv = TextView(act).plain().apply { text = m.text; setTextColor(TEXT); textSize = 15.5f; background = round(BUBBLE, 0, 18); setPadding(dp(14), dp(10), dp(14), dp(10)); isClickable = true }
        longPress2s(tv) { bubbleMenu(m) }
        wrap.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END })
        list.addView(wrap, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END; leftMargin = dp(48); topMargin = dp(10); bottomMargin = dp(6) })
        return tv
    }

    // ---------- attachment previews ----------
    private fun fmtSize(b: Long): String = if (b <= 0) "" else if (b < 1024 * 1024) "${maxOf(1, b / 1024)} KB" else String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
    private fun fmtDur(ms: Long): String { val t = ms / 1000; return String.format(java.util.Locale.US, "%d:%02d", t / 60, t % 60) }
    private fun kindColor(kind: String) = when (kind) { "pdf" -> 0xFFD9534F.toInt(); "doc" -> 0xFF2B6CB0.toInt(); "sheet" -> 0xFF2F855A.toInt(); "slide" -> 0xFFDD6B20.toInt(); "audio" -> 0xFF805AD5.toInt(); "video" -> 0xFF975A16.toInt(); "text" -> 0xFF4A5568.toInt(); else -> ACCENT }

    /** Square thumbnail card (photo, video, PDF first page) or a file chip (document, audio, text). onRemove adds a small x for the composer. */
    private fun previewCard(kind: String, name: String, size: Long, durMs: Long, thumb: Bitmap?, onClick: () -> Unit, onRemove: (() -> Unit)?): View {
        val root = FrameLayout(act)
        if (thumb != null && kind != "audio") {
            val box = dp(88)
            val fl = FrameLayout(act).apply { setBackgroundColor(0xFFEDEDE8.toInt()); isClickable = true; setOnClickListener { onClick() } }
            roundOutline(fl)
            fl.addView(ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(thumb) }, FrameLayout.LayoutParams(-1, -1))
            if (kind == "video") {
                val pc = FrameLayout(act).apply { background = circle(0x99000000.toInt(), 0) }
                pc.addView(Icon("play", 0xFFFFFFFF.toInt()), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                fl.addView(pc, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
            }
            val tag = if (durMs > 0) fmtDur(durMs) else if (kind == "pdf") "PDF" else ""
            if (tag.isNotEmpty()) fl.addView(TextView(act).plain().apply { text = tag; textSize = 10f; setTextColor(0xFFFFFFFF.toInt()); background = round(0x99000000.toInt(), 0, 8); setPadding(dp(5), dp(1), dp(5), dp(1)) },
                FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { rightMargin = dp(5); bottomMargin = dp(5) })
            root.addView(fl, FrameLayout.LayoutParams(box, box))
        } else {
            val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = round(0xFFFFFFFF.toInt(), LINE, 14); setPadding(dp(8), dp(8), dp(8), dp(8)); isClickable = true; setOnClickListener { onClick() } }
            val ext = name.substringAfterLast('.', "").uppercase().take(4).ifBlank { if (kind == "audio") "AUD" else "FILE" }
            row.addView(TextView(act).strong().apply { text = if (kind == "audio") "♪" else ext; textSize = if (kind == "audio") 20f else 11f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER; background = round(kindColor(kind), 0, 10) }, LinearLayout.LayoutParams(dp(40), dp(40)))
            val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(act).plain().apply { text = name; textSize = 13f; setTextColor(TEXT); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
            val sub = listOf(if (durMs > 0) fmtDur(durMs) else "", fmtSize(size)).filter { it.isNotEmpty() }.joinToString(" \u2022 ").ifEmpty { kind }
            col.addView(TextView(act).plain().apply { text = sub; textSize = 11f; setTextColor(DIM) })
            row.addView(col, LinearLayout.LayoutParams(dp(112), -2).apply { leftMargin = dp(8) })
            root.addView(row, FrameLayout.LayoutParams(dp(176), dp(56)))
        }
        if (onRemove != null) {
            val x = FrameLayout(act).apply { background = circle(0xCC222222.toInt(), 0); isClickable = true; setOnClickListener { onRemove() } }
            x.addView(Icon("close", 0xFFFFFFFF.toInt()), FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER))
            root.addView(x, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END).apply { topMargin = dp(3); rightMargin = dp(3) })
        }
        return root
    }

    private fun showFullBitmap(bmp: Bitmap) {
        val d = android.app.Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val iv = ImageView(act).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(0xFF000000.toInt()); setOnClickListener { d.dismiss() } }
        d.setContentView(iv); d.show()
    }

    private fun openUri(u: String, mime: String) {
        try { act.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(u), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        catch (_: Exception) { Toast.makeText(act, "This file can no longer be opened (it was removed or no compatible app was found)", Toast.LENGTH_SHORT).show() }
    }

    private fun openAttach(a: Attach) {
        if (a.kind == "image" && a.b64 != null) { val b = Base64.decode(a.b64, Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)?.let { showFullBitmap(it) } }
        else if (a.uri != null) openUri(a.uri.toString(), a.viewMime)
    }

    private fun openSaved(a: ChatStore.Att) {
        if (a.kind == "image" && a.full.isNotBlank()) decodeFile(a.full, 2400)?.let { showFullBitmap(it); return }
        if (a.uri.isNotBlank()) openUri(a.uri, a.mime)
    }

    private fun scaleThumb(b: Bitmap, max: Int = 360): Bitmap {
        val m = maxOf(b.width, b.height); if (m <= max) return b
        val f = max.toFloat() / m
        return Bitmap.createScaledBitmap(b, maxOf(1, (b.width * f).toInt()), maxOf(1, (b.height * f).toInt()), true)
    }

    private fun mediaInfo(uri: Uri, video: Boolean): Pair<Bitmap?, Long> {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(act, uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var bmp: Bitmap? = null
            if (video) bmp = r.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: r.getFrameAtTime(0)
            else r.embeddedPicture?.let { bmp = BitmapFactory.decodeByteArray(it, 0, it.size) }
            return (bmp?.let { scaleThumb(it) }) to dur
        } catch (_: Exception) { return null to 0L }
        finally { try { r.release() } catch (_: Exception) { } }
    }

    private fun pdfThumb(uri: Uri): Bitmap? {
        var pfd: ParcelFileDescriptor? = null; var rd: PdfRenderer? = null; var pg: PdfRenderer.Page? = null
        try {
            pfd = act.contentResolver.openFileDescriptor(uri, "r") ?: return null
            rd = PdfRenderer(pfd); if (rd.pageCount == 0) return null
            pg = rd.openPage(0)
            val h = (360f * pg.height / pg.width).toInt().coerceIn(120, 640)
            val bmp = Bitmap.createBitmap(360, h, Bitmap.Config.ARGB_8888); bmp.eraseColor(0xFFFFFFFF.toInt())
            pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bmp
        } catch (_: Exception) { return null }
        finally { try { pg?.close() } catch (_: Exception) { }; try { rd?.close() } catch (_: Exception) { }; try { pfd?.close() } catch (_: Exception) { } }
    }

    private class Asst(val box: LinearLayout, val actions: LinearLayout, val body: LinearLayout)
    private class CodeRef(val code: TextView, val label: TextView, val holder: Array<String>)
    private class Seg(val code: Boolean, val lang: String, val text: String)

    private fun addAssistant(): Asst {
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val actions = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        val body = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        box.addView(actions, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(8) })
        box.addView(body, LinearLayout.LayoutParams(-1, -2))
        list.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(12) })
        return Asst(box, actions, body)
    }

    private fun newText(): TextView = TextView(act).plain().apply {
        setTextColor(TEXT); textSize = 15.5f; setLineSpacing(0f, 1.18f); setTextIsSelectable(true); movementMethod = LinkMovementMethod.getInstance(); setLinkTextColor(ACCENT)
    }

    private fun newCodeBox(seg: Seg, body: LinearLayout): LinearLayout {
        val holder = arrayOf(seg.text)
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; background = round(0xFFF1F1EE.toInt(), LINE, 12) }
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(6), dp(8), dp(6)) }
        val label = TextView(act).plain().apply { setTextColor(DIM); textSize = 12f; text = seg.lang.ifBlank { "code / prompt" } }
        head.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        if (RunnerStore.keyOfInfo(seg.lang) != null) head.addView(pill("Run") { openRunner(body, box) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        head.addView(pill("Copy code") { copyText(holder[0]) })
        val code = TextView(act).apply {
            typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(0xFF1F2A30.toInt()); setTextIsSelectable(true)
            setPadding(dp(12), dp(4), dp(12), dp(12)); text = seg.text
        }
        val hs = android.widget.HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = true; addView(code) }
        box.addView(head, LinearLayout.LayoutParams(-1, -2))
        box.addView(hs, LinearLayout.LayoutParams(-1, -2))
        box.tag = CodeRef(code, label, holder)
        return box
    }

    private fun segments(src: String): List<Seg> {
        val out = ArrayList<Seg>(); val buf = StringBuilder(); var inCode = false; var lang = ""
        for (line in src.split("\n")) {
            val tr = line.trim()
            if (tr.startsWith("```")) {
                if (!inCode) { if (buf.isNotBlank()) out.add(Seg(false, "", buf.toString().trimEnd('\n'))); buf.setLength(0); inCode = true; lang = tr.removePrefix("```").trim() }
                else { out.add(Seg(true, lang, buf.toString().trimEnd('\n'))); buf.setLength(0); inCode = false; lang = "" }
                continue
            }
            buf.append(line).append('\n')
        }
        if (buf.isNotBlank() || (inCode && buf.isNotEmpty())) out.add(Seg(inCode, lang, buf.toString().trimEnd('\n')))
        return out
    }

    private fun withSources(text: String, sources: List<Pair<String, String>>) =
        text + if (sources.isEmpty()) "" else "\n\n**Sources**\n" + sources.mapIndexed { i, s -> "${i + 1}. ${s.first} \u2014 ${s.second}" }.joinToString("\n")

    /** Text parts become normal text; every ``` block becomes its own box with a Copy code button on top. Updates views in place while streaming. */
    private fun renderInto(body: LinearLayout, text: String, sources: List<Pair<String, String>>, link: Boolean) {
        val segs = segments(withSources(text, sources))
        body.tag = segs
        while (body.childCount > segs.size) body.removeViewAt(body.childCount - 1)
        for ((i, s) in segs.withIndex()) {
            var v = body.getChildAt(i)
            if (v != null && (v.tag is CodeRef) != s.code) { body.removeViewAt(i); v = null }
            if (v == null) {
                v = if (s.code) newCodeBox(s, body) else newText()
                body.addView(v, i, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(6) })
            }
            if (s.code) {
                val ref = v.tag as CodeRef
                ref.holder[0] = s.text
                if (ref.code.text.toString() != s.text) ref.code.text = s.text
                ref.label.text = s.lang.ifBlank { "code / prompt" }
            } else {
                val tv = v as TextView
                tv.setText(renderMd(s.text, dp(1).toFloat()), TextView.BufferType.SPANNABLE)
                if (link) Linkify.addLinks(tv, Linkify.WEB_URLS)
            }
        }
    }

    /** Run on a code box: all code blocks of that answer become files of one project, then it runs (or previews) at once. */
    private fun openRunner(body: LinearLayout, box: View) {
        val segs = (body.tag as? List<*>)?.filterIsInstance<Seg>() ?: return
        val i = body.indexOfChild(box)
        val code = segs.filter { it.code }
        val clickedIdx = (segs.take(i + 1).count { it.code } - 1).coerceAtLeast(0)
        val blocks = code.map { it.lang to it.text }
        val userText = chat.msgs.lastOrNull { it.role == "user" }?.prompt ?: chat.title
        val (p, names) = RunnerStore.fromBlocks(blocks, RunnerStore.niceName(blocks, BuilderAgent.titleFrom(userText)))
        runner.openProject(p, names.getOrNull(clickedIdx), true)
    }

    private fun runnerMenu() {
        val keys = listOf("html" to "Website / HTML", "py" to "Python", "js" to "JavaScript", "cpp" to "C++", "c" to "C", "java" to "Java", "go" to "Go", "rs" to "Rust", "php" to "PHP")
        sheet("Jarvis Code Runner", keys.map { it.second }) { runner.newProject(keys[it].first) }
    }

    private fun plainOf(m: ChatStore.Msg): String = renderMd(withSources(m.text, m.sources), 1f).toString()

    private fun copyText(t: String) {
        (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AI", t))
        Toast.makeText(act, "Copied (" + t.length + " characters)", Toast.LENGTH_SHORT).show()
    }

    /** Copy and Retry sit above the answer. Copy takes the whole answer exactly as shown. */
    private fun confirmUndo(p: RunnerStore.Proj) {
        if (JobCenter.isRunning(p.id)) { Toast.makeText(act, "Wait until the agent finishes, then undo.", Toast.LENGTH_SHORT).show(); return }
        val what = RunnerStore.undoRequest(p).ifBlank { "the last change" }
        dlg().setTitle("Undo this change?").setMessage("The project goes back to exactly how it was before: \"" + what + "\".")
            .setPositiveButton("Undo") { _, _ -> doUndo(p) }.setNegativeButton("Keep", null).show()
    }

    private fun doUndo(p: RunnerStore.Proj) {
        if (JobCenter.isRunning(p.id)) { answerInstant("The agent is still working. Undo after it finishes."); return }
        val what = RunnerStore.undoRequest(p)
        if (RunnerStore.undoChange(p)) { answerInstant("Done. The change is undone and the project is back to how it was before" + (if (what.isNotBlank()) ": \"" + what + "\"" else "") + ". Open Preview to see it."); renderAll() }
        else answerInstant("There is no change to undo right now.")
    }

    private fun fillActions(a: Asst, m: ChatStore.Msg) {
        a.actions.removeAllViews()
        if (coder && m.project.isNotBlank()) {
            val up = RunnerStore.proj(m.project)
            if (up != null && RunnerStore.canUndo(up) && chat.msgs.lastOrNull { it.role == "model" && it.project == m.project } === m)
                a.actions.addView(pill("Undo change") { confirmUndo(up) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        a.actions.addView(pill("Copy") { copyText(plainOf(m)) })
        a.actions.addView(pill("Retry") { val i = chat.msgs.indexOf(m); val u = chat.msgs.getOrNull(i - 1); if (u != null && u.role == "user") regenerateFrom(u, u.prompt) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        a.actions.visibility = View.VISIBLE
    }

    /** Holding a bubble for 1 second opens the menu. */
    private fun longPress2s(v: View, fire: () -> Unit) {
        val h = Handler(Looper.getMainLooper())
        val r = Runnable { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); fire() }
        var sx = 0f; var sy = 0f
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; h.postDelayed(r, 1000) }
                MotionEvent.ACTION_MOVE -> if (Math.hypot((e.rawX - sx).toDouble(), (e.rawY - sy).toDouble()) > dp(14)) h.removeCallbacks(r)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> h.removeCallbacks(r)
            }
            false
        }
    }

    private fun bubbleMenu(m: ChatStore.Msg) {
        sheet(null, listOf("Copy", "Select all", "Retry", "Edit")) { w ->
            when (w) {
                0 -> copyText(m.text)
                1 -> selectAllDialog(m.text)
                2 -> regenerateFrom(m, m.prompt)
                else -> editDialog(m)
            }
        }
    }

    private fun selectAllDialog(text: String) {
        val tv = TextView(act).plain().apply { this.text = text; setTextIsSelectable(true); textSize = 16f; setTextColor(TEXT); setPadding(dp(20), dp(14), dp(20), dp(8)) }
        dlg().setView(ScrollView(act).apply { addView(tv) }).setPositiveButton("Copy") { _, _ -> copyText(text) }.setNegativeButton("Close", null).show()
        tv.post { try { tv.requestFocus(); Selection.selectAll(tv.text as Spannable) } catch (_: Exception) { } }
    }

    private fun editDialog(m: ChatStore.Msg) {
        val e = EditText(act).plain().apply {
            setText(m.prompt); setSelection(m.prompt.length); minLines = 2; maxLines = 8; textSize = 16f
            setTextColor(0xFF000000.toInt()); setHintTextColor(0xFF6B7B80.toInt()); background = round(0xFFF6F6F3.toInt(), LINE, 12); setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val holder = FrameLayout(act).apply { setPadding(dp(20), dp(8), dp(20), dp(4)); addView(e, FrameLayout.LayoutParams(-1, -2)) }
        dlg().setTitle("Edit message").setView(holder)
            .setPositiveButton("Send") { _, _ -> val n = e.text.toString().trim(); if (n.isNotEmpty()) regenerateFrom(m, n) }
            .setNegativeButton("Cancel", null).show()
    }

    /** Edit or retry in place: the same message is changed, the answers after it are dropped, and a fresh answer is made. */
    private fun regenerateFrom(um: ChatStore.Msg, newPrompt: String) {
        val idx = chat.msgs.indexOf(um); if (idx < 0) return
        stopGen(); runId++; stopDots(); generating = false; sendIcon.kind = "send"; sendIcon.invalidate()
        um.prompt = newPrompt
        um.wantImage = um.wantImage || AiChatEngine.isImageRequest(newPrompt, hasImagePart(um))
        um.text = newPrompt
        if (idx == 0) chat.title = ChatStore.titleFrom(newPrompt)
        while (chat.msgs.size > idx + 1) chat.msgs.removeAt(chat.msgs.size - 1)
        ChatStore.save(chat)
        renderAll()
        generate(um)
    }

    private fun toBottom(force: Boolean) {
        scroll.post {
            val child = scroll.getChildAt(0) ?: return@post
            val gap = child.bottom - (scroll.height + scroll.scrollY)
            if (force || gap < dp(180)) scroll.scrollTo(0, child.bottom) // scrollTo keeps the typing cursor; fullScroll took the focus
        }
    }

    private fun send() {
        val t = input.text.toString().trim()
        if (t.isEmpty() && attach.isEmpty()) return
        if (uploads > 0) { Toast.makeText(act, "Wait for the upload to finish", Toast.LENGTH_SHORT).show(); return }
        if (Providers.entries().isEmpty()) { Toast.makeText(act, "Add an AI key in Setup first", Toast.LENGTH_LONG).show(); return }
        val files = attach.toList(); attach.clear(); refreshAttach(); input.setText("")
        val prompt = if (t.isEmpty()) "Review this file and explain it." else t
        UserModel.observeUser(prompt, "chat")
        val names = files.joinToString(", ") { it.name }
        val um = ChatStore.Msg("user", prompt)
        um.prompt = prompt; um.files = names
        um.atts = files.map { f ->
            val th = f.thumb?.let { try { ChatStore.saveThumb(it) } catch (_: Exception) { "" } } ?: ""
            val full = if (f.kind == "image" && f.b64 != null) try { ChatStore.saveImage(Base64.decode(f.b64, Base64.DEFAULT), "image/jpeg") } catch (_: Exception) { "" } else ""
            ChatStore.Att(f.name, f.kind, f.size, th, full, f.durMs, f.uri?.toString() ?: "", f.viewMime)
        }
        val parts = JSONArray(); var ft = ""
        for (f in files) {
            if (f.b64 != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", f.mime).put("data", f.b64)))
            if (f.fileUri != null) parts.put(JSONObject().put("fileData", JSONObject().put("mimeType", f.mime).put("fileUri", f.fileUri)))
            if (f.text != null) ft += "\n\n=== ${f.name} ===\n${f.text}"
        }
        um.parts = if (parts.length() > 0) parts else null; um.fileText = ft
        um.pinKey = files.firstOrNull { it.key != null }?.key
        um.wantImage = imageMode || AiChatEngine.isImageRequest(prompt, files.any { it.mime.startsWith("image/") })
        if (imageMode) { imageMode = false; refreshHeader() }
        chat.msgs.add(um)
        ChatStore.save(chat)
        empty.visibility = View.GONE; scroll.visibility = View.VISIBLE
        addUser(um)
        generate(um)
    }

    private fun hasImagePart(um: ChatStore.Msg): Boolean = um.parts?.let { p ->
        (0 until p.length()).any { p.optJSONObject(it)?.optJSONObject("inlineData")?.optString("mimeType", "")?.startsWith("image/") == true }
    } ?: false

    /** A coder chat always belongs to a project: if its project is gone, a fresh numbered one takes its place, so a build request is never answered with plain code. */
    private fun recreateProject(): RunnerStore.Proj {
        val np = RunnerStore.create("Project ${RunnerStore.nextNum()}")
        RunnerStore.rename(np, np.name)
        chat.projectId = np.id; ChatStore.save(chat)
        return np
    }

    @Volatile private var aiIntent: String? = null

    private fun generate(um: ChatStore.Msg) {
        val idx = chat.msgs.indexOf(um); if (idx < 0) return
        val needClassify = aiIntent == null && (coder || AiChatEngine.isBuildRequest(um.prompt) || Regex("\\b(apk|project|prozect)\\b").containsMatchIn(um.prompt.lowercase()))
        if (needClassify) {
            val pj = if (chat.projectId.isNotBlank()) RunnerStore.proj(chat.projectId) else null
            if (!(pj != null && SafeDelete.hasState(pj))) {
                val hf = um.parts != null || um.fileText.isNotBlank()
                val low0 = um.prompt.lowercase().trim()
                if (smallTalk(low0)) { aiIntent = "ANSWER"; try { generate(um) } finally { aiIntent = null }; return }
                val hist = chat.msgs.subList(0, idx).takeLast(10).joinToString("\n") { (if (it.role == "user") "User: " else "AI: ") + (if (it.role == "user") it.prompt.ifBlank { it.text } else it.text).replace("\n", " ").take(if (it.role == "user") 500 else 350) }
                val state = if (pj == null) "ye normal AI chat hai, abhi koi project nahi" else {
                    val m = RunnerStore.meta(pj)
                    val names = RunnerStore.files(pj).take(30).joinToString(", ")
                    "${RunnerStore.files(pj).size} files" + (if (names.isNotBlank()) " ($names)" else " (khali project)") + "; last status: " + m.optString("state", "idle") + " " + m.optString("stext").take(160) + (if (JobCenter.isRunning(pj.id)) "; abhi kaam chal raha hai" else "")
                }
                val prompt0 = um.prompt
                Thread {
                    var d = try { IntentAI.classify(hist, state, prompt0, hf) } catch (_: Exception) { "" }
                    if (d.isEmpty()) d = try { IntentAI.classify(hist, state, prompt0, hf) } catch (_: Exception) { "" }
                    ui { aiIntent = d; try { generate(um) } finally { aiIntent = null } }
                }.start()
                return
            }
        }
        val hasFiles = um.parts != null || um.fileText.isNotBlank()
        if (!hasFiles) UserModel.memoryCommand(um.prompt)?.let { answerInstant(it); return }
        val bound = (if (chat.projectId.isNotBlank()) RunnerStore.proj(chat.projectId) else null) ?: (if (coder) recreateProject() else null)
        val lowerP = um.prompt.lowercase()
        if (coder && bound != null && !hasFiles && (SafeDelete.wants(bound, um.prompt) || (aiIntent == "DELETE" && SafeDelete.mentionsFile(um.prompt)))) {
            val pj = bound; val txt = um.prompt
            Thread {
                val rep = try { SafeDelete.handleChat(pj, txt) } catch (e: Exception) { "Delete ka kaam poora nahi ho paya, kuch bhi nahi hata: " + (e.message ?: "").take(120) }
                ui { answerInstant(rep) }
            }.start()
            return
        }
        val looksQ = lowerP.trim().endsWith("?") || Regex("^(kya|kaise|kaun|kab|kyun|kyu|kitna|what|how|why|when|which|explain|batao|samjhao|can you|is it)\\b").containsMatchIn(lowerP.trim())
        fun intentOf(s: String): String {
            val r = projectIntent(s)
            val ai = aiIntent
            if (!ai.isNullOrEmpty()) return when (ai) { "CHANGE", "FIX_APK", "NEW" -> "change"; "APK" -> "apk"; "RUN" -> "run"; else -> "answer" }
            if (!coder || bound == null) return r
            val low = s.lowercase().trim()
            // this panel does everything the AI panel does; only real coding / building requests become project work
            if (r == "apk" || r == "run") return r
            if (smallTalk(low) || !codeLike(s, low, false)) return "answer"
            if (RunnerStore.files(bound).isEmpty() && !NO_CHANGE.containsMatchIn(low) && !questionOnly(low)) return "change"
            return if (r == "answer" && !questionOnly(low)) "change" else r
        }
        val wordP = Regex("project|\u092a\u094d\u0930\u094b\u091c\u0947\u0915\u094d\u091f").containsMatchIn(lowerP)
        val updWords = Regex("\\b(isme|isko|ise|isse|update|upgrade|badlo|badal|change|fix|sudhar|add|jodo|hatao|improve|feature|theek)\\b").containsMatchIn(lowerP)
        // "make me a NEW app / website / project" is always a new project, never an addition to the project that is open
        val fresh = Regex("\\b(naya|nayi|new|alag|another|ek aur|dusra|doosra)\\b").containsMatchIn(lowerP)
        val nounRx = Regex("\\b(app|apps|application|website|web site|webpage|game|widget|calculator|tool|launcher|dashboard|portfolio|landing page|tracker|quiz|chatbot|extension|apk|wallpaper|clock|project)\\b")
        val refersThis = Regex("\\b(is app|is website|is project|isi app|isi project|upar wale|upar wali|pichle app|pichle project|isme|isko)\\b").containsMatchIn(lowerP) && !AiChatEngine.isBuildRequest(um.prompt)
        val numericRef = Regex("project\\s*#?\\s*\\d+|#\\s*\\d+").containsMatchIn(lowerP)
        val apkIntent = intentOf(um.prompt) == "apk" && (!fresh || Regex("^\\W*(build|make|create|generate|bana|banao|nikalo)?\\s*(an?\\s+|the\\s+)?apk\\W*$").containsMatchIn(lowerP)) && (lowerP.trim().split(Regex("\\s+")).size <= 25 || chat.projectId.isNotBlank())
        val newThing = !hasFiles && !apkIntent && AiChatEngine.isBuildRequest(um.prompt) && nounRx.containsMatchIn(lowerP)
        val askNew = !hasFiles && !apkIntent && fresh && Regex("project|app|website|game|widget").containsMatchIn(lowerP)
        val makeNew = !coder && (if (!aiIntent.isNullOrEmpty()) (aiIntent == "NEW" && !hasFiles && !numericRef && !refersThis) else ((newThing || askNew) && !numericRef && !refersThis))
        if (!coder && !hasFiles && (makeNew || apkIntent)) { answerInstant(CODER_HINT); return }
        val ref = if (hasFiles || makeNew || coder) RunnerStore.Ref(null, emptyList()) else RunnerStore.resolve(um.prompt)
        if (ref.many.isNotEmpty()) {
            answerInstant("Which project? Please specify the number (for example \"project 2\"):\n" + ref.many.joinToString("\n") { "\u2022 " + RunnerStore.label(it) })
            return
        }
        // the project this message is about: one named / numbered by the user, else this project chat's own, else the one built in this chat
        val explicit = ref.one?.takeIf { wordP || !AiChatEngine.isBuildRequest(um.prompt) || updWords }
        var proj: RunnerStore.Proj? = if (makeNew) null else (explicit ?: bound)
        if (proj == null && !hasFiles && !makeNew) {
            val t = findUpdateTarget(um, idx); if (t != null && intentOf(um.prompt) == "change") proj = t
            if (proj == null && intentOf(um.prompt) == "apk") proj = chat.msgs.subList(0, idx).lastOrNull { it.project.isNotBlank() }?.let { RunnerStore.proj(it.project) }
        }
        // "build apk" never creates a new project: it builds the newest project that has code, or says there is none
        if (!hasFiles && apkIntent && proj == null) {
            val recent = RunnerStore.list().firstOrNull { RunnerStore.files(it).isNotEmpty() && !JobCenter.isRunning(it.id) } ?: RunnerStore.list().firstOrNull { RunnerStore.files(it).isNotEmpty() }
            if (recent != null) proj = recent else { answerInstant("There is no app to build yet. Describe the app you want; I will show a preview first, and then you can ask for the APK."); return }
        }
        if (makeNew && !AiChatEngine.isDeviceCommand(um.prompt)) {
            // the same request again (a retry, or a mis-heard "apk" command) must not silently start a second project
            val dup = if (fresh) null else RunnerStore.list().firstOrNull { p ->
                val m = RunnerStore.meta(p)
                System.currentTimeMillis() - m.optLong("updated") < 6 * 3600_000L && sameRequest(m.optString("desc"), um.prompt)
            }
            if (dup != null) { answerInstant("This looks like the request for ${RunnerStore.label(dup)}, which already exists. Say \"build apk\" to get its APK, describe a change to update it, or say \"new project\" if you really want a separate one."); return }
            answerInstant(CODER_HINT); return
        }
        if (coder && proj != null && !hasFiles && Regex("^(undo|revert)\\b|undo (kar|change|the)|change (wapas|undo)|pichla (change|update) (wapas|hatao|undo)|pehle jaisa kar|purana wapas").containsMatchIn(lowerP)) { doUndo(proj); return }
        if (coder && proj != null && !hasFiles && Regex("debug report|journal|kya problem|kaun si problem|kya error aaya|kya bug aaya|kya galti hui|what went wrong|what problems|problems? (found|fixed)|what did you fix|kya fix kiya").containsMatchIn(lowerP)) { answerInstant(BuilderAgent.debugReport(proj)); return }
        if (!hasFiles && AiChatEngine.isStatusQuery(um.prompt) && JobCenter.hasAny()) { answerInstant(if (proj != null && JobCenter.isRunning(proj.id)) JobCenter.progressText(proj.id) else JobCenter.statusText(proj)); return }
        if (!hasFiles && AiChatEngine.isDeviceCommand(um.prompt)) { runDevice(um); return }
        val attachBuild = coder && hasFiles && proj != null && (if (!aiIntent.isNullOrEmpty()) (aiIntent == "CHANGE" || aiIntent == "FIX_APK" || aiIntent == "NEW") else (!questionOnly(lowerP) && codeLike(um.prompt, lowerP, true)))
        if (proj != null && (!hasFiles || attachBuild)) {
            when (if (attachBuild) "change" else intentOf(um.prompt)) {
                "run" -> { answerInstant("Running ${RunnerStore.label(proj)}. Output appears in Runner."); runner.openProject(proj, null, true); return }
                "change" -> { runBuilder(um, idx, proj, false, if (!aiIntent.isNullOrEmpty()) aiIntent == "FIX_APK" else (mentionsApk(lowerP) && FIX_FIRST.containsMatchIn(lowerP))); return }
                "apk" -> {
                    val target = if (RunnerStore.files(proj).isNotEmpty()) proj else chat.msgs.subList(0, idx).lastOrNull { m -> m.project.isNotBlank() && (RunnerStore.proj(m.project)?.let { RunnerStore.files(it).isNotEmpty() } == true) }?.let { RunnerStore.proj(it.project) }
                    if (target == null) { answerInstant("There is no app to build yet. Describe the app you want; I will show a preview first, and then you can ask for the APK."); return }
                    if (ApkBuilder.token.isBlank()) { answerInstant("A GitHub token is required to build the APK. Tap the GitHub token option on the Coder home screen, paste the token, then send 'build apk' again."); runner.openProject(proj, null, false); return }
                    runBuilder(um, idx, target, true); return
                }
            }
        } else if (!hasFiles && AiChatEngine.isBuildRequest(um.prompt) && !mentionsApk(lowerP)) { answerInstant(if (coder) "This project no longer exists. Go back and create a new project." else CODER_HINT); return }
        if (um.wantImage || AiChatEngine.isImageRequest(um.prompt, hasImagePart(um))) { generateImage(um, idx); return }
        val quick = if (hasFiles) null else AiChatEngine.instant(um.prompt)
        if (quick != null) { answerInstant(quick); return }
        val past = chat.msgs.subList(0, idx).toList()
        val parts = JSONArray()
        um.parts?.let { p -> for (i in 0 until p.length()) parts.put(p.get(i)) }
        parts.put(JSONObject().put("text", um.prompt + um.fileText))
        val mine = ChatStore.Msg("model", "")
        chat.msgs.add(mine)
        ChatStore.save(chat)
        empty.visibility = View.GONE; scroll.visibility = View.VISIBLE
        val a = addAssistant(); streamBody = a.body; latest = ""
        val first = newText(); a.body.addView(first, LinearLayout.LayoutParams(-1, -2))
        startDots(first); toBottom(true)
        generating = true; cancelFlag = false; sendIcon.kind = "stop"; sendIcon.invalidate()
        val id = ++runId
        val search = Prefs.chatSearch || (!hasFiles && AiChatEngine.needsWeb(um.prompt))
        val cx = AiChatEngine.complexity(um.prompt, hasFiles, search)
        KeyPool.pinned = um.pinKey
        val ctx: String? = proj?.let { try { BuilderAgent.context(it) } catch (_: Exception) { null } }
        Thread {
            var err: String? = null
            var res: AiChatEngine.Result? = null
            try {
                val go = { AiChatEngine.stream(past, parts, curModel().ifBlank { if (coder) (AiChatEngine.codingList().firstOrNull()?.id ?: "") else "" }, search, cx, { s -> latest = s; if (id == runId) pushUi(a.body) }, { cancelFlag || id != runId }, { c -> conn = c }) }
                res = if (ctx != null) AiChatEngine.withContext(ctx, go) else go()
            } catch (e: ApiError) {
                err = if (e.code == 429) "The Gemini quota is exhausted. Choose another key or model, or try again later." else if (e.code == 401 || e.code == 403) "The service rejected the API key (${e.code}). Open Setup > Your keys, remove that key and add a valid one." else "AI error ${e.code}: ${e.message?.take(120)}"
            } catch (e: Exception) { err = e.message ?: "Something went wrong" }
            KeyPool.pinned = null
            post {
                if (id != runId) return@post
                stopDots(); generating = false; sendIcon.kind = "send"; sendIcon.invalidate(); streamBody = null
                val text = res?.text.orEmpty().ifBlank { if (err == null && cancelFlag) latest else "" }
                if (text.isBlank()) {
                    chat.msgs.remove(mine)
                    a.body.removeAllViews()
                    a.body.addView(newText().apply { setTextColor(0xFFB3261E.toInt()); this.text = err ?: "Cancelled." }, LinearLayout.LayoutParams(-1, -2))
                } else {
                    mine.text = text; mine.sources = res?.sources ?: emptyList()
                    renderInto(a.body, mine.text, mine.sources, true); fillActions(a, mine)
                    if (err != null) a.body.addView(newText().apply { setTextColor(0xFFB3261E.toInt()); this.text = "$err" }, LinearLayout.LayoutParams(-1, -2))
                    UserModel.learnAsync(um.prompt, mine.text)
                    val used = res?.model.orEmpty()
                    if (used.isNotBlank()) { usedModel = used.removePrefix("gemini-"); refreshHeader() }
                }
                ChatStore.save(chat); latest = ""
                toBottom(false)
            }
        }.start()
    }

    // ---------- instant replies and image generation ----------
    private fun answerInstant(text: String) {
        val mine = ChatStore.Msg("model", text)
        chat.msgs.add(mine); ChatStore.save(chat)
        empty.visibility = View.GONE; scroll.visibility = View.VISIBLE
        val a = addAssistant(); renderInto(a.body, text, emptyList(), true); fillActions(a, mine)
        usedModel = "instant"; refreshHeader(); toBottom(true)
    }

    /** Animated 'image is being made' card: moving light plus a noise grid that settles down, with a running seconds counter. */
    private inner class ShimmerCard : View(act) {
        var label = "Generating image..."
        private var phase = 0f
        private var running = false
        private var t0 = System.currentTimeMillis()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3F5359.toInt(); textSize = dp(13).toFloat(); textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
        private val tick = object : Runnable { override fun run() { if (!running) return; phase = (phase + 0.02f) % 1f; invalidate(); postDelayed(this, 40) } }
        fun begin() { running = true; t0 = System.currentTimeMillis(); post(tick) }
        fun end() { running = false }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val rad = dp(14).toFloat()
            p.shader = LinearGradient(w * (phase * 2 - 1), 0f, w * (phase * 2), h, intArrayOf(0xFFE6E8E4.toInt(), 0xFFF7F7F3.toInt(), 0xFFE6E8E4.toInt()), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(0f, 0f, w, h), rad, rad, p)
            p.shader = null
            val secs = (System.currentTimeMillis() - t0) / 1000
            val amp = maxOf(0.18f, 1f - secs / 25f)
            val cols = 10; val rows = 12
            val cw = w / cols; val ch = h / rows
            val tt = (System.currentTimeMillis() - t0) / 120.0
            for (cx in 0 until cols) for (cy in 0 until rows) {
                val v = Math.abs(Math.sin(cx * 12.9898 + cy * 78.233 + Math.floor(tt) * 3.1) * 43758.5453) % 1.0
                val a = (v * amp * 70).toInt().coerceIn(0, 90)
                p.color = (a shl 24) or (if ((cx + cy) % 2 == 0) 0x20808D else 0xB08968)
                c.drawRect(cx * cw + 2, cy * ch + 2, (cx + 1) * cw - 2, (cy + 1) * ch - 2, p)
            }
            c.drawText("$label  ${secs}s", w / 2, h / 2, tp)
        }
    }

    private fun decodeFile(name: String, maxDim: Int): Bitmap? {
        val f = ChatStore.imageFile(name); if (!f.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1; while (maxOf(o.outWidth, o.outHeight) / s > maxDim) s *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }

    private fun roundOutline(v: View) { v.clipToOutline = true; v.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(view: View, o: Outline) { o.setRoundRect(0, 0, view.width, view.height, dp(14).toFloat()) } } }

    private fun imageSize(bmp: Bitmap): Pair<Int, Int> {
        val dm = act.resources.displayMetrics
        var w = (if (list.width > 0) list.width else dm.widthPixels) - dp(8)
        var h = (w.toFloat() * bmp.height / bmp.width).toInt()
        val maxH = (dm.heightPixels * 0.62f).toInt()
        if (h > maxH) { h = maxH; w = (h.toFloat() * bmp.width / bmp.height).toInt() }
        return w to h
    }

    /** Shows the image coming into focus: a tiny blurry version sharpens in a few quick steps. */
    private fun revealImage(body: LinearLayout, bmp: Bitmap, fname: String, animate: Boolean) {
        val (w, h) = imageSize(bmp)
        val iv = ImageView(act).apply { scaleType = ImageView.ScaleType.FIT_XY; setBackgroundColor(0xFFEDEDE8.toInt()) }
        roundOutline(iv)
        iv.setOnClickListener { showFull(fname) }
        body.addView(iv, 0, LinearLayout.LayoutParams(w, h).apply { topMargin = dp(4); bottomMargin = dp(6) })
        if (!animate) { iv.setImageBitmap(bmp); return }
        val steps = intArrayOf(48, 24, 12, 6, 3, 1)
        var k = 0
        val hd = Handler(Looper.getMainLooper())
        val r = object : Runnable {
            override fun run() {
                if (k >= steps.size) return
                val d = steps[k++]
                iv.setImageBitmap(if (d == 1) bmp else Bitmap.createScaledBitmap(bmp, maxOf(4, bmp.width / d), maxOf(4, bmp.height / d), true))
                if (k < steps.size) hd.postDelayed(this, 150)
            }
        }
        hd.post(r)
    }

    private fun showFull(fname: String) { decodeFile(fname, 2400)?.let { showFullBitmap(it) } }

    private fun showSavedImage(a: Asst, m: ChatStore.Msg) {
        val bmp = decodeFile(m.image, 1400)
        if (bmp != null) revealImage(a.body, bmp, m.image, false)
        else a.body.addView(newText().apply { text = "(This image is no longer on the device)"; setTextColor(DIM) })
        if (m.text.isNotBlank()) a.body.addView(newText().apply { setText(renderMd(m.text, dp(1).toFloat()), TextView.BufferType.SPANNABLE) })
        fillImageActions(a, m)
    }

    private fun galleryUri(fname: String): Uri? {
        bitmapUris[fname]?.let { return it }
        val f = ChatStore.imageFile(fname); if (!f.exists()) return null
        val mime = if (fname.endsWith(".jpg")) "image/jpeg" else "image/png"
        val cv = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "jarvis_" + fname); put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Jarvis")
        }
        val cr = act.contentResolver
        val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
        cr.openOutputStream(uri)?.use { it.write(f.readBytes()) } ?: return null
        bitmapUris[fname] = uri
        return uri
    }

    private fun fillImageActions(a: Asst, m: ChatStore.Msg) {
        a.actions.removeAllViews()
        a.actions.addView(pill("Save") { if (galleryUri(m.image) != null) Toast.makeText(act, "Saved to Gallery (Pictures/Jarvis)", Toast.LENGTH_SHORT).show() else Toast.makeText(act, "Could not save", Toast.LENGTH_SHORT).show() })
        a.actions.addView(pill("Share") {
            val u = galleryUri(m.image)
            if (u != null) act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share image"))
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        a.actions.addView(pill("Retry") { val i = chat.msgs.indexOf(m); val u = chat.msgs.getOrNull(i - 1); if (u != null && u.role == "user") regenerateFrom(u, u.prompt) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        a.actions.visibility = View.VISIBLE
    }

    /** If the user says 'isko blue kar do' and sends no new photo, the last generated image is used as the base. */
    private fun lastImageParts(idx: Int): JSONArray? {
        val prev = chat.msgs.subList(0, idx).lastOrNull { it.image.isNotBlank() } ?: return null
        val f = ChatStore.imageFile(prev.image); if (!f.exists()) return null
        val mime = if (prev.image.endsWith(".jpg")) "image/jpeg" else "image/png"
        return JSONArray().put(JSONObject().put("inlineData", JSONObject().put("mimeType", mime).put("data", Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))))
    }

    /** Asks before a personal photo goes to a free third-party service. Must be called from a background thread. */
    private fun askHorde(): Boolean {
        val latch = java.util.concurrent.CountDownLatch(1)
        var ok = false
        post {
            dlg().setTitle("Send the photo to the free service?")
                .setMessage("Gemini photo editing is not enabled for this key. Free editing uses AI Horde, a volunteer GPU network: your photo is sent there and anonymous images may be shared in a public dataset. Quality is lower (small size) and it can take 1-3 minutes. Do not send personal photos.")
                .setPositiveButton("Send") { _, _ -> ok = true; latch.countDown() }
                .setNegativeButton("Cancel") { _, _ -> latch.countDown() }
                .setOnCancelListener { latch.countDown() }
                .show()
        }
        latch.await()
        return ok
    }

    private fun generateImage(um: ChatStore.Msg, idx: Int) {
        val mine = ChatStore.Msg("model", "")
        chat.msgs.add(mine); ChatStore.save(chat)
        empty.visibility = View.GONE; scroll.visibility = View.VISIBLE
        val a = addAssistant(); streamBody = null
        val card = ShimmerCard()
        a.body.addView(card, LinearLayout.LayoutParams(-1, dp(330)).apply { topMargin = dp(4) })
        card.begin(); toBottom(true)
        generating = true; cancelFlag = false; sendIcon.kind = "stop"; sendIcon.invalidate()
        val id = ++runId
        val base = um.parts ?: if (Regex("\\b(isko|ise|isme|usko|use|this|it|same|previous|pichli|pehle wali)\\b|इसको|इसे").containsMatchIn(um.prompt.lowercase())) lastImageParts(idx) else null
        Thread {
            var res: AiChatEngine.ImageResult? = null; var err: String? = null
            try { res = AiChatEngine.image(um.prompt, base, { cancelFlag || id != runId }, { c -> conn = c }, { msg -> post { if (id == runId) { card.label = msg; card.invalidate() } } }, { askHorde() }) }
            catch (e: ApiError) {
                err = when (e.code) { 429 -> "The image quota is exhausted. Try again later or use a different key."; 403 -> "This API key does not have permission to generate images (403)."; else -> "Image error ${e.code}: ${e.message?.take(120)}" }
            } catch (e: Exception) { err = e.message ?: "Image generation failed" }
            var fname = ""; var bmp: Bitmap? = null
            val r = res
            if (r != null) { try { fname = ChatStore.saveImage(r.bytes, r.mime); bmp = decodeFile(fname, 1400) } catch (_: Exception) { } }
            val fb = bmp
            post {
                if (id != runId) return@post
                card.end(); generating = false; sendIcon.kind = "send"; sendIcon.invalidate()
                a.body.removeAllViews()
                if (fb != null && r != null) {
                    mine.image = fname; mine.text = r.text
                    usedModel = r.model.removePrefix("gemini-"); refreshHeader()
                    UserModel.learnAsync(um.prompt, "")
                    revealImage(a.body, fb, fname, true)
                    if (r.text.isNotBlank()) a.body.addView(newText().apply { setText(renderMd(r.text, dp(1).toFloat()), TextView.BufferType.SPANNABLE) })
                    fillImageActions(a, mine)
                } else {
                    chat.msgs.remove(mine)
                    a.body.addView(newText().apply { setTextColor(0xFFB3261E.toInt()); text = err ?: "The image could not be generated." })
                }
                ChatStore.save(chat); toBottom(true)
            }
        }.start()
    }

    /** Phone commands typed here go to Jarvis itself: the panel is the big form of the command box. */
    private fun runDevice(um: ChatStore.Msg) {
        val mine = ChatStore.Msg("model", "")
        chat.msgs.add(mine); ChatStore.save(chat)
        empty.visibility = View.GONE; scroll.visibility = View.VISIBLE
        val a = addAssistant(); val first = newText(); a.body.addView(first, LinearLayout.LayoutParams(-1, -2))
        startDots(first); toBottom(true)
        generating = true; cancelFlag = false; sendIcon.kind = "stop"; sendIcon.invalidate()
        val id = ++runId
        val raw = um.prompt.trim()
        val cmd = when { raw.lowercase().startsWith("hey jarvis") -> raw.drop(10).trim(' ', ','); raw.lowercase().startsWith("jarvis ") -> raw.drop(7).trim(); else -> raw }
        try { Bus.say(Prefs.userName, cmd) } catch (_: Exception) { }
        Brain.handle(cmd) { r ->
            post {
                if (id != runId) return@post
                stopDots(); generating = false; sendIcon.kind = "send"; sendIcon.invalidate()
                mine.text = r; a.body.removeAllViews(); renderInto(a.body, r, emptyList(), true); fillActions(a, mine)
                try { Bus.say("Jarvis", r) } catch (_: Exception) { }
                ChatStore.save(chat); usedModel = "Jarvis (phone control)"; refreshHeader(); toBottom(true)
            }
        }
    }

    private fun findUpdateTarget(um: ChatStore.Msg, idx: Int): RunnerStore.Proj? {
        val last = chat.msgs.subList(0, idx).lastOrNull { it.project.isNotBlank() } ?: return null
        val t = um.prompt.lowercase()
        val upd = Regex("\\b(isme|isko|ise|isse|ye app|ye website|is app|is website|same|update|upgrade|badlo|badal|change|fix|sudhar|add karo|jodo|hatao|improve|feature)\\b|\u0907\u0938\u092e\u0947\u0902|\u0907\u0938\u0915\u094b").containsMatchIn(t)
        val fresh = Regex("\\b(naya|nayi|new|alag|another|ek aur)\\b").containsMatchIn(t)
        return if (upd && !fresh) RunnerStore.proj(last.project) else null
    }

    /** Turns the AI's run-on summary into a clean one-liner plus a bullet list of decisions, and never claims an APK before it exists. */
    private fun tidySummary(s: String): String {
        val t = s.replace(Regex("(?i)\\s*\\bAPK\\s+(is\\s+)?(ready|built)\\b\\s*[\u2014\u2013-]*\\s*"), ": ").trim().trimStart(':', ' ')
        val m = Regex("(?i)decisions made:\\s*([^\\n]+?)(?:\\.\\s*(?:\\n|$)|\\n|$)").find(t) ?: return t
        val items = ArrayList<String>(); val cur = StringBuilder(); var depth = 0
        for (ch in m.groupValues[1]) {
            if (ch == '(') depth++ else if (ch == ')') depth = maxOf(0, depth - 1)
            if (ch == ',' && depth == 0) { items.add(cur.toString().trim()); cur.clear() } else cur.append(ch)
        }
        if (cur.isNotBlank()) items.add(cur.toString().trim())
        val bullets = "**Key decisions**\n" + items.filter { it.isNotBlank() }.joinToString("\n") { "- " + it.replaceFirstChar { c -> c.uppercase() } }
        return t.replaceRange(m.range, bullets)
    }

    private fun builderText(r: BuilderAgent.Result): String {
        val sb = StringBuilder()
        val hasApk = r.links.any { it.first.startsWith("APK") }
        sb.append(if (hasApk) "The APK for **${RunnerStore.label(r.proj)}** is ready" else if (r.ok) "**${RunnerStore.label(r.proj)}** is ready" else "**${RunnerStore.label(r.proj)}** was created, but some errors remain")
        if (r.summary.isNotBlank()) sb.append("\n\n").append(tidySummary(r.summary))
        val noteClean = r.note.replace(Regex("\\s*The APK has not been built yet\\.?"), "").trim()
        if (noteClean.isNotBlank()) sb.append("\n\n").append(noteClean)
        if (!r.ok) { val st = JobCenter.lastSteps(r.proj.id, 8); if (st.isNotEmpty()) sb.append("\n\nWhat happened:\n").append(st.joinToString("\n") { "\u2022 " + it.take(160) }) }
        if (hasApk) sb.append("\n\nYour app is ready. Install the APK from the link below; future builds install over it as updates. Describe any change you want and only that part will be modified.")
        else sb.append("\n\nReview the **Preview** first. If it looks right, send \"build apk\" (or tap APK). Tell me if you want changes. The APK has not been built yet.")
        return sb.toString()
    }

    /** Any way of asking for the installable file: "apk", "build apk", "apk do", "install link", "एपीके". It never means "start a new project". */
    private fun sameRequest(desc: String, prompt: String): Boolean {
        fun toks(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
        val a = toks(desc); val b = toks(prompt.take(160))
        if (a.size < 3 || b.size < 3) return false
        return a.intersect(b).size.toDouble() / minOf(a.size, b.size) >= 0.8
    }

    /** "fix it and build apk": the fix comes first, the APK only after the fix worked. */
    private val FIX_FIRST = Regex("\\b(fix|debug|solve|repair|resolve|theek|thik|sudhar\\w*|error|bug|crash\\w*|fail\\w*|problem|update|upgrade|add|jodo|badlo|badal\\w*|change)\\b")

    private fun mentionsApk(lower: String) = Regex("\\b(apk|apks)\\b|एपीके|install(able)? (link|file)|installer").containsMatchIn(lower)

    private val NO_CHANGE = Regex("(change|update|badal\\w*|edit|fix|sudhar\\w*)\\s+(nahi|nhi|mat)\\b|\\b(nahi|nhi)\\s+(karna|badalna|badalni|change)|\\bmat\\s+(badlo|badal|karo|change|todo)|\\bsirf\\s+(puch|pooch|poochh|jaan|jaanna|dekh|samajh)|just (asking|a question)|don'?t change|do not change|without chang|(puch|pooch|poochh|puchh)\\s*(raha|rahi|rha|rhi)")
    private val Q_ANY = Regex("\\b(kya|kyu|kyun|kyon|kaise|kaun|kaunsa|kaunsi|kab|kitna|kitne|kitni|kahan|kidhar|kis|what|why|how|when|which|where|explain|samjhao|samjha|batao|bata|btao|matlab|meaning|difference|farak)\\b")
    private val IMPERATIVE = Regex("\\b(make|create|build|generate|write|develop|design|implement|add|fix|upgrade|remove|delete|improve|convert|redesign|rewrite|please|plz)\\b|kar do|kardo|kar de|karo\\b|kariye|bana do|bana de|bana dena|banaiye|banao|bana sakte|badlo|badal do|jodo|jod do|hatao|hata do|likho|likh do|chahiye|chahta|chahti|theek kar")
    /** A question about the project (\"what does solo mode do, I am only asking, do not change\") must be answered, never turned into an edit. */
    /** Is this message about making, changing, fixing, running or building code? Everything else is handled like in the AI panel (chat, images, files, search, phone commands). */
    private fun codeLike(s: String, low: String, hasFiles: Boolean): Boolean {
        if (AiChatEngine.isImageRequest(s, false)) return false
        if (AiChatEngine.isBuildRequest(s)) return true
        if (s.contains("```") || Regex("(?m)^\\s*(import |package |def |class |function |const |let |var |public |<html|<!doctype|#include|fun |val )").containsMatchIn(s) || Regex("(?m)[{};]\\s*$").findAll(s).count() >= 3) return true
        val task = Regex("\\b(app|apps|website|webpage|web page|game|widget|calculator|dashboard|portfolio|landing page|tracker|quiz|launcher|extension|code|coding|program|script|function|bug|error|crash|fix|debug|build|compile|apk|css|html|javascript|python|kotlin|java|api|database|layout|button|screen|feature|ui|ux|design|theme|animation|preview|run|file|files|project)\\b").containsMatchIn(low)
        val verb = Regex("\\b(banao|bana do|bana de|banana|add|jodo|badlo|badal|change|update|upgrade|fix|sudhar|theek|hatao|remove|delete|create|make|convert|clone|replicate|redesign|improve|implement|write|likho|generate)\\b").containsMatchIn(low)
        if (hasFiles) return task || verb
        return (task && verb) || Regex("\\b(error|bug|crash|fix|debug|build|apk|compile)\\b").containsMatchIn(low)
    }

    /** Greetings, thanks and short chat are talked back to; they never start building a project. */
    private fun smallTalk(low: String): Boolean {
        val t = low.trim().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return true
        if (Regex("^(hi+|hii+|hello+|hey+|hlo+|hy|namaste|namaskar|pranam|ram ram|thanks|thank you|thx|shukriya|dhanyavad|ok|okay|ohk|theek hai|thik hai|haan|han|ha|nahi|nhi|acha|accha|achha|good morning|good night|good evening|gm|gn|kaise ho|kya haal hai|kya hal hai|how are you|who are you|tum kaun ho|aap kaun hain|are you there|jarvis)( jarvis| bhai| boss| big boss| ji| sir)*$").matches(t)) return true
        val words = t.split(" ").size
        val taskish = Regex("\\b(app|apps|website|web|page|game|widget|calculator|tool|dashboard|portfolio|tracker|quiz|launcher|project|code|bug|error|fix|build|banao|bana|add|badlo|change|update|design|button|screen|feature|apk|file|preview)\\b").containsMatchIn(t)
        return words <= 2 && !taskish
    }

    private fun questionOnly(t: String): Boolean = NO_CHANGE.containsMatchIn(t) || ((t.endsWith("?") || Q_ANY.containsMatchIn(t)) && !IMPERATIVE.containsMatchIn(t))

    private fun projectIntent(text: String): String {
        val t = text.lowercase().trim()
        if (mentionsApk(t) && !(t.endsWith("?") && Regex("^(kya|kaise|kaun|kab|kyun|kyu|kitna|what|how|why|can you|is it|does|do)\\b").containsMatchIn(t))) return if (FIX_FIRST.containsMatchIn(t) && !NO_CHANGE.containsMatchIn(t)) "change" else "apk"
        if (t.split(" ").size <= 8 && Regex("^(run|chala|chalao|chalake|preview|dikhao|dikha|kholo)\\b|chala (ke|kar) dikha|run karo|preview dikha").containsMatchIn(t)) return "run"
        if (questionOnly(t)) return "answer"
        val q = t.endsWith("?") || Regex("^(kya|kaise|kaun|kab|kyun|kyu|kitna|kitne|kahan|what|how|why|when|which|explain|batao|bata do|btao|samjhao|is it|can you|ye kya|isme kya)\\b").containsMatchIn(t)
        val chg = Regex("\\b(add|jodo|jod do|badlo|badal|change|fix|sudhar|sudhaar|theek|update|upgrade|hatao|remove|delete|banao|bana do|bana de|make|create|improve|sundar|bada|chhota|color|rang|dark|light|theme|feature|speed|animation|responsive|bug|error|redesign|rewrite|aur achha)\\b").containsMatchIn(t)
        if (!chg) return "answer"
        if (!q) return "change"
        return if (Regex("kar do|karo|kardo|please|\\bplz\\b|bana do|jodo|add kar|hatao").containsMatchIn(t) && !t.endsWith("?")) "change" else "answer"
    }

    /** "Make me an app / website ...": the AI writes it, Jarvis runs and fixes it in the background (even if you leave this chat), then tells you here. */
    private fun runBuilder(um: ChatStore.Msg, idx: Int, forced: RunnerStore.Proj?, apk: Boolean = false, thenApk: Boolean = false) {
        val owner = chat
        val mine = ChatStore.Msg("model", "")
        owner.msgs.add(mine); ChatStore.save(owner)
        empty.visibility = View.GONE; scroll.visibility = View.VISIBLE
        val a = addAssistant(); streamBody = null
        pending[mine] = a
        val prog = newText().apply { setTextColor(DIM); textSize = 13.5f; text = "Starting..." }
        a.body.addView(prog, LinearLayout.LayoutParams(-1, -2))
        val job = java.util.concurrent.atomic.AtomicBoolean(false)
        builderJob = job; builderOwner = owner
        jobsByChat.getOrPut(owner.id) { ArrayList() }.add(job)
        activeChats.merge(owner.id, 1) { x, y -> x + y }
        generating = true; cancelFlag = false; sendIcon.kind = "stop"; sendIcon.invalidate()
        val existing = forced
        toBottom(true)
        if (existing != null) {
            // the clock and the file being written keep moving even between steps
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            h.post(object : Runnable {
                override fun run() {
                    if (!pending.containsKey(mine)) return
                    val pt = JobCenter.progressText(existing.id)
                    if (pt.isNotBlank() && chat === owner && prog.parent != null) prog.text = pt
                    h.postDelayed(this, 1500)
                }
            })
        }
        Thread {
            val lines = ArrayList<String>(); var liveLine = ""
            fun show() {
                val pt = if (existing != null) JobCenter.progressText(existing.id) else ""
                val txt = if (pt.isNotBlank()) pt else synchronized(lines) { (lines.takeLast(6) + (if (liveLine.isNotEmpty()) listOf(liveLine) else emptyList())).joinToString("\n") }
                ui { if (chat === owner && prog.parent != null) { prog.text = txt; toBottom(false) } }
            }
            val st: (String) -> Unit = { line -> synchronized(lines) { lines.add(line); liveLine = "" }; show() }
            val liveCb: (String) -> Unit = { partial -> val t = BuilderAgent.liveSummary(partial); if (t != liveLine) { liveLine = t; show() } }
            var res: BuilderAgent.Result? = null; var err: String? = null
            try { res = if (apk && existing != null) BuilderAgent.apkOnly(act, existing, st) { job.get() } else run { um.parts?.let { AiChatEngine.attachTL.set(it) }; try { BuilderAgent.build(act, um.prompt + (if (um.fileText.isNotBlank()) "\n\nATTACHED FILES (user ne diye hain; inhe project mein use / convert karo):" + um.fileText.take(30000) else ""), existing, st, liveCb) { job.get() } } finally { AiChatEngine.attachTL.remove() } } ; val fixed = res; if (thenApk && fixed != null && fixed.ok && !job.get()) { st("The fix worked. Now building the APK..."); val ar = BuilderAgent.apkOnly(act, fixed.proj, st) { job.get() }; res = BuilderAgent.Result(ar.proj, fixed.summary, ar.links, ar.ok, (fixed.note + "\n" + ar.note).trim()) } } catch (e: Exception) { err = e.message ?: "Build failed" }
            ui {
                activeChats.compute(owner.id) { _, v -> if (v == null || v <= 1) null else v - 1 }
                val view = pending.remove(mine) ?: a
                jobsByChat[owner.id]?.remove(job)
                if (!ChatStore.exists(owner.id)) {
                    if (builderJob === job) { builderJob = null; builderOwner = null }
                    return@ui
                }
                val r = res
                val showing = chat === owner
                if (r == null) {
                    owner.msgs.remove(mine); ChatStore.save(owner)
                    if (showing) { view.body.removeAllViews(); view.body.addView(newText().apply { setTextColor(0xFFB3261E.toInt()); text = err ?: "Build failed." }) }
                } else {
                    mine.project = r.proj.id; mine.links = r.links.map { ChatStore.Link(it.first, it.second) }; mine.text = builderText(r)
                    ChatStore.save(owner)
                    if (owner.projectId != r.proj.id) { try { recordInProjectChat(r.proj, um.prompt, mine) } catch (_: Exception) { } }
                    if (owner.projectId.isBlank()) {
                        // the conversation about a project belongs to the project: it is kept under History > Projects, not in the general chats
                        owner.msgs.remove(um); owner.msgs.remove(mine)
                        if (owner.msgs.isEmpty()) ChatStore.delete(owner.id) else ChatStore.save(owner)
                        if (showing) { generating = false; sendIcon.kind = "send"; sendIcon.invalidate(); openProjectChat(r.proj) }
                    } else if (showing) { view.body.removeAllViews(); showBuilderMsg(view, mine); toBottom(true) }
                    UserModel.learnAsync(um.prompt, mine.text)
                    if (coder && r.ok) onBuilt?.invoke(r.proj)
                }
                if (builderJob === job) { builderJob = null; builderOwner = null; if (showing) { generating = false; sendIcon.kind = "send"; sendIcon.invalidate() } }
                refreshProjBar()
            }
        }.start()
    }

    private var watching = false
    private var watchTv: TextView? = null
    private fun bgText(): String = (if (chat.projectId.isNotBlank()) JobCenter.progressText(chat.projectId) else "").ifBlank { "Working in the background..." }
    /** A build for this chat is still running (maybe started before this screen was re-created): keep checking, then reload the finished result. */
    private fun watchChat() {
        if (watching) return
        watching = true
        val id = chat.id
        fun tick() {
            postDelayed({
                if (chat.id != id) { watching = false; return@postDelayed }
                watchTv?.let { v -> if (v.parent != null) v.text = bgText() }
                val busy = activeChats.containsKey(id) || (chat.projectId.isNotBlank() && JobCenter.isRunning(chat.projectId))
                if (busy) tick() else {
                    watching = false
                    ChatStore.load(id)?.let { c -> chat.msgs.clear(); chat.msgs.addAll(c.msgs) }
                    renderAll()
                }
            }, 2000)
        }
        tick()
    }

    private fun showBuilderMsg(a: Asst, m: ChatStore.Msg) {
        renderInto(a.body, m.text, emptyList(), true)
        for (l in m.links) { if (coder && !l.url.startsWith("https://")) continue; a.body.addView(linkChip(l.label, l.url, m.project), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }) }
        if (coder) { fillActions(a, m); return }
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(pill("Preview") { val p = RunnerStore.proj(m.project); if (p != null) { runner.openProject(p, null, false); runner.previewNow() } else Toast.makeText(act, "This project is no longer in History", Toast.LENGTH_SHORT).show() }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        row.addView(pill("Open in Runner") { val p = RunnerStore.proj(m.project); if (p != null) runner.openProject(p, null, false) else Toast.makeText(act, "This project is no longer in History", Toast.LENGTH_SHORT).show() })
        row.addView(pill("Project chat") { val p = RunnerStore.proj(m.project); if (p != null) openProjectChat(p) else Toast.makeText(act, "This project is no longer in History", Toast.LENGTH_SHORT).show() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        a.body.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        fillActions(a, m)
    }

    /** A link you can read, copy and open - right inside the chat. */
    private fun linkChip(label: String, url: String, projId: String): View {
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; background = round(0xFFFFFFFF.toInt(), LINE, 12); setPadding(dp(12), dp(10), dp(12), dp(10)) }
        box.addView(TextView(act).strong().apply { text = label; textSize = 13f; setTextColor(TEXT) })
        box.addView(TextView(act).plain().apply { text = url; textSize = 12f; setTextColor(ACCENT); setTextIsSelectable(true) })
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(pill("Copy link") { copyText(url) })
        row.addView(pill("Open") { openLink(url, projId) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        box.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        return box
    }

    private fun openLink(url: String, projId: String) {
        Thread {
            try { if (url.startsWith("http://") && !url.contains("github.com")) RunnerStore.proj(projId)?.let { ServerManager.ensure(it) } } catch (_: Exception) { }
            post {
                val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                try { act.startActivity(Intent(i).setPackage("com.android.chrome")) }
                catch (_: Exception) { try { act.startActivity(Intent.createChooser(i, "Browser chuniye")) } catch (_: Exception) { Toast.makeText(act, "No browser found", Toast.LENGTH_SHORT).show() } }
            }
        }.start()
    }

    /** Lets the Jarvis command box hand a big request (like "make an app") to this panel. */
    fun submit(text: String) { input.setText(text); send() }

    /** Stop really stops: every job of this chat, the project's running build, and the model request in flight. */
    private fun stopEverything() {
        val id = chat.id
        jobsByChat[id]?.forEach { it.set(true) }
        builderJob?.let { if (builderOwner?.id == id) it.set(true) }
        if (chat.projectId.isNotBlank()) JobCenter.requestCancel(chat.projectId)
        stopGen()
        generating = false; sendIcon.kind = "send"; sendIcon.invalidate()
        Toast.makeText(act, "Stopping...", Toast.LENGTH_SHORT).show()
    }

    private fun stopGen() {
        if (!generating) return
        cancelFlag = true
        Thread { try { conn?.disconnect() } catch (_: Exception) { } }.start()
    }

    private fun pushUi(body: LinearLayout) {
        if (uiScheduled) return
        uiScheduled = true
        postDelayed({ uiScheduled = false; if (streamBody === body) { stopDots(); renderInto(body, latest, emptyList(), false); toBottom(false) } }, 40)
    }

    // ---------- text rendering (ChatGPT style) ----------
    private fun inline(sb: SpannableStringBuilder, line: String, boldAll: Boolean) {
        var bold = boldAll; var code = false; var italic = false; val buf = StringBuilder()
        fun flush() {
            if (buf.isEmpty()) return
            val s = sb.length; sb.append(buf)
            if (bold) sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, FLAG)
            if (italic) sb.setSpan(StyleSpan(Typeface.ITALIC), s, sb.length, FLAG)
            if (code) { sb.setSpan(TypefaceSpan("monospace"), s, sb.length, FLAG); sb.setSpan(BackgroundColorSpan(0xFFEFEFEA.toInt()), s, sb.length, FLAG) }
            buf.setLength(0)
        }
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                line.startsWith("**", i) -> { flush(); bold = !bold; i += 2 }
                ch == '`' -> { flush(); code = !code; i++ }
                ch == '*' && !code -> {
                    val next = line.getOrNull(i + 1)
                    if (italic) { flush(); italic = false; i++ }
                    else if (next != null && !next.isWhitespace() && next != '*' && line.indexOf('*', i + 1) > 0) { flush(); italic = true; i++ }
                    else { buf.append(ch); i++ }
                }
                else -> { buf.append(ch); i++ }
            }
        }
        flush()
    }

    private fun codeLine(sb: SpannableStringBuilder, raw: String) {
        val s = sb.length
        sb.append(raw)
        sb.setSpan(TypefaceSpan("monospace"), s, sb.length, FLAG)
        sb.setSpan(BackgroundColorSpan(0xFFEFEFEA.toInt()), s, sb.length, FLAG)
        sb.setSpan(RelativeSizeSpan(0.92f), s, sb.length, FLAG)
        sb.append('\n')
    }

    private fun appendTable(sb: SpannableStringBuilder, rows: List<List<String>>) {
        if (rows.isEmpty()) return
        val cols = rows.maxOf { it.size }
        val w = IntArray(cols) { c -> rows.maxOf { r -> (r.getOrNull(c) ?: "").length } }
        val total = w.sum() + 3 * (cols - 1)
        if (total <= 38) {
            for ((ri, r) in rows.withIndex()) {
                val s = sb.length
                sb.append((0 until cols).joinToString(" \u2502 ") { c -> (r.getOrNull(c) ?: "").padEnd(w[c]) }).append('\n')
                sb.setSpan(TypefaceSpan("monospace"), s, sb.length, FLAG); sb.setSpan(BackgroundColorSpan(0xFFF1F1EE.toInt()), s, sb.length, FLAG)
                if (ri == 0) {
                    sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, FLAG)
                    val s2 = sb.length; sb.append("\u2500".repeat(total)).append('\n')
                    sb.setSpan(TypefaceSpan("monospace"), s2, sb.length, FLAG); sb.setSpan(BackgroundColorSpan(0xFFF1F1EE.toInt()), s2, sb.length, FLAG)
                }
            }
        } else {
            val head = rows[0]
            for (r in rows.drop(1)) {
                var s = sb.length; sb.append(r.getOrNull(0) ?: "").append('\n'); sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, FLAG)
                for (c in 1 until cols) { s = sb.length; sb.append("   " + (head.getOrNull(c) ?: "") + ": " + (r.getOrNull(c) ?: "")).append('\n') }
                sb.append('\n')
            }
        }
        sb.append('\n')
    }

    private fun renderMd(src: String, u: Float): CharSequence {
        val t = MathText.convert(src)
        val sb = SpannableStringBuilder()
        val lines = t.lines()
        var i = 0; var inCode = false; var blank = 0
        while (i < lines.size) {
            val raw = lines[i]; val tr = raw.trim()
            if (tr.startsWith("```")) { inCode = !inCode; i++; continue }
            if (inCode) { codeLine(sb, raw); i++; continue }
            if (tr.isEmpty()) { if (sb.isNotEmpty() && blank == 0) sb.append('\n'); blank++; i++; continue }
            blank = 0
            if (Regex("^([-*_])\\1{2,}$").matches(tr.replace(" ", ""))) { i++; continue }
            if (tr.startsWith("|") && tr.count { it == '|' } >= 2) {
                val rows = ArrayList<List<String>>(); var j = i
                while (j < lines.size && lines[j].trim().startsWith("|")) {
                    val cells = lines[j].trim().trim('|').split("|").map { it.trim().replace("**", "").replace("`", "") }
                    if (!cells.all { Regex("^:?-{2,}:?$").matches(it) }) rows.add(cells)
                    j++
                }
                appendTable(sb, rows); i = j; continue
            }
            if (tr.startsWith("\u0001")) {
                val s = sb.length
                sb.append(tr.replace("\u0001", "").replace("\u0002", "")).append('\n')
                sb.setSpan(AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER), s, sb.length, FLAG)
                sb.setSpan(RelativeSizeSpan(1.08f), s, sb.length, FLAG)
                i++; continue
            }
            val hm = Regex("^(#{1,6})\\s+(.*)$").find(tr)
            val bm = Regex("^(\\s*)[-*+]\\s+(.*)$").find(raw)
            val nm = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$").find(raw)
            val link = Regex("\\[([^\\]]+)]\\((https?://[^)]+)\\)")
            when {
                hm != null -> {
                    if (sb.isNotEmpty() && !sb.endsWith("\n\n")) sb.append('\n')
                    val s = sb.length; inline(sb, link.replace(hm.groupValues[2]) { "${it.groupValues[1]} (${it.groupValues[2]})" }, true)
                    sb.setSpan(RelativeSizeSpan(when (hm.groupValues[1].length) { 1 -> 1.3f; 2 -> 1.2f; else -> 1.08f }), s, sb.length, FLAG)
                    sb.append('\n')
                }
                bm != null -> {
                    val s = sb.length; val base = ((bm.groupValues[1].length / 2) * 16 * u + 4 * u).toInt()
                    sb.append("\u2022  "); inline(sb, link.replace(bm.groupValues[2]) { "${it.groupValues[1]} (${it.groupValues[2]})" }, false); sb.append('\n')
                    sb.setSpan(LeadingMarginSpan.Standard(base, base + (14 * u).toInt()), s, sb.length, FLAG)
                }
                nm != null -> {
                    val s = sb.length; val base = ((nm.groupValues[1].length / 2) * 16 * u + 4 * u).toInt()
                    sb.append(nm.groupValues[2] + ".  "); inline(sb, link.replace(nm.groupValues[3]) { "${it.groupValues[1]} (${it.groupValues[2]})" }, false); sb.append('\n')
                    sb.setSpan(LeadingMarginSpan.Standard(base, base + (20 * u).toInt()), s, sb.length, FLAG)
                }
                tr.startsWith(">") -> {
                    val s = sb.length; sb.append("\u258E "); inline(sb, tr.removePrefix(">").trim(), false); sb.append('\n')
                    sb.setSpan(ForegroundColorSpan(DIM), s, sb.length, FLAG)
                }
                else -> { inline(sb, link.replace(tr) { "${it.groupValues[1]} (${it.groupValues[2]})" }, false); sb.append('\n') }
            }
            i++
        }
        while (sb.isNotEmpty() && sb.last() == '\n') sb.delete(sb.length - 1, sb.length)
        return sb
    }

    // ---------- PDF of the whole chat ----------
    private fun exportPdf() {
        val snap = chat.msgs.filter { it.text.isNotBlank() || it.image.isNotBlank() }
        if (snap.isEmpty()) { Toast.makeText(act, "This chat is empty; there is nothing to export", Toast.LENGTH_SHORT).show(); return }
        Toast.makeText(act, "Creating PDF...", Toast.LENGTH_SHORT).show()
        val title = chat.title.ifBlank { ChatStore.titleFrom(snap.first().prompt) }
        Thread {
            try {
                val bytes = ChatPdf.build(title, snap) { renderMd(it, 1f) }
                val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(java.util.Date())
                val (uri, path) = ChatPdf.save("jarvis_chat_$stamp.pdf", bytes)
                post {
                    val b = dlg().setTitle("PDF ban gayi").setMessage(path).setNegativeButton("OK", null)
                    if (uri != null) {
                        b.setPositiveButton("Open") { _, _ ->
                            try { act.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                            catch (_: ActivityNotFoundException) { Toast.makeText(act, "No PDF viewer found", Toast.LENGTH_LONG).show() }
                        }
                        b.setNeutralButton("Share") { _, _ ->
                            act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share PDF"))
                        }
                    }
                    b.show()
                }
            } catch (e: Exception) { post { Toast.makeText(act, "Could not create the PDF: ${e.message}", Toast.LENGTH_LONG).show() } }
        }.start()
    }

    // ---------- history panel: chats and Code Runner projects ----------
    private fun buildHistory() {
        if (coder) JobCenter.resumeDone = { p, req, r -> post { try { recordResumed(p, req, r) } catch (_: Exception) { } } }
        history = FrameLayout(act).apply { setBackgroundColor(BG); visibility = View.GONE; isClickable = true }
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
        val bar = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconBtn("back", 46, 0xFFFFFFFF.toInt(), LINE, TEXT) { history.visibility = View.GONE }, LinearLayout.LayoutParams(dp(46), dp(46)))
        bar.addView(TextView(act).strong().apply { text = "History"; setTextColor(TEXT); textSize = 21f }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        newBtn = TextView(act).strong().apply {
            text = "+ New chat"; setTextColor(0xFFFFFFFF.toInt()); textSize = 14f; setPadding(dp(16), dp(11), dp(16), dp(11))
            background = round(ACCENT, 0, 22); isClickable = true; setOnClickListener { if (historyTab == 0) newChat() else runnerMenu() }
        }
        bar.addView(newBtn)
        col.addView(bar)
        val tabs = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        tabChats = TextView(act).strong().apply { text = "Chats"; textSize = 14f; gravity = Gravity.CENTER; setPadding(dp(16), dp(9), dp(16), dp(9)); isClickable = true; setOnClickListener { setHistoryTab(0) } }
        tabProjects = TextView(act).strong().apply { text = "Projects (Code Runner)"; textSize = 14f; gravity = Gravity.CENTER; setPadding(dp(16), dp(9), dp(16), dp(9)); isClickable = true; setOnClickListener { setHistoryTab(1) } }
        tabs.addView(tabChats); tabs.addView(tabProjects, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        tabProjects.visibility = View.GONE
        col.addView(tabs, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        col.addView(ScrollView(act).apply { addView(historyList) }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
        delAllTv = TextView(act).plain().apply {
            text = "Delete all chats"; setTextColor(0xFFB3261E.toInt()); textSize = 13f; gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(6)); isClickable = true
            setOnClickListener {
                if (historyTab == 0) dlg().setTitle("Delete all chats?").setMessage("All saved chats will be deleted. Projects are not affected.")
                    .setPositiveButton("Delete") { _, _ -> jobsByChat.keys.toList().forEach { cancelChatWork(it) }; stopGen(); ChatStore.deleteAll(); newChat(); fillHistory() }.setNegativeButton("Cancel", null).show()
                else dlg().setTitle("Delete all projects?").setMessage("All Code Runner projects and their files will be permanently deleted.")
                    .setPositiveButton("Delete") { _, _ -> RunnerStore.list().forEach { removeProject(it) }; fillHistory() }.setNegativeButton("Cancel", null).show()
            }
        }
        col.addView(delAllTv)
        history.addView(col, FrameLayout.LayoutParams(-1, -1))
        addView(history, FrameLayout.LayoutParams(-1, -1))
    }

    private fun setHistoryTab(t: Int) {
        historyTab = t
        for ((v, on) in listOf(tabChats to (t == 0), tabProjects to (t == 1))) { v.setTextColor(if (on) 0xFFFFFFFF.toInt() else TEXT); v.background = round(if (on) ACCENT else 0xFFFFFFFF.toInt(), if (on) 0 else LINE, 18) }
        newBtn.text = if (t == 0) "+ New chat" else "+ New project"
        delAllTv.text = if (t == 0) "Delete all chats" else "Delete all projects"
        fillHistory()
    }

    private fun showHistory() { setHistoryTab(historyTab); history.visibility = View.VISIBLE; history.bringToFront() }

    private fun fillHistory() {
        historyList.removeAllViews()
        if (historyTab == 1) { fillProjects(); return }
        val f = java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.US)
        val chats = ChatStore.list().filter { it.projectId.isBlank() }
        if (chats.isEmpty()) { historyList.addView(TextView(act).plain().apply { text = "No saved chats yet."; setTextColor(DIM); textSize = 14f; setPadding(0, dp(24), 0, 0) }); return }
        for (c in chats) {
            val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = round(0xFFFFFFFF.toInt(), LINE, 14); setPadding(dp(14), dp(10), dp(8), dp(10)); isClickable = true; setOnClickListener { openChat(c) } }
            val tx = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            tx.addView(TextView(act).strong().apply { text = c.title.ifBlank { "New chat" }; setTextColor(TEXT); textSize = 15f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            tx.addView(TextView(act).plain().apply { text = f.format(java.util.Date(c.updated)) + "  \u2022  " + c.msgs.size + " messages"; setTextColor(DIM); textSize = 11.5f })
            row.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(iconBtn("trash", 40, 0xFFF4F4F1.toInt(), 0, 0xFFB3261E.toInt()) {
                dlg().setTitle("Delete this chat?").setMessage(c.title)
                    .setPositiveButton("Delete") { _, _ -> cancelChatWork(c.id); ChatStore.delete(c.id); if (c.id == chat.id) newChat(); fillHistory() }.setNegativeButton("Cancel", null).show()
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            historyList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    /** Every app / website / program Jarvis built stays here until the user deletes it. */
    private fun fillProjects() {
        val f = java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.US)
        val list = RunnerStore.list()
        if (list.isEmpty()) { historyList.addView(TextView(act).plain().apply { text = "No projects yet.\nAsk the AI to build something (for example \"build a calculator website\") or tap + New project."; setTextColor(DIM); textSize = 14f; setPadding(0, dp(24), 0, 0) }); return }
        for (p in list) {
            val m = RunnerStore.meta(p)
            val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = round(0xFFFFFFFF.toInt(), LINE, 14); setPadding(dp(14), dp(10), dp(8), dp(10)); isClickable = true; setOnClickListener { history.visibility = View.GONE; openProjectChat(p) } }
            val tx = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            tx.addView(TextView(act).strong().apply { text = RunnerStore.label(p); setTextColor(TEXT); textSize = 15f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            tx.addView(TextView(act).plain().apply { text = m.optString("kind", RunnerStore.kindOf(p)) + "  \u2022  " + f.format(java.util.Date(m.optLong("updated"))) + "  \u2022  " + RunnerStore.files(p).size + " files"; setTextColor(DIM); textSize = 11.5f })
            val stKey = if (JobCenter.isRunning(p.id)) "run" else when (m.optString("state")) { "done" -> "ok"; "failed" -> "bad"; "running" -> "stopped"; else -> "" }
            val stBadge = when (stKey) { "run" -> "In progress: " + m.optString("stext"); "ok" -> "Ready: " + m.optString("stext"); "bad" -> "Needs attention: " + m.optString("stext"); "stopped" -> "Interrupted"; else -> "" }
            if (stBadge.isNotBlank()) tx.addView(TextView(act).plain().apply { text = stBadge; setTextColor(when (stKey) { "ok" -> 0xFF1B5E20.toInt(); "run" -> 0xFF8A5A00.toInt(); else -> 0xFFB3261E.toInt() }); textSize = 11.5f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            val d = m.optString("desc"); if (d.isNotBlank()) tx.addView(TextView(act).plain().apply { text = d; setTextColor(DIM); textSize = 11.5f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            row.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(pill("Runner") { history.visibility = View.GONE; runner.openProject(p, null, false) }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
            row.addView(iconBtn("trash", 40, 0xFFF4F4F1.toInt(), 0, 0xFFB3261E.toInt()) {
                dlg().setTitle("Delete this project?").setMessage(p.name + "\nIski saari files hat jayengi.")
                    .setPositiveButton("Delete") { _, _ -> removeProject(p); fillHistory() }.setNegativeButton("Cancel", null).show()
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            historyList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    // ---------- attach + voice ----------
    @Suppress("DEPRECATION")
    private fun pick(mime: String) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = mime }
        act.startActivityForResult(i, REQ_PICK)
    }

    fun onPicked(uri: Uri) {
        try { act.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
        Thread {
            try { val a = load(uri); post { attach.add(a); refreshAttach() } }
            catch (e: Exception) { post { Toast.makeText(act, e.message ?: "Could not attach the file", Toast.LENGTH_LONG).show() } }
        }.start()
    }

    private val AUDIO = mapOf("mp3" to "audio/mp3", "wav" to "audio/wav", "aac" to "audio/aac", "m4a" to "audio/mp4", "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/ogg", "flac" to "audio/flac", "aiff" to "audio/aiff", "amr" to "audio/amr")
    private val VIDEO = mapOf("mp4" to "video/mp4", "mov" to "video/quicktime", "avi" to "video/avi", "webm" to "video/webm", "mpeg" to "video/mpeg", "mpg" to "video/mpg", "wmv" to "video/wmv", "flv" to "video/x-flv", "3gp" to "video/3gpp", "mkv" to "video/x-matroska")
    private val TEXTX = setOf("txt", "md", "csv", "tsv", "json", "xml", "html", "htm", "log", "kt", "java", "py", "js", "ts", "css", "c", "cpp", "h", "cs", "go", "rs", "php", "rb", "swift", "yml", "yaml", "sql", "sh", "ini", "cfg", "toml", "tex", "srt", "vtt", "gradle", "properties", "bat")
    private val OFFICE = setOf("docx", "docm", "dotx", "pptx", "pptm", "ppsx", "xlsx", "xlsm", "odt", "odp", "ods", "ott")

    private fun docKind(ext: String) = when {
        ext in setOf("xls", "xlsx", "xlsm", "ods", "csv", "tsv") -> "sheet"
        ext in setOf("ppt", "pptx", "pptm", "pps", "ppsx", "odp") -> "slide"
        ext in setOf("doc", "docx", "docm", "dotx", "dot", "odt", "ott", "rtf") -> "doc"
        else -> "text"
    }

    private fun load(uri: Uri): Attach {
        val cr = act.contentResolver
        var name = "file"; var size = -1L
        cr.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) name = c.getString(ni) ?: name
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        val sysMime = cr.getType(uri) ?: ""
        val viewMime = sysMime.ifBlank { MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*" }
        val media = when {
            sysMime.startsWith("audio/") || sysMime.startsWith("video/") -> sysMime
            AUDIO[ext] != null -> AUDIO[ext]
            VIDEO[ext] != null -> VIDEO[ext]
            else -> null
        }
        if (media != null) {
            if (size > 200L * 1024 * 1024) throw Exception("$name is too large (limit 200 MB).")
            val isVideo = media.startsWith("video/")
            val kind = if (isVideo) "video" else "audio"
            val (th, dur) = mediaInfo(uri, isVideo)
            if (size in 1..(12L * 1024 * 1024)) {
                val b = (cr.openInputStream(uri) ?: throw Exception("$name khul nahi payi.")).use { it.readBytes() }
                return Attach(name, media, Base64.encodeToString(b, Base64.NO_WRAP), null, kind = kind, size = b.size.toLong(), thumb = th, durMs = dur, uri = uri, viewMime = viewMime)
            }
            post { uploads++; uploadMsg = "Starting upload of $name..."; refreshAttach() }
            try {
                val up = GeminiFiles.upload(cr, uri, media, name, size) { pct -> post { uploadMsg = "Uploading $name: $pct%"; refreshAttach() } }
                return Attach(name, media, null, null, up.uri, up.key, kind, maxOf(size, 0L), th, dur, uri, viewMime)
            } finally { post { uploads--; refreshAttach() } }
        }
        if (size > 15L * 1024 * 1024) throw Exception("$name is too large (limit 15 MB; audio/video up to 200 MB).")
        val bytes = (cr.openInputStream(uri) ?: throw Exception("$name khul nahi payi.")).use { it.readBytes() }
        if (bytes.size > 15 * 1024 * 1024) throw Exception("$name is too large (limit 15 MB; audio/video up to 200 MB).")
        val sz = bytes.size.toLong()
        return when {
            ext == "pdf" -> {
                if (bytes.size < 5 || String(bytes, 0, 5, Charsets.ISO_8859_1) != "%PDF-") throw Exception("$name does not appear to be a valid PDF.")
                Attach(name, "application/pdf", Base64.encodeToString(bytes, Base64.NO_WRAP), null, kind = "pdf", size = sz, thumb = pdfThumb(uri), uri = uri, viewMime = "application/pdf")
            }
            ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic") -> {
                var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw Exception("Unable to read the image $name.")
                val m = maxOf(bmp.width, bmp.height)
                if (m > 1800) { val f = 1800f / m; bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * f).toInt(), (bmp.height * f).toInt(), true) }
                val bo = java.io.ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.JPEG, 85, bo)
                Attach(name, "image/jpeg", Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP), null, kind = "image", size = sz, thumb = scaleThumb(bmp), uri = uri, viewMime = viewMime)
            }
            ext in OFFICE -> {
                val t = try { OfficeText.extract(ext, bytes) } catch (_: Exception) { null }
                if (t.isNullOrBlank()) throw Exception("Could not extract text from $name (the file may be empty, corrupt or password-protected).")
                Attach(name, "text/plain", null, t.take(120_000), kind = docKind(ext), size = sz, uri = uri, viewMime = viewMime)
            }
            ext == "rtf" -> Attach(name, "text/plain", null, OfficeText.rtf(String(bytes, Charsets.ISO_8859_1)).take(120_000), kind = "doc", size = sz, uri = uri, viewMime = viewMime)
            ext in setOf("doc", "dot", "ppt", "pps", "xls") -> {
                val t = OfficeText.legacy(bytes)
                if (t.length < 20) throw Exception("Could not extract text from $name (legacy .$ext format). Convert it to .docx/.pptx/.xlsx or PDF and attach it again.")
                Attach(name, "text/plain", null, "(Purani .$ext file hai: text andaze se nikala gaya, kuch hissa chhut ya gadbad ho sakta hai. Behtar nateeje ke liye ise PDF ya naye format mein badal kar jodiye.)\n" + t.take(100_000), kind = docKind(ext), size = sz, uri = uri, viewMime = viewMime)
            }
            ext in TEXTX || sysMime.startsWith("text/") -> Attach(name, "text/plain", null, String(bytes, Charsets.UTF_8).take(120_000), kind = docKind(ext), size = sz, uri = uri, viewMime = viewMime)
            else -> {
                val sample = bytes.take(2000)
                val printable = sample.count { val c = it.toInt() and 0xFF; c in 32..126 || c == 9 || c == 10 || c == 13 || c >= 128 }
                if (sample.isNotEmpty() && printable * 100 / sample.size >= 92) Attach(name, "text/plain", null, String(bytes, Charsets.UTF_8).take(120_000), kind = "text", size = sz, uri = uri, viewMime = viewMime)
                else throw Exception("'.$ext' files are not supported yet. Supported: PDF, images, Word/PowerPoint/Excel (docx, pptx, xlsx, doc, ppt, xls), text/code, audio and video.")
            }
        }
    }

    private fun refreshAttach() {
        attachTv.visibility = if (uploads > 0) View.VISIBLE else View.GONE
        attachTv.text = "$uploadMsg"
        previewRow.removeAllViews()
        for (a in attach.toList()) {
            previewRow.addView(previewCard(a.kind, a.name, a.size, a.durMs, a.thumb, { openAttach(a) }, { attach.remove(a); refreshAttach() }),
                LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        previewScroll.visibility = if (attach.isEmpty()) View.GONE else View.VISIBLE
    }

    @Suppress("DEPRECATION")
    private fun voice() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (Prefs.language == "hi-IN") "hi-IN" else "en-IN")
        try { act.startActivityForResult(i, REQ_VOICE) } catch (_: ActivityNotFoundException) { Toast.makeText(act, "No voice input app found on this device", Toast.LENGTH_LONG).show() }
    }

    fun onVoice(text: String) { val cur = input.text.toString(); val n = if (cur.isBlank()) text else "$cur $text"; input.setText(n); input.setSelection(n.length) }
}

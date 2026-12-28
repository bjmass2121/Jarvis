package com.bhupendra.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.bhupendra.jarvis.Ui.dp

class MainActivity : Activity() {
    private lateinit var reactor: ReactorView
    private lateinit var status: TextView
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var power: android.widget.Button
    private lateinit var aiChat: AiChatPanel
    private lateinit var coder: CoderPanel
    private val refresh: () -> Unit = { render() }
    private var shownVersion = -1

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            clipToPadding = false; clipChildren = false
        }

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(ImageView(this).apply { setImageResource(R.drawable.ref_badge); scaleType = ImageView.ScaleType.FIT_CENTER }, LinearLayout.LayoutParams(dp(56), dp(56)).apply { rightMargin = dp(10) })
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; clipChildren = false }
        titleCol.addView(Ui.text(this, "J.A.R.V.I.S.", 24f, Ui.TEXT, true).apply {
            letterSpacing = 0.08f; isSingleLine = true; gravity = Gravity.CENTER; setShadowLayer(0f, 0f, 0f, 0)
            setAutoSizeTextTypeUniformWithConfiguration(14, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        })
        titleCol.addView(Ui.text(this, "Intelligent Personal Assistant", 12f, Ui.NEON).apply { gravity = Gravity.CENTER; isSingleLine = true; letterSpacing = 0.03f; setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP) })
        top.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(Ui.button(this, "Setup") { startActivity(Intent(this, SetupActivity::class.java)) }.apply {
            textSize = 12.5f; minHeight = dp(40); minimumHeight = dp(40); minWidth = 0; minimumWidth = 0; setPadding(dp(10), dp(4), dp(12), dp(4))
            setCompoundDrawablesRelativeWithIntrinsicBounds(Ui.icon(context, Ui.Icon.GEAR, Ui.NEON, 18), null, null, null); compoundDrawablePadding = dp(6)
        })
        root.addView(top)

        reactor = ReactorView(this).apply {
            setOnClickListener { talk() }
            setOnLongClickListener { toggleService(); true }
            contentDescription = "Tap to talk to Jarvis"
        }
        root.addView(reactor, LinearLayout.LayoutParams(-1, dp(300)).apply { topMargin = dp(2); leftMargin = -dp(14); rightMargin = -dp(14) })

        val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        statusRow.addView(EqualizerView(this, false), LinearLayout.LayoutParams(dp(66), dp(34)))
        status = Ui.glow(Ui.text(this, "", 15f, Ui.TEXT, true), Ui.CYAN, 8f).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.05f; maxLines = 2
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = Ui.bg(this@MainActivity, 0xCC081338.toInt(), 0xCC5FE3FF.toInt(), 16)
        }
        statusRow.addView(status, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6); rightMargin = dp(6) })
        statusRow.addView(EqualizerView(this, true), LinearLayout.LayoutParams(dp(66), dp(34)))
        root.addView(statusRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2); bottomMargin = dp(10) })

        logView = Ui.text(this, "", 15f).apply { setTextIsSelectable(true); setPadding(dp(10), dp(8), dp(12), dp(8)) }
        scroll = ScrollView(this).apply { addView(logView) }
        val chat = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(14), dp(10), dp(14))
            background = Ui.bg(this@MainActivity, Ui.PANEL, 0xCC4DB8FF.toInt(), 20, true)
        }
        chat.addView(ImageView(this).apply { setImageResource(R.drawable.ref_avatar); scaleType = ImageView.ScaleType.FIT_CENTER }, LinearLayout.LayoutParams(dp(60), dp(60)).apply { topMargin = dp(2) })
        chat.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(chat, LinearLayout.LayoutParams(-1, 0, 1f))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val input = Ui.input(this, "Type a command...").apply {
            imeOptions = EditorInfo.IME_ACTION_SEND
            background = null
            setCompoundDrawablesRelativeWithIntrinsicBounds(Ui.icon(context, Ui.Icon.MIC, Ui.NEON, 24), null, null, null); compoundDrawablePadding = dp(10)
        }
        val send = {
            val t = input.text.toString().trim()
            if (t.isNotEmpty()) { input.setText(""); typed(t) }
        }
        input.setOnEditorActionListener { _, _, _ -> send(); true }
        val plate = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.bg(this@MainActivity, 0xAA050C26.toInt(), 0xCC3D9BFF.toInt(), 16)
            setPadding(dp(12), 0, dp(6), 0)
        }
        plate.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(plate, LinearLayout.LayoutParams(0, dp(54), 1f))
        row.addView(Ui.button(this, "Send", true) { send() }.apply {
            setCompoundDrawablesRelativeWithIntrinsicBounds(Ui.icon(context, Ui.Icon.PLANE, 0xFFFFFFFF.toInt(), 20), null, null, null); compoundDrawablePadding = dp(8)
        }, LinearLayout.LayoutParams(-2, dp(54)).apply { leftMargin = dp(8) })
        root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        power = Ui.button(this, "") { toggleService() }.apply {
            setCompoundDrawablesRelativeWithIntrinsicBounds(Ui.icon(context, Ui.Icon.POWER, Ui.NEON, 22), null, null, null); compoundDrawablePadding = dp(10)
        }
        fun tile(title: String, sub: String, desc: String, open: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = Ui.bg(this@MainActivity, 0x66101C48, 0xCC5FE3FF.toInt(), 16)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            contentDescription = desc
            setOnClickListener { open() }
            addView(Ui.glow(Ui.text(this@MainActivity, title, 16f, Ui.TEXT, true), Ui.NEON, 8f).apply { letterSpacing = 0.1f; isSingleLine = true; gravity = Gravity.CENTER })
            addView(Ui.text(this@MainActivity, sub, 10.5f, Ui.NEON).apply { isSingleLine = true; gravity = Gravity.CENTER })
        }
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tiles.addView(tile("AI CHAT", "Chat and research", "AI Chat kholiye") { aiChat.open() }, LinearLayout.LayoutParams(0, -2, 1f))
        tiles.addView(tile("CODER", "Projects and apps", "Coder kholiye") { coder.open() }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        root.addView(tiles, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(power, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(8) })

        val frame = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        frame.addView(HudBackground(this), FrameLayout.LayoutParams(-1, -1))
        frame.addView(root, FrameLayout.LayoutParams(-1, -1))
        aiChat = AiChatPanel(this)
        frame.addView(aiChat, FrameLayout.LayoutParams(-1, -1))
        coder = CoderPanel(this)
        frame.addView(coder, FrameLayout.LayoutParams(-1, -1))
        AppControl.attach(this, aiChat, coder)
        setContentView(frame)
        frame.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val height = bottom - top
            if (height > 0 && height != oldBottom - oldTop) {
                val wanted = (height * 0.40f).toInt().coerceIn(dp(90), dp(430))
                reactor.post {
                    val lp = reactor.layoutParams
                    if (lp.height != wanted) { lp.height = wanted; reactor.layoutParams = lp }
                }
            }
        }
        Updater.check(this)
        val mediaPerm = if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(mediaPerm) != PackageManager.PERMISSION_GRANTED && Prefs.apiKey.isNotBlank()) requestPermissions(arrayOf(mediaPerm), 77)
        Brain.warm()

        if (Prefs.apiKey.isBlank() || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, SetupActivity::class.java))
        }
        if (Bus.log.isEmpty()) Bus.say("Jarvis", "Hello, ${Prefs.userName}. I am Jarvis, your intelligent assistant. Tap the reactor or say 'Jarvis' to begin.")
        handleAssist(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (::coder.isInitialized && coder.onBack()) return; if (::aiChat.isInitialized && aiChat.onBack()) return; super.onBackPressed() }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 7102 && resultCode == RESULT_OK) { data?.data?.let { u -> Backup.restoreWithUi(this, u, null) { recreate() } }; return }
        if (!::aiChat.isInitialized || resultCode != RESULT_OK) return
        val target = if (::coder.isInitialized && coder.isOpen()) coder.agent else aiChat
        if (requestCode == AiChatPanel.REQ_PICK) data?.data?.let { target.onPicked(it) }
        if (requestCode == AiChatPanel.REQ_VOICE) data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { target.onVoice(it) }
    }

    override fun onNewIntent(i: Intent?) { super.onNewIntent(i); handleAssist(i); handleProject(i) }
    private fun handleProject(i: Intent?) {
        if (i?.action != "com.bhupendra.jarvis.OPEN_PROJECT") return
        val id = i.getStringExtra("project"); i.action = null
        if (id != null && ::coder.isInitialized) coder.openById(id)
    }
    private fun handleAssist(i: Intent?) { if (i?.action == Intent.ACTION_ASSIST || i?.action == Intent.ACTION_VOICE_COMMAND) talk() }

    override fun onResume() {
        super.onResume()
        Bus.listen(refresh)
        if (Prefs.serviceWanted && !JarvisService.running) JarvisService.start(this)
        render()
        handleProject(intent)
        Thread { try { JobCenter.resumeInterrupted() } catch (_: Exception) { } }.start()
        offerRestore()
    }

    /** Fresh install with no keys and no projects: offer to restore from a backup file once. */
    private fun offerRestore() {
        val cfg = getSharedPreferences("backup_cfg", 0)
        if (cfg.getBoolean("offered", false)) return
        cfg.edit().putBoolean("offered", true).apply()
        if (Providers.entries().isNotEmpty() || RunnerStore.list().isNotEmpty()) return
        android.app.AlertDialog.Builder(this).setTitle("Restore your data?")
            .setMessage("No keys or projects were found on this installation. If you have a Jarvis backup file (Download/Jarvis/jarvis_backup.bin, or a copy you saved), you can restore your keys, chats and projects now.")
            .setPositiveButton("Choose backup file") { _, _ -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 7102) }
            .setNegativeButton("Start fresh", null).show()
    }
    override fun onPause() { Bus.unlisten(refresh); try { Backup.saveAsync(false) } catch (_: Exception) { }; try { ApkBuilder.syncAsync(false) } catch (_: Exception) { }; super.onPause() }

    private fun micOk() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun talk() {
        if (!micOk()) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 5); return }
        Prefs.serviceWanted = true
        JarvisService.start(this, JarvisService.ACTION_LISTEN)
    }

    private fun typed(t: String) {
        if (AiChatEngine.isBuildRequest(t)) { aiChat.open(); aiChat.submit(t); return }
        if (micOk()) { Prefs.serviceWanted = true; JarvisService.start(this, JarvisService.ACTION_TEXT, t); return }
        Bus.say(Prefs.userName, t)
        Bus.state(JState.THINKING, "thinking")
        Brain.handle(t) { r -> Bus.say("Jarvis", r); Bus.state(JState.OFF, ""); Speaker.say(r) }
    }

    private fun toggleService() {
        if (JarvisService.running) JarvisService.stop(this)
        else if (micOk()) { Prefs.serviceWanted = true; JarvisService.start(this) }
        else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 5)
        status.postDelayed({ render() }, 400)
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, g: IntArray) {
        if (micOk()) talk()
    }

    private fun render() {
        reactor.state = if (!JarvisService.running && Bus.state != JState.THINKING) JState.OFF else Bus.state
        status.text = when {
            !JarvisService.running && Bus.state != JState.THINKING -> "SYSTEM OFFLINE  •  TAP REACTOR TO START"
            Bus.hint.isNotBlank() -> Bus.hint
            else -> when (Bus.state) {
                JState.WAITING -> "JARVIS ONLINE  •  SAY \"JARVIS\""
                JState.LISTENING -> "LISTENING  •  AWAITING COMMAND"
                JState.THINKING -> "PROCESSING  •  ANALYZING REQUEST"
                JState.SPEAKING -> "TRANSMISSION ACTIVE  •  JARVIS SPEAKING"
                JState.OFF -> "SYSTEM STANDBY"
            }
        }
        if (Brain.lastRoute.isNotBlank() && JarvisService.running) status.text = status.text.toString() + "  \u2022  " + Brain.lastRoute
        power.text = if (JarvisService.running) "Stop Jarvis" else "Start Jarvis (listens in the background)"
        if (Bus.logVersion == shownVersion) return
        shownVersion = Bus.logVersion
        val sb = SpannableStringBuilder()
        synchronized(Bus.log) {
            for (m in Bus.log.takeLast(30)) {
                if (m.who == "system") continue
                val start = sb.length
                sb.append(m.who).append(": ")
                val col = if (m.who == "Jarvis") Ui.CYAN else Ui.GOOD
                sb.setSpan(ForegroundColorSpan(col), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append(m.text).append("\n\n")
            }
        }
        logView.text = sb
        scroll.post { scroll.getChildAt(0)?.let { c -> scroll.scrollTo(0, c.bottom) } } // no fullScroll: it takes the keyboard focus away from the command box
    }
}

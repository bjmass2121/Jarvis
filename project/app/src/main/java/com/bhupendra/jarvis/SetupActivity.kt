package com.bhupendra.jarvis

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import kotlin.math.abs
import com.bhupendra.jarvis.Ui.dp

class SetupActivity : Activity() {
    private lateinit var list: LinearLayout
    private var downloading = false
    private var dlText = ""
    private var updateBtn: android.widget.Button? = null
    private var updateGlow: GradientDrawable? = null
    private var glowAnim: ValueAnimator? = null

    private val basicPerms = buildList {
        add(Manifest.permission.RECORD_AUDIO); add(Manifest.permission.READ_CONTACTS); add(Manifest.permission.READ_CALL_LOG)
        add(Manifest.permission.CALL_PHONE); add(Manifest.permission.SEND_SMS); if (Build.VERSION.SDK_INT >= 26) add(Manifest.permission.ANSWER_PHONE_CALLS)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(40)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.BG); addView(list) })
    }

    override fun onResume() { super.onResume(); Updater.listener = { msg -> if (msg == "progress") updateBtn?.text = Updater.label() else { build(); msg?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() } } }; build(); Updater.check(this) }

    override fun onPause() { super.onPause(); Updater.listener = null; glowAnim?.cancel() }

    /** Glassy blue normally; pulses red when a newer build is waiting on GitHub. */
    private fun updateCard(): LinearLayout {
        glowAnim?.cancel(); glowAnim = null
        val hot = Updater.available
        val glass = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#1E3A5F"), Color.parseColor("#0E1A2B"))).apply {
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), if (hot) Color.parseColor("#FFFF5A5A") else Color.parseColor("#663DE5FF"))
        }
        updateGlow = glass
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass
            setPadding(dp(16), dp(14), dp(16), dp(14))
            if (hot) {
                elevation = dp(10).toFloat()
                if (Build.VERSION.SDK_INT >= 28) {
                    outlineSpotShadowColor = Color.parseColor("#FFFF2D2D")
                    outlineAmbientShadowColor = Color.parseColor("#AAFF2D2D")
                }
            }
        }
        box.addView(Ui.text(this, if (hot) "Update available" else "Jarvis update", 17f, if (hot) Color.parseColor("#FFFF8A8A") else Ui.CYAN, true))
        box.addView(Ui.text(this,
            when {
                hot && Updater.latest.isNotBlank() -> Updater.latest + "  -  tap below to install."
                hot -> "A new version is available on GitHub. Tap below to install."
                else -> "This button turns red when a new version is available."
            }, 13.5f, Ui.DIM), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        val b = Ui.button(this, if (hot) Updater.label() else "Update check karein", hot) {
            if (Updater.available) { Updater.installNow(this@SetupActivity); updateBtn?.text = Updater.label() }
            else { Toast.makeText(this@SetupActivity, "Checking...", Toast.LENGTH_SHORT).show(); Updater.check(this@SetupActivity) }
        }
        val shades = if (hot) intArrayOf(0xff962b40.toInt(), 0xff44101c.toInt()) else intArrayOf(0xff2866a1.toInt(), 0xff122b4c.toInt())
        b.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, shades).apply {
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), if (hot) 0xffff6979.toInt() else 0xff74b9ff.toInt())
        }
        b.elevation = dp(4).toFloat()
        b.minimumHeight = dp(48); b.minHeight = dp(48)
        b.setPadding(dp(14), dp(4), dp(14), dp(4))
        b.setTextColor(Color.WHITE)
        updateBtn = b
        box.addView(b, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        if (hot) {
            glowAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
                addUpdateListener { a ->
                    val v = a.animatedValue as Float
                    val alpha = (90 + 140 * abs(v)).toInt().coerceIn(0, 255)
                    glass.setStroke(dp(2), Color.argb(alpha, 255, 70, 70))
                    box.elevation = dp((8 + 6 * v).toInt()).toFloat()
                }
                start()
            }
        }
        return box
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun section(title: String, desc: String, ok: Boolean?, action: String? = null, onClick: (() -> Unit)? = null) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.bg(this@SetupActivity, Ui.PANEL, if (ok == true) 0xAA50FFB4.toInt() else 0x9900E5FF.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(Ui.text(this, title, 16f, Ui.TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
        if (ok != null) head.addView(Ui.text(this, if (ok) "Ho gaya" else "Baaki", 13f, if (ok) Ui.GOOD else Ui.BAD, true))
        box.addView(head)
        box.addView(Ui.text(this, desc, 13.5f, Ui.DIM), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        if (action != null && onClick != null && ok != true)
            box.addView(Ui.button(this, action) { onClick() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        list.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        if (requestCode == 7101) Thread {
            val r = try { Backup.saveToUri(uri) } catch (e: Exception) { "Backup failed: ${e.message}" }
            runOnUiThread { Toast.makeText(this, r, Toast.LENGTH_LONG).show() }
        }.start()
        if (requestCode == 7102) Backup.restoreWithUi(this, uri, null) { build() }
    }

    /** The key was not recognised: let the user say which service it is from, instead of just failing. */
    private fun chooseService(raw: String, field: android.widget.EditText, urlField: android.widget.EditText) {
        val ch = Providers.serviceChoices()
        val labels = ch.map { it.first } + "Another service (I will type its address)"
        android.app.AlertDialog.Builder(this).setTitle("Which service is this key from?").setItems(labels.toTypedArray()) { _, i ->
            if (i >= ch.size) { urlField.requestFocus(); Toast.makeText(this, "Type the service name or API address in the box below, then tap Add key", Toast.LENGTH_LONG).show(); return@setItems }
            Toast.makeText(this, "Checking the key with ${ch[i].first}...", Toast.LENGTH_SHORT).show()
            Providers.addKey(raw, ch[i].second) { r ->
                runOnUiThread {
                    Toast.makeText(this, r.msg, Toast.LENGTH_LONG).show()
                    if (r.ok) { field.setText(""); urlField.setText(""); Brain.reset(); build() }
                }
            }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun addKeyFrom(field: android.widget.EditText, urlField: android.widget.EditText) {
        val raw = field.text.toString().trim()
        if (raw.isEmpty()) { Toast.makeText(this, "Paste a key first", Toast.LENGTH_SHORT).show(); return }
        Toast.makeText(this, "Verifying key...", Toast.LENGTH_SHORT).show()
        Providers.addKey(raw, urlField.text.toString()) { r ->
            runOnUiThread {
                if (r.choose) { Toast.makeText(this, r.msg, Toast.LENGTH_LONG).show(); chooseService(raw, field, urlField); return@runOnUiThread }
                Toast.makeText(this, r.msg, Toast.LENGTH_LONG).show()
                if (r.ok) { field.setText(""); urlField.setText(""); Brain.reset(); build() }
            }
        }
    }

    private fun build() {
        list.removeAllViews()
        list.addView(Ui.text(this, "Jarvis Setup", 24f, Ui.CYAN, true))
        list.addView(Ui.text(this, "Enable these once. After that, Jarvis works hands-free.", 14f, Ui.DIM),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16); topMargin = dp(4) })

        list.addView(updateCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        val replyLabel = Ui.text(this, "Jarvis reply volume: ${Speaker.replyVolume}%", 16f, Ui.TEXT, true)
        list.addView(replyLabel)
        list.addView(android.widget.SeekBar(this).apply {
            max = 100
            progress = Speaker.replyVolume
            contentDescription = "Jarvis reply volume"
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar?, value: Int, fromUser: Boolean) {
                    replyLabel.text = "Jarvis reply volume: $value%"
                    if (fromUser) Speaker.replyVolume = value
                }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(bar: android.widget.SeekBar?) {}
            })
        })

        val voiceProfiles = listOf("professional" to "Professional", "calm" to "Calm", "witty" to "Witty")
        val profileLabel = Ui.text(this, "Jarvis voice personality: ${voiceProfiles.firstOrNull { it.first == Prefs.voiceProfile }?.second ?: "Professional"}", 16f, Ui.TEXT, true)
        list.addView(profileLabel)
        list.addView(Ui.button(this, "Change personality") {
            android.app.AlertDialog.Builder(this)
                .setTitle("Choose Jarvis personality")
                .setItems(voiceProfiles.map { it.second }.toTypedArray()) { _, i ->
                    Prefs.voiceProfile = voiceProfiles[i].first
                    Speaker.applyVoiceProfile()
                    Brain.reset()
                    profileLabel.text = "Jarvis voice personality: ${voiceProfiles[i].second}"
                }
                .setNegativeButton("Cancel", null)
                .show()
        })

        list.addView(Ui.text(this, "Speech recognition", 16f, Ui.TEXT, true).apply {
            setPadding(0, dp(12), 0, dp(2))
        })
        list.addView(Ui.text(this, "Online recognition is usually better for mixed Hindi-English and Bluetooth microphones. Offline keeps speech on-device, but accuracy depends on the Hindi model installed in Android speech settings.", 13f, Ui.DIM))
        list.addView(Switch(this).apply {
            text = "Prefer offline speech (more private; may be less accurate)"
            setTextColor(Ui.TEXT)
            isChecked = Prefs.preferOfflineSpeech
            setOnCheckedChangeListener { _, enabled -> Prefs.preferOfflineSpeech = enabled }
        })

        // 1. API key + name
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.bg(this@SetupActivity, Ui.PANEL, 0x9900E5FF.toInt()); setPadding(dp(14), dp(12), dp(14), dp(12)) }
        val ents = Providers.entries()
        val keyOk = ents.isNotEmpty()
        box.addView(Ui.text(this, "1. AI keys (free models)" + if (keyOk) "  - ${ents.size} key jodi" else "", 16f, if (keyOk) Ui.GOOD else Ui.TEXT, true))
        box.addView(Ui.text(this, "Paste any API key and tap Add key. Jarvis recognises the service by itself, loads all of its models, and always uses the best and fastest one for the job (the strongest coding models for code, fast ones for quick answers). Add as many keys as you like: when one quota runs out, the next key or model takes over instantly.", 13.5f, Ui.DIM))
        val key = Ui.input(this, "Paste an API key (any supported service)", "").apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val urlField = Ui.input(this, "Optional: service name, address or Cloudflare Account ID (only if the key is not recognised)", "").apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        val name = Ui.input(this, "Your name (Jarvis will address you by this name)", if (Prefs.userName == "Boss") "" else Prefs.userName)
        val model = Ui.input(this, "AI model", Prefs.model)
        val lp = { LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) } }
        box.addView(key, lp())
        box.addView(urlField, lp())
        box.addView(Ui.button(this, "Add key", true) { addKeyFrom(key, urlField) }, lp())
        if (Providers.pending().isNotEmpty()) {
            box.addView(Ui.text(this, "${Providers.pending().size} saved key(s) are waiting for their service to be recognised. Jarvis tries again automatically. If you know the service, type its name or address above and tap Add key.", 13f, Ui.GOLD), lp())
            box.addView(Ui.button(this, "Try to recognise again") { Thread { val n = Providers.retryPending(); runOnUiThread { Toast.makeText(this, if (n > 0) "$n key(s) recognised and added" else "Still not recognised", Toast.LENGTH_LONG).show(); build() } }.start() }, lp())
        }
        box.addView(Ui.text(this, "Services that offer free models (create a key here):", 14f, Ui.TEXT, true), lp())
        for (p in Providers.list) {
            val prow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
            val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            tx.addView(Ui.text(this, p.name, 14.5f, Ui.TEXT, true)); tx.addView(Ui.text(this, p.best, 12f, Ui.DIM))
            prow.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            prow.addView(Ui.button(this, "Create key") { open(Intent(Intent.ACTION_VIEW, Uri.parse(p.signup))) })
            box.addView(prow, lp())
        }
        if (ents.isNotEmpty()) {
            box.addView(Ui.text(this, "Your keys:", 14f, Ui.TEXT, true), lp())
            for (e in ents) {
                val krow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
                val n = try { Catalog.models(e).size } catch (_: Exception) { 0 }
                krow.addView(Ui.text(this, "${e.prov.name} \u2022 ${e.masked}  ($n model)", 13.5f, Ui.TEXT), LinearLayout.LayoutParams(0, -2, 1f))
                krow.addView(Ui.button(this, "Remove") { Providers.remove(e.id); Brain.reset(); build() })
                box.addView(krow, lp())
            }
        }
        box.addView(Ui.text(this, "Coding model (for the builder and error fixing)", 14f, Ui.TEXT, true), lp())
        val cmSpec = AiChatEngine.codingModelSpec()
        box.addView(Ui.text(this, if (cmSpec.isBlank()) "Auto: selects the strongest coding model available for your keys (falls back if one fails)" else "Chuna hua: " + cmSpec.substringAfter('|') + " (fail ho to auto)", 12.5f, Ui.DIM), lp())
        box.addView(Ui.button(this, "Coding models dekho / chuno") {
            val list = AiChatEngine.codingList()
            if (list.isEmpty()) Toast.makeText(this, "Add an AI key first", Toast.LENGTH_LONG).show()
            else {
                val labels = listOf("Auto (sabse achha khud chune)") + list.map { it.prov.name + " \u2022 " + it.model + "  [" + ModelQuality.coding(it.model) + "]" }
                android.app.AlertDialog.Builder(this).setTitle("Coding model").setItems(labels.toTypedArray()) { _, i ->
                    AiChatEngine.setCodingModel(if (i == 0) "" else list[i - 1].id); Backup.saveAsync(true); build()
                }.setNegativeButton("Close", null).show()
            }
        }, lp())
        box.addView(Ui.text(this, "Backup (keys are restored even after Clear data)", 14f, Ui.TEXT, true), lp())
        val bst = Ui.text(this, Backup.status(), 12.5f, Ui.DIM)
        box.addView(bst, lp())
        val brow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        brow.addView(Ui.button(this, "Back up now") { Thread { val r = try { Backup.enabled = true; Backup.saveNow() } catch (e: Exception) { "Backup failed: ${e.message}" }; runOnUiThread { Toast.makeText(this, r, Toast.LENGTH_LONG).show(); bst.text = Backup.status() } }.start() }, LinearLayout.LayoutParams(0, -2, 1f))
        brow.addView(Ui.button(this, "Restore from backup") { Thread { val r = try { Backup.restoreNow() } catch (e: Exception) { "Restore failed: ${e.message}" }; runOnUiThread { Toast.makeText(this, r, Toast.LENGTH_LONG).show(); Brain.reset(); build() } }.start() }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        box.addView(brow, lp())
        val brow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        brow2.addView(Ui.button(this, "Save a copy to...") { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"; putExtra(Intent.EXTRA_TITLE, "jarvis_backup.bin") }, 7101) }, LinearLayout.LayoutParams(0, -2, 1f))
        brow2.addView(Ui.button(this, "Restore from file...") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 7102) }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        box.addView(brow2, lp())
        box.addView(Ui.text(this, "GitHub (APK builds, project backup)", 14f, Ui.TEXT, true), lp())
        box.addView(Ui.text(this, "Paste a GitHub token once. Jarvis checks it, creates a private backup repository, restores any projects and chats that are missing on this phone, and keeps every project saved there. API keys are saved there only if you set a Backup password below (they are encrypted with it first). If the phone or the token is lost, a new token brings everything back.", 12f, Ui.DIM), lp())
        val ghField = Ui.input(this, "GitHub token (needs repo + workflow permission)", ApkBuilder.token)
        box.addView(ghField, lp())
        box.addView(Ui.button(this, "Connect GitHub and restore projects", true) {
            val tok = ghField.text.toString().trim()
            if (tok.length < 20) { Toast.makeText(this, "The token does not look valid", Toast.LENGTH_SHORT).show(); return@button }
            Toast.makeText(this, "Connecting to GitHub...", Toast.LENGTH_SHORT).show()
            Thread {
                val r = try { ApkBuilder.connect(tok) { } } catch (e: Exception) { "GitHub setup failed: ${e.message}" }
                val offerKeys = Providers.entries().isEmpty() && ApkBuilder.hasKeyBackup(tok)
                runOnUiThread {
                    Toast.makeText(this, r, Toast.LENGTH_LONG).show()
                    if (offerKeys) {
                        val pe = Ui.input(this, "Backup password", Backup.password)
                        android.app.AlertDialog.Builder(this).setTitle("Restore API keys?").setMessage("An encrypted copy of your keys and settings was found on GitHub. Enter your backup password to restore it.").setView(pe)
                            .setPositiveButton("Restore") { _, _ -> val pw = pe.text.toString(); Thread { val m = ApkBuilder.restoreKeys(tok, pw); runOnUiThread { Toast.makeText(this, m, Toast.LENGTH_LONG).show(); build() } }.start() }
                            .setNegativeButton("Skip", null).show()
                    }
                }
            }.start()
        }, lp())
        box.addView(Ui.button(this, "Save all projects to GitHub now") {
            val tok = ApkBuilder.token
            if (tok.isBlank()) { Toast.makeText(this, "Connect GitHub first", Toast.LENGTH_SHORT).show(); return@button }
            Thread {
                val r = try { ApkBuilder.syncVault(tok) } catch (e: Exception) { "Backup failed: ${e.message}" }
                runOnUiThread { Toast.makeText(this, r, Toast.LENGTH_LONG).show() }
            }.start()
        }, lp())
        val pwField = Ui.input(this, "Backup password (optional; remember it)", Backup.password)
        box.addView(pwField, lp())
        box.addView(Ui.button(this, "Set backup password") { Backup.password = pwField.text.toString().trim(); Backup.saveAsync(true); Toast.makeText(this, if (Backup.password.isBlank()) "Backup has no password" else "Backup password set", Toast.LENGTH_SHORT).show() }, lp())
        box.addView(Ui.text(this, "After uninstalling, use Restore from file and pick Download/Jarvis/jarvis_backup.bin (or the copy you saved). Without a password the backup opens on any Jarvis install; with a password it stays private, but you must type it when restoring.", 12f, Ui.DIM), lp())
        box.addView(Ui.button(this, if (Backup.enabled) "Turn off auto backup (delete file)" else "Turn on auto backup") {
            if (Backup.enabled) { Toast.makeText(this, Backup.delete(), Toast.LENGTH_LONG).show() } else { Backup.enabled = true; Backup.saveAsync(true); Toast.makeText(this, "Auto backup chalu", Toast.LENGTH_SHORT).show() }
            build()
        }, lp())
        box.addView(name, lp()); box.addView(model, lp())
        val langSw = Switch(this).apply {
            text = "Listen for commands in Hindi (off = English)"; setTextColor(Ui.TEXT); isChecked = Prefs.language == "hi-IN"
            setOnCheckedChangeListener { _, c -> Prefs.language = if (c) "hi-IN" else "en-IN" }
        }
        box.addView(langSw, lp())
        val wakeLabel = Ui.text(this, "Wake word strictness: ${Prefs.wakeConf}% (higher = fewer false wake-ups, but 'Jarvis' may occasionally be missed)", 13f, Ui.DIM)
        box.addView(wakeLabel, lp())
        box.addView(SeekBar(this).apply {
            max = 35; progress = Prefs.wakeConf - 60
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) { Prefs.wakeConf = 60 + p; wakeLabel.text = "Wake word strictness: ${Prefs.wakeConf}% (higher = fewer false wake-ups, but 'Jarvis' may occasionally be missed)" }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }, lp())
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Ui.button(this, "Save", true) {
            Prefs.userName = name.text.toString(); Prefs.model = model.text.toString()
            if (key.text.toString().isNotBlank()) addKeyFrom(key, urlField) else { Brain.reset(); Toast.makeText(this, "Saved (${Providers.entries().size} keys)", Toast.LENGTH_SHORT).show(); build() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(row, lp())
        list.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // 2. runtime permissions
        val permsOk = basicPerms.all { granted(it) }
        section("2. Mic, Contacts, Call, SMS", "Required to listen, place calls and send messages.", permsOk, "Grant permission") {
            requestPermissions(basicPerms, 7)
        }
        val mediaPerm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        section("Photos (optional)", "Only needed when you ask Jarvis to share an existing photo. It is not requested automatically at startup.",
            granted(mediaPerm), "Allow photos") {
            if (!granted(mediaPerm)) requestPermissions(arrayOf(mediaPerm), 77)
        }
        section("Notification digest (optional)",
            "Jarvis ko last 25 notifications phone memory mein hi rakhne aur unka local summary/search dene ke liye access dein. Content cloud par nahi bheja jata; app process band hone par ye temporary list clear ho sakti hai.",
            Notes.enabled, "Notification access settings kholiye") {
            try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            catch (_: Exception) { Toast.makeText(this, "Android Settings mein Notification access kholiye.", Toast.LENGTH_LONG).show() }
        }
        val allowedPackages = NotificationPrivacy.allowedPackages(this)
        val filterLabel = if (NotificationPrivacy.isFilterEnabled(this)) {
            "Private mode: only ${allowedPackages.size} selected app(s) are retained."
        } else "Private mode off: recent notifications from apps may be retained temporarily."
        val privacy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.bg(this@SetupActivity, Ui.PANEL, 0x9900E5FF.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        privacy.addView(Ui.text(this, "Notification privacy filter", 16f, Ui.TEXT, true))
        privacy.addView(Ui.text(this,
            "Enable selected-app-only mode to keep notification content only from apps you choose. Other apps are ignored before storage/scans, and changing the filter also removes now-disallowed cached items. Zero selected apps means none are kept.",
            13.5f, Ui.DIM))
        val privacySummary = Ui.text(this, filterLabel, 13.5f, Ui.CYAN)
        privacy.addView(privacySummary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        privacy.addView(Ui.button(this, "Choose apps to retain") { showNotificationAppPicker() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        privacy.addView(Switch(this).apply {
            text = "Only retain selected apps"
            setTextColor(Ui.TEXT)
            isChecked = NotificationPrivacy.isFilterEnabled(this@SetupActivity)
            setOnCheckedChangeListener { _, checked ->
                NotificationPrivacy.setFilterEnabled(this@SetupActivity, checked)
                Notes.enforcePrivacyFilter()
                privacySummary.text = if (checked) {
                    "Private mode: only ${NotificationPrivacy.allowedPackages(this@SetupActivity).size} selected app(s) are retained."
                } else "Private mode off: recent notifications from apps may be retained temporarily."
            }
        })
        list.addView(privacy, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // 3. accessibility
        section("3. Phone control (Accessibility)",
            "Settings > Accessibility > Installed services / Downloaded apps > turn on 'Jarvis Control'. This lets Jarvis read visible controls and their positions, tap, scroll and type inside apps. Say 'app ke controls batao' for a local screen map or 'screen samjhao' for a one-time AI visual explanation. Android requires you to enable Accessibility here; Jarvis cannot grant it or approve screen-casting prompts automatically.",
            JarvisAccessibility.enabled, "Accessibility kholiye") { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

        // 4. wake word model
        val wakeOk = WakeWord.installed(this)
        section("4. 'Jarvis' wake word (offline)",
            if (downloading) "Downloading... $dlText" else "A one-time ~36 MB voice model is downloaded. After that, saying 'Jarvis' wakes the app (works offline too).",
            wakeOk, if (downloading) null else "Download") {
            downloading = true; dlText = "0%"; build()
            WakeWord.download(this, { p -> dlText = "$p%"; if (!isFinishing) build() }) { err ->
                downloading = false
                Toast.makeText(this, err ?: "Wake word taiyaar", Toast.LENGTH_LONG).show()
                if (err == null && JarvisService.running) JarvisService.start(this)
                if (!isFinishing) build()
            }
        }
        val sw = Switch(this).apply {
            text = "Hamesha 'Jarvis' sunte raho"; setTextColor(Ui.TEXT); isChecked = Prefs.wakeEnabled
            setOnCheckedChangeListener { _, c -> Prefs.wakeEnabled = c; if (JarvisService.running) JarvisService.start(this@SetupActivity) }
        }
        list.addView(sw, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // 5. battery
        val pm = getSystemService(PowerManager::class.java)
        section("5. Exclude from battery optimization", "Prevents Android or Vivo from stopping Jarvis in the background.",
            pm.isIgnoringBatteryOptimizations(packageName), "Allow") {
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }

        // 6. Vivo autostart
        section("6. Vivo: Autostart aur background pop-up",
            "On Vivo phones: turn on Jarvis under i Manager / Settings > Apps > Permissions > Autostart, and also allow 'Display pop-up windows while running in background'. Lock the Jarvis card in Recent apps by pulling it down.",
            null, "Vivo settings kholiye") {
            val i = Device.vivoAutostartIntent()
            if (i == null || !open(i)) open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        // 7. overlay
        section("7. Display over other apps", "Required to open apps from the background.",
            Settings.canDrawOverlays(this), "Allow") {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        // 8. write settings
        section("8. Brightness control", "Allow 'Modify system settings'.", Settings.System.canWrite(this), "Allow") {
            open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        }

        // 9. DND
        section("9. Do Not Disturb aur silent mode", "Grant Jarvis Do Not Disturb access.",
            getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted, "Allow") {
            open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }

        // 10. assistant shortcut
        section("10. Shortcut (optional)",
            "Pull down the notification panel > Edit (pencil) > add the 'Jarvis' tile. One tap starts Jarvis listening.", null)

        // 11. mode list
        val mbox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.bg(this@SetupActivity, Ui.PANEL, 0x9900E5FF.toInt()); setPadding(dp(14), dp(12), dp(14), dp(12)) }
        mbox.addView(Ui.text(this, "11. Mode list", 16f, Ui.TEXT, true))
        mbox.addView(Ui.text(this, "Jarvis ke saare modes. Kisi mode par tap kijiye: uska naam, abhi ON ya OFF, kaise kaam karta hai aur kaun si command se chalta hai, sab dikhega.", 13.5f, Ui.DIM))
        for (m in ModeCatalog.all) {
            val st = try { m.status() } catch (_: Exception) { "?" }
            mbox.addView(Ui.button(this, m.name + "   \u2022   " + st) { showMode(m) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        list.addView(mbox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val routines = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.bg(this@SetupActivity, Ui.PANEL, 0x9900E5FF.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        routines.addView(Ui.text(this, "12. Offline voice routines", 16f, Ui.TEXT, true))
        routines.addView(Ui.text(this,
            "Apne roz ke safe phone actions ko ek naam dein. Banane ke baad boliye: 'Jarvis, run routine <naam>'. Har routine mein 1-5 steps; same naam dobara save karne par update hoga. Call/message/payment jaise sensitive actions allowed nahi hain.",
            13.5f, Ui.DIM))
        for (routine in VoiceRoutineStore.all()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
            row.addView(Ui.text(this, "${routine.name}  \u2022  ${routine.steps.size} steps\nBoliyega: run routine ${routine.name}", 13.5f, Ui.TEXT),
                LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Ui.button(this, "Delete") {
                android.app.AlertDialog.Builder(this).setTitle("Delete ${routine.name}?")
                    .setMessage("Is routine ke saved steps delete ho jayenge.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        VoiceRoutineStore.delete(routine.name)
                        Backup.saveAsync(true)
                        build()
                    }.show()
            })
            routines.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        routines.addView(Ui.button(this, "Create voice routine") { showRoutineEditor() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        list.addView(routines, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val automations = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.bg(this@SetupActivity, Ui.PANEL, 0x9900E5FF.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        automations.addView(Ui.text(this, "13. Smart device automations", 16f, Ui.TEXT, true))
        automations.addView(Ui.text(this,
            "Phone ke events par safe actions chalein: boot, charging, unplugged, battery low ya rozana fixed time. Actions internet/AI ke bina local chalengi.",
            13.5f, Ui.DIM))
        for (rule in AutomationRules.all(this)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
            val time = if (rule.trigger == "daily") {
                val t = AutomationRules.getDailyTime(this, rule.id)
                " at ${String.format("%02d:%02d", t.first, t.second)}"
            } else ""
            row.addView(Ui.text(this, "${rule.name}\n${rule.trigger}$time \u2022 ${rule.actions.size} action(s)", 13.5f, Ui.TEXT),
                LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Ui.button(this, "Delete") {
                android.app.AlertDialog.Builder(this).setTitle("Delete ${rule.name}?")
                    .setMessage("Ye automation aur uske trigger delete ho jayenge.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        AutomationRules.delete(this, rule.name)
                        Backup.saveAsync(true)
                        build()
                    }.show()
            })
            automations.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        automations.addView(Ui.button(this, "Create smart automation") { showAutomationEditor() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        list.addView(automations, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val shortcuts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.bg(this@SetupActivity, Ui.PANEL, 0x9900E5FF.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        shortcuts.addView(Ui.text(this, "14. Personal command shortcuts", 16f, Ui.TEXT, true))
        shortcuts.addView(Ui.text(this,
            "Ek short naam ko ek safe local action se link karein. Phir boliye: 'run shortcut <naam>' ya '<naam> shortcut chalao'.",
            13.5f, Ui.DIM))
        for (shortcut in PersonalShortcuts.all(this)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
            row.addView(Ui.text(this, "${shortcut.name}\n${shortcut.action}", 13.5f, Ui.TEXT),
                LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Ui.button(this, "Delete") {
                android.app.AlertDialog.Builder(this).setTitle("Delete ${shortcut.name}?")
                    .setMessage("Ye personal shortcut delete ho jayega.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        PersonalShortcuts.delete(this, shortcut.name)
                        Backup.saveAsync(true)
                        build()
                    }.show()
            })
            shortcuts.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        shortcuts.addView(Ui.button(this, "Create personal shortcut") { showShortcutEditor() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        list.addView(shortcuts, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val health = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.bg(this@SetupActivity, Ui.PANEL, 0x9900E5FF.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        health.addView(Ui.text(this, "15. Proactive device health", 16f, Ui.TEXT, true))
        health.addView(Ui.text(this,
            "Ask 'device health' for instant battery, charging, storage and network status. A warning can appear at boot when battery is below 15% or storage is below 10% free.",
            13.5f, Ui.DIM))
        val healthState = Ui.text(this,
            if (HealthGuardian.enabled(this)) "Health guardian: ON" else "Health guardian: OFF",
            14f, Ui.CYAN, true)
        health.addView(healthState, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        health.addView(Ui.button(this, if (HealthGuardian.enabled(this)) "Turn health guardian off" else "Turn health guardian on") {
            val next = !HealthGuardian.enabled(this)
            HealthGuardian.setEnabled(this, next)
            healthState.text = if (next) "Health guardian: ON" else "Health guardian: OFF"
            Toast.makeText(this, if (next) "Health guardian on." else "Health guardian off.", Toast.LENGTH_SHORT).show()
            build()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val currentHealth = try { HealthGuardian.briefing(this) } catch (_: Exception) { "Health snapshot unavailable." }
        health.addView(Ui.text(this, currentHealth, 13.5f, Ui.TEXT), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        list.addView(health, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val history = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.bg(this@SetupActivity, Ui.PANEL, 0x9900E5FF.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        history.addView(Ui.text(this, "16. Local action timeline", 16f, Ui.TEXT, true))
        history.addView(Ui.text(this,
            "Jarvis ke last 60 command/result entries isi phone par store hote hain. Poochiye: 'aaj kya kiya?' ya 'pichla action kya tha?'. Calls, messages, memories, copy/paste aur credential-style commands ke details hide rehte hain.",
            13.5f, Ui.DIM))
        history.addView(Ui.button(this, "View recent actions") {
            android.app.AlertDialog.Builder(this).setTitle("Recent Jarvis actions")
                .setMessage(ActionLog.summary(20))
                .setPositiveButton("Close", null)
                .setNeutralButton("Clear history") { _, _ ->
                    android.app.AlertDialog.Builder(this).setTitle("Clear local action history?")
                        .setMessage("Saved command/result entries is phone se delete ho jayengi.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Clear") { _, _ -> ActionLog.clear(); build() }
                        .show()
                }.show()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        list.addView(history, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val routeStats = RouteStats.snapshot()
        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.bg(this@SetupActivity, Ui.PANEL, 0x9900E5FF.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        stats.addView(Ui.text(this, "13. Local-first usage", 16f, Ui.TEXT, true))
        stats.addView(Ui.text(this,
            if (routeStats.total == 0L) "Abhi koi voice/device command count nahi hui."
            else "Local: ${routeStats.local} (${routeStats.localPercent}%)   AI: ${routeStats.ai}   Unclassified: ${routeStats.unknown}",
            15f, Ui.CYAN, true))
        stats.addView(Ui.text(this,
            if (routeStats.localLatencyMs.isEmpty()) "Local latency: timing collect ho rahi hai. Voice command bolkar dobara dekhein."
            else "Recent local command handling: average ${routeStats.averageLocalMs} ms; p95 ${routeStats.p95LocalMs} ms (${routeStats.localLatencyMs.size} samples).",
            13.5f, Ui.TEXT))
        stats.addView(Ui.text(this,
            "Counts aur latency samples isi phone par hote hain; command text nahi. Ye measurement speech recognition aur Android ke baad ke animations ko include nahi karti. Poochiye: 'speed report'. AI Chat is count mein nahi.",
            13f, Ui.DIM))
        if (routeStats.total > 0) stats.addView(Ui.button(this, "Reset counts") {
            android.app.AlertDialog.Builder(this).setTitle("Reset local/AI counts?")
                .setMessage("Sirf is phone ke command-routing counts reset honge.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset") { _, _ -> RouteStats.reset(); build() }
                .show()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        list.addView(stats, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        list.addView(Ui.button(this, if (JarvisService.running) "Jarvis is running. Go back." else "Start Jarvis", true) {
            if (granted(Manifest.permission.RECORD_AUDIO)) { Prefs.serviceWanted = true; JarvisService.start(this) }
            finish()
        })
    }

    private fun showRoutineEditor() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val name = Ui.input(this, "Routine name (e.g. Work start)", "")
        val commands = Ui.input(this, "One safe command per line", "").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
        }
        form.addView(Ui.text(this,
            "Allowed examples: torch off, wifi on, do not disturb on, volume 35 percent, brightness auto, play/pause, open an installed app, home, back, screenshot. Maximum 5 lines.",
            13f, Ui.DIM))
        form.addView(name)
        form.addView(commands, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Create offline routine")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val error = VoiceRoutineStore.save(name.text.toString(), commands.text.toString())
                if (error != null) {
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                } else {
                    Backup.saveAsync(true)
                    Toast.makeText(this, "Routine saved. Say: Jarvis, run routine ${name.text}.", Toast.LENGTH_LONG).show()
                    dialog.dismiss()
                    build()
                }
            }
        }
        dialog.show()
    }

    private fun showShortcutEditor() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val name = Ui.input(this, "Shortcut name (e.g. focus)", "")
        val action = Ui.input(this, "One safe action", "")
        form.addView(Ui.text(this,
            "Examples: wifi on, bluetooth off, do not disturb on, volume 35 percent, brightness auto, open YouTube.",
            13f, Ui.DIM))
        form.addView(name)
        form.addView(action, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Create personal shortcut")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val error = PersonalShortcuts.save(this, name.text.toString(), action.text.toString())
                if (error != null) {
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                } else {
                    Backup.saveAsync(true)
                    Toast.makeText(this, "Shortcut saved. Say: run shortcut ${name.text}.", Toast.LENGTH_LONG).show()
                    dialog.dismiss()
                    build()
                }
            }
        }
        dialog.show()
    }

    private fun showNotificationAppPicker() {
        val apps = NotificationPrivacy.launcherApps(this)
        if (apps.isEmpty()) {
            Toast.makeText(this, "Selectable apps nahi mile.", Toast.LENGTH_LONG).show()
            return
        }
        val saved = NotificationPrivacy.allowedPackages(this)
        val selected = BooleanArray(apps.size) { apps[it].first in saved }
        val labels = apps.map { it.second }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("Apps allowed in notification history")
            .setMultiChoiceItems(labels, selected) { _, which, checked -> selected[which] = checked }
            .setPositiveButton("Save") { _, _ ->
                NotificationPrivacy.setAllowedPackages(this, apps.indices.filter { selected[it] }.map { apps[it].first }.toSet())
                Notes.enforcePrivacyFilter()
                build()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAutomationEditor() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val name = Ui.input(this, "Automation name (e.g. Morning start)", "")
        val triggerNames = arrayOf("Phone boot", "Charging started", "Charging removed", "Battery low", "Every day")
        val triggerValues = arrayOf("boot", "charging", "unplugged", "battery_low", "daily")
        val trigger = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@SetupActivity, android.R.layout.simple_spinner_dropdown_item, triggerNames)
        }
        val commands = Ui.input(this, "One safe action per line", "").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
        }
        form.addView(Ui.text(this,
            "Trigger par 1-5 safe actions chalen. Examples: wifi on, bluetooth off, dnd on, brightness 35 percent, open an installed app.",
            13f, Ui.DIM))
        form.addView(name)
        form.addView(Ui.text(this, "Trigger", 13f, Ui.DIM), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        form.addView(trigger)
        form.addView(commands, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Create smart automation")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val selected = triggerValues[trigger.selectedItemPosition]
                val error = AutomationRules.save(this, name.text.toString(), selected, commands.text.toString())
                if (error != null) {
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                } else {
                    Backup.saveAsync(true)
                    val ruleName = name.text.toString().trim().replace(Regex("\\s+"), " ")
                    dialog.dismiss()
                    if (selected == "daily") {
                        val rule = AutomationRules.all(this).firstOrNull { it.name.equals(ruleName, ignoreCase = true) }
                        if (rule != null) android.app.TimePickerDialog(this, { _, h, m ->
                            AutomationRules.setDailyTime(this, rule.id, h, m)
                            Backup.saveAsync(true)
                            Toast.makeText(this, "Automation saved for ${String.format("%02d:%02d", h, m)}.", Toast.LENGTH_LONG).show()
                            build()
                        }, 7, 0, false).show()
                    } else {
                        Toast.makeText(this, "Automation saved.", Toast.LENGTH_LONG).show()
                        build()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showMode(m: ModeCatalog.Mode) {
        val st = try { m.status() } catch (_: Exception) { "?" }
        android.app.AlertDialog.Builder(this).setTitle(m.name)
            .setMessage("Abhi: $st\n\nKaise kaam karta hai:\n" + m.how + "\n\nCommands:\n" + m.commands)
            .setPositiveButton("Theek hai", null).show()
    }

    private fun open(i: Intent): Boolean = try { startActivity(i); true } catch (e: Exception) {
        Toast.makeText(this, "This setting could not be opened on this device. Please find it in Settings.", Toast.LENGTH_LONG).show(); false
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, g: IntArray) { build() }
}

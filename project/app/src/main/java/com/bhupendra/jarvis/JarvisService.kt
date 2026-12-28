package com.bhupendra.jarvis

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.speech.SpeechRecognizer

class JarvisService : Service() {
    companion object {
        const val ACTION_LISTEN = "listen"
        const val ACTION_STOP = "stop"
        const val ACTION_TEXT = "text"
        @Volatile var running = false

        fun start(c: Context, action: String? = null, text: String? = null) {
            if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            val i = Intent(c, JarvisService::class.java).setAction(action).putExtra("text", text)
            try {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
            } catch (e: Exception) { Bus.say("system", "Could not start the service: ${e.message}") }
        }
        fun stop(c: Context) { Prefs.serviceWanted = false; c.startService(Intent(c, JarvisService::class.java).setAction(ACTION_STOP)) }
    }

    private val wake = WakeWord { onWake() }
    private var ear: CommandEar? = null
    private var busy = false
    private var session = 0
    private var failCount = 0
    private var contDeadline = 0L
    private val watchdog = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                val idle = Bus.state == JState.WAITING
                if ((Prefs.continueMode || Prefs.wakeEnabled) && WakeWord.installed(this@JarvisService) && idle && (busy || !wake.isActive())) { if (Prefs.continueMode) continueListen() else resumeWake() }
            } catch (_: Exception) { }
            JarvisApp.main.postDelayed(this, 12000)
        }
    }
    private var contArmed = false
    private var contFails = 0
    private val tone by lazy { try { ToneGenerator(AudioManager.STREAM_MUSIC, 60) } catch (_: Exception) { null } }
    private var scoReceiver: BroadcastReceiver? = null
    private var scoTimeout: Runnable? = null
    private var communicationRouteId: Int? = null
    private var previousAudioMode: Int? = null
    private var scoStartedByJarvis = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        Updater.schedule(this)
        JarvisApp.main.postDelayed(watchdog, 12000)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("jarvis", "Jarvis", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val n = notification("Jarvis is ready. Say 'Jarvis'.")
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(1, n)
    }

    private fun notification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val listen = PendingIntent.getForegroundService(this, 1, Intent(this, JarvisService::class.java).setAction(ACTION_LISTEN), flags)
        val stop = PendingIntent.getService(this, 2, Intent(this, JarvisService::class.java).setAction(ACTION_STOP), flags)
        val modes = PendingIntent.getActivity(this, 4, Intent(this, ModeSheetActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        return Notification.Builder(this, "jarvis")
            .setSmallIcon(R.drawable.ic_reactor)
            .setContentTitle("J.A.R.V.I.S.")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Bolo", listen).build())
            .addAction(Notification.Action.Builder(null, "Mode", modes).build())
            .addAction(Notification.Action.Builder(null, "Close", stop).build())
            .apply {
                if (RecordState.active) addAction(Notification.Action.Builder(null, "Recording roko",
                    PendingIntent.getService(this@JarvisService, 3, Intent(this@JarvisService, JarvisService::class.java).setAction("stop_rec"), flags)).build())
            }
            .build()
    }

    private fun updateNote(text: String) = getSystemService(NotificationManager::class.java).notify(1, notification(text))

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { Prefs.serviceWanted = false; stopSelf(); return START_NOT_STICKY }
            ACTION_LISTEN -> beginCommand()
            "stop_rec" -> { Thread { Device.stopRecording() }.start(); return START_STICKY }
            "rec_note" -> { updateNote(if (RecordState.active) "Recording in progress. Say 'stop recording' to stop." else "Jarvis is running."); return START_STICKY }
            ACTION_TEXT -> intent.getStringExtra("text")?.let { CommandEar.lastConfidence = -1f; onCommand(it) }
            else -> {
                Prefs.serviceWanted = true
                if (Prefs.continueMode) { if (!contLoop && !busy) { contDeadline = System.currentTimeMillis() + 365L * 24 * 3600_000L; afterTask() } }
                else if (contLoop) { session++; ear?.destroy(); resumeWake() }
                else if (!busy) resumeWake()
            }
        }
        return START_STICKY
    }

    private fun afterTask() { if (Prefs.continueMode) continueListen() else resumeWake() }

    private val jarvisWord = Regex("(?i)\\b(jarvis|jarvish|jaarvis|jarwis|zarvis|harvis|jarvice|travis)\\b|जार्विस|जारविस|जर्विस|जारवीस|ज़ार्विस|जार्विश")
    private val contOff = Regex("(?i)\\b(continue|continuous|conversation|lagatar)\\b.*\\b(off|band|stop|khatam|बंद)\\b|\\b(off|band|stop)\\b.*\\b(continue|continuous)\\b")
    @Volatile private var contLoop = false
    private var notificationMutedByJarvis = false
    /** Do not start capture until Android has switched input to the headset microphone. */
    private fun prepareBluetoothMic(onReady: () -> Unit) {
        val am = getSystemService(AudioManager::class.java)
        if (am == null) { onReady(); return }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val route = am.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                if (route == null) {
                    clearCommunicationRoute(am)
                    onReady()
                } else {
                    if (am.communicationDevice?.id == route.id) {
                        waitForCommunicationRoute(am, route.id, 20, onReady)
                    } else {
                        val oldMode = am.mode
                        try {
                            am.mode = AudioManager.MODE_IN_COMMUNICATION
                            if (am.setCommunicationDevice(route)) {
                                previousAudioMode = oldMode
                                communicationRouteId = route.id
                                waitForCommunicationRoute(am, route.id, 20, onReady)
                            } else {
                                am.mode = oldMode
                                onReady()
                            }
                        } catch (_: Exception) {
                            am.mode = oldMode
                            onReady()
                        }
                    }
                }
            } catch (_: Exception) {
                try { getSystemService(AudioManager::class.java)?.let { clearCommunicationRoute(it) } } catch (_: Exception) { }
                onReady()
            }
            return
        }

        if (!btConnected() || !am.isBluetoothScoAvailableOffCall) { onReady(); return }
        try {
            if (am.isBluetoothScoOn) { onReady(); return }
            if (!waitForSco(am, onReady)) { onReady(); return }
            @Suppress("DEPRECATION") am.startBluetoothSco()
            scoStartedByJarvis = true
        } catch (_: Exception) {
            cancelScoWait()
            onReady()
        }
    }

    private fun clearCommunicationRoute(am: AudioManager) {
        val ownedRouteId = communicationRouteId
        val currentRouteId = am.communicationDevice?.id
        if (ownedRouteId != null && (currentRouteId == ownedRouteId || currentRouteId == null)) {
            if (currentRouteId == ownedRouteId) am.clearCommunicationDevice()
            previousAudioMode?.let { am.mode = it }
        }
        communicationRouteId = null
        previousAudioMode = null
    }

    private fun waitForCommunicationRoute(am: AudioManager, deviceId: Int, attempts: Int, onReady: () -> Unit) {
        if (am.communicationDevice?.id == deviceId || attempts == 0) { onReady(); return }
        JarvisApp.main.postDelayed({ waitForCommunicationRoute(am, deviceId, attempts - 1, onReady) }, 100L)
    }

    private fun waitForSco(am: AudioManager, onReady: () -> Unit): Boolean {
        var finished = false
        lateinit var receiver: BroadcastReceiver
        lateinit var timeout: Runnable
        fun finish() {
            if (finished) return
            finished = true
            JarvisApp.main.removeCallbacks(timeout)
            try { unregisterReceiver(receiver) } catch (_: Exception) { }
            if (scoReceiver === receiver) scoReceiver = null
            if (scoTimeout === timeout) scoTimeout = null
            onReady()
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1) == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                    @Suppress("DEPRECATION") am.isBluetoothScoOn = true
                    finish()
                }
            }
        }
        timeout = Runnable { finish() }
        try {
            val filter = IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else {
                @Suppress("DEPRECATION")
                registerReceiver(receiver, filter)
            }
            scoReceiver = receiver
            scoTimeout = timeout
            JarvisApp.main.postDelayed(timeout, 4000L)
            return true
        } catch (_: Exception) {
            try { unregisterReceiver(receiver) } catch (_: Exception) { }
            return false
        }
    }

    private fun cancelScoWait() {
        scoTimeout?.let { JarvisApp.main.removeCallbacks(it) }
        scoTimeout = null
        scoReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) { } }
        scoReceiver = null
    }

    private fun releaseBluetoothMic() {
        cancelScoWait()
        try {
            val am = getSystemService(AudioManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                clearCommunicationRoute(am)
            } else if (scoStartedByJarvis) {
                @Suppress("DEPRECATION") am.stopBluetoothSco()
                @Suppress("DEPRECATION") am.isBluetoothScoOn = false
                scoStartedByJarvis = false
            }
        } catch (_: Exception) { }
    }

    private fun btConnected(): Boolean = try {
        val am = getSystemService(AudioManager::class.java)
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        }
    } catch (_: Exception) { false }

    private fun quietBeeps(on: Boolean) {
        notificationMutedByJarvis = false
    }


    /** Continue mode: keeps listening after every reply and acts only on sentences that contain "Jarvis" (before or after the command). */
    private fun continueListen() {
        if (!Prefs.continueMode || !running) { resumeWake(); return }
        if (System.currentTimeMillis() > contDeadline) {
            Prefs.continueMode = false
            Bus.say("Jarvis", "No command received for a while; continuous mode turned off.")
            resumeWake(); return
        }
        if (WakeWord.installed(this)) {
            contLoop = true
            busy = false
            quietBeeps(false)
            ear?.destroy(); Duck.off()
            Bus.state(JState.WAITING, "Continue mode: say 'Jarvis' before your command")
            updateNote("Continue mode on. Say 'Jarvis' before your command.")
            prepareBluetoothMic {
                if (running && Prefs.continueMode && !wake.isActive()) wake.start(this)
            }
            return
        }
        Prefs.continueMode = false
        Bus.say("Jarvis", "Continue mode ke liye wake-word model download kijiye. Tab tak normal wake mode chalega.")
        resumeWake()
        return
        busy = true
        contLoop = true
        quietBeeps(true)
        wake.stop(); ear?.destroy(); Duck.off()
        Bus.state(JState.LISTENING, "Continuous mode: say 'Jarvis' before your command")
        updateNote("Continuous mode on. Say 'Jarvis' before your command.")
        val mySession = session
        ear = CommandEar(this, { text ->
            if (mySession == session) {
                contFails = 0
                val heard = jarvisWord.containsMatchIn(text) || contOff.containsMatchIn(text)
                if (!heard && !contArmed) { JarvisApp.main.post { if (mySession == session) continueListen() } }
                else {
                    val cleaned = text.replace(jarvisWord, " ").replace(Regex("\\s+"), " ").trim(' ', ',', '.')
                    if (cleaned.isEmpty()) { contArmed = true; JarvisApp.main.post { if (mySession == session) continueListen() } }
                    else { contArmed = false; contDeadline = System.currentTimeMillis() + 365L * 24 * 3600_000L; CommandEar.lastConfidence = -1f; onCommand(cleaned) }
                }
            }
        }, { code ->
            if (mySession == session) {
                val soft = code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                if (soft) contFails = 0 else contFails++
                if (false) { Prefs.continueMode = false; Bus.say("system", "The microphone failed repeatedly, so continuous mode was turned off."); resumeWake() }
                else JarvisApp.main.postDelayed({ if (mySession == session) continueListen() }, if (soft) 120L else minOf(600L + contFails * 400L, 5000L))
            }
        }).also { it.start() }
    }

    private fun resumeWake() {
        contLoop = false
        quietBeeps(false)
        Duck.off()
        busy = false
        prepareBluetoothMic {
            if (!running) return@prepareBluetoothMic
            if (Prefs.wakeEnabled && WakeWord.installed(this)) {
                wake.start(this)
                Bus.state(JState.WAITING, "Say 'Jarvis'")
                updateNote("Listening... Say 'Jarvis'.")
            } else {
                Bus.state(JState.WAITING, "Tap the reactor to speak")
                updateNote(if (Prefs.wakeEnabled) "The wake-word model was not downloaded. Tap 'Speak'." else "'Bolo' dabaiye.")
            }
        }
    }

    private fun onWake() {
        Brain.warm()
        Bus.say("system", "Wake word detected")
        beginCommand()
        Bus.state(JState.LISTENING, "Listening... [wake: " + WakeWord.lastInfo + "]")
    }

    fun beginCommand() {
        Brain.warm()
        Brain.abortGen++
        session++
        Cancel.bump()
        AutoMode.stop()
        busy = true
        wake.stop()
        Speaker.stop()
        ear?.destroy()
        Duck.on()
        if (!Prefs.continueMode) tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
        Bus.state(JState.LISTENING, "Listening...")
        updateNote("Listening...")
        val mySession = session
        val t0 = android.os.SystemClock.elapsedRealtime()
        var retries = 0
        fun launchEar() {
            if (mySession != session) return
            ear = CommandEar(this, { text -> failCount = 0; onCommand(text) }, { code ->
                val quick = android.os.SystemClock.elapsedRealtime() - t0 < 3500
                val retriable = code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                    code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || code == SpeechRecognizer.ERROR_AUDIO || code == SpeechRecognizer.ERROR_CLIENT
                if (mySession != session) {
                } else if (retriable && quick && retries < 2) {
                    retries++
                    ear?.destroy()
                    JarvisApp.main.postDelayed({ launchEar() }, 150)
                } else if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    Bus.state(JState.WAITING, "Nothing heard"); afterTask()
                } else if (code == -1) {
                    Bus.say("Jarvis", "Google speech service is unavailable on this device. Please update the Google app.")
                    resumeWake()
                } else {
                    Duck.off()
                    failCount++
                    Bus.say("system", "Mic error $code")
                    JarvisApp.main.postDelayed({ if (mySession == session) resumeWake() }, if (failCount > 3) 4000 else 600)
                }
            }).also { it.start() }
        }
        prepareBluetoothMic { if (mySession == session) launchEar() }
    }

    fun onCommand(text: String) {
        Brain.abortGen++
        session++
        val mySession = session
        busy = true
        wake.stop()
        ear?.destroy()
        Duck.off()
        Bus.say(Prefs.userName, text)
        if (Prefs.continueMode) contDeadline = System.currentTimeMillis() + 365L * 24 * 3600_000L
        if (Prefs.wakeEnabled && WakeWord.installed(this)) wake.start(this)
        if (AutoMode.running() && AutoMode.isStop(text)) { AutoMode.stop(); Speaker.stop(); Bus.say("Jarvis", "Auto mode band kar diya."); Speaker.say("Auto mode band kar diya."); afterTask(); return }
        if (GameAgent.running && GameAgent.isStop(text)) { GameAgent.stop(); Speaker.stop(); Bus.say("Jarvis", "Understood. Stopping."); Speaker.say("Understood. Stopping."); afterTask(); return }
        val t = text.lowercase()
        if (t.matches(Regex(".*\\b(chup|ruk jao|stop|bas|cancel|शांत|रुको|बस)\\b.*")) && t.length < 25) {
            Speaker.stop(); Bus.say("Jarvis", "Understood."); afterTask(); return
        }
        Bus.state(JState.THINKING, "Thinking...")
        updateNote("Thinking...")
        Brain.handle(text, { s ->
            if (mySession == session) { if (Bus.state != JState.SPEAKING) Bus.state(JState.SPEAKING, ""); Speaker.enqueue(s) }
        }) { reply ->
            if (mySession != session) return@handle
            Bus.say("Jarvis", reply)
            if (Brain.silentReply) { tone?.startTone(ToneGenerator.TONE_PROP_ACK, 90); updateNote(reply.take(80)); afterTask(); return@handle }
            Bus.state(JState.SPEAKING, "")
            updateNote(reply.take(80))
            val spoken = if (reply.length > 450) reply.substring(0, reply.lastIndexOf('.', 400).let { if (it < 100) 400 else it + 1 }) + " Baaki screen par likha hai." else reply
            val lower = reply.lowercase().trim()
            val asksBack = lower.endsWith("?") && (Notes.hasPending() || (lower.length <= 120 &&
                !Regex("aur kuch|kuch aur|madad|help|aur koi|anything else|chahiye\\?|chahte hain\\?").containsMatchIn(lower)))
            val after = { if (mySession == session) { if (asksBack || Instant.awaitingVolume()) beginCommand() else afterTask() } }
            if (Brain.spokenLive) {
                JarvisApp.main.postDelayed({
                    if (mySession != session) return@postDelayed
                    if (Speaker.pending() > 0 && !Speaker.speaking) Speaker.say(spoken) { after() } else Speaker.whenIdle(after)
                }, 500)
            } else Speaker.say(spoken) { after() }
        }
    }

    override fun onDestroy() {
        JarvisApp.main.removeCallbacks(watchdog)
        running = false
        session++
        quietBeeps(false)
        releaseBluetoothMic()
        wake.stop(); ear?.destroy(); CommandEar.release(); Speaker.stop(); Duck.off()
        Bus.state(JState.OFF, "Jarvis is off")
        super.onDestroy()
    }
}

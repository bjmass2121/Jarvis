package com.bhupendra.jarvis

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object JobCenter {
    private val running = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile var stepListener: ((String, String) -> Unit)? = null
    @Volatile var liveListener: ((String, String) -> Unit)? = null
    @Volatile var doneListener: ((String, Boolean) -> Unit)? = null

    fun isRunning(id: String) = running.containsKey(id)
    private val cancelReq = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun requestCancel(id: String) { if (running.containsKey(id)) cancelReq.add(id) }
    fun isCancelled(id: String) = cancelReq.contains(id)
    fun hasAny(): Boolean = running.isNotEmpty() || RunnerStore.list().isNotEmpty()

    private val trail = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CopyOnWriteArrayList<String>>()
    private val liveInfo = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val lastLive = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val planInfo = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun elapsedMs(id: String): Long = running[id]?.let { System.currentTimeMillis() - it } ?: 0L
    fun lastSteps(id: String, n: Int = 8): List<String> = trail[id]?.takeLast(n) ?: emptyList()

    /** Plain-language progress of a running job: how long, which model is asked, which file is being written, and the latest steps. */
    fun progressText(id: String): String {
        val start = running[id] ?: return ""
        val sec = (System.currentTimeMillis() - start) / 1000
        val sb = StringBuilder("Working for " + sec / 60 + " min " + sec % 60 + " s")
        val note = AiChatEngine.attemptNote
        if (note.isNotBlank()) sb.append("\n").append(note)
        planInfo[id]?.let { sb.append("\n").append(it) }
        liveInfo[id]?.let { sb.append("\n").append(it) }
        val t = trail[id]?.takeLast(7) ?: emptyList()
        if (t.isNotEmpty()) { sb.append("\n\nLatest steps:"); for (x in t) sb.append("\n\u2022 ").append(x.take(140)) }
        return sb.toString()
    }

    fun start(p: RunnerStore.Proj, text: String) {
        cancelReq.remove(p.id)
        trail.remove(p.id); liveInfo.remove(p.id); lastLive.remove(p.id); planInfo.remove(p.id)
        trail.getOrPut(p.id) { java.util.concurrent.CopyOnWriteArrayList() }.add(text)
        running[p.id] = System.currentTimeMillis()
        RunnerStore.setStatus(p, "running", text); RunnerStore.log(p, "$text")
        try { BuilderService.ensure() } catch (_: Exception) { }
        BuilderService.update(RunnerStore.label(p) + ": " + text)
        stepListener?.invoke(p.id, text)
    }
    fun step(p: RunnerStore.Proj, text: String) {
        trail.getOrPut(p.id) { java.util.concurrent.CopyOnWriteArrayList() }.let { l -> l.add(text); while (l.size > 40) l.removeAt(0) }
        if (text.startsWith("Plan: ")) planInfo[p.id] = text.take(220)
        RunnerStore.setStatus(p, "running", text); RunnerStore.log(p, text)
        BuilderService.update(RunnerStore.label(p) + ": " + text)
        stepListener?.invoke(p.id, text)
    }
    fun live(p: RunnerStore.Proj, partial: String) {
        liveListener?.invoke(p.id, partial)
        val now = System.currentTimeMillis()
        if (now - (lastLive[p.id] ?: 0L) < 700L) return
        lastLive[p.id] = now
        val heads = Regex("(?m)^```[A-Za-z+#-]*[ \\t]+(\\S+)").findAll(partial).toList()
        if (heads.isEmpty()) { liveInfo[p.id] = "The AI is planning (" + partial.length / 1000 + " KB received)"; return }
        val names = heads.map { it.groupValues[1] }
        val lines = partial.substring(heads.last().range.last).count { it == '\n' }
        liveInfo[p.id] = "Writing " + names.last() + " (" + lines + " lines)" + (if (names.size > 1) "; finished: " + names.dropLast(1).joinToString(", ") else "")
    }

    /** The project was deleted: forget its job at once. */
    fun forget(id: String) { running.remove(id); resumed.remove(id); if (running.isEmpty()) try { BuilderService.stop() } catch (_: Exception) { } }

    fun finish(p: RunnerStore.Proj, ok: Boolean, text: String) {
        cancelReq.remove(p.id)
        running.remove(p.id); resumed.remove(p.id)
        if (!p.dir.isDirectory) { if (running.isEmpty()) try { BuilderService.stop() } catch (_: Exception) { }; return }
        RunnerStore.clearJob(p)
        RunnerStore.setStatus(p, if (ok) "done" else "failed", text)
        RunnerStore.log(p, (if (ok) "Completed: " else "Needs attention: ") + text)
        stepListener?.invoke(p.id, text); doneListener?.invoke(p.id, ok)
        if (text != "Cancelled.") {
            try { Bus.say("Jarvis", (if (ok) "${p.name} is ready. " else "${p.name} finished with errors. ") + text.take(120)) } catch (_: Exception) { }
            try { notifyDone(p, ok, text) } catch (_: Exception) { }
        }
        if (running.isEmpty()) try { BuilderService.stop() } catch (_: Exception) { }
    }

    private val resumed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile var resumeDone: ((RunnerStore.Proj, String, BuilderAgent.Result?) -> Unit)? = null

    /** A job that was cut off (app closed or killed) carries on from where it stopped. Returns how many were restarted. */
    fun resumeInterrupted(): Int {
        var n = 0
        for (p in RunnerStore.list()) {
            val j = RunnerStore.job(p) ?: continue
            if (isRunning(p.id) || !resumed.add(p.id)) continue
            n++
            running[p.id] = System.currentTimeMillis()
            val req = j.optString("req"); val stage = j.optString("stage"); val apk = j.optBoolean("apk")
            RunnerStore.log(p, "Resuming the interrupted task")
            Thread {
                var res: BuilderAgent.Result? = null
                try {
                    res = when (stage) {
                        "verify" -> BuilderAgent.finish(null, p, "", apk, { }, { false })
                        "apk" -> BuilderAgent.apkOnly(null, p, { }, { false })
                        else -> BuilderAgent.build(null, req, p, { }, null, { false })
                    }
                } catch (_: Exception) { }
                resumed.remove(p.id)
                try { resumeDone?.invoke(p, req, res) } catch (_: Exception) { }
            }.start()
        }
        return n
    }

    private fun notifyDone(p: RunnerStore.Proj, ok: Boolean, text: String) {
        val app = JarvisApp.app
        val nm = app.getSystemService(android.app.NotificationManager::class.java) ?: return
        if (android.os.Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(android.app.NotificationChannel("builder", "Jarvis Builder", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = android.content.Intent(app, MainActivity::class.java).setAction("com.bhupendra.jarvis.OPEN_PROJECT").putExtra("project", p.id)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = android.app.PendingIntent.getActivity(app, p.id.hashCode(), open, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(app, "builder").setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle((if (ok) "Completed: " else "Needs attention: ") + p.name).setContentText(text.take(100)).setContentIntent(pi).setAutoCancel(true).build()
        nm.notify(p.id.hashCode(), n)
    }

    /** Plain-language status of one project or of the latest ones. */
    fun statusText(focus: RunnerStore.Proj?): String {
        val list = if (focus != null) listOf(focus) else RunnerStore.list().take(6)
        if (list.isEmpty()) return "There are no projects or tasks yet."
        val tf = java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.US)
        val sb = StringBuilder()
        for (p in list) {
            val m = RunnerStore.meta(p)
            val st = m.optString("state", "idle"); val tx = m.optString("stext"); val t = tf.format(java.util.Date(m.optLong("stime")))
            sb.append("\u2022 ").append(RunnerStore.label(p)).append(": ").append(when {
                isRunning(p.id) -> "in progress (${(System.currentTimeMillis() - (running[p.id] ?: System.currentTimeMillis())) / 60000} min) - $tx"
                st == "running" -> "interrupted (the app was closed). Send the request again to restart it."
                st == "done" -> "ready ($t) - $tx"
                st == "failed" -> "needs attention ($t) - $tx"
                else -> "no task running"
            }).append('\n')
        }
        return sb.toString().trim()
    }
}

/** Instant repairs for common build errors that need no AI (missing library, missing resource). */
object QuickFix {
    private val DEPS = mapOf(
        "androidx.constraintlayout" to "androidx.constraintlayout:constraintlayout:2.1.4", "androidx.recyclerview" to "androidx.recyclerview:recyclerview:1.3.2",
        "androidx.cardview" to "androidx.cardview:cardview:1.0.0", "androidx.viewpager2" to "androidx.viewpager2:viewpager2:1.0.0",
        "androidx.work" to "androidx.work:work-runtime-ktx:2.9.0", "androidx.swiperefreshlayout" to "androidx.swiperefreshlayout:swiperefreshlayout:1.1.0",
        "androidx.coordinatorlayout" to "androidx.coordinatorlayout:coordinatorlayout:1.2.0", "androidx.fragment" to "androidx.fragment:fragment-ktx:1.8.2",
        "androidx.activity" to "androidx.activity:activity-ktx:1.9.1", "androidx.lifecycle" to "androidx.lifecycle:lifecycle-runtime-ktx:2.8.4",
        "androidx.datastore" to "androidx.datastore:datastore-preferences:1.1.1", "androidx.preference" to "androidx.preference:preference-ktx:1.2.1",
        "androidx.documentfile" to "androidx.documentfile:documentfile:1.0.1", "androidx.exifinterface" to "androidx.exifinterface:exifinterface:1.3.7")

    private fun addDep(p: RunnerStore.Proj, dep: String): Boolean {
        val files = RunnerStore.files(p)
        if (files.any { it.endsWith("build.gradle.kts") }) return false
        val f = files.firstOrNull { it.endsWith("app/build.gradle") } ?: "app/build.gradle"
        val text = if (f in files) RunnerStore.read(p, f) else ApkBuilder.appGradle(RunnerStore.androidPackage(p))
        if (text.contains(dep.substringBeforeLast(':'))) return false
        val i = text.indexOf("dependencies {")
        val out = if (i >= 0) text.substring(0, i + 14) + "\n    implementation '$dep'" + text.substring(i + 14) else text + "\ndependencies {\n    implementation '$dep'\n}\n"
        RunnerStore.write(p, f, out)
        return true
    }

    private fun addValue(p: RunnerStore.Proj, file: String, tag: String, entry: String) {
        val cur = RunnerStore.read(p, file)
        val out = if (cur.isBlank()) "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n    $entry\n</resources>\n" else cur.replace("</resources>", "    $entry\n</resources>")
        RunnerStore.write(p, file, out)
    }

    /** A script from a CDN address that does not exist comes back as a web page ("Refused to execute script ... MIME type"): three.js gets the address that works, any other broken script tag is removed. */
    private fun webFix(p: RunnerStore.Proj, log: String): String? {
        // a script that runs before the page exists reads null: scripts with a src are made to wait for the page
        if (Regex("Cannot (?:read|set) propert(?:y|ies) of null|null is not an object").containsMatchIn(log)) {
            var deferred = false
            for (f in RunnerStore.files(p)) {
                if (!(f.endsWith(".html") || f.endsWith(".htm"))) continue
                val tx = RunnerStore.read(p, f)
                val out = Regex("<script(?![^>]*\\b(?:defer|async)\\b)(?![^>]*type=[\"']module[\"'])([^>]*\\bsrc=[^>]*)>").replace(tx) { "<script defer" + it.groupValues[1] + ">" }
                if (out != tx) { RunnerStore.write(p, f, out); deferred = true }
            }
            if (deferred) return "scripts now wait until the page is loaded (defer)"
        }
        val m = Regex("Refused to execute script from '([^']+)'").find(log) ?: return null
        val url = m.groupValues[1]
        val good = if (url.contains("three", true)) "https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js" else null
        var changed = false
        for (f in RunnerStore.files(p)) {
            if (!(f.endsWith(".html") || f.endsWith(".htm"))) continue
            val tx = RunnerStore.read(p, f)
            if (!tx.contains(url)) continue
            val out = if (good != null && url != good) tx.replace(url, good) else tx.replace(Regex("<script[^>]*" + Regex.escape(url) + "[^>]*>\\s*</script>"), "")
            if (out != tx) { RunnerStore.write(p, f, out); changed = true }
        }
        return if (changed) (if (good != null) "replaced a broken script address with one that works" else "removed a script that could not be loaded") else null
    }

    fun tryFix(p: RunnerStore.Proj, log: String): String? {
        if (!RunnerStore.isAndroidProject(p)) return webFix(p, log)
        val done = ArrayList<String>()
        val bad = log.lines().filter { Regex("does not exist|Unresolved reference|cannot find symbol|Could not resolve|package .* not", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        val pkgs = bad.flatMap { l -> Regex("(androidx\\.[a-z0-9]+)").findAll(l).map { it.groupValues[1] }.toList() }.toSet()
        for (pkg in pkgs) DEPS[pkg]?.let { dep -> if (addDep(p, dep)) done.add("library jodi ($dep)") }
        val files = RunnerStore.files(p)
        for (m in Regex("resource (drawable|color|string|dimen)/(\\w+)[^\\n]*not found", RegexOption.IGNORE_CASE).findAll(log).toList().distinctBy { it.groupValues[1] + it.groupValues[2] }) {
            val kind = m.groupValues[1].lowercase(); val name = m.groupValues[2]
            when (kind) {
                "drawable" -> if (files.none { it.substringAfterLast('/').substringBeforeLast('.') == name && it.contains("drawable") }) {
                    RunnerStore.write(p, "res/drawable/$name.xml", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<shape xmlns:android=\"http://schemas.android.com/apk/res/android\" android:shape=\"rectangle\">\n    <solid android:color=\"#33000000\" />\n    <corners android:radius=\"16dp\" />\n</shape>\n"); done.add("drawable/$name banaya")
                }
                "color" -> { addValue(p, "res/values/colors.xml", "color", "<color name=\"$name\">#20808D</color>"); done.add("color/$name banaya") }
                "string" -> { addValue(p, "res/values/strings.xml", "string", "<string name=\"$name\">${name.replace('_', ' ').replaceFirstChar { it.uppercase() }}</string>"); done.add("string/$name banaya") }
                "dimen" -> { addValue(p, "res/values/dimens.xml", "dimen", "<dimen name=\"$name\">16dp</dimen>"); done.add("dimen/$name banaya") }
            }
        }
        return if (done.isEmpty()) null else done.joinToString(", ")
    }
}

/**
 * The background project builder: the AI writes the files, Jarvis creates them, runs / previews them, reads the errors,
 * asks the AI to fix them (up to a few rounds) and finally hands back working links.
 */
object BuilderAgent {
    const val MAX_FIX = 15

    class Verify(val ok: Boolean, val log: String, val apk: String? = null, val note: String = "")
    class Result(val proj: RunnerStore.Proj, val summary: String, val links: List<Pair<String, String>>, val ok: Boolean, val note: String)

        val KNOWLEDGE = """

=== JARVIS BUILDER MODE ===
Tum ek expert software engineer ho. User ne kuch banane ko kaha hai (website, web app, game, program, Android app, widget, live wallpaper, tool, automation). Jarvis tumhare code ko khud chalayega, error padhega, tumse fix karwayega aur link dega. Isliye POORA, chalne wala, bug-free code do.

SOCHO PEHLE, KHUD FAISLA LO: User se sawal mat poochho. Zaroorat ke hisaab se khud sahi type, design, features aur tareeka chuno. Code se pehle ye do line likho: "PLAN: <kya banaunga, kis type ka project, kaun si files, sabse bada risk aur uska ilaaj>" aur "FAISLE: <jo khud decide kiya (rang, features, approach) aur kyun>". Phir code. Pehle socho ki kya galat ho sakta hai (imports, permissions, resources, naam) aur code mein hi uska ilaaj rakho.

OUTPUT FORMAT (bahut zaroori):
- Har file alag fenced block mein, fence ke baad language aur file ka naam: ```html index.html, ```css style.css, ```js script.js, ```python main.py, ```kotlin MainActivity.kt, ```xml AndroidManifest.xml, ```xml res/layout/activity_main.xml
- Blocks ke baahar sirf aakhri line: SUMMARY: ek-do line Hinglish mein kya banaya aur kaise use karein.
- Koi adhoora code, "baaki yahan likho" ya placeholder mat do. Update mein jo file badli ho wo poori do.

KAISE BANAYEN:
1) WEBSITE / WEB APP / GAME: index.html (zaroorat par style.css, script.js). Mobile-friendly (viewport meta), touch support, sundar modern design, koi build tool nahi. Library tabhi lo jab sach mein zaroori ho: calculator, clock, form, todo jaise chhote tools mein koi library mat lo, 3D / metallic / glass / neon look CSS (gradient, box-shadow, transform, backdrop-filter) se banao. Zaroorat ho to sirf pakke https CDN address do. Data save karna ho to localStorage. Asli 3D scene ke liye three.js: sirf https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js (ye address chalta hai, naye version ke guess wale address mat likho). Offline chalne layak rakho jahan ho sake.
2) PROGRAM (Python, C, C++, Java, Go, Rust, JS...): ek hi file mein poora program, main.py/Main.java (class Main)/main.cpp. Input chahiye to stdin se padho. Sample data khud daalo taaki bina input ke bhi output dikhe.
3) ANDROID APP: sirf ye files do: AndroidManifest.xml, Kotlin/Java sources (package app.jarvis.<naam>), res/ files (layout, values). Gradle files Jarvis khud banata hai (compileSdk 34, minSdk 26, AndroidX AppCompat + Material + core-ktx, Kotlin, Java 17). Manifest mein package attribute mat likho. Activity ka naam .MainActivity jaisa relative rakho. Icon ka @mipmap/ic_launcher use kar sakte ho (Jarvis default icon deta hai). Extra library chahiye to poori app/build.gradle do. Sirf standard Android API use karo (aur AndroidX/Material).
4) HOME-SCREEN WIDGET: AppWidgetProvider (receiver, intent-filter APPWIDGET_UPDATE, meta-data android.appwidget.provider -> res/xml/widget_info.xml), RemoteViews layout (sirf supported views: TextView, ImageView, Button, LinearLayout, FrameLayout, ProgressBar, Chronometer), updatePeriodMillis kam se kam 30 minute; jaldi update ke liye AlarmManager/WorkManager ya clock/batterry jaise broadcasts. Click ke liye PendingIntent (FLAG_IMMUTABLE).
5) LOCK SCREEN: Android 12+ par third-party widgets lock screen par nahi lagte (sirf kuch naye Android 16 devices par). Possible: (a) Live wallpaper (WallpaperService + Engine, Canvas ya OpenGL/GLSurfaceView) jo lock aur home dono par chal sakta hai; (b) Activity jo lock screen ke upar dikhe: setShowWhenLocked(true) + setTurnScreenOn(true) (alarm/clock/flashlight jaise full-screen apps), notification mein VISIBILITY_PUBLIC/fullScreenIntent; (c) Always-on clock jaise screen-saver (DreamService). Asli secure lock ko replace ya bypass karna possible nahi hai; user ko ye saaf batao.
6) LIVE WALLPAPER / 3D THEME: WallpaperService + GLSurfaceView-style renderer (OpenGL ES 2.0, shaders), ya Canvas animation; sensor se parallax (SensorManager). 3D theme ke liye pehle web version (WebGL) bhi de sakte ho. Manifest mein service ke saath BIND_WALLPAPER permission aur res/xml/wallpaper.xml.
7) DEVICE APPS: battery (BatteryManager / ACTION_BATTERY_CHANGED), sensors (SensorManager), storage (StatFs), network (ConnectivityManager), flashlight (CameraManager.setTorchMode), vibration, brightness (Settings.System, WRITE_SETTINGS), TTS, camera/mic (runtime permission), notifications (POST_NOTIFICATIONS, channel). Background kaam ke liye foreground service (notification + foregroundServiceType) ya WorkManager; exact alarm ke liye SCHEDULE_EXACT_ALARM.
8) AUTOMATION APPS: trigger (time: AlarmManager/WorkManager, event: BroadcastReceiver jaise boot/charging/wifi/screen-on, location: geofence) -> condition -> action (Intent se app/setting kholna, notification, TTS, flashlight, SMS/call permission ke saath, AccessibilityService se tap/scroll). Rule list SharedPreferences/JSON mein save karo. Android ki pabandiyan (background limits, Accessibility policy) user ko saaf batao.
9) Permissions sirf wahi manifest mein jo sach mein chahiye. Runtime permission ke liye code do. Hindi/Hinglish UI text rakho jab tak user alag na kahe.
10) Android 14/15 notes: foreground service type zaroori, exported attribute har component par, PendingIntent flags, notification permission.
11) SCREEN SIZE (zaroori): Har UI har screen par fit ho. Web: viewport meta, flex/grid, % / rem / vw units, max-width:100%, media queries, touch ke liye bade buttons (kam se kam 44px), koi fixed pixel width nahi. Android: dp/sp, ConstraintLayout ya weights, match_parent, jahan zaroorat ScrollView, rotation par bhi chale. Widget: resizeMode horizontal|vertical, minWidth/minHeight 110dp se shuru, targetCellWidth/Height.
12) WIDGET APP RULE: Jab user widget maange to WEBSITE nahi, Android project banao (AppWidgetProvider). MainActivity (launcher) mein: app khulte hi agar AppWidgetManager.isRequestPinAppWidgetSupported() ho to requestPinAppWidget(ComponentName(this, WidgetProvider::class.java), null, null) call karo (isse system 'widget add karein?' puchhta hai aur home screen par lag jata hai) aur ek bada 'Widget lagao' button bhi do jo wahi dobara kare, saath mein chhota guide text.
13) LIVE WALLPAPER APP RULE: MainActivity mein ek button 'Wallpaper set karo' jo Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, MyWallpaperService::class.java)) chalaye.
14) AUTOMATION APP RULE: Accessibility service ho to MainActivity mein 'Accessibility on karo' button (Settings.ACTION_ACCESSIBILITY_SETTINGS) aur rules ka simple UI do.
16) ZAROORI: ANDROID PROJECT mein hamesha, isi jawab mein (alag se nahi), ek extra file preview.html bhi do; iske bina jawab adhura maana jayega (```html preview.html): ye app/widget ka hubahu dikhne wala web namuna hai (widget ho to widget ke size ka card sample data ke saath, app ho to uski screens). Ye APK mein nahi jati, sirf Jarvis ke Preview ke liye hai.
17) WIDGET / UI DESIGN QUALITY (zaroori): Seedha-saada kaala dabba mat banao. Widget ka background rounded (kam se kam 20dp corner) aur halka translucent/glass jaisa ho (jaise #99000000 ya gradient), wallpaper par achha dikhe. Text bada, saaf, ek line mein (maxLines=1, wrap nahi): TextView/TextClock par android:autoSizeTextType="uniform" aur autoSizeMinTextSize/MaxTextSize do taaki widget ke size ke hisaab se fit ho. Digital clock ho to: bade digits mein HH:MM, seconds chhote aur alag (alag TextClock), neeche din aur tareekh, 12/24 ghante ka format, accent colour. Padding 8-12dp, centre alignment, minWidth/minHeight/minResizeWidth/minResizeHeight aur resizeMode horizontal|vertical rakho, aur widget par tap karne par app khule. Kuch aur widget (weather, battery, notes) mein bhi yehi design-sense rakho: spacing, hierarchy, ek accent colour.
18) CLOCK WIDGET AUR RESIZE (aise hi likho): Clock apne aap tabhi chalti hai jab layout mein TextClock ho (system khud har second update karta hai, koi service ya updatePeriodMillis nahi chahiye). TextView mein time daalkar updatePeriodMillis se clock NAHI chalti (minimum 30 minute). Layout: <TextClock android:format12Hour="hh:mm" android:format24Hour="HH:mm" android:maxLines="1" android:autoSizeTextType="uniform" .../> bade digits ke liye, seconds ke liye alag <TextClock android:format12Hour="ss" android:format24Hour="ss"/>, tareekh ke liye <TextClock android:format12Hour="EEEE, d MMM" android:format24Hour="EEEE, d MMM"/>. Resize ke liye res/xml/widget_info.xml mein ye sab ho: <appwidget-provider xmlns:android="http://schemas.android.com/apk/res/android" android:minWidth="110dp" android:minHeight="40dp" android:minResizeWidth="80dp" android:minResizeHeight="40dp" android:targetCellWidth="2" android:targetCellHeight="1" android:resizeMode="horizontal|vertical" android:updatePeriodMillis="0" android:initialLayout="@layout/widget_clock" android:widgetCategory="home_screen" />. Root layout match_parent rakho (fixed dp width nahi) taaki resize par poora bhare.
19) MOJOODA FILE BADALNE KA FORMAT (bahut zaroori): Jab project mein pehle se maujood file mein badlav karna ho to poori file dobara mat likho. Us file ke naam ke saath ek fenced block do jisme ek ya zyada sections hon:
<<<<<<< SEARCH
(file ka exact mojooda hissa, kam se kam 3 line context, bilkul wahi text)
=======
(uski jagah naya hissa)
>>>>>>> REPLACE
SEARCH ka text file se hubahu milna chahiye (indentation sahit). Nayi file ya bahut chhoti file ke liye poori file do. Kabhi bhi '...', 'baaki code same' ya placeholder mat likho. Brackets/tags hamesha poore band karo.
20) PROFESSIONAL QUALITY (har project mein): Banaya hua app/website/widget aisa lage jaise kisi badi company ne banaya ho. UI: ek consistent colour palette, 8dp spacing grid, saaf typography hierarchy (title / body / caption), Material 3 components, rounded cards, dark theme support, proper padding aur touch targets (kam se kam 48dp). Text: user-facing saari strings professional English mein (jab tak user doosri bhasha na maange), sahi spelling, chhote aur saaf labels, koi slang/emoji nahi. States: har screen mein loading, empty aur error state ho, har button ka disabled/pressed state ho. Code: meaningful naam, chhote functions, null-safety, try/catch ke saath user-friendly error message, hardcoded secrets nahi, accessibility (contentDescription), koi dead code ya TODO nahi. Responsive layout (alag screen size aur rotation par na toote).
21) KAAM KA TARIKA (senior engineer jaisa): (a) Pehle user ki maang ko chhoti checklist mein todo: har feature, UI, data, permissions, edge cases. (b) File structure aur data flow socho. (c) Poora, chalne layak code likho: imports, dependencies, resources, manifest sab sahi aur ek dusre se consistent. (d) Jawab dene se pehle har checklist item ko khud verify karo; jo adhura ya galat mile use abhi theek karo. (e) Fix karte waqt symptom nahi, root cause dhoondo aur sirf zaroori hissa badlo; jo kaam kar raha hai use mat todo. (f) Kabhi sawal ka jawab dene ki jagah chhoti si approximation mat do: poora aur sahi do.
21b) CODING RULEBOOK (har jawab se pehle khud check karo; ye galtiyan build ko fail karti hain):
a) XML: har file well-formed ho; har tag band; attributes double quotes mein; root tag par jo prefix use ho wo declare ho (xmlns:android, xmlns:app="http://schemas.android.com/apk/res-auto", xmlns:tools="http://schemas.android.com/tools"); & ko &amp; likho.
b) Resources: jo bhi @drawable/@color/@string/@dimen/@layout/@mipmap ya R.type.naam use karo, uski file ya value usi jawab mein do; naam chhote akshar + underscore mein.
c) WIDGET LAYOUT: RemoteViews sirf FrameLayout, LinearLayout, RelativeLayout, GridLayout, TextView, TextClock, ImageView, ImageButton, Button, ProgressBar, Chronometer, AnalogClock, ViewFlipper aur list views chalata hai. CardView, ConstraintLayout, plain View, ScrollView, EditText, Material views widget layout mein KABHI mat do (widget 'Can't load widget' dikhata hai). Gol kone, glass, metallic ya 3D look ke liye shape / layer-list / gradient drawable ko background banao.
d) Manifest: har Activity/Service/Receiver declare ho, har ek par android:exported saaf likho, launcher activity par MAIN + LAUNCHER intent-filter, widget receiver par APPWIDGET_UPDATE + meta-data.
e) Kotlin: saare imports likho, package line folder se mile, koi anjaan API ya library mat lo. Maujood libraries: core-ktx, appcompat, material, constraintlayout, cardview, work-runtime-ktx, kotlinx-coroutines-android. Inke bahar kuch chahiye to poori app/build.gradle do. Kotlin 1.9, compileSdk/targetSdk 34; Android 15 ke naye API mat lo. findViewById use karo (view binding band hai). Network ke liye INTERNET permission, main thread par network kabhi nahi (thread ya coroutine), sirf https.
f) Theme: apni theme res/values/themes.xml mein define karo aur manifest mein usi ka naam do; parent Theme.Material3.* ya Theme.AppCompat.* ho.
g) Pehle chhota, poora chalne wala version do; fancy cheezein tabhi jab base pakka ho. Bina zaroorat library ya file mat badhao: kam cheez, kam galti.
h) Bhejne se pehle khud ek baar check karo: har tag band? har resource maujood? imports poore? manifest mein sab declare? widget layout mein sirf allowed views? Tab hi jawab do.
22) SUMMARY FORMAT: Jawab ke ant mein summary ek line mein likho (kya banaya), phir "Decisions made:" ke baad sirf zaroori faisle comma se alag. Kabhi "APK ready" ya "APK built" mat likho: APK tabhi banta hai jab user "build apk" kahe. Project ka naam chhota aur saaf rakho (jaise "Clock Widget"), usme "Preview" ya "Project" jaise shabd mat daalo.
15) Agar user sirf sawal pooche (kaise/kyun/kya) to code mat banao; wo normal jawab ka sawal hai.
"""

    private val STOP = setOf("thume", "tumhe", "tumhein", "tum", "hume", "humein", "naya", "nayi", "naye", "new", "project", "prompt", "dena", "dunga", "denge", "hai", "you", "your", "this", "that", "want", "need", "code", "likho", "likh", "banao", "bana", "do", "de", "ek", "mujhe", "ko", "ka", "ki", "ke", "for", "me", "mein", "a", "an", "the", "create", "make", "build", "please", "plz", "ek", "aur", "jisme", "jismein", "wala", "wali", "chahiye", "karo", "kar", "app", "my", "mera", "meri", "mere", "with", "ke", "saath", "jo", "ho", "hai", "hain", "isme", "isko", "ise")

    fun titleFrom(req: String): String {
        val words = req.replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim().split(Regex("\\s+")).filter { it.length > 2 && it.lowercase() !in STOP }.take(4)
        return words.joinToString(" ").take(30).ifBlank { "Project" }.replaceFirstChar { it.uppercase() }
    }

    fun parseBlocks(reply: String): List<Pair<String, String>> = parseAny(reply, false).filter { RunnerStore.keyOfInfo(it.first) != null || it.first.contains('.') }

    /** Same as parseBlocks, but also returns the block that is still being written (for the live code view). */
    fun parsePartial(reply: String): List<Pair<String, String>> = parseAny(reply, true)

    private fun parseAny(reply: String, partial: Boolean): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(); val buf = StringBuilder(); var inCode = false; var info = ""
        for (line in reply.split("\n")) {
            val tr = line.trim()
            if (tr.startsWith("```")) {
                if (!inCode) { inCode = true; info = tr.removePrefix("```").trim(); buf.setLength(0) }
                else { out.add(info to buf.toString().trimEnd('\n')); inCode = false }
                continue
            }
            if (inCode) buf.append(line).append('\n')
        }
        if (partial && inCode) out.add(info to buf.toString().trimEnd('\n'))
        return out
    }

    /** One line for the progress card: which file is being written right now. */
    fun liveSummary(partial: String): String {
        val b = parsePartial(partial).lastOrNull() ?: return "The AI is writing..."
        val name = Regex("[\\w./\\-]+\\.[A-Za-z0-9]{1,6}").find(b.first)?.value ?: b.first.ifBlank { "code" }
        return "Writing $name (${b.second.lines().size} lines)"
    }

    private fun dump(p: RunnerStore.Proj): String {
        val sb = StringBuilder()
        for (f in RunnerStore.files(p)) {
            val t = RunnerStore.read(p, f)
            if (sb.length + t.length > 60000) { sb.append("\n(baaki files bahut badi hain, chhodi gayi: $f)\n"); continue }
            sb.append("FILE: ").append(f).append("\n```\n").append(t).append("\n```\n")
        }
        return sb.toString()
    }

    /** "What problems came up and what was done": the project's own record, in plain words. */
    fun debugReport(p: RunnerStore.Proj): String {
        val j = RunnerStore.journal(p, 10)
        val tail = RunnerStore.readLog(p).lines().filter { it.isNotBlank() }.takeLast(10)
        val sb = StringBuilder("**Status:** ").append(JobCenter.statusText(p).removePrefix("\u2022 ").trim()).append("\n\n")
        sb.append(if (j.isEmpty()) "No problems have been recorded for this project yet." else "**Problems found and what was done:**\n" + j.joinToString("\n") { "\u2022 " + it })
        if (tail.isNotEmpty()) sb.append("\n\n**Latest activity:**\n").append(tail.joinToString("\n") { "\u2022 " + it.take(160) })
        return sb.toString()
    }

    /** Short description of the project for questions in a project chat. */
    fun context(p: RunnerStore.Proj): String {
        val k = ProjectKind.detect(p)
        return "\n\n=== PROJECT CONTEXT (ye chat is project ki hai) ===\nNaam: ${p.name}\nType: ${k.label}\nStatus: ${JobCenter.statusText(p)}\nLinks: ${RunnerStore.links(p).joinToString("; ") { it.first + " = " + it.second }}\nFiles:\n" +
            dump(p).take(40000) + "\n\nSAMASYA ITIHAS (debug journal):\n" + (RunnerStore.journal(p, 14).joinToString("\n").ifBlank { "(abhi koi samasya record nahi hui)" }) +
            "\n\nAAKHRI ACTIVITY LOG:\n" + RunnerStore.readLog(p).lines().filter { it.isNotBlank() }.takeLast(12).joinToString("\n") +
            "\n\nUser project ke baare mein, ya kisi error/bug ke baare mein puchhe to in files, journal aur log ke hisaab se SAAF jawab do: (1) samasya kya hai, (2) asli wajah (file aur line), (3) kya fix hoga aur kyun, (4) kaise verify karein. Jo pata nahi uska andaza mat lagao; batao ki kaun si file ya log chahiye. User koi doosra code ya error log paste kare to uska debug karo. Agar user puchhe ki koi feature, button ya cheez kyu joda ya aisa kyu kiya / kyu nahi kiya, to ek developer ki tarah kaaran batao: journal ke CHANGE/PLAN/WHY aur code ke hisaab se. Code dobara chalane ki baat mat karo. Agar kaaran record nahi hai to seedha kaho ki record nahi hai aur code dekhkar jo sabse sambhav kaaran lagta hai wo batao. Badlav maange to kaho ki 'badlav bata dijiye, main kar deta hoon' (Builder khud karega)."
    }

    /** Writes preview.html for an Android project (a look-alike web page; it is not part of the APK). */
    private fun previewCore(p: RunnerStore.Proj, cancelled: () -> Boolean): Boolean {
        val prompt = "PROJECT:\n${dump(p)}\n\nIs Android project ka dikhne wala PREVIEW banao: sirf ek file (preview.html) jo HTML+CSS+JS mein is app/widget ka hubahu look dikhaye. Widget ho to widget ke size ka card chhote phone frame mein, sample data ke saath (clock ho to JS se chalti hui). App ho to uski screens, buttons aur basic behaviour chalne layak. Koi library nahi, mobile screen par fit. Sirf ek ```html preview.html block do."
        val reply = AiChatEngine.complete(prompt, KNOWLEDGE, cancelled) { partial -> JobCenter.live(p, partial) }
        val html = parseBlocks(reply).firstOrNull { RunnerStore.keyOfInfo(it.first) == "html" }?.second ?: return false
        RunnerStore.write(p, "preview.html", html); ensureViewport(p); RunnerStore.touch(p)
        return true
    }

    fun makePreview(p: RunnerStore.Proj, status: (String) -> Unit): Boolean {
        JobCenter.start(p, "Generating preview")
        try {
            status("Generating preview...")
            val ok = previewCore(p) { false }
            JobCenter.finish(p, ok, if (ok) "Preview is ready" else "Preview generation failed")
            return ok
        } catch (e: Exception) { JobCenter.finish(p, false, e.message ?: "Preview generation failed"); throw e }
    }

    /** Only when the user asks for it: builds the installable APK (Android projects get the fix loop too). */
    fun apkOnly(act: Activity?, p: RunnerStore.Proj, status: (String) -> Unit, cancelledIn: () -> Boolean): Result {
        val cancelled: () -> Boolean = { cancelledIn() || !p.dir.isDirectory || JobCenter.isCancelled(p.id) }
        if (RunnerStore.isAndroidProject(p)) return finish(act, p, "", true, status, cancelled)
        JobCenter.start(p, "Building APK")
        RunnerStore.setJob(p, "apk", "", "apk", true, true)
        try {
            val link = ApkBuilder.build(p, ApkBuilder.token) { JobCenter.step(p, it); status(it) }
            RunnerStore.addLink(p, "APK (install link)", link); RunnerStore.touch(p)
            JobCenter.finish(p, true, "APK is ready")
            return Result(p, "", listOf("APK (install link)" to link), true, "")
        } catch (e: Exception) { JobCenter.finish(p, false, e.message ?: "APK build failed"); throw e }
    }

    // ---------- safe change engine: validated edits, all-or-nothing updates ----------
    class ApplyReport(val names: List<String>, val failures: List<String>)

    private val PLACEHOLDER = Regex("(?mi)^\\s*(//|#|/\\*|<!--).*\\b(rest of (the )?(code|file)|existing code|same as (before|above)|code unchanged|unchanged code|baaki code|remaining code)\\b|^\\s*(//|#|/\\*|<!--)?\\s*\\.\\.\\.\\s*(\\*/|-->)?\\s*$")

    private fun suspicious(old: String?, code: String): String? {
        if (code.isBlank()) return "the file is empty"
        if (PLACEHOLDER.containsMatchIn(code)) return "the file contains a placeholder such as '...' or 'rest of code' (the complete file is required)"
        if (old != null) { val ol = old.lines().size; val nl = code.lines().size; if (ol > 30 && nl < ol * 0.5) return "the file looks incomplete ($nl lines, previously $ol)" }
        return null
    }

    /** Applies SEARCH/REPLACE sections to a file's text. Returns (new text, null) or (null, reason). */
    fun applyEdits(old: String, edit: String): Pair<String?, String?> {
        val rx = Regex("<<<<<<< SEARCH\\r?\\n([\\s\\S]*?)\\r?\\n?=======\\r?\\n([\\s\\S]*?)\\r?\\n?>>>>>>> REPLACE")
        val parts = rx.findAll(edit).toList()
        if (parts.isEmpty()) return null to "no valid SEARCH/REPLACE section"
        var text = old
        for ((i, m) in parts.withIndex()) {
            val search = m.groupValues[1]; val repl = m.groupValues[2]
            if (search.isBlank()) { if (text.isBlank()) { text = repl; continue } else return null to "section ${i + 1}: SEARCH is empty" }
            val at = text.indexOf(search)
            if (at >= 0) { text = text.substring(0, at) + repl + text.substring(at + search.length); continue }
            val tl = text.split("\n"); val sl = search.split("\n").map { it.trim() }
            var found = -1
            outer@ for (s in 0..(tl.size - sl.size)) { for (j in sl.indices) if (tl[s + j].trim() != sl[j]) continue@outer; found = s; break }
            if (found < 0) return null to "section ${i + 1}: the SEARCH text was not found in the file (\"${search.lines().first().trim().take(60)}\")"
            text = (tl.take(found) + repl.split("\n") + tl.drop(found + sl.size)).joinToString("\n")
        }
        return text to null
    }

    private fun skipStr(s: String, start: Int, kt: Boolean): Int {
        var i = start + 1
        while (i < s.length) {
            val c = s[i]
            if (c == '\\') { i += 2; continue }
            if (c == '"') return i + 1
            if (kt && c == '$' && i + 1 < s.length && s[i + 1] == '{') { i = skipTpl(s, i + 2); continue }
            if (c == '\n' && !kt) return i
            i++
        }
        return i
    }

    private fun skipTpl(s: String, start: Int): Int {
        var depth = 1; var i = start
        while (i < s.length && depth > 0) {
            val c = s[i]
            if (c == '"') { i = skipStr(s, i, true); continue }
            if (c == '{') depth++ else if (c == '}') depth--
            i++
        }
        return i
    }

    /** Unbalanced ( ) { } [ ] in Kotlin / Java source (strings, comments and templates are skipped). */
    private fun balanceError(name: String, src: String): String? {
        val kt = name.endsWith(".kt"); var par = 0; var br = 0; var sq = 0; var i = 0; val n = src.length
        while (i < n) {
            val c = src[i]
            if (c == '/' && i + 1 < n && src[i + 1] == '/') { while (i < n && src[i] != '\n') i++; continue }
            if (c == '/' && i + 1 < n && src[i + 1] == '*') { val e = src.indexOf("*/", i + 2); i = if (e < 0) n else e + 2; continue }
            if (c == '"') {
                if (src.startsWith("\"\"\"", i)) { val e = src.indexOf("\"\"\"", i + 3); i = if (e < 0) n else e + 3; continue }
                i = skipStr(src, i, kt); continue
            }
            if (c == '\'') { i++; if (i < n && src[i] == '\\') i += 2 else i++; while (i < n && src[i] != '\'' && src[i] != '\n') i++; i++; continue }
            when (c) { '(' -> par++; ')' -> par--; '{' -> br++; '}' -> br--; '[' -> sq++; ']' -> sq-- }
            i++
        }
        return if (par != 0 || br != 0 || sq != 0) "$name: unbalanced brackets (round $par, curly $br, square $sq)" else null
    }

    private fun syntaxError(name: String, text: String): String? {
        if (text.isBlank()) return null
        return when {
            name.endsWith(".kt") || name.endsWith(".java") -> balanceError(name, text)
            name.endsWith(".xml") -> try {
                val fac = javax.xml.parsers.DocumentBuilderFactory.newInstance(); fac.isNamespaceAware = true; val b = fac.newDocumentBuilder(); b.setErrorHandler(null)
                b.parse(java.io.ByteArrayInputStream(text.toByteArray())); null
            } catch (e: org.xml.sax.SAXParseException) { "$name: invalid XML at line ${e.lineNumber}: ${e.message}" } catch (_: Exception) { null }
            name.endsWith(".json") -> try { if (text.trimStart().startsWith("[")) org.json.JSONArray(text) else org.json.JSONObject(text); null } catch (e: Exception) { "$name: invalid JSON: ${e.message}" }
            else -> null
        }
    }

    /** Syntax problems anywhere in the project (found in seconds, before any build). */
    fun staticSyntax(p: RunnerStore.Proj): String {
        val wl = try { XmlFix.widgetLayouts(p) } catch (_: Exception) { emptySet() }
        val problems = RunnerStore.files(p).mapNotNull { n ->
            var text = RunnerStore.read(p, n)
            if (n.endsWith(".xml")) {
                val fixed = XmlFix.repair(if (XmlFix.isWidgetLayout(n, wl)) XmlFix.repairWidgetLayout(text) else text)
                if (fixed != text) { try { RunnerStore.write(p, n, fixed) } catch (_: Exception) { }; text = fixed }
            }
            syntaxError(n, text)
        }.take(8)
        val res = try { XmlFix.missingResources(p) } catch (_: Exception) { "" }
        val wlp = try { XmlFix.widgetLayoutProblems(p) } catch (_: Exception) { "" }
        return (problems + (if (res.isBlank()) emptyList() else res.lines()) + (if (wlp.isBlank()) emptyList() else wlp.lines())).joinToString("\n")
    }

    /** Writes the AI's blocks: edits are applied to the current file, full files are checked first. Nothing broken is written. */
    fun applyBlocks(p: RunnerStore.Proj, blocks: List<Pair<String, String>>): ApplyReport {
        val hasHtml = blocks.any { RunnerStore.keyOfInfo(it.first) == "html" }
        val staged = LinkedHashMap<String, String>(); val fails = ArrayList<String>()
        for ((info, code) in blocks) {
            if (RunnerStore.keyOfInfo(info) == null) continue
            val raw = RunnerStore.nameOf(info, code, hasHtml) ?: continue
            val name = RunnerStore.resolveExisting(p, raw)
            val old = staged[name] ?: (if (name in RunnerStore.files(p)) RunnerStore.read(p, name) else null)
            if (code.contains("<<<<<<< SEARCH")) {
                if (old == null) { fails.add("$name: the file to edit does not exist"); continue }
                val (nt, err) = applyEdits(old, code)
                if (nt == null) { fails.add("$name: $err"); continue }
                staged[name] = nt
            } else {
                val why = suspicious(old, code)
                if (why != null) { fails.add("$name: $why"); continue }
                staged[name] = code
            }
        }
        val ok = LinkedHashMap<String, String>()
        for ((n, t0) in staged) { val t = if (n.endsWith(".xml")) XmlFix.repair(t0) else t0; val e = syntaxError(n, t); if (e != null) fails.add(e) else ok[n] = t }
        for ((n, t) in ok) RunnerStore.write(p, n, t)
        if (ok.isNotEmpty()) RunnerStore.touch(p)
        return ApplyReport(ok.keys.toList(), fails)
    }

    private fun dumpOnly(p: RunnerStore.Proj, names: List<String>): String {
        val sb = StringBuilder()
        for (n in names.distinct()) {
            val f = RunnerStore.resolveExisting(p, n)
            if (f in RunnerStore.files(p)) sb.append("FILE: ").append(f).append("\n```\n").append(RunnerStore.read(p, f)).append("\n```\n")
        }
        return sb.toString()
    }

    /** Applies a reply; anything that could not be applied safely gets one more round (complete files). Updates are all-or-nothing. */
    private fun applyWithRetry(p: RunnerStore.Proj, blocks: List<Pair<String, String>>, request: String, isUpdate: Boolean, st: (String) -> Unit, cancelled: () -> Boolean): List<String> {
        val rep = applyBlocks(p, blocks)
        val names = ArrayList(rep.names)
        if (rep.failures.isEmpty()) return names
        st("Second pass for ${rep.failures.size} change(s) that could not be applied safely...")
        val prompt = "Neeche ke badlav lag nahi paye ya galat the:\n" + rep.failures.joinToString("\n") + "\n\nUser ki maang: $request\n\nIn files ki mojooda content:\n" +
            dumpOnly(p, rep.failures.map { it.substringBefore(':').trim() }) + "\nIn files ko POORA (full file, SEARCH/REPLACE nahi) dobara do: poora valid code, koi placeholder ya '...' nahi, brackets barabar."
        val reply2 = AiChatEngine.complete(prompt, KNOWLEDGE, cancelled) { partial -> JobCenter.live(p, partial) }
        val rep2 = applyBlocks(p, parseBlocks(reply2))
        names.addAll(rep2.names)
        if (rep2.failures.isNotEmpty() && isUpdate) {
            RunnerStore.restoreLast(p)
            throw Exception("The update could not be applied safely, so the project was left unchanged. Reason: " + rep2.failures.first())
        }
        return names
    }

    private fun cancelledCheck(c: () -> Boolean) { if (c()) throw Exception("Cancelled.") }

    /** New project from a request, or an update of an existing one. Runs in the background and keeps going if the user leaves the screen. */
    fun build(act: Activity?, request: String, existing: RunnerStore.Proj?, status: (String) -> Unit, live: ((String) -> Unit)?, cancelledIn: () -> Boolean): Result {
        val p = existing ?: RunnerStore.create(titleFrom(request))
        val cancelled: () -> Boolean = { cancelledIn() || !p.dir.isDirectory || JobCenter.isCancelled(p.id) }
        val isNew = existing == null || RunnerStore.files(p).isEmpty()
        JobCenter.start(p, if (isNew) "Naya project: " + request.take(70) else "Badlav: " + request.take(70))
        RunnerStore.setJob(p, "build", request, "gen", !isNew, false)
        val st: (String) -> Unit = { s -> JobCenter.step(p, s); status(s) }
        var changed = false
        try {
            st(if (isNew) "Planning and writing code..." else "Analyzing the project and applying changes...")
            val hasRef = AiChatEngine.attachTL.get() != null
            val refNote = if (hasRef) "\nUser ne reference image/files saath diye hain: unko dhyan se dekho aur unke design, rang, layout aur behaviour ke hisaab se banao." else ""
            val prompt = if (isNew) "Naya project banao. User ki maang: $request$refNote"
            else "Ye mojooda project hai (naam: ${p.name}):\n${dump(p)}\n\nUser ka badlav / upgrade: $request$refNote\nSirf badli ya nayi files do (har file poori). Agar ye Android project hai to preview.html bhi badli hui shakl ke hisaab se do."
            val reply = AiChatEngine.complete(prompt, KNOWLEDGE, cancelled) { partial -> JobCenter.live(p, partial); live?.invoke(partial) }
            cancelledCheck(cancelled)
            st("Coding model: " + AiChatEngine.lastModel)
            val blocks = parseBlocks(reply)
            if (blocks.isEmpty()) throw Exception("The AI did not return any code. Please try again or make the request more specific.")
            val planTxt = Regex("PLAN:\\s*(.+)").find(reply)?.groupValues?.get(1)?.trim().orEmpty()
            if (planTxt.isNotBlank()) st("Plan: " + planTxt.take(160))
            val decisions = Regex("FAISLE:\\s*(.+)").find(reply)?.groupValues?.get(1)?.trim().orEmpty()
            val summary0 = Regex("SUMMARY:\\s*(.+)").find(reply)?.groupValues?.get(1)?.trim().orEmpty()
            val summary = if (decisions.isNotBlank()) summary0 + "\n\nDecisions made: " + decisions else summary0
            if (!isNew) { RunnerStore.markChange(p, request); RunnerStore.snapshot(p); changed = true } else if (!RunnerStore.nameLocked(p)) { p.name = RunnerStore.niceName(blocks, p.name) }
            val written = applyWithRetry(p, blocks, request, !isNew, st, cancelled)
            if (written.isEmpty()) throw Exception("No file could be written safely. Please try again.")
            RunnerStore.touch(p, request)
            RunnerStore.setJob(p, "build", request, "verify", !isNew, false)
            st("Files saved (" + written.size + "): " + written.joinToString(", ").take(220))
            RunnerStore.journalAdd(p, "CHANGE: " + request.take(160) + " | PLAN: " + planTxt.take(200) + " | WHY: " + decisions.take(300) + " | FILES: " + written.joinToString(", ").take(120))
            if (RunnerStore.isAndroidProject(p) && (!RunnerStore.files(p).any { it.equals("preview.html", true) } || blocks.none { it.first.contains("preview", true) })) {
                st("Generating preview...")
                var pv = false
                for (attempt in 1..2) {
                    if (pv || cancelled()) break
                    pv = try { previewCore(p, cancelled) } catch (_: Exception) { false }
                    if (!pv && attempt == 1) st("The preview did not work the first time, trying again...")
                }
                if (!pv) st("The preview could not be made yet. It will be generated when you open the Preview tab.")
            }
            try { dupCheck(p, st, cancelled) } catch (_: Exception) { }
            for (rr in 1..2) {
                reviewApplied = false
                try { selfReview(p, request, st, cancelled) } catch (_: Exception) { }
                if (!reviewApplied || cancelled()) break
                try { guard(p, st, cancelled) } catch (_: Exception) { }
                st("Review fixes were applied; reviewing once more ($rr/2)...")
            }
            val res = finish(act, p, summary, false, st, cancelled)
            if (!res.ok && changed && p.dir.isDirectory) {
                val back = try { RunnerStore.undoChange(p) } catch (_: Exception) { false }
                if (back) {
                    RunnerStore.setStatus(p, "failed", "Change failed; the previous version was restored")
                    RunnerStore.log(p, "Restored the previous version after a failed change")
                    return Result(res.proj, res.summary, res.links, false, res.note + "\n\nThis change did not work, so the project is back exactly as it was before. Nothing is broken. Try the request again, or describe it differently.")
                }
            }
            return res
        } catch (e: Exception) {
            JobCenter.finish(p, false, e.message ?: "Build failed")
            if (existing == null && RunnerStore.files(p).isEmpty()) RunnerStore.deleteProject(p)
            else if (changed && p.dir.isDirectory) { try { if (RunnerStore.undoChange(p)) RunnerStore.log(p, "Restored the previous version after a failed change") } catch (_: Exception) { } }
            throw e
        }
    }

    /** Fast, model-free check of an Android project: every R.id / R.layout / R.drawable / R.string / R.color used in Kotlin must exist, and every manifest component must have a class. Returns plain-language problems. */
    private fun preflight(p: RunnerStore.Proj): List<String> {
        if (!RunnerStore.isAndroidProject(p)) return emptyList()
        val files = RunnerStore.files(p)
        val have = HashSet<String>()
        val classes = HashSet<String>()
        val classRx = Regex("(?m)^\\s*(?:(?:data|sealed|enum|abstract|open|private|internal|inner)\\s+)*(?:class|object|interface)\\s+(\\w+)")
        for (f in files) {
            val low = f.lowercase()
            val base = f.substringAfterLast('/').substringBeforeLast('.')
            if (low.endsWith(".kt") || low.endsWith(".java")) { for (m in classRx.findAll(RunnerStore.read(p, f))) classes.add(m.groupValues[1]); classes.add(base); continue }
            if (!low.endsWith(".xml") && !low.endsWith(".png") && !low.endsWith(".webp") && !low.endsWith(".jpg")) continue
            if (low.contains("/res/layout")) have.add("layout:$base")
            if (low.contains("/res/drawable")) have.add("drawable:$base")
            if (low.contains("/res/mipmap")) have.add("mipmap:$base")
            if (low.contains("/res/menu")) have.add("menu:$base")
            if (low.contains("/res/xml")) have.add("xml:$base")
            if (low.contains("/res/anim")) have.add("anim:$base")
            if (low.contains("/res/color")) have.add("color:$base")
            if (!low.endsWith(".xml")) continue
            val t = RunnerStore.read(p, f)
            for (m in Regex("@\\+id/(\\w+)").findAll(t)) have.add("id:" + m.groupValues[1])
            if (low.contains("/res/values")) {
                for (m in Regex("<(string|color|dimen|style|integer|bool|array|string-array|plurals)\\s+name=\"([\\w.]+)\"").findAll(t)) {
                    val k = when (m.groupValues[1]) { "string-array", "array" -> "array"; else -> m.groupValues[1] }
                    have.add(k + ":" + m.groupValues[2].replace('.', '_'))
                }
                for (m in Regex("<item\\s+[^>]*name=\"(\\w+)\"[^>]*type=\"id\"").findAll(t)) have.add("id:" + m.groupValues[1])
            }
        }
        val out = ArrayList<String>()
        val rx = Regex("(?<![\\w.])R\\.(id|layout|drawable|string|color|dimen|menu|mipmap|anim|xml|style|array|integer|bool)\\.(\\w+)")
        for (f in files) {
            if (!f.endsWith(".kt") && !f.endsWith(".java")) continue
            val seen = HashSet<String>()
            for (m in rx.findAll(RunnerStore.read(p, f))) {
                val kind = m.groupValues[1]; val name = m.groupValues[2]
                val key = "$kind:$name"
                if (key in have || !seen.add(key)) continue
                if (kind == "style" && ("style:" + name.replace('_', '.')) in have) continue
                out.add(f.substringAfterLast('/') + ": R.$kind.$name is used but not defined" + (if (kind == "id") " in any layout" else ""))
            }
        }
        for (f in files) {
            if (!f.endsWith("AndroidManifest.xml")) continue
            for (m in Regex("<(?:activity|service|receiver|provider)[^>]*android:name=\"\\.([\\w.]+)\"").findAll(RunnerStore.read(p, f))) {
                val c = m.groupValues[1].substringAfterLast('.')
                if (c !in classes) out.add("AndroidManifest.xml: component .$c has no class")
            }
        }
        return out.take(40)
    }

    /** Fixes what preflight() found, using only the files involved. True when something was changed. */
    private fun preflightFix(p: RunnerStore.Proj, issues: List<String>, st: (String) -> Unit, cancelled: () -> Boolean): Boolean {
        if (cancelled()) return false
        val files = RunnerStore.files(p)
        val named = issues.mapNotNull { it.substringBefore(':').takeIf { n -> n.contains('.') } }.toSet()
        val pick = LinkedHashSet<String>()
        for (f in files) if (named.any { f.endsWith("/$it") || f == it }) pick.add(f)
        for (f in files) if (f.contains("/res/layout") || f.endsWith("strings.xml") || f.endsWith("AndroidManifest.xml")) pick.add(f)
        val body = StringBuilder(); var used = 0
        for (f in pick) { val t = RunnerStore.read(p, f); if (used + t.length > 40000) continue; used += t.length; body.append("FILE: ").append(f).append("\n```\n").append(t).append("\n```\n") }
        val prompt = "Android project mein ye galtiyan pakdi gayi hain (build fail karengi):\n" + issues.joinToString("\n") { "- $it" } + "\n\n" + body +
            "\nHar galti theek karo: jo id/layout/drawable/string/color use hua hai par bana nahi, use sahi file mein banao (id ke liye sahi layout mein view jodo), ya code ko maujooda cheez se jodo. Component ke liye class banao ya manifest se hatao. Baaki code mat badlo. Sirf badli hui files do (SEARCH/REPLACE ya poori file). Agar koi file bilkul bekaar ya duplicate ho, alag line: DELETE: <path>."
        val reply = try { AiChatEngine.complete(prompt, KNOWLEDGE, cancelled) { partial -> JobCenter.live(p, partial) } } catch (_: Exception) { return false }
        val blocks = parseBlocks(reply)
        val dels = deletesFrom(p, reply, st)
        if (blocks.isEmpty() && dels.isEmpty()) return false
        val rep = applyBlocks(p, blocks)
        if (rep.names.isEmpty() && dels.isEmpty()) return false
        st("Pre-build fixes applied in: " + rep.names.joinToString(", ").take(150))
        RunnerStore.journalAdd(p, "Problem (caught before build): " + issues.first().take(120) + " | Fixed in: " + rep.names.joinToString(", "))
        return true
    }

    /** Checks and repairs the project BEFORE any build is spent: duplicates, missing resources, missing classes. Up to 3 rounds. */
    private fun guard(p: RunnerStore.Proj, st: (String) -> Unit, cancelled: () -> Boolean) {
        for (round in 1..3) {
            if (cancelled()) return
            val issues = try { preflight(p) } catch (_: Exception) { emptyList() }
            if (issues.isEmpty()) { if (round > 1) st("Pre-build check: all references are in place."); return }
            st("Pre-build check found " + issues.size + " problem(s): " + issues.first().take(110) + " ($round/3)")
            if (!preflightFix(p, issues, st, cancelled)) return
        }
    }

    /** Files the agent asked to delete (line "DELETE: path"): only exact duplicates / empty leftovers are removed, then checked; others wait for the user's OK. */
    private fun deletesFrom(p: RunnerStore.Proj, reply: String, st: (String) -> Unit): List<String> {
        val gone = try { SafeDelete.runAuto(p, reply) } catch (_: Exception) { emptyList() }
        if (gone.isNotEmpty()) { st("Removed duplicate file(s) and checked the project: " + gone.joinToString(", ").take(150)); RunnerStore.journalAdd(p, "Removed duplicate file(s): " + gone.joinToString(", ")) }
        val wait = try { SafeDelete.proposed(p) } catch (_: Exception) { emptyList() }
        if (wait.isNotEmpty()) st("Not deleted without your OK: " + wait.joinToString(", ").take(150) + " (reply 'haan' to delete)")
        return gone
    }

    /** Same class/object declared in two files makes Kotlin fail with "Redeclaration". Found without the model, fixed with a short focused request. */
    private fun dupCheck(p: RunnerStore.Proj, st: (String) -> Unit, cancelled: () -> Boolean) {
        if (cancelled()) return
        val kt = RunnerStore.files(p).filter { it.endsWith(".kt") }
        if (kt.size < 2) return
        val rx = Regex("(?m)^(?:(?:data|sealed|enum|abstract|open|private|internal)\\s+)*(?:class|object|interface)\\s+(\\w+)")
        val where = HashMap<String, MutableList<String>>()
        for (f in kt) for (m in rx.findAll(RunnerStore.read(p, f))) where.getOrPut(m.groupValues[1]) { ArrayList() }.add(f)
        val dup = where.filter { it.value.toSet().size > 1 || it.value.size > 1 }
        if (dup.isEmpty()) return
        val files = dup.values.flatten().toSet()
        val info = dup.entries.joinToString("; ") { it.key + " -> " + it.value.toSet().joinToString(", ") }
        st("Duplicate declarations found: " + info.take(160))
        val body = StringBuilder()
        for (f in files) body.append("FILE: ").append(f).append("\n```\n").append(RunnerStore.read(p, f).take(12000)).append("\n```\n")
        val prompt = "Kotlin build mein 'Redeclaration' error aayega: ye naam ek se zyada files mein bane hain: " + info + ".\n\n" + body +
            "\n\nHar naam sirf EK file mein rakho (jo file use asli maanti ho). Baaki file se duplicate hata do; agar poori file duplicate hai to blocks ke baahar alag line likho: DELETE: <file ka path>. Baaki code mat badlo. Sirf badli hui files do (SEARCH/REPLACE ya poori file)."
        val reply = try { AiChatEngine.complete(prompt, KNOWLEDGE, cancelled) { partial -> JobCenter.live(p, partial) } } catch (_: Exception) { return }
        val blocks = parseBlocks(reply)
        val dels = deletesFrom(p, reply, st)
        if (blocks.isEmpty() && dels.isEmpty()) { RunnerStore.journalAdd(p, "Duplicate declarations (not fixed): " + info.take(180)); return }
        val rep = applyBlocks(p, blocks)
        if (rep.names.isNotEmpty() || dels.isNotEmpty()) {
            st("Duplicates fixed in: " + (rep.names + dels.map { "$it (deleted)" }).joinToString(", ").take(150))
            RunnerStore.journalAdd(p, "Problem: same class in two files (" + info.take(150) + ") | Fixed in: " + (rep.names + dels.map { "$it (deleted)" }).joinToString(", "))
        }
    }

    /** The agent reads its own work once, like a strict code reviewer: missing features, logic bugs, broken references, layouts that can be cut. Anything found is fixed before the project is called ready. */
    @Volatile private var reviewApplied = false

    private fun selfReview(p: RunnerStore.Proj, request: String, st: (String) -> Unit, cancelled: () -> Boolean) {
        if (cancelled() || RunnerStore.files(p).isEmpty()) return
        if (JobCenter.elapsedMs(p.id) > 6 * 60_000L) { st("Skipping the self-review: this build already took long."); return }
        st("Reviewing my own code for bugs and missing features...")
        val prompt = "Tum strict code reviewer ho. User ki maang: " + request + "\n\nProject:\n" + dump(p).take(45000) +
            "\n\nIs code ko dhyan se padho aur dhundho: (1) maang ka koi hissa ya feature chhoota hua, (2) logic bug (jaise calculator mein zero se divide, 0.1+0.2, = dabane ke baad naya number, negative numbers), (3) HTML id/class aur JS ka mismatch, toote hue imports / resources / manifest links, (4) layout jo chhoti screen par kat sakta hai, (5) button jo kuch nahi karta. " +
            "Agar sab theek hai to sirf ek line likho: REVIEW: OK. Warna pehle ek line: REVIEW: <jo mila, 1-3 line mein>, phir sirf zaroori badli files (SEARCH/REPLACE ya poori file). Nayi cheezein ya style mat badlo, sirf galtiyan theek karo."
        AiChatEngine.avoidTL.set(AiChatEngine.lastModel)
        val reply = try { AiChatEngine.complete(prompt, KNOWLEDGE, cancelled) { partial -> JobCenter.live(p, partial) } } catch (_: Exception) { st("The review could not be completed; continuing with the checks."); return } finally { AiChatEngine.avoidTL.remove() }
        st("Reviewed by: " + AiChatEngine.lastModel)
        val verdict = Regex("REVIEW:\\s*(.+)").find(reply)?.groupValues?.get(1)?.trim().orEmpty()
        if (verdict.isBlank() || verdict.startsWith("OK", true)) { st("Review: no problems found."); return }
        val blocks = parseBlocks(reply)
        st("Review found: " + verdict.take(150))
        if (blocks.isEmpty()) { RunnerStore.journalAdd(p, "Review found (not fixed): " + verdict.take(180)); return }
        val rep = applyBlocks(p, blocks)
        if (rep.names.isNotEmpty()) {
            reviewApplied = true
            st("Review fixes applied in: " + rep.names.joinToString(", ").take(150))
            RunnerStore.journalAdd(p, "Problem (found in review): " + verdict.take(170) + " | Fixed in: " + rep.names.joinToString(", "))
        } else RunnerStore.journalAdd(p, "Review found (could not apply): " + verdict.take(180))
    }

    private fun ensureViewport(p: RunnerStore.Proj) {
        for (f in RunnerStore.files(p)) if (f.endsWith(".html", true) || f.endsWith(".htm", true)) {
            val t = RunnerStore.read(p, f)
            if (t.isBlank() || Regex("<meta[^>]+name=[\"']viewport", RegexOption.IGNORE_CASE).containsMatchIn(t)) continue
            val tag = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
            val m = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(t)
            RunnerStore.write(p, f, if (m != null) t.substring(0, m.range.last + 1) + "\n" + tag + t.substring(m.range.last + 1) else tag + "\n" + t)
        }
    }

    /** Runs the checks and the fix loop for a project (also used by the runner screen). */
    fun finish(act: Activity?, p: RunnerStore.Proj, summary: String, withApk: Boolean, status: (String) -> Unit, cancelledIn: () -> Boolean): Result {
        val cancelled: () -> Boolean = { cancelledIn() || !p.dir.isDirectory || JobCenter.isCancelled(p.id) }
        if (!JobCenter.isRunning(p.id)) JobCenter.start(p, "Checking and building")
        val old = RunnerStore.job(p)
        RunnerStore.setJob(p, old?.optString("kind")?.ifBlank { "build" } ?: "build", old?.optString("req") ?: RunnerStore.meta(p).optString("desc"), "verify", true, withApk)
        staticRounds[p.id] = 0
        val st: (String) -> Unit = { s -> JobCenter.step(p, s); status(s) }
        try { ensureViewport(p) } catch (_: Exception) { }
        try { dupCheck(p, st, cancelled) } catch (_: Exception) { }
        try { guard(p, st, cancelled) } catch (_: Exception) { }
        var v = verify(act, p, withApk, st, cancelled)
        var fix = 0
        var snapped = false
        val history = ArrayList<String>()
        var netTries = 0
        var noFix = 0
        val fixStart = System.currentTimeMillis()
        while (!v.ok && fix < MAX_FIX && !cancelled() && System.currentTimeMillis() - fixStart < 15 * 60_000L) {
            if (v.log.startsWith("NETWORK:") && netTries < 6) {
                netTries++
                st("The Maven server rate-limited the build (429). This is not a code error. Retrying in 60 seconds ($netTries/6)...")
                try { for (w in 1..60) { if (cancelled()) break; Thread.sleep(1000) } } catch (_: Exception) { }
                if (cancelled()) break
                v = verify(act, p, withApk, st, cancelled); continue
            }
            fix++
            if (!snapped) { RunnerStore.snapshot(p); snapped = true }
            val quick = try { QuickFix.tryFix(p, v.log) } catch (_: Exception) { null }
            if (quick != null) {
                st("Instant fix applied: $quick ($fix/$MAX_FIX)"); history.add("QuickFix: $quick")
                RunnerStore.journalAdd(p, "Problem: " + signature(v.log).take(150) + " | Fixed automatically: " + quick)
            } else {
                st("Problem found: " + (v.log.lines().firstOrNull { it.contains("error", true) || it.startsWith("e: ") || it.contains("Exception") }?.trim() ?: v.log.lines().firstOrNull { it.isNotBlank() }.orEmpty()).take(170))
                st("Error detected. Diagnosing ($fix/$MAX_FIX)...")
                val done = fixWithHistory(p, v.log, history, cancelled)
                if (done == null) { noFix++; if (noFix >= 3) break; fix--; try { Thread.sleep(2500) } catch (_: Exception) { }; continue }
                noFix = 0
                history.add(done)
            }
            try { ensureViewport(p) } catch (_: Exception) { }
            v = verify(act, p, withApk, st, cancelled)
        }
        var replan = 0
        while (!v.ok && replan < 3 && !cancelled() && !v.log.startsWith("NETWORK:") && System.currentTimeMillis() - fixStart < 25 * 60_000L) {
            replan++
            st("Normal fixes did not work. Taking a different approach ($replan/3)...")
            history.add("REPLAN $replan: pichhle tareeke kaam nahi aaye. Bilkul alag tareeka apnao; duplicate ya toote hue hisse hatao aur zaroorat ho to poori file dobara likho.")
            val done = fixWithHistory(p, v.log, history, cancelled) ?: break
            history.add(done)
            try { ensureViewport(p) } catch (_: Exception) { }
            v = verify(act, p, withApk, st, cancelled)
        }
        var restoredNote = ""
        if (!v.ok && withApk && snapped && p.dir.isDirectory && !cancelled() && RunnerStore.restoreLast(p)) {
            restoredNote = "\nThe failed fix attempts were removed: the project is back to the version it had before them."
            RunnerStore.journalAdd(p, "APK build still failing; automatic fix attempts were rolled back")
        }
        if (!p.dir.isDirectory) { JobCenter.finish(p, false, "Cancelled."); return Result(p, summary, emptyList(), false, "The project was deleted") }
        val links = ArrayList<Pair<String, String>>()
        try {
            if (RunnerStore.webEntry(p) != null && !RunnerStore.isAndroidProject(p)) {
                val (local, lan) = ServerManager.urls(p)
                links.add("Website (this device)" to local); if (lan != null) links.add("Website (same Wi-Fi)" to lan)
            }
        } catch (_: Exception) { }
        v.apk?.let { links.add("APK (install link)" to it) }
        for ((l, u) in links) RunnerStore.addLink(p, l, u)
        RunnerStore.touch(p)
        val fixedNote = if (v.ok && history.isNotEmpty()) "Problems found and fixed automatically (${history.size}):\n" + history.mapIndexed { i, h -> "${i + 1}. " + h.take(240) }.joinToString("\n") else ""
        val note = if (v.ok) (listOf(v.note, fixedNote).filter { it.isNotBlank() }.joinToString("\n")) else "Still failing after $fix automatic fix attempts (say \"fix it\" and I will continue): " + v.log.lines().take(4).joinToString(" | ").take(300) + (if (history.isNotEmpty()) "\nAlready tried: " + history.joinToString(" || ") { it.take(120) } else "") + restoredNote
        if (!v.ok) RunnerStore.journalAdd(p, "Still failing: " + (v.log.lines().firstOrNull { it.isNotBlank() } ?: "").take(180))
        JobCenter.finish(p, v.ok, if (v.ok) (summary.ifBlank { "Ready" }) else note)
        return Result(p, summary, links, v.ok, note)
    }

    private fun signature(log: String): String =
        (log.lines().firstOrNull { it.contains("error", true) || it.startsWith("e: ") || it.contains("Exception") } ?: log.take(100)).replace(Regex("\\d+"), "#").trim().takeLast(110)

    /** The files named in the error (with line numbers) plus the key project files, so the AI sees exactly what matters. */
    private fun focusedDump(p: RunnerStore.Proj, log: String): String {
        val all = RunnerStore.files(p)
        val named = Regex("([\\w./-]+\\.(?:kt|java|xml|gradle|js|html|css|py|cpp|c|rs|go|php|ts))").findAll(log).map { it.groupValues[1].substringAfterLast('/') }.toSet()
        val focus = LinkedHashSet<String>()
        for (f in all) if (named.any { n -> f.endsWith(n) }) focus.add(f)
        if (RunnerStore.isAndroidProject(p)) all.filter { it.endsWith("AndroidManifest.xml") || it.endsWith("build.gradle") }.forEach { focus.add(it) }
        if (focus.isEmpty()) all.take(6).forEach { focus.add(it) }
        val sb = StringBuilder()
        sb.append("MUKHYA FILES (line numbers sirf padhne ke liye hain, files mein mat likhna):\n")
        for (f in focus) {
            val body = RunnerStore.read(p, f).lines().take(500).mapIndexed { i, l -> "${i + 1}: $l" }.joinToString("\n")
            if (sb.length + body.length > 45000) { sb.append("(file chhodi: $f)\n"); continue }
            sb.append("FILE: ").append(f).append("\n```\n").append(body).append("\n```\n")
        }
        val rest = all.filter { it !in focus }
        if (rest.isNotEmpty()) {
            sb.append("\nBAAKI FILES: ").append(rest.joinToString(", ")).append("\n")
            var budget = 15000
            for (f in rest) { val t = RunnerStore.read(p, f); if (t.length <= budget && t.length < 4000) { budget -= t.length; sb.append("FILE: ").append(f).append("\n```\n").append(t).append("\n```\n") } }
        }
        return sb.toString()
    }

    /** Asks the AI to think first (root cause), then repair. Returns a one-line record of what was tried, or null if nothing usable came back. */
    fun fixWithHistory(p: RunnerStore.Proj, log: String, history: List<String>, cancelled: () -> Boolean): String? {
        val sig = signature(log)
        val tried = if (history.isEmpty()) "" else "\n\nPICHLI KOSHISHEIN (ye kaam nahi aayin, inhe dohrana mat):\n" + history.mapIndexed { i, h -> "${i + 1}. $h" }.joinToString("\n")
        val escalate = if (history.size >= 2) "\n\nDO se zyada koshishein fail ho chuki hain. Ab bilkul alag tareeka apnao: jis file mein error hai use shuru se saaf likho, ya jo hissa baar baar toot raha hai use simple karo (zaroorat ho to hata do) taaki project pakka chale." else ""
        val prompt = "Tum senior debugger ho. Neeche project, error log aur pichli koshishein hain.\n" +
            "Pehle sochkar EXACT is format mein likho:\nPROBLEM: <ek simple Hinglish line: kya toota aur user ko kaise dikha>\nANALYSIS: <asli wajah 1-2 line mein: kaun si file/line aur kyun>\nFIX: <kya badlunga, 1-2 line>\n" +
            "Agar koi poori file duplicate ya bekaar hai (jaise ek class do files mein), blocks ke baahar alag line likho: DELETE: <file ka path> (sirf wahi jo sach mein duplicate ho). Phir sirf badli hui files fenced block mein: chhote badlav ke liye SEARCH/REPLACE edit format (niyam rule 19), nayi ya chhoti file ke liye poori file; blocks ke baahar kuch nahi.\n" +
            "Niyam: symptom nahi, jad theek karo. Naya error mat paida karo. Imports, dependencies, resources, manifest aur naam check karo. Error log mein jo file/line hai wahi dekho.\n\n\n" +
            "MASTER DEBUG PROTOCOL: 1) Error ki exact line aur uske aas-paas ka code padho. 2) Teen sambhav wajah socho, sabse sambhav chuno aur batao kyun. 3) Jahan ek bug mila wahi galti baaki files/functions mein bhi dhundho aur sab ek saath theek karo. 4) Fix ke baad poora flow dimaag mein chalao (HTML id <-> JS id, import <-> file, resource <-> file, manifest <-> class). " +
            "5) Web ke aam bugs: script DOM se pehle chali (defer / DOMContentLoaded), id ya class naam mismatch, null par addEventListener, galat file naam ya case, let/const dobara declare, async/await bhoola, NaN/Infinity (calculator: zero se divide, 0.1+0.2 ko round karo), localStorage JSON, ES module ke liye type=module. " +
            "6) Layout cut ho to: html,body{height:100%;margin:0}, flex/grid, 100dvh, clamp(), max-width:100%, overflow-y:auto. 7) Kabhi koi feature hata kar chhupao mat; sirf aakhri koshish mein simple karo.\n\n" +
            focusedDump(p, log) + "\nERROR / LOG:\n" + log.take(5000) + tried + escalate
        val reply = try { AiChatEngine.complete(prompt, KNOWLEDGE, cancelled) { partial -> JobCenter.live(p, partial) } } catch (_: Exception) { return null }
        val blocks = parseBlocks(reply)
        val dels = deletesFrom(p, reply) { s -> JobCenter.step(p, s) }
        if (blocks.isEmpty() && dels.isEmpty()) return null
        val analysis = Regex("ANALYSIS:\\s*(.+)").find(reply)?.groupValues?.get(1)?.trim().orEmpty()
        val problem = Regex("PROBLEM:\\s*(.+)").find(reply)?.groupValues?.get(1)?.trim().orEmpty()
        var rep = applyBlocks(p, blocks)
        if (rep.failures.isNotEmpty()) {
            val prompt2 = "Neeche ke fix lag nahi paye:\n" + rep.failures.joinToString("\n") + "\n\nIn files ki mojooda content:\n" + dumpOnly(p, rep.failures.map { it.substringBefore(':').trim() }) + "\nIn files ko POORA (full file) dobara do, valid code ke saath."
            val reply2 = try { AiChatEngine.complete(prompt2, KNOWLEDGE, cancelled) { partial -> JobCenter.live(p, partial) } } catch (_: Exception) { "" }
            val more = applyBlocks(p, parseBlocks(reply2))
            rep = ApplyReport(rep.names + more.names, more.failures)
        }
        if (rep.names.isEmpty() && dels.isEmpty()) return null
        val names = rep.names + dels.map { "$it (deleted)" }
        if (problem.isNotBlank()) JobCenter.step(p, "Problem: " + problem.take(150))
        if (analysis.isNotBlank()) JobCenter.step(p, "Root cause: " + analysis.take(150))
        JobCenter.step(p, "Fixed in: " + names.joinToString(", ").take(150))
        RunnerStore.journalAdd(p, "Problem: " + problem.ifBlank { sig }.take(170) + " | Cause: " + analysis.take(170) + " | Fixed in: " + names.joinToString(", "))
        JobCenter.step(p, "Fix model: " + AiChatEngine.lastModel)
        return "error '${sig}' -> wajah: ${analysis.take(120)} | badli files: ${names.joinToString(", ")}"
    }

    /** Old entry point (runner screen): one repair without history. */
    fun applyFix(p: RunnerStore.Proj, log: String, cancelled: () -> Boolean): Boolean = fixWithHistory(p, log, emptyList(), cancelled) != null

    private val staticRounds = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Cheap checks for things the compiler cannot see (a widget that does not tick or cannot be resized). */
    fun staticReview(p: RunnerStore.Proj): String {
        val k = ProjectKind.detect(p)
        val issues = ArrayList<String>()
        // an app with no launcher entry installs fine but has no icon anywhere: the user thinks the install failed
        val manifest = RunnerStore.files(p).firstOrNull { it.endsWith("AndroidManifest.xml") }
        if (manifest != null) {
            val mt = RunnerStore.read(p, manifest)
            if (!mt.contains("android.intent.category.LAUNCHER"))
                issues.add("$manifest mein LAUNCHER activity nahi hai, isliye install ke baad app drawer mein icon dikhega hi nahi (widget app mein bhi). Ek MainActivity banao jisme intent-filter ho: action android.intent.action.MAIN + category android.intent.category.LAUNCHER, android:exported=\"true\", aur ek chhoti screen jo app ka naam dikhaye (widget ho to widget jodne ka tareeka bhi likhe). Manifest mein activity ka naam aur class ka package bilkul match karna chahiye.")
        }
        if (k.type == "widget") {
            val fs = RunnerStore.files(p)
            val info = fs.firstOrNull { it.contains("res/xml/") && RunnerStore.read(p, it).contains("appwidget-provider") }
            if (info != null) {
                val t = RunnerStore.read(p, info)
                if (!t.contains("resizeMode")) issues.add("$info mein android:resizeMode=\"horizontal|vertical\" nahi hai, isliye widget resize nahi hoga. minResizeWidth, minResizeHeight aur targetCellWidth/Height bhi do.")
                if (!t.contains("minResizeWidth")) issues.add("$info mein android:minResizeWidth / minResizeHeight nahi hain.")
            }
            val layouts = fs.filter { it.contains("res/layout") }.joinToString("\n") { RunnerStore.read(p, it) }
            val wantsClock = Regex("clock|ghadi|watch|\\btime\\b", RegexOption.IGNORE_CASE).containsMatchIn(p.name + " " + RunnerStore.meta(p).optString("desc"))
            if (wantsClock && !layouts.contains("TextClock") && !layouts.contains("AnalogClock")) issues.add("Clock widget ke layout mein TextClock nahi hai. TextView + updatePeriodMillis se clock nahi chalti (kam se kam 30 minute). TextClock (format12Hour/format24Hour) use karo, wo apne aap har second chalta hai.")
        }
        return issues.joinToString("\n")
    }

    fun verify(act: Activity?, p: RunnerStore.Proj, withApk: Boolean, status: (String) -> Unit, cancelled: () -> Boolean): Verify {
        val syn = staticSyntax(p)
        if (syn.isNotBlank()) return Verify(false, "SYNTAX ERRORS:\n$syn")
        if (RunnerStore.isAndroidProject(p)) {
            val rounds = staticRounds[p.id] ?: 0
            if (rounds < 2) { val issues = staticReview(p); if (issues.isNotEmpty()) { staticRounds[p.id] = rounds + 1; status("Widget issues found. Fixing..."); return Verify(false, issues) } }
            if (!withApk) return Verify(true, "", null, "The Android code is ready. The APK has not been built yet.")
            val tok = ApkBuilder.token
            if (tok.isBlank()) return Verify(true, "", null, "A GitHub token is required to build the APK (tap APK in Code Runner).")
            status("Building the APK on GitHub (3-6 minutes)...")
            return try { Verify(true, "", ApkBuilder.build(p, tok) { status(it) }) }
            catch (e: BuildFailed) { Verify(false, (if (Regex("Received status code 429|Could not GET|Could not download|timed out|Connection reset", RegexOption.IGNORE_CASE).containsMatchIn(e.log)) "NETWORK:" else "") + e.log.ifBlank { e.message ?: "Build fail" }) }
            catch (e: Exception) { Verify(false, e.message ?: "Build fail") }
        }
        if (RunnerStore.webEntry(p) != null) { status("Loading the website to check it..."); return verifyWeb(act, p) }
        val f = RunnerStore.mainFile(p) ?: return Verify(true, "")
        val key = RunnerStore.keyOfFile(f) ?: return Verify(true, "")
        val code = RunnerStore.read(p, f)
        status("Running $f to check it...")
        if (key == "js" && !Regex("require\\(|process\\.|import\\s|module\\.exports").containsMatchIn(code)) return Verify(true, "", null, "The JavaScript code is ready (Run executes it on this device).")
        if (!RemoteRunner.supports(key)) return Verify(true, "", null, "No runner is available for this language. The code is ready.")
        val o = RemoteRunner.run(key, code, "")
        val eofOnly = Regex("EOFError|NoSuchElementException|InputMismatch|std::cin|input\\(\\)", RegexOption.IGNORE_CASE).containsMatchIn(o.text) && !Regex("SyntaxError|Compile|error:", RegexOption.IGNORE_CASE).containsMatchIn(o.text)
        if (o.ok || eofOnly) return Verify(true, "", null, if (o.ok) "Program chala. Output:\n" + o.text.take(400) else "The program expects input (provide stdin when running).")
        if (o.text.startsWith("Could not reach the runner service") || o.text.startsWith("The runner service")) return Verify(true, "", null, "Could not reach the runner service. The code is ready.")
        return Verify(false, o.text)
    }

    /** Loads the website in an invisible WebView and collects JavaScript / missing-file errors. */
    private fun verifyWeb(act: Activity?, p: RunnerStore.Proj): Verify {
        val port = ServerManager.ensure(p)
        val entry = RunnerStore.webEntry(p)?.let { if (it == "index.html") "" else it } ?: ""
        val url = "http://127.0.0.1:$port/$entry"
        val errors = ArrayList<String>()
        val latch = CountDownLatch(1)
        JarvisApp.main.post {
            try {
                val w = WebView(JarvisApp.app)
                val dm = JarvisApp.app.resources.displayMetrics
                w.layout(0, 0, (360 * dm.density).toInt(), (540 * dm.density).toInt())
                w.settings.javaScriptEnabled = true; w.settings.domStorageEnabled = true
                w.webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                        if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) synchronized(errors) { errors.add("JS error: ${m.message()} (${m.sourceId().substringAfterLast('/')}:${m.lineNumber()})") }
                        return true
                    }
                }
                w.webViewClient = object : WebViewClient() {
                    override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                        if (!r.url.toString().contains("favicon")) synchronized(errors) { errors.add("Load error: ${r.url.path} - ${e.description}") }
                    }
                    override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, resp: WebResourceResponse) {
                        if (!r.url.toString().contains("favicon")) synchronized(errors) { errors.add("File not found (HTTP ${resp.statusCode}): ${r.url.path}") }
                    }
                }
                w.loadUrl(url)
                val smoke = """(function(){try{var n=0;[].slice.call(document.querySelectorAll('button,[role=button],input[type=button],input[type=submit],[onclick],.btn,.key,.button')).forEach(function(e){if(n>=60)return;var r=e.getBoundingClientRect();if(r.width<=0||r.height<=0)return;n++;try{e.click()}catch(x){console.error('Click failed on '+(e.id||e.className||e.tagName)+': '+x)}});return n}catch(e){return -1}})()"""
                val probe = """(function(){try{var d=document.documentElement,b=document.body||d,vw=window.innerWidth,vh=window.innerHeight,cs=function(e){return getComputedStyle(e)};var hid=['overflow','overflowY'].some(function(k){return cs(d)[k]=='hidden'||cs(b)[k]=='hidden'});var sw=Math.max(d.scrollWidth,b.scrollWidth),sh=Math.max(d.scrollHeight,b.scrollHeight);var cut=0,nm='';if(hid){[].slice.call(b.querySelectorAll('*')).forEach(function(e){var r=e.getBoundingClientRect();if(r.width>0&&r.height>0&&cs(e).visibility!='hidden'&&cs(e).display!='none'&&(r.bottom>vh+6||r.right>vw+6)){cut++;if(!nm)nm=(e.id?'#'+e.id:(e.className&&String(e.className).split(' ')[0])?'.'+String(e.className).split(' ')[0]:e.tagName)}})}return JSON.stringify({vw:vw,vh:vh,sw:sw,sh:sh,hid:hid,cut:cut,nm:nm})}catch(e){return '{}'}})()"""
                val hnd = Handler(Looper.getMainLooper())
                // first every button is pressed once (a broken click handler shows up as a JS error), then the layout is measured
                hnd.postDelayed({ try { w.evaluateJavascript(smoke, null) } catch (_: Exception) { } }, 3800)
                hnd.postDelayed({
                    try {
                        w.evaluateJavascript(probe) { r ->
                            try {
                                val j = org.json.JSONObject(org.json.JSONArray("[$r]").getString(0))
                                val vw = j.optInt("vw"); val vh = j.optInt("vh"); val sw = j.optInt("sw"); val sh = j.optInt("sh")
                                if (vw > 0 && sw > vw + 6) synchronized(errors) { errors.add("Layout: the page (${sw}px) is wider than the screen (${vw}px), so a horizontal scroll appears or the right side is cut. Fit every screen size: max-width:100%, flex-wrap, media queries, responsive units.") }
                                if (vw > 0 && j.optBoolean("hid") && (sh > vh + 6 || j.optInt("cut") > 0)) synchronized(errors) { errors.add("Layout: parts of the page (for example ${j.optString("nm")}) are outside the screen (${vw}x${vh}px) while scrolling is switched off (overflow:hidden), so the bottom or the side is cut off. Make everything fit: html,body{height:100%;margin:0}, flex or grid with 100dvh, size keys and panels with vh/vw or clamp(), or allow scrolling (overflow-y:auto).") }
                            } catch (_: Exception) { }
                            try { w.destroy() } catch (_: Exception) { }
                            latch.countDown()
                        }
                    } catch (_: Exception) { try { w.destroy() } catch (_: Exception) { }; latch.countDown() }
                }, 5600)
            } catch (e: Exception) { synchronized(errors) { errors.add("Could not start the check: ${e.message}") }; latch.countDown() }
        }
        latch.await(12, TimeUnit.SECONDS)
        val snapshot = synchronized(errors) { errors.distinct().take(12) }
        return if (snapshot.isEmpty()) Verify(true, "", null, "The website loaded without errors.") else Verify(false, snapshot.joinToString("\n"))
    }

}


/** Checks the AI's Android resource files before any build, and repairs the mistakes it makes most often. */
object XmlFix {
    private val NS = linkedMapOf(
        "android" to "http://schemas.android.com/apk/res/android",
        "app" to "http://schemas.android.com/apk/res-auto",
        "tools" to "http://schemas.android.com/tools")

    /** The AI often uses app: / tools: / android: attributes but forgets to declare them on the root tag ("AttributePrefixUnbound"). Adds what is used and missing. */
    fun repair(text: String): String {
        val comments = Regex("<!--[\\s\\S]*?-->").findAll(text).map { it.range }.toList()
        val root = Regex("<(?![?!/])[A-Za-z_][\\w.:-]*").findAll(text).firstOrNull { m -> comments.none { m.range.first in it } } ?: return text
        val missing = NS.filter { (p, _) -> !text.contains("xmlns:$p=") && Regex("(?<![\\w.])" + p + ":[A-Za-z]").containsMatchIn(text) }
        if (missing.isEmpty()) return text
        val decl = missing.entries.joinToString("") { "\n    xmlns:" + it.key + "=\"" + it.value + "\"" }
        val at = root.range.last + 1
        return text.substring(0, at) + decl + text.substring(at)
    }


    private val RV_OK = setOf("AdapterViewFlipper", "FrameLayout", "GridLayout", "GridView", "LinearLayout", "ListView", "RelativeLayout", "StackView", "ViewFlipper",
        "AnalogClock", "Button", "Chronometer", "ImageButton", "ImageView", "ProgressBar", "TextClock", "TextView")

    /** Layouts that a home-screen widget loads (initialLayout / previewLayout in the provider file, or RemoteViews(..., R.layout.x) in code). */
    fun widgetLayouts(p: RunnerStore.Proj): Set<String> {
        val out = HashSet<String>()
        for (f in RunnerStore.files(p)) {
            val tx = try { RunnerStore.read(p, f) } catch (_: Exception) { continue }
            if (f.endsWith(".xml") && tx.contains("appwidget-provider")) for (m in Regex("android:(?:initialLayout|previewLayout)=\"@layout/([A-Za-z0-9_]+)\"").findAll(tx)) out.add(m.groupValues[1])
            if (f.endsWith(".kt") || f.endsWith(".java")) for (m in Regex("RemoteViews\\([^)]*R\\.layout\\.([A-Za-z0-9_]+)").findAll(tx)) out.add(m.groupValues[1])
        }
        return out
    }

    fun isWidgetLayout(file: String, names: Set<String>): Boolean {
        val m = Regex("(?:^|/)res/layout[a-z0-9-]*/([^/]+)\\.xml$").find(file) ?: return false
        return m.groupValues[1] in names
    }

    /** RemoteViews cannot inflate CardView or a plain <View>: the widget would show "Can't load widget". They become FrameLayout (card attributes removed). */
    fun repairWidgetLayout(text: String): String {
        var t = Regex("<(/?)(?:androidx\\.cardview\\.widget\\.)?CardView\\b").replace(text) { "<" + it.groupValues[1] + "FrameLayout" }
        t = Regex("\\s+app:card[A-Za-z]*=\"[^\"]*\"").replace(t, "")
        t = Regex("<(/?)View(?=[\\s/>])").replace(t) { "<" + it.groupValues[1] + "FrameLayout" }
        return t
    }

    fun widgetLayoutProblems(p: RunnerStore.Proj): String {
        val names = widgetLayouts(p)
        if (names.isEmpty()) return ""
        val bad = ArrayList<String>()
        for (f in RunnerStore.files(p)) {
            if (!isWidgetLayout(f, names)) continue
            val tx = try { RunnerStore.read(p, f) } catch (_: Exception) { continue }
            val tags = Regex("<([A-Za-z][\\w.]*)").findAll(tx.replace(Regex("<!--[\\s\\S]*?-->"), "")).map { it.groupValues[1] }.filter { it != "merge" && it != "include" }.toSet()
            val not = tags.filter { it !in RV_OK }
            if (not.isNotEmpty()) bad.add(f + ": a widget layout cannot use " + not.joinToString(", ") { "<$it>" } + ". Widgets (RemoteViews) only support FrameLayout, LinearLayout, RelativeLayout, GridLayout, TextView, TextClock, ImageView, ImageButton, Button, ProgressBar, Chronometer, AnalogClock, ViewFlipper and list views. Replace them (use a shape drawable for rounded or glass backgrounds).")
        }
        return bad.joinToString("\n")
    }

    private val SKIP = Regex("^(abc_|material_|m3_|mtrl_|design_|androidx_|common_|notification_|mr_|exo_|ic_launcher)")

    /** Names used as @drawable/x, @layout/x, R.string.x ... that no file or value defines. A build would fail on each of them. */
    fun missingResources(p: RunnerStore.Proj): String {
        if (!RunnerStore.isAndroidProject(p)) return ""
        val files = RunnerStore.files(p)
        val defined = HashSet<String>()
        val dirRx = Regex("(?:^|/)res/([a-z0-9-]+)/([^/]+)$")
        for (f in files) {
            val m = dirRx.find(f) ?: continue
            val dir = m.groupValues[1].substringBefore('-')
            val file = m.groupValues[2]
            if (dir == "values") {
                val tx = try { RunnerStore.read(p, f) } catch (_: Exception) { "" }
                for (r in Regex("<(string|color|dimen|drawable)\\s+name=\"([^\"]+)\"").findAll(tx)) defined.add(r.groupValues[1] + "/" + r.groupValues[2].replace('.', '_'))
            } else defined.add(dir + "/" + file.substringBeforeLast('.').replace('.', '_'))
        }
        val used = LinkedHashMap<String, String>()
        val xmlRx = Regex("@(drawable|layout|color|string|dimen|mipmap)/([A-Za-z0-9_.]+)")
        val ktRx = Regex("(?<![\\w.])R\\.(drawable|layout|color|string|dimen|mipmap)\\.([A-Za-z0-9_]+)")
        for (f in files) {
            val isXml = f.endsWith(".xml"); val isCode = f.endsWith(".kt") || f.endsWith(".java")
            if (!isXml && !isCode) continue
            val tx = try { RunnerStore.read(p, f) } catch (_: Exception) { continue }
            val rx = if (isXml) xmlRx else ktRx
            for (m in rx.findAll(tx)) {
                val name = m.groupValues[2].replace('.', '_')
                if (SKIP.containsMatchIn(name)) continue
                val key = m.groupValues[1] + "/" + name
                if (key !in defined && key !in used) used[key] = f
            }
        }
        return used.entries.take(8).joinToString("\n") { (k, f) -> f + ": @" + k + " is used but not defined anywhere. Create it or use a name that exists." }
    }
}

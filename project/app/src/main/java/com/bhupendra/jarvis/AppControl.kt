package com.bhupendra.jarvis

import android.app.Activity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Jarvis knows its own app: which panel and tab is open, what is running, what every button does,
 * and it can drive them (open panels, create / open projects, switch tabs, GitHub token, APK build, rename, talk to the agent).
 */
object AppControl {
    private var act: Activity? = null
    private var ai: AiChatPanel? = null
    private var coder: CoderPanel? = null

    fun attach(a: Activity, aiPanel: AiChatPanel, coderPanel: CoderPanel) { act = a; ai = aiPanel; coder = coderPanel }

    /** A map of the whole app: every screen and button. Also given to the AI so it can answer questions about the app. */
    const val MAP = "Home: Setup button (top), reactor orb (tap = talk, long press = Jarvis on/off), text box + Send, two boxes AI CHAT and CODER, power button (bottom). " +
        "AI CHAT panel (chat only, no coding): clock icon = History (Chats list, delete, New chat), PDF icon = export chat, X = close, + = upload file/photo/audio/video, model picker (Auto or a chosen model, image mode, web search), mic, send. " +
        "CODER panel: Close; GitHub token card (paste a token and it connects); Create project (makes Project 1, Project 2, ...); project list (tap to open, Delete). " +
        "Inside a project: Back, Name (rename), status line, and 4 tabs: Agent (chat with mic, +, coding-model picker, send; writes, runs, fixes code), Run code (code files; Run button only for stand-alone programs), Preview (app / website preview), APK / Link (Chrome link, share, Build APK, install link). Every project has its own chat, files, preview and GitHub repository."

    private fun <T> onMain(default: T, f: () -> T): T {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return try { f() } catch (_: Exception) { default }
        val box = arrayOfNulls<Any>(1); val latch = CountDownLatch(1)
        android.os.Handler(android.os.Looper.getMainLooper()).post { try { box[0] = f() } catch (_: Exception) { } finally { latch.countDown() } }
        latch.await(1500, TimeUnit.MILLISECONDS)
        @Suppress("UNCHECKED_CAST") val r = box[0] as T?
        return r ?: default
    }

    private fun runUi(f: () -> Unit) { act?.runOnUiThread { try { f() } catch (_: Exception) { } } }

    /** What is on screen and running right now. */
    fun stateText(): String = onMain("") {
        val a = ai; val c = coder
        val coderOpen = c?.isOpen() == true
        val aiOpen = a?.isOpen() == true
        val sb = StringBuilder("Screen: ")
        sb.append(if (coderOpen) "Coder" else if (aiOpen) "AI Chat" else "Home")
        if (coderOpen) sb.append(" -> ").append(c!!.describe()) else if (aiOpen) sb.append(" -> ").append(a!!.describe())
        val running = RunnerStore.list().filter { JobCenter.isRunning(it.id) }
        if (running.isNotEmpty()) sb.append(". Background work: ").append(running.joinToString("; ") { it.name + " - " + RunnerStore.meta(it).optString("stext") })
        sb.toString()
    }

    fun handle(raw: String): String? {
        val aiP = ai ?: return null
        val cd = coder ?: return null
        val t = raw.lowercase().replace(Regex("[^\\p{L}\\p{N}\\p{M} ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty() || t.split(" ").size > 16) return null
        val coderW = Regex("\\b(coder|koder|kodar)\\b|\u0915\u094b\u0921\u0930").containsMatchIn(t)
        val aiW = Regex("\\b(ai chat|aichat|ai chaat|ai panel|chat panel)\\b|\u090f\u0906\u0908 \u091a\u0948\u091f|\u090f \u0906\u0908 \u091a\u0948\u091f").containsMatchIn(t)
        val openV = Regex("\\b(open|kholo|khol|kholiye|khol do|dikhao|chalu|start|jao|chalo)\\b|\u0916\u094b\u0932").containsMatchIn(t)
        val closeV = Regex("\\b(close|band|bandh|hatao|exit)\\b|\u092c\u0902\u0926").containsMatchIn(t)
        val projW = Regex("\\bproject\\b|\u092a\u094d\u0930\u094b\u091c\u0947\u0915\u094d\u091f").containsMatchIn(t)
        val coderOpen = onMain(false) { cd.isOpen() }
        val inProject = coderOpen && onMain(false) { cd.hasProject() }

        // 1. questions about the app itself
        val appWord = Regex("\\b(app|jarvis app|coder|panel|tab|project)\\b").containsMatchIn(t)
        if (appWord && Regex("kya chal|kya ho raha|kaun si|kaunsi|kya khula|kahan|status|running|which|what is open|where").containsMatchIn(t)) return "Abhi " + stateText() + "."
        if ((appWord || aiW) && Regex("feature|button|option|kya kya|sab kuch|what can|map").containsMatchIn(t) && !openV) return MAP

        // 2. panels
        if (coderW && openV && !projW && !Regex("token|tab").containsMatchIn(t)) { runUi { aiP.close(); cd.open() }; return "Coder khul gaya." }
        if (aiW && openV) { runUi { cd.close(); aiP.open() }; return "AI Chat khul gaya." }
        if (coderW && closeV) { runUi { cd.close() }; return "Coder band kar diya." }
        if (aiW && closeV) { runUi { aiP.close() }; return "AI Chat band kar diya." }

        // 3. AI Chat actions
        if (Regex("\\b(new chat|naya chat|nayi chat)\\b").containsMatchIn(t)) { runUi { cd.close(); if (!aiP.isOpen()) aiP.open(); aiP.uiNewChat() }; return "Naya chat shuru." }
        if (Regex("\\b(chat history|history)\\b").containsMatchIn(t) && openV && !coderOpen) { runUi { if (!aiP.isOpen()) aiP.open(); aiP.uiHistory() }; return "Chat history khol di." }

        // 4. Coder: GitHub, projects
        if (Regex("\\b(github|git hub)\\b").containsMatchIn(t) && Regex("token|connect|jodo|dalo|daalo|add").containsMatchIn(t)) { runUi { aiP.close(); if (!cd.isOpen()) cd.open(); cd.askToken() }; return "GitHub token ka box khol diya." }
        val num = Regex("\\b(?:project|prozect)\\s*(\\d{1,3})\\b|\\b(\\d{1,3})\\s*(?:number|no)?\\s*project\\b").find(t)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.toIntOrNull()
        if (projW && num != null && (openV || t.startsWith("project"))) {
            runUi { aiP.close(); if (!cd.isOpen()) cd.open() }
            return onMain("Project $num nahi mila.") { cd.openProjectNum(num) }
        }
        if (projW && Regex("\\b(create|new|naya|nayi|banao|bana do|bana de)\\b").containsMatchIn(t) && t.split(" ").size <= 6 && num == null) {
            runUi { aiP.close(); if (!cd.isOpen()) cd.open(); cd.newProjectNow() }
            return "Naya project bana diya."
        }

        // 5. inside an open project
        if (inProject) {
            if (Regex("\\bapk\\b").containsMatchIn(t) && Regex("\\b(build|banao|bana do|bana de|nikalo|generate|create)\\b").containsMatchIn(t)) return onMain("APK shuru nahi hua.") { cd.buildApkNow() }
            val tab = when {
                Regex("\\b(apk|link)\\b").containsMatchIn(t) -> 3
                Regex("\\bpreview\\b").containsMatchIn(t) -> 2
                Regex("run code|code run|\\bcode tab\\b|\\bcode dikhao\\b").containsMatchIn(t) -> 1
                Regex("\\b(agent|ai panel|ai chat|chat)\\b").containsMatchIn(t) && (openV || t.contains("tab")) && t.split(" ").size <= 4 -> 0
                else -> -1
            }
            if (tab >= 0 && (openV || t.contains("tab") || t.split(" ").size <= 3)) { runUi { cd.pickTab(tab) }; return listOf("AI Panel", "Run code", "Preview", "APK / Link")[tab] + " tab khol diya." }
            Regex("(?:naam|name)\\s+(.+?)\\s+(?:rakho|rakh do|kar do|karo)$").find(t)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { n -> return onMain("Naam nahi badla.") { cd.renameCurrent(n) } }
            Regex("^(?:agent (?:se|ko)|ask agent to|tell agent to)\\s+(?:bolo |kaho |ki |to )?(.+)$").find(raw.trim().lowercase())?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { msg ->
                runUi { cd.sendToAgent(raw.trim().substring(raw.trim().lowercase().indexOf(msg).coerceAtLeast(0))) }
                return "Agent ko bhej diya."
            }
        }
        return null
    }
}

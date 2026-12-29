package com.bhupendra.jarvis

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL

/** Projects (folders of files) that Jarvis creates from code blocks and runs. */
object RunnerStore {
    class Proj(val id: String, var name: String, val dir: File)

    private val ALIAS = mapOf(
        "html" to "html", "htm" to "html", "xhtml" to "html", "css" to "css", "js" to "js", "javascript" to "js", "node" to "js", "nodejs" to "js", "jsx" to "js", "mjs" to "js",
        "ts" to "ts", "typescript" to "ts", "tsx" to "ts", "py" to "py", "python" to "py", "python3" to "py", "java" to "java", "kt" to "kt", "kotlin" to "kt", "c" to "c",
        "cpp" to "cpp", "c++" to "cpp", "cc" to "cpp", "cxx" to "cpp", "cs" to "cs", "csharp" to "cs", "c#" to "cs", "go" to "go", "golang" to "go", "rs" to "rs", "rust" to "rs",
        "php" to "php", "rb" to "rb", "ruby" to "rb", "lua" to "lua", "pl" to "pl", "perl" to "pl", "swift" to "swift", "sh" to "sh", "bash" to "sh", "shell" to "sh", "zsh" to "sh",
        "sql" to "sql", "sqlite" to "sql", "json" to "json", "xml" to "xml", "yaml" to "yml", "yml" to "yml", "scala" to "scala", "hs" to "hs", "haskell" to "hs", "dart" to "dart",
        "r" to "r", "ex" to "ex", "elixir" to "ex", "zig" to "zig", "d" to "d", "svg" to "svg", "gradle" to "gradle")
    private val DEFAULT = mapOf("html" to "index.html", "css" to "style.css", "js" to "script.js", "ts" to "main.ts", "py" to "main.py", "java" to "Main.java", "kt" to "Main.kt", "c" to "main.c",
        "cpp" to "main.cpp", "cs" to "Program.cs", "go" to "main.go", "rs" to "main.rs", "php" to "index.php", "rb" to "main.rb", "lua" to "main.lua", "pl" to "main.pl", "swift" to "main.swift",
        "sh" to "main.sh", "sql" to "query.sql", "json" to "data.json", "xml" to "data.xml", "yml" to "config.yml", "scala" to "Main.scala", "hs" to "main.hs", "dart" to "main.dart",
        "r" to "main.r", "ex" to "main.ex", "zig" to "main.zig", "d" to "main.d", "svg" to "image.svg", "gradle" to "build.gradle")
    val DATA_ONLY = setOf("json", "xml", "yml", "svg", "gradle", "css", "html")

    private fun root(): File = File(JarvisApp.app.filesDir, "runner").also { it.mkdirs() }
    fun create(name: String): Proj {
        val id = System.currentTimeMillis().toString(36)
        val p = Proj(id, name.ifBlank { "Project" }, File(root(), id).also { it.mkdirs() })
        val now = System.currentTimeMillis()
        saveMeta(p, JSONObject().put("name", p.name).put("created", now).put("updated", now).put("kind", "").put("desc", "").put("port", 0).put("links", JSONArray()).put("versions", 0).put("repo", "").put("num", maxNum() + 1))
        return p
    }

    // ---- project history (kept until the user deletes it) ----
    fun meta(p: Proj): JSONObject = try { JSONObject(File(p.dir, ".jarvis.json").readText()) } catch (_: Exception) { JSONObject().put("name", p.name).put("created", p.dir.lastModified()).put("updated", p.dir.lastModified()) }
    private val metaLock = Any()
    private fun atomicWrite(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }
    fun saveMeta(p: Proj, m: JSONObject) { synchronized(metaLock) { try { atomicWrite(File(p.dir, ".jarvis.json"), m.toString()) } catch (_: Exception) { } } }
    /** Read-change-write of the project's info under one lock, so two threads can never overwrite each other's change. */
    fun mutate(p: Proj, f: (JSONObject) -> Unit) { synchronized(metaLock) { val m = meta(p); f(m); saveMeta(p, m) } }

    // the GitHub repo of a project is kept in its own file (never lost by a metadata race)
    fun repoOf(p: Proj): String = try { File(p.dir, ".repo").readText().trim() } catch (_: Exception) { meta(p).optString("repo") }
    fun setRepo(p: Proj, full: String) { try { atomicWrite(File(p.dir, ".repo"), full) } catch (_: Exception) { }; mutate(p) { it.put("repo", full) } }

    // a running background job is written down so it can continue after the app was closed or killed
    fun setJob(p: Proj, kind: String, request: String, stage: String, update: Boolean, withApk: Boolean) {
        try { atomicWrite(File(p.dir, ".job"), JSONObject().put("kind", kind).put("req", request).put("stage", stage).put("update", update).put("apk", withApk).toString()) } catch (_: Exception) { }
    }
    fun job(p: Proj): JSONObject? = try { JSONObject(File(p.dir, ".job").readText()) } catch (_: Exception) { null }
    fun clearJob(p: Proj) { try { File(p.dir, ".job").delete() } catch (_: Exception) { } }
    private fun maxNum(): Int = (root().listFiles() ?: emptyArray()).filter { it.isDirectory }.maxOfOrNull { d -> try { JSONObject(File(d, ".jarvis.json").readText()).optInt("num", 0) } catch (_: Exception) { 0 } } ?: 0

    /** Projects made before numbering existed get numbers by creation order. */
    private fun ensureNums() {
        val all = (root().listFiles() ?: emptyArray()).filter { it.isDirectory }.mapNotNull { proj(it.name) }
        val need = all.filter { meta(it).optInt("num", 0) == 0 }.sortedBy { meta(it).optLong("created") }
        var n = maxNum()
        for (p in need) { n++; val m = meta(p); m.put("num", n); saveMeta(p, m) }
    }
    fun num(p: Proj): Int = meta(p).optInt("num", 0)
    /** The number the next new project gets ("Project 1", "Project 2", ...). */
    fun nextNum(): Int = maxNum() + 1
    /** A name chosen by the user (or Coder) is never replaced by an AI-made title. */
    fun rename(p: Proj, name: String) { p.name = name.trim().take(40).ifEmpty { p.name }; mutate(p) { it.put("name", p.name).put("nameLocked", true) } }
    fun nameLocked(p: Proj): Boolean = meta(p).optBoolean("nameLocked", false)
    fun label(p: Proj): String = "#" + num(p) + " " + (if (files(p).isEmpty()) "Empty project" else p.name)

    class Ref(val one: Proj?, val many: List<Proj>)

    /** Finds the project the user means: "project 2", "dusra project", "calculator wala project", or its exact name. */
    fun resolve(text: String): Ref {
        val t = text.lowercase()
        val all = list()
        if (all.isEmpty()) return Ref(null, emptyList())
        val hasWord = Regex("project|\u092a\u094d\u0930\u094b\u091c\u0947\u0915\u094d\u091f").containsMatchIn(t)
        if (hasWord) {
            val ord = mapOf("pehla" to 1, "pehle" to 1, "pahla" to 1, "pehli" to 1, "first" to 1, "dusra" to 2, "doosra" to 2, "dusre" to 2, "doosre" to 2, "second" to 2,
                "teesra" to 3, "tisra" to 3, "teesre" to 3, "third" to 3, "chautha" to 4, "chauthe" to 4, "fourth" to 4, "paanchva" to 5, "panchva" to 5, "fifth" to 5)
            val m = Regex("project\\s*(?:no\\.?|number|#)?\\s*(\\d{1,3})|(\\d{1,3})\\s*(?:st|nd|rd|th|wala|wale|number)?\\s*project|#\\s*(\\d{1,3})").find(t)
            var n = m?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()
            if (n == null) for ((w, v) in ord) if (Regex("\\b$w\\b").containsMatchIn(t)) { n = v; break }
            if (n != null) all.firstOrNull { num(it) == n }?.let { return Ref(it, emptyList()) }
            if (Regex("pichla|pichle|\\blast\\b|latest|aakhri").containsMatchIn(t)) all.maxByOrNull { meta(it).optLong("created") }?.let { return Ref(it, emptyList()) }
        }
        val scored = all.map { p ->
            val name = p.name.lowercase().trim()
            val toks = name.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }
            val full = name.length >= 4 && t.contains(name)
            val ratio = if (toks.isEmpty()) 0.0 else toks.count { t.contains(it) }.toDouble() / toks.size
            p to (if (full) 2.0 else if (hasWord && ratio >= 0.6) ratio else 0.0)
        }.filter { it.second > 0 }
        if (scored.isEmpty()) return Ref(null, emptyList())
        val best = scored.maxOf { it.second }
        val top = scored.filter { it.second >= best - 0.001 }.map { it.first }
        return if (top.size == 1) Ref(top[0], emptyList()) else Ref(null, top)
    }

    fun proj(id: String): Proj? { val d = File(root(), id.filter { it.isLetterOrDigit() }); if (!d.isDirectory) return null; val p = Proj(d.name, "", d); p.name = meta(p).optString("name", "Project"); return p }
    fun list(): List<Proj> { ensureNums(); return (root().listFiles() ?: emptyArray()).filter { it.isDirectory }.mapNotNull { proj(it.name) }.sortedByDescending { meta(it).optLong("updated") } }
    /** Deleting a project stops every job working on it, removes its files and its own chat. Nothing can bring it back. */
    fun deleteProject(p: Proj) {
        val chatId = meta(p).optString("pchat")
        JobCenter.forget(p.id)
        ServerManager.stop(p)
        p.dir.deleteRecursively()
        if (chatId.isNotBlank()) try { ChatStore.delete(chatId) } catch (_: Exception) { }
    }
    fun kindOf(p: Proj): String {
        if (isAndroidProject(p)) return "Android app"
        if (webEntry(p) != null) return "Website"
        val f = mainFile(p) ?: return "Code"
        return (f.substringAfterLast('.', "").uppercase()).ifEmpty { "Code" } + " program"
    }
    fun touch(p: Proj, desc: String? = null) {
        val k = kindOf(p)
        mutate(p) { m -> m.put("updated", System.currentTimeMillis()).put("kind", k).put("name", p.name); if (desc != null && desc.isNotBlank()) m.put("desc", desc.take(300)) }
    }
    fun addLink(p: Proj, label: String, url: String) {
        mutate(p) { m ->
            val a = m.optJSONArray("links") ?: JSONArray()
            val keep = JSONArray(); for (i in 0 until a.length()) if (a.getJSONObject(i).optString("l") != label) keep.put(a.getJSONObject(i))
            keep.put(JSONObject().put("l", label).put("u", url).put("t", System.currentTimeMillis())); m.put("links", keep)
        }
    }
    fun links(p: Proj): List<Pair<String, String>> { val a = meta(p).optJSONArray("links") ?: return emptyList(); return (0 until a.length()).map { a.getJSONObject(it).optString("l") to a.getJSONObject(it).optString("u") } }
    fun brief(p: Proj): String {
        val m = meta(p); val d = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.US).format(java.util.Date(m.optLong("created")))
        return "${p.name} (${m.optString("kind", kindOf(p))}, $d${m.optString("desc").let { if (it.isBlank()) "" else ": " + it.take(80) }})"
    }
    // ---- status + persistent log (so leaving the screen never loses what happened) ----
    private val logLock = Any()
    fun log(p: Proj, line: String) {
        synchronized(logLock) {
            try {
                val f = File(p.dir, ".jarvis.log")
                val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
                f.appendText("[$stamp] $line\n")
                if (f.length() > 40_000) f.writeText(f.readText().takeLast(25_000))
            } catch (_: Exception) { }
        }
    }
    fun readLog(p: Proj): String = try { File(p.dir, ".jarvis.log").readText().takeLast(8000) } catch (_: Exception) { "" }

    // what went wrong and what was done about it: kept with the project, so the agent can explain it at any time
    private val journalLock = Any()
    fun journalAdd(p: Proj, text: String) {
        synchronized(journalLock) {
            try {
                val f = File(p.dir, ".journal")
                val stamp = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.US).format(java.util.Date())
                f.appendText("[$stamp] " + text.replace('\n', ' ') + "\n")
                if (f.length() > 30_000) f.writeText(f.readText().takeLast(20_000))
            } catch (_: Exception) { }
        }
    }
    fun journal(p: Proj, n: Int = 12): List<String> = try { File(p.dir, ".journal").readLines().filter { it.isNotBlank() }.takeLast(n) } catch (_: Exception) { emptyList() }
    fun setStatus(p: Proj, state: String, text: String) {
        mutate(p) { m -> m.put("state", state).put("stext", text.take(200)).put("stime", System.currentTimeMillis()) }
    }
    fun niceName(blocks: List<Pair<String, String>>, fallback: String): String {
        for ((info, code) in blocks) if (keyOfInfo(info) == "html") {
            Regex("<title>([^<]{2,40})</title>", RegexOption.IGNORE_CASE).find(code)?.groupValues?.get(1)?.trim()?.let { if (it.isNotBlank()) return it }
        }
        for ((_, code) in blocks) Regex("<string\\s+name=\"app_name\"[^>]*>([^<]{2,40})</string>").find(code)?.groupValues?.get(1)?.trim()?.let { if (it.isNotBlank()) return it.replace(Regex("(?i)\\s+(preview|apk)$"), "") }
        return fallback
    }
    /** Package name of an Android project (manifest package, else the first source file's package). */
    fun androidPackage(p: Proj): String {
        val fs = files(p)
        fs.firstOrNull { it.endsWith("AndroidManifest.xml") }?.let { f -> Regex("package=\"([\\w.]+)\"").find(read(p, f))?.groupValues?.get(1)?.let { return it } }
        for (f in fs) if (f.endsWith(".kt") || f.endsWith(".java")) Regex("^\\s*package\\s+([\\w.]+)", RegexOption.MULTILINE).find(read(p, f))?.groupValues?.get(1)?.let { return it }
        return "app.jarvis.app"
    }

    fun snapshot(p: Proj) {
        if (!p.dir.isDirectory) return
        val fs = files(p); if (fs.isEmpty()) return
        val n = meta(p).optInt("versions", 0) + 1
        val dir = File(p.dir, ".versions").also { it.mkdirs() }
        File(dir, "v$n.zip").writeBytes(zipBytes(p)); mutate(p) { it.put("versions", n) }
    }
    fun restoreLast(p: Proj): Boolean {
        val m = meta(p); val n = m.optInt("versions", 0); val z = File(File(p.dir, ".versions"), "v$n.zip")
        if (n <= 0 || !z.exists()) return false
        for (f in files(p)) delete(p, f)
        java.util.zip.ZipInputStream(z.inputStream()).use { zi -> while (true) { val e = zi.nextEntry ?: break; if (!e.isDirectory) { val f = safe(p, e.name); f.parentFile?.mkdirs(); f.writeBytes(zi.readBytes()) } } }
        z.delete(); mutate(p) { it.put("versions", n - 1) }; return true
    }

    // undo: every change records the version it started from, so one tap brings the project back to exactly how it was before that change
    fun markChange(p: Proj, request: String) { mutate(p) { it.put("undoBase", it.optInt("versions", 0)).put("undoReq", request.take(80)) } }
    fun canUndo(p: Proj): Boolean {
        val m = meta(p); val base = m.optInt("undoBase", 0)
        return m.optInt("versions", 0) > base && File(File(p.dir, ".versions"), "v${base + 1}.zip").exists()
    }
    fun undoRequest(p: Proj): String = meta(p).optString("undoReq")
    fun undoChange(p: Proj): Boolean {
        if (!canUndo(p)) return false
        val m = meta(p); val base = m.optInt("undoBase", 0); val top = m.optInt("versions", 0)
        val dir = File(p.dir, ".versions")
        val z = File(dir, "v${base + 1}.zip")
        for (f in files(p)) delete(p, f)
        java.util.zip.ZipInputStream(z.inputStream()).use { zi -> while (true) { val e = zi.nextEntry ?: break; if (!e.isDirectory) { val f = safe(p, e.name); f.parentFile?.mkdirs(); f.writeBytes(zi.readBytes()) } } }
        for (k in base + 1..top) File(dir, "v$k.zip").delete()
        mutate(p) { it.put("versions", base).put("undoBase", base) }
        touch(p)
        journalAdd(p, "Change undone: " + m.optString("undoReq"))
        return true
    }

    fun safe(p: Proj, rel: String): File {
        val f = File(p.dir, rel.trimStart('/')).canonicalFile
        if (!f.path.startsWith(p.dir.canonicalPath + File.separator)) throw Exception("Galat file path")
        return f
    }
    fun write(p: Proj, rel: String, text: String) { if (!p.dir.isDirectory) throw Exception("This project has been deleted"); val f = safe(p, rel); f.parentFile?.mkdirs(); f.writeText(text) }
    fun read(p: Proj, rel: String): String = try { safe(p, rel).readText() } catch (_: Exception) { "" }
    fun delete(p: Proj, rel: String) { try { safe(p, rel).delete() } catch (_: Exception) { } }

    fun files(p: Proj): List<String> {
        val base = p.dir.canonicalPath + File.separator
        return p.dir.walkTopDown().filter { it.isFile }.map { it.canonicalPath.removePrefix(base) }.filter { r -> r.split(File.separator).none { it.startsWith(".") } }.sortedWith(compareBy({ it != "index.html" }, { it })).toList()
    }

    fun keyOfFile(name: String): String? = ALIAS[name.substringAfterLast('.', "").lowercase()]
    fun keyOfInfo(info: String): String? {
        val first = info.trim().split(Regex("[\\s:]+")).firstOrNull()?.lowercase() ?: return null
        if (first.isEmpty()) return null
        return ALIAS[first] ?: if (first.contains('.')) keyOfFile(first) else null
    }

    /** Builds a project from fenced code blocks (info line + code). Returns the project and, for each block, the file it became (null if skipped). */
    fun fromBlocks(blocks: List<Pair<String, String>>, name: String): Pair<Proj, List<String?>> {
        val p = create(name)
        return p to addBlocks(p, blocks)
    }

    /** The file name a code block is meant for (null if the block is not code). */
    fun nameOf(info: String, code: String, hasHtml: Boolean): String? {
        val key = keyOfInfo(info) ?: return null
        var fn: String? = Regex("(?<=[\\s:])[\\w./\\-]+\\.[A-Za-z0-9]{1,6}").find(info)?.value
            ?: Regex("^\\s*(?://|#|--|/\\*|<!--)\\s*(?:file(?:name)?|path)\\s*:\\s*([\\w./\\-]+\\.[A-Za-z0-9]{1,6})", RegexOption.IGNORE_CASE).find(code.lines().firstOrNull() ?: "")?.groupValues?.get(1)
        if (fn == null && info.trim().contains('.') && !info.trim().contains(' ')) fn = info.trim()
        if (fn == null || fn.contains("..")) fn = if (key == "js" && !hasHtml) "main.js" else DEFAULT[key] ?: "file.txt"
        return (fn ?: "file.txt").trimStart('/', '.').ifEmpty { "file.txt" }
    }

    /** "MainActivity.kt" from the AI means the existing app/src/main/java/.../MainActivity.kt, not a second copy. */
    fun resolveExisting(p: Proj, name: String): String {
        val fs = files(p)
        if (name in fs) return name
        val same = fs.filter { it.substringAfterLast('/') == name.substringAfterLast('/') }
        return if (same.size == 1) same[0] else name
    }

    /** Writes fenced code blocks into a project (new files, or overwrite same-named files when updating). */
    fun addBlocks(p: Proj, blocks: List<Pair<String, String>>): List<String?> {
        val used = HashSet<String>()
        val hasHtml = blocks.any { keyOfInfo(it.first) == "html" }
        val names = ArrayList<String?>()
        for ((info, code) in blocks) {
            val key = keyOfInfo(info)
            if (key == null) { names.add(null); continue }
            var fn: String? = Regex("(?<=[\\s:])[\\w./\\-]+\\.[A-Za-z0-9]{1,6}").find(info)?.value
                ?: Regex("^\\s*(?://|#|--|/\\*|<!--)\\s*(?:file(?:name)?|path)\\s*:\\s*([\\w./\\-]+\\.[A-Za-z0-9]{1,6})", RegexOption.IGNORE_CASE).find(code.lines().firstOrNull() ?: "")?.groupValues?.get(1)
            if (fn == null && info.trim().contains('.') && !info.trim().contains(' ')) fn = info.trim()
            if (fn == null || fn.contains("..")) fn = if (key == "js" && !hasHtml) "main.js" else DEFAULT[key] ?: "file.txt"
            val fnn: String = (fn ?: "file.txt").trimStart('/', '.').ifEmpty { "file.txt" }
            val base0 = resolveExisting(p, fnn)
            var n = base0; var i = 2
            while (n in used) { n = base0.substringBeforeLast('.') + i + "." + base0.substringAfterLast('.', "txt"); i++ }
            used.add(n); write(p, n, code); names.add(n)
        }
        touch(p)
        return names
    }

    fun webEntry(p: Proj): String? { val fs = files(p); return fs.firstOrNull { it == "index.html" } ?: fs.firstOrNull { it.endsWith(".html", true) || it.endsWith(".htm", true) } }
    fun isAndroidProject(p: Proj) = files(p).any { it.endsWith("AndroidManifest.xml") }

    fun mainFile(p: Proj): String? {
        val fs = files(p).filter { val k = keyOfFile(it); k != null && k !in DATA_ONLY }
        return fs.firstOrNull { it.substringBeforeLast('.').lowercase() == "main" } ?: fs.firstOrNull { it.startsWith("Main.") || it.startsWith("Program.") || it.startsWith("index.") } ?: fs.firstOrNull()
    }

    fun zipBytes(p: Proj): ByteArray {
        val bo = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bo).use { z -> for (f in files(p)) { z.putNextEntry(java.util.zip.ZipEntry(f)); z.write(safe(p, f).readBytes()); z.closeEntry() } }
        return bo.toByteArray()
    }

    fun starter(key: String): Pair<String, String> = when (key) {
        "html" -> "index.html" to "<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>My Website</title>\n<style>\nbody { font-family: sans-serif; text-align: center; padding: 40px; }\nbutton { font-size: 18px; padding: 10px 20px; }\n</style>\n</head>\n<body>\n<h1>Namaste Jarvis!</h1>\n<button onclick=\"document.getElementById('c').textContent = ++n\">Dabao</button>\n<p id=\"c\">0</p>\n<script>var n = 0;</script>\n</body>\n</html>\n"
        "py" -> "main.py" to "name = input('Name: ') or 'Boss'\nprint('Namaste', name)\nfor i in range(1, 6):\n    print(i, i * i)\n"
        "js" -> "main.js" to "const nums = [1, 2, 3, 4, 5];\nconsole.log('Square:', nums.map(n => n * n));\n"
        "cpp" -> "main.cpp" to "#include <iostream>\nint main() {\n    std::cout << \"Namaste Jarvis\" << std::endl;\n    return 0;\n}\n"
        "c" -> "main.c" to "#include <stdio.h>\nint main() {\n    printf(\"Namaste Jarvis\\n\");\n    return 0;\n}\n"
        "java" -> "Main.java" to "public class Main {\n    public static void main(String[] args) {\n        System.out.println(\"Namaste Jarvis\");\n    }\n}\n"
        "go" -> "main.go" to "package main\n\nimport \"fmt\"\n\nfunc main() {\n    fmt.Println(\"Namaste Jarvis\")\n}\n"
        "rs" -> "main.rs" to "fn main() {\n    println!(\"Namaste Jarvis\");\n}\n"
        "php" -> "index.php" to "<?php\necho \"Namaste Jarvis\\n\";\n"
        else -> (DEFAULT[key] ?: "main.txt") to ""
    }
}

/** Runs many languages through Wandbox (free, no key). Needs internet. */
object RemoteRunner {
    private val LANGS = mapOf("py" to "python", "js" to "javascript", "ts" to "typescript", "c" to "c", "cpp" to "c++", "java" to "java", "cs" to "c#", "go" to "go", "rs" to "rust",
        "php" to "php", "rb" to "ruby", "lua" to "lua", "pl" to "perl", "swift" to "swift", "sh" to "bash script", "sql" to "sqlite", "scala" to "scala", "hs" to "haskell",
        "kt" to "kotlin", "dart" to "dart", "r" to "r", "ex" to "elixir", "zig" to "zig", "d" to "d")
    class Out(val ok: Boolean, val text: String)
    @Volatile private var list: JSONArray? = null
    @Volatile private var listTime = 0L

    fun supports(key: String) = LANGS.containsKey(key)

    private fun http(method: String, url: String, body: String?): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 12000; c.readTimeout = 40000
            c.setRequestProperty("User-Agent", "Jarvis-Android")
            if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode
            return code to ((if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: "")
        } finally { try { c.disconnect() } catch (_: Exception) { } }
    }

    private fun compilers(): JSONArray {
        val l = list
        if (l != null && System.currentTimeMillis() - listTime < 6 * 3600_000L) return l
        val (code, txt) = http("GET", "https://wandbox.org/api/list.json", null)
        if (code !in 200..299) throw Exception("Could not load the runner service list ($code)")
        val a = JSONArray(txt); list = a; listTime = System.currentTimeMillis(); return a
    }

    private fun verKey(v: String): List<Int> = Regex("\\d+").findAll(v).map { it.value.toIntOrNull() ?: 0 }.toList()

    fun run(key: String, code: String, stdin: String): Out {
        val lang = LANGS[key] ?: return Out(false, "No runner is available for this language.")
        val arr = try { compilers() } catch (e: Exception) { return Out(false, "Could not reach the runner service: ${e.message}\n(Check your internet connection)") }
        val cands = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("language").equals(lang, true) }
            .sortedWith(Comparator { a, b ->
                val ha = Regex("head|nightly|trunk|pypy").containsMatchIn(a.optString("name")); val hb = Regex("head|nightly|trunk|pypy").containsMatchIn(b.optString("name"))
                if (ha != hb) return@Comparator if (ha) 1 else -1
                val va = verKey(a.optString("version")); val vb = verKey(b.optString("version"))
                for (i in 0 until maxOf(va.size, vb.size)) { val x = va.getOrElse(i) { 0 }; val y = vb.getOrElse(i) { 0 }; if (x != y) return@Comparator y.compareTo(x) }
                0
            }).take(3)
        if (cands.isEmpty()) return Out(false, "The runner service has no compiler for $lang right now.")
        var last = ""
        for (cdef in cands) {
            val name = cdef.optString("name")
            val body = JSONObject().put("compiler", name).put("code", code).put("stdin", stdin).put("save", false).toString()
            val (c, t) = try { http("POST", "https://wandbox.org/api/compile.json", body) } catch (e: Exception) { return Out(false, "Could not reach the runner service: ${e.message}") }
            if (c !in 200..299) { last = "service error $c ${t.take(100)}"; continue }
            val j = try { JSONObject(t) } catch (_: Exception) { last = t.take(150); continue }
            val sb = StringBuilder()
            val ce = j.optString("compiler_error").trim(); val po = j.optString("program_output"); val pe = j.optString("program_error").trim()
            if (ce.isNotEmpty()) sb.append("Compiler output / warnings:\n").append(ce).append("\n\n")
            if (po.isNotEmpty()) sb.append(po.trimEnd()).append('\n')
            if (pe.isNotEmpty()) sb.append("\nError output:\n").append(pe).append('\n')
            val ok = j.optString("status", "0") == "0" && j.optString("signal").isEmpty()
            sb.append("\n\u2014 ").append(if (ok) "poora hua" else "status ${j.optString("status")} ${j.optString("signal")}").append(" \u2022 ").append(cdef.optString("display-name", name))
            return Out(ok, sb.toString().trim())
        }
        return Out(false, "Code execution failed: $last")
    }
}

/** Tiny static web server so a created website works with real http links (also on the same Wi-Fi). */
class LocalServer(private val root: File) {
    @Volatile private var ss: ServerSocket? = null
    private val canon = root.canonicalPath

    fun alive(): Boolean = ss?.isClosed == false
    val port: Int get() = ss?.localPort ?: 0

    fun start(preferred: Int = 0): Int {
        val s = try { if (preferred > 0) ServerSocket(preferred, 30) else ServerSocket(0, 30) } catch (_: Exception) { ServerSocket(0, 30) }
        ss = s
        Thread { while (!s.isClosed) { try { val c = s.accept(); Thread { handle(c) }.start() } catch (_: Exception) { break } } }.start()
        return s.localPort
    }
    fun stop() { try { ss?.close() } catch (_: Exception) { }; ss = null }

    private fun mime(n: String): String = when (n.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html; charset=utf-8"; "css" -> "text/css; charset=utf-8"; "js", "mjs" -> "application/javascript; charset=utf-8"; "json" -> "application/json; charset=utf-8"
        "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "gif" -> "image/gif"; "webp" -> "image/webp"; "svg" -> "image/svg+xml"; "ico" -> "image/x-icon"
        "mp3" -> "audio/mpeg"; "wav" -> "audio/wav"; "mp4" -> "video/mp4"; "webm" -> "video/webm"; "woff2" -> "font/woff2"; "woff" -> "font/woff"; "ttf" -> "font/ttf"
        "wasm" -> "application/wasm"; "txt", "md" -> "text/plain; charset=utf-8"; "xml" -> "application/xml"; else -> "application/octet-stream"
    }

    private fun handle(c: Socket) {
        try {
            c.soTimeout = 8000
            val rd = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val first = rd.readLine() ?: return
            while (true) { val h = rd.readLine() ?: break; if (h.isEmpty()) break }
            val parts = first.split(" ")
            if (parts.size < 2) return
            var path = try { java.net.URLDecoder.decode(parts[1].substringBefore('?').substringBefore('#'), "UTF-8") } catch (_: Exception) { "/" }
            if (path.endsWith("/")) path += "index.html"
            val f = File(root, path.trimStart('/')).canonicalFile
            val out = c.getOutputStream()
            if (!f.path.startsWith(canon) || !f.isFile) {
                val b = "404 Not Found".toByteArray()
                out.write(("HTTP/1.1 404 Not Found\r\nContent-Type: text/plain\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n").toByteArray()); out.write(b)
            } else {
                val bytes = f.readBytes()
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: ${mime(f.name)}\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n").toByteArray())
                if (parts[0] != "HEAD") out.write(bytes)
            }
            out.flush()
        } catch (_: Exception) { } finally { try { c.close() } catch (_: Exception) { } }
    }

    companion object {
        fun lanIp(): String? = try {
            java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }.firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address && it.isSiteLocalAddress }?.hostAddress
        } catch (_: Exception) { null }
    }
}

/** What kind of thing a project is, so Preview can offer the right actions (website, widget app, live wallpaper, automation app ...). */
class Kind2(val type: String, val label: String, val pkg: String, val component: String)

object ProjectKind {
    fun detect(p: RunnerStore.Proj): Kind2 {
        val mf = RunnerStore.files(p).firstOrNull { it.endsWith("AndroidManifest.xml") }
        if (mf != null) {
            val man = RunnerStore.read(p, mf)
            val pkg = RunnerStore.androidPackage(p)
            fun full(n: String) = if (n.startsWith(".")) pkg + n else if (n.contains('.')) n else "$pkg.$n"
            fun comp(tag: String, marker: String): String {
                for (m in Regex("<$tag\\b[^>]*android:name=\"([^\"]+)\"[\\s\\S]*?</$tag>", RegexOption.IGNORE_CASE).findAll(man)) if (m.value.contains(marker)) return full(m.groupValues[1])
                return ""
            }
            return when {
                man.contains("android.appwidget.provider") -> Kind2("widget", "Widget app", pkg, comp("receiver", "android.appwidget.provider"))
                man.contains("android.service.wallpaper.WallpaperService") -> Kind2("wallpaper", "Live wallpaper app", pkg, comp("service", "android.service.wallpaper.WallpaperService"))
                man.contains("BIND_ACCESSIBILITY_SERVICE") || man.contains("android.accessibilityservice.AccessibilityService") -> Kind2("automation", "Automation app", pkg, comp("service", "AccessibilityService"))
                man.contains("android.service.dreams.DreamService") -> Kind2("dream", "Screen-saver app", pkg, comp("service", "android.service.dreams.DreamService"))
                else -> Kind2("app", "Android app", pkg, "")
            }
        }
        if (RunnerStore.webEntry(p) != null) return Kind2("web", "Website / web app", "", "")
        return Kind2("program", RunnerStore.kindOf(p), "", "")
    }
}

/** Keeps one small web server per project alive (same port every time) so links stay usable. */
object ServerManager {
    private val servers = java.util.concurrent.ConcurrentHashMap<String, LocalServer>()

    fun ensure(p: RunnerStore.Proj): Int {
        servers[p.id]?.let { if (it.alive()) return it.port }
        val m = RunnerStore.meta(p)
        var want = m.optInt("port", 0)
        if (want <= 0) want = 18000 + (p.id.hashCode().let { if (it < 0) -it else it } % 2000)
        val s = LocalServer(p.dir)
        val port = s.start(want)
        servers[p.id] = s
        if (port != m.optInt("port", 0)) RunnerStore.mutate(p) { it.put("port", port) }
        return port
    }

    fun stop(p: RunnerStore.Proj) { servers.remove(p.id)?.stop() }

    /** (this phone link, same-Wi-Fi link or null) */
    fun urls(p: RunnerStore.Proj, entryOverride: String? = null): Pair<String, String?> {
        val port = ensure(p)
        val entry = (entryOverride ?: RunnerStore.webEntry(p))?.let { if (it == "index.html") "" else it } ?: ""
        val ip = LocalServer.lanIp()
        return "http://127.0.0.1:$port/$entry" to (if (ip != null) "http://$ip:$port/$entry" else null)
    }
}

/** Builds an installable APK by sending the project to a public GitHub repo whose Actions workflow compiles it and publishes the file as a release. */
class BuildFailed(msg: String, val log: String) : Exception(msg)

object ApkBuilder {
    private val sp get() = JarvisApp.app.getSharedPreferences("runner", 0)
    var token: String
        get() = sp.getString("gh", "") ?: ""
        set(v) { sp.edit().putString("gh", v.trim()).apply(); Backup.saveAsync(true) }

    private fun gh(tok: String, method: String, url: String, body: JSONObject? = null): Pair<Int, String> {
        val c = URL(if (url.startsWith("http")) url else "https://api.github.com$url").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 15000; c.readTimeout = 60000
            c.setRequestProperty("Authorization", "Bearer $tok"); c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28"); c.setRequestProperty("User-Agent", "Jarvis-Android")
            if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }
            val code = c.responseCode
            return code to ((if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: "")
        } finally { try { c.disconnect() } catch (_: Exception) { } }
    }

    private fun msg(t: String) = try { JSONObject(t).optString("message", t.take(150)) } catch (_: Exception) { t.take(150) }
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private val WORKFLOW = """name: Build APK
on:
  workflow_dispatch:
permissions:
  contents: write
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - name: Unpack project
        run: |
          find . -mindepth 1 -maxdepth 1 ! -name .git ! -name .github ! -name project.zip -exec rm -rf {} +
          unzip -oq project.zip
          rm -f project.zip
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.9'
      - name: Stable signing key
        env:
          GH_TOKEN: ${'$'}{{ github.token }}
        run: |
          mkdir -p ~/.android
          if gh release download jarvis-signing --repo ${'$'}{{ github.repository }} -p debug.keystore -D ~/.android --clobber; then
            echo "Restored the saved signing key"
          else
            keytool -genkeypair -keystore ~/.android/debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
            gh release create jarvis-signing ~/.android/debug.keystore --repo ${'$'}{{ github.repository }} --title "Signing key" --notes "Keeps the app signature stable so every new APK installs as an update."
          fi
      - name: Build
        run: |
          set -o pipefail
          for i in 1 2 3 4; do
            gradle assembleDebug --no-daemon 2>&1 | tee build.log && exit 0
            if grep -qE "Received status code 429|Could not GET|Could not download|timed out|Connection reset" build.log; then
              echo "Network problem (Maven), retry ${'$'}i"; sleep ${'$'}((i*40))
            else
              exit 1
            fi
          done
          exit 1
      - uses: softprops/action-gh-release@v2
        with:
          tag_name: apk-latest
          name: Installable APK
          files: app/build/outputs/apk/debug/app-debug.apk
"""

    fun appGradle(ns: String) = "plugins {\n    id 'com.android.application'\n    id 'org.jetbrains.kotlin.android'\n}\nandroid {\n    namespace '$ns'\n    compileSdk 34\n    defaultConfig {\n        applicationId '$ns'\n        minSdk 26\n        targetSdk 34\n        versionCode Integer.parseInt(System.getenv('GITHUB_RUN_NUMBER') ?: '1')\n        versionName '1.0'\n    }\n    compileOptions {\n        sourceCompatibility JavaVersion.VERSION_17\n        targetCompatibility JavaVersion.VERSION_17\n    }\n    kotlinOptions { jvmTarget = '17' }\n}\ndependencies {\n    implementation 'androidx.core:core-ktx:1.13.1'\n    implementation 'androidx.appcompat:appcompat:1.7.0'\n    implementation 'com.google.android.material:material:1.12.0'\n    implementation 'androidx.constraintlayout:constraintlayout:2.1.4'\n    implementation 'androidx.cardview:cardview:1.0.0'\n    implementation 'androidx.work:work-runtime-ktx:2.9.0'\n    implementation 'org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1'\n}\n"

    private const val ICON_XML = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<adaptive-icon xmlns:android=\"http://schemas.android.com/apk/res/android\">\n    <background android:drawable=\"@drawable/ic_launcher_bg\" />\n    <foreground android:drawable=\"@drawable/ic_launcher_fg\" />\n</adaptive-icon>\n"
    private const val ICON_BG = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<shape xmlns:android=\"http://schemas.android.com/apk/res/android\" android:shape=\"rectangle\">\n    <solid android:color=\"#20808D\" />\n</shape>\n"
    private const val ICON_FG = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<vector xmlns:android=\"http://schemas.android.com/apk/res/android\" android:width=\"108dp\" android:height=\"108dp\" android:viewportWidth=\"108\" android:viewportHeight=\"108\">\n    <path android:fillColor=\"#FFFFFF\" android:pathData=\"M54,32 A22,22 0 1,1 53.9,32 Z\" />\n</vector>\n"

    /** Real Android projects: short paths from the AI (AndroidManifest.xml, MainActivity.kt, res/...) are placed in app/src/main and Gradle files are added if missing. */
    private fun androidFiles(raw: Map<String, ByteArray>): LinkedHashMap<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var pkg: String? = null
        for ((k, v) in raw) if (k.endsWith("AndroidManifest.xml")) pkg = Regex("package=\"([\\w.]+)\"").find(String(v))?.groupValues?.get(1)
        if (pkg == null) for ((k, v) in raw) if (k.endsWith(".kt") || k.endsWith(".java")) { pkg = Regex("^\\s*package\\s+([\\w.]+)", RegexOption.MULTILINE).find(String(v))?.groupValues?.get(1); if (pkg != null) break }
        val ns = pkg ?: "app.jarvis.app"
        val keepAsIs = { k: String -> k.startsWith("app/") || k == "settings.gradle" || k == "settings.gradle.kts" || k == "build.gradle" || k == "build.gradle.kts" || k == "gradle.properties" || k.startsWith("gradle/") }
        for ((k, v) in raw) {
            if (k.equals("preview.html", true)) continue
            var path = k; var data = v
            if (!keepAsIs(k)) path = when {
                k.endsWith("AndroidManifest.xml") -> "app/src/main/AndroidManifest.xml"
                k.endsWith(".kt") || k.endsWith(".java") -> "app/src/main/java/" + (Regex("^\\s*package\\s+([\\w.]+)", RegexOption.MULTILINE).find(String(v))?.groupValues?.get(1) ?: ns).replace('.', '/') + "/" + k.substringAfterLast('/')
                else -> "app/src/main/$k"
            }
            if (path.endsWith("AndroidManifest.xml")) data = String(v).replace(Regex("\\s+package=\"[\\w.]+\""), "").toByteArray()
            if (path.endsWith(".xml") && path.startsWith("app/src/main/")) data = XmlFix.repair(String(data)).toByteArray()
            out[path] = data
        }
        if ("settings.gradle" !in out && "settings.gradle.kts" !in out) out["settings.gradle"] = "pluginManagement { repositories { google(); maven { url \"https://maven-central.storage-download.googleapis.com/maven2/\" }; mavenCentral(); gradlePluginPortal() } }\ndependencyResolutionManagement { repositories { google(); maven { url \"https://maven-central.storage-download.googleapis.com/maven2/\" }; mavenCentral() } }\nrootProject.name = \"JarvisApp\"\ninclude ':app'\n".toByteArray()
        if ("build.gradle" !in out && "build.gradle.kts" !in out) out["build.gradle"] = "plugins {\n    id 'com.android.application' version '8.5.2' apply false\n    id 'org.jetbrains.kotlin.android' version '1.9.24' apply false\n}\n".toByteArray()
        if ("gradle.properties" !in out) out["gradle.properties"] = "org.gradle.jvmargs=-Xmx2048m\nandroid.useAndroidX=true\nandroid.nonTransitiveRClass=true\nsystemProp.org.gradle.internal.repository.max.retries=10\nsystemProp.org.gradle.internal.repository.initial.backoff=2000\n".toByteArray()
        if ("app/build.gradle" !in out && "app/build.gradle.kts" !in out) out["app/build.gradle"] = appGradle(ns).toByteArray()
        val man = out["app/src/main/AndroidManifest.xml"]?.let { String(it) } ?: ""
        for (nm in listOf("ic_launcher", "ic_launcher_round")) if (man.contains("@mipmap/$nm") && "app/src/main/res/mipmap-anydpi-v26/$nm.xml" !in out && out.keys.none { it.contains("/mipmap") && it.contains(nm) }) {
            out["app/src/main/res/mipmap-anydpi-v26/$nm.xml"] = ICON_XML.toByteArray()
            out["app/src/main/res/drawable/ic_launcher_bg.xml"] = ICON_BG.toByteArray(); out["app/src/main/res/drawable/ic_launcher_fg.xml"] = ICON_FG.toByteArray()
        }
        return out
    }

    private fun webWrapper(appName: String, appId: String): Map<String, String> = linkedMapOf(
        "settings.gradle" to "pluginManagement { repositories { google(); maven { url \"https://maven-central.storage-download.googleapis.com/maven2/\" }; mavenCentral(); gradlePluginPortal() } }\ndependencyResolutionManagement { repositories { google(); maven { url \"https://maven-central.storage-download.googleapis.com/maven2/\" }; mavenCentral() } }\nrootProject.name = \"WebApp\"\ninclude ':app'\n",
        "build.gradle" to "plugins {\n    id 'com.android.application' version '8.5.2' apply false\n    id 'org.jetbrains.kotlin.android' version '1.9.24' apply false\n}\n",
        "gradle.properties" to "org.gradle.jvmargs=-Xmx2048m\nandroid.useAndroidX=true\nandroid.nonTransitiveRClass=true\nsystemProp.org.gradle.internal.repository.max.retries=10\nsystemProp.org.gradle.internal.repository.initial.backoff=2000\n",
        "app/build.gradle" to appGradle(appId).replace("'$appId'", "'$appId'"),
        "app/src/main/AndroidManifest.xml" to "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">\n    <uses-permission android:name=\"android.permission.INTERNET\" />\n    <application android:label=\"${esc(appName)}\" android:usesCleartextTraffic=\"true\" android:allowBackup=\"true\" android:theme=\"@android:style/Theme.DeviceDefault.NoActionBar\">\n        <activity android:name=\".MainActivity\" android:exported=\"true\" android:configChanges=\"orientation|screenSize|keyboardHidden\">\n            <intent-filter>\n                <action android:name=\"android.intent.action.MAIN\" />\n                <category android:name=\"android.intent.category.LAUNCHER\" />\n            </intent-filter>\n        </activity>\n    </application>\n</manifest>\n",
        "app/src/main/java/" + appId.replace('.', '/') + "/MainActivity.java" to "package $appId;\n\nimport android.app.Activity;\nimport android.os.Bundle;\nimport android.webkit.WebChromeClient;\nimport android.webkit.WebSettings;\nimport android.webkit.WebView;\nimport android.webkit.WebViewClient;\n\npublic class MainActivity extends Activity {\n    private WebView w;\n\n    @Override\n    protected void onCreate(Bundle b) {\n        super.onCreate(b);\n        w = new WebView(this);\n        setContentView(w);\n        WebSettings s = w.getSettings();\n        s.setJavaScriptEnabled(true);\n        s.setDomStorageEnabled(true);\n        s.setAllowFileAccess(true);\n        s.setMediaPlaybackRequiresUserGesture(false);\n        w.setWebViewClient(new WebViewClient());\n        w.setWebChromeClient(new WebChromeClient());\n        w.loadUrl(\"file:///android_asset/www/index.html\");\n    }\n\n    @Override\n    public void onBackPressed() {\n        if (w.canGoBack()) w.goBack(); else super.onBackPressed();\n    }\n}\n")

    private fun gitSha(b: ByteArray): String {
        val md = java.security.MessageDigest.getInstance("SHA-1"); md.update("blob ${b.size}\u0000".toByteArray()); md.update(b)
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Removes files from the project's GitHub copy (source/...) and checks each one is really gone. Returns a plain report ("" when there is no repository). */
    fun deleteRemote(p: RunnerStore.Proj, tok: String, rels: List<String>): String {
        val saved = RunnerStore.repoOf(p)
        if (!saved.contains('/') || tok.isBlank() || rels.isEmpty()) return ""
        val owner = saved.substringBefore('/'); val repo = saved.substringAfter('/')
        val gone = ArrayList<String>(); val absent = ArrayList<String>(); val failed = ArrayList<String>()
        for (rel in rels) {
            if (rel.isBlank() || rel.contains("..")) continue
            val enc = ("source/" + rel).split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            var done = false; var was = false; var why = ""
            for (attempt in 0 until 4) {
                val (gc, gt) = gh(tok, "GET", "/repos/$owner/$repo/contents/$enc")
                if (gc == 404) { if (attempt == 0) absent.add(rel) else done = true; break }
                if (gc != 200) { why = "$gc ${msg(gt)}"; Thread.sleep(2000L * (attempt + 1)); continue }
                was = true
                val sha = try { JSONObject(gt).optString("sha") } catch (_: Exception) { "" }
                val (dc, dt) = gh(tok, "DELETE", "/repos/$owner/$repo/contents/$enc", JSONObject().put("message", "remove source/$rel").put("sha", sha))
                if (dc !in 200..299) { why = "$dc ${msg(dt)}"; Thread.sleep(3000L * (attempt + 1)) }
            }
            if (done) gone.add(rel) else if (rel !in absent) failed.add("$rel ($why)")
        }
        val sb = StringBuilder("GitHub jaanch: ")
        if (gone.isNotEmpty()) sb.append("hataai aur confirm ki: ").append(gone.joinToString(", ")).append(". ")
        if (absent.isNotEmpty()) sb.append("pehle se wahan nahi thi: ").append(absent.joinToString(", ")).append(". ")
        if (failed.isNotEmpty()) sb.append("NAHI hat payi (aap GitHub par jaakar haath se hata dijiye): ").append(failed.joinToString("; "))
        return sb.toString().trim()
    }

    private fun putFile(tok: String, owner: String, repo: String, path: String, bytes: ByteArray, checkExisting: Boolean) {
        val enc = path.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        var sha: String? = null
        if (checkExisting) {
            val (gc, gt) = gh(tok, "GET", "/repos/$owner/$repo/contents/$enc")
            if (gc == 200) { sha = try { JSONObject(gt).optString("sha") } catch (_: Exception) { null }; if (sha == gitSha(bytes)) return }
        }
        val body = JSONObject().put("message", "update $path").put("content", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
        if (!sha.isNullOrEmpty()) body.put("sha", sha)
        var last = ""
        for (attempt in 0 until 5) {
            val (c, t) = gh(tok, "PUT", "/repos/$owner/$repo/contents/$enc", body)
            if (c in 200..299) return
            last = "$c ${msg(t)}"
            if (c == 403 || c == 429 || c == 409 || c in 500..599) Thread.sleep(4000L * (attempt + 1)) else break
        }
        throw Exception("Could not upload the file ($path): $last")
    }

    private fun latestRunId(tok: String, owner: String, repo: String): Long {
        val (c, t) = gh(tok, "GET", "/repos/$owner/$repo/actions/runs?per_page=1")
        if (c !in 200..299) return 0L
        return try { JSONObject(t).optJSONArray("workflow_runs")?.optJSONObject(0)?.optLong("id") ?: 0L } catch (_: Exception) { 0L }
    }

    /** Last error lines of a failed build, so the AI can fix the code. */
    private fun failLog(tok: String, owner: String, repo: String, runId: Long): String {
        try {
            val (c, t) = gh(tok, "GET", "/repos/$owner/$repo/actions/runs/$runId/jobs")
            if (c !in 200..299) return ""
            val jid = JSONObject(t).optJSONArray("jobs")?.optJSONObject(0)?.optLong("id") ?: return ""
            val u = URL("https://api.github.com/repos/$owner/$repo/actions/jobs/$jid/logs").openConnection() as HttpURLConnection
            u.instanceFollowRedirects = false; u.connectTimeout = 15000; u.readTimeout = 30000
            u.setRequestProperty("Authorization", "Bearer $tok"); u.setRequestProperty("Accept", "application/vnd.github+json"); u.setRequestProperty("User-Agent", "Jarvis-Android")
            val loc = if (u.responseCode in 300..399) u.getHeaderField("Location") else null
            val text: String = if (loc != null) {
                val l = URL(loc).openConnection() as HttpURLConnection
                l.connectTimeout = 15000; l.readTimeout = 30000
                try { l.inputStream.bufferedReader().use { it.readText() } } finally { l.disconnect() }
            } else u.inputStream.bufferedReader().use { it.readText() }
            val lines = text.lines().map { it.replace(Regex("^\\d{4}-\\d\\d-\\d\\dT[\\d:.]+Z "), "") }
            val rx = Regex("^e: |\\.(kt|java|xml|gradle):\\d+|error:|FAILED|went wrong|Caused by|Execution failed|Exception|unresolved|cannot find|not found|invalid|AAPT|aapt|Manifest|does not exist", RegexOption.IGNORE_CASE)
            val keep = lines.filter { rx.containsMatchIn(it) && !it.contains("##[") }.distinct()
            return (if (keep.isNotEmpty()) keep.takeLast(60) else lines.takeLast(50)).joinToString("\n").take(7000)
        } catch (_: Exception) { return "" }
    }

    /** Returns the installable APK link. Reuses the project's GitHub repo when it already has one (updates). */

        // ---------- private GitHub backup of every project (files, details, chat) ----------
    private const val VAULT = "jarvis-vault"
    @Volatile private var lastSync = 0L

    private fun zipOf(files: Map<String, ByteArray>, extra: Map<String, ByteArray>): ByteArray {
        val bo = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bo).use { z -> for ((k, v) in files + extra) { z.putNextEntry(java.util.zip.ZipEntry(k)); z.write(v); z.closeEntry() } }
        return bo.toByteArray()
    }

    private fun ensureVault(tok: String, owner: String) {
        if (gh(tok, "GET", "/repos/$owner/$VAULT").first == 200) return
        val (c2, t2) = gh(tok, "POST", "/user/repos", JSONObject().put("name", VAULT).put("private", true).put("auto_init", true).put("description", "Private backup of your Jarvis projects and chats"))
        if (c2 !in 200..299 && !(c2 == 422 && t2.contains("already exists"))) throw Exception("Could not create the private backup repository ($c2): ${msg(t2)}. The token needs repo and workflow permissions.")
        Thread.sleep(2500)
    }

    private fun login(tok: String): String {
        val (c, t) = gh(tok, "GET", "/user")
        if (c == 401) throw Exception("The GitHub token is invalid or has expired")
        if (c !in 200..299) throw Exception("GitHub error $c: ${msg(t)}")
        return JSONObject(t).getString("login")
    }

    /** Saves every project (files, number, details, its own chat) into one private repository, so nothing is lost if the phone or the token is. */
    fun syncVault(tok: String, log: (String) -> Unit = {}): String {
        val owner = login(tok)
        ensureVault(tok, owner)
        val arr = JSONArray(); var budget = 12L * 1024 * 1024
        for (p in RunnerStore.list()) {
            val fs = RunnerStore.files(p); if (fs.isEmpty()) continue
            val m = RunnerStore.meta(p)
            val files = JSONObject()
            for (f in fs) { val b = try { RunnerStore.safe(p, f).readBytes() } catch (_: Exception) { continue }; if (b.size > 2_000_000 || budget - b.size < 0) continue; budget -= b.size; files.put(f, android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)) }
            val o = JSONObject().put("num", m.optInt("num")).put("name", p.name).put("repo", RunnerStore.repoOf(p)).put("kind", m.optString("kind")).put("desc", m.optString("desc"))
                .put("created", m.optLong("created")).put("updated", m.optLong("updated")).put("links", m.optJSONArray("links") ?: JSONArray()).put("files", files)
            m.optString("pchat").takeIf { it.isNotBlank() }?.let { ChatStore.rawJson(it) }?.let { o.put("chat", JSONObject(it)) }
            arr.put(o)
        }
        Backup.exportBlob()?.let { putFile(tok, owner, VAULT, "backup.bin", it, true) }
        putFile(tok, owner, VAULT, "vault.json", JSONObject().put("v", 1).put("saved", System.currentTimeMillis()).put("projects", arr).toString().toByteArray(), true)
        lastSync = System.currentTimeMillis()
        return "Saved ${arr.length()} project(s) to your private GitHub backup."
    }

    fun syncAsync(force: Boolean) {
        val t = token; if (t.isBlank()) return
        if (!force && System.currentTimeMillis() - lastSync < 180_000L) return
        lastSync = System.currentTimeMillis()
        Thread { try { syncVault(t) } catch (_: Exception) { } }.start()
    }

    private fun getRaw(tok: String, owner: String, repo: String, path: String): ByteArray? {
        val c = URL("https://api.github.com/repos/$owner/$repo/contents/$path").openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 15000; c.readTimeout = 60000
            c.setRequestProperty("Authorization", "Bearer $tok"); c.setRequestProperty("Accept", "application/vnd.github.raw+json"); c.setRequestProperty("User-Agent", "Jarvis-Android")
            if (c.responseCode in 200..299) c.inputStream.use { it.readBytes() } else null
        } catch (_: Exception) { null } finally { try { c.disconnect() } catch (_: Exception) { } }
    }

    /** Brings back the projects (with their numbers, details and own chats) from the private backup. */
    private fun restoreVault(tok: String, owner: String, log: (String) -> Unit): Int {
        val raw = getRaw(tok, owner, VAULT, "vault.json") ?: return 0
        val arr = try { JSONObject(String(raw)).optJSONArray("projects") } catch (_: Exception) { null } ?: return 0
        var added = 0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val repo = o.optString("repo"); val created = o.optLong("created")
            val dup = RunnerStore.list().any { (repo.isNotBlank() && RunnerStore.repoOf(it) == repo) || (created > 0 && RunnerStore.meta(it).optLong("created") == created) }
            val files = o.optJSONObject("files")
            if (dup || files == null || files.length() == 0) continue
            log("Restoring ${o.optString("name")}...")
            val p = RunnerStore.create(o.optString("name").ifBlank { "Project" })
            for (k in files.keys()) { val f = RunnerStore.safe(p, k); f.parentFile?.mkdirs(); f.writeBytes(android.util.Base64.decode(files.getString(k), android.util.Base64.DEFAULT)) }
            if (repo.isNotBlank()) RunnerStore.setRepo(p, repo)
            val want = o.optInt("num")
            val free = want > 0 && RunnerStore.list().none { RunnerStore.num(it) == want && it.id != p.id }
            RunnerStore.mutate(p) { m ->
                if (created > 0) m.put("created", created)
                m.put("kind", o.optString("kind")).put("desc", o.optString("desc"))
                if (free) m.put("num", want)
                o.optJSONArray("links")?.let { m.put("links", it) }
            }
            o.optJSONObject("chat")?.let { ch -> ChatStore.importRaw(ch.toString(), p.id)?.let { id -> RunnerStore.mutate(p) { m -> m.put("pchat", id) } } }
            added++
        }
        return added
    }

    fun hasKeyBackup(tok: String): Boolean = try { gh(tok, "GET", "/repos/${login(tok)}/$VAULT/contents/backup.bin").first == 200 } catch (_: Exception) { false }

    /** Brings back API keys and settings from the password-encrypted copy in the private repository. */
    fun restoreKeys(tok: String, pw: String): String {
        val raw = getRaw(tok, login(tok), VAULT, "backup.bin") ?: return "No encrypted key backup was found on GitHub. It is saved only when a backup password is set."
        return try { Backup.importBlob(raw, pw) } catch (e: Exception) { "Restore failed: ${e.message}" }
    }

    /** One step: check the token, create the private backup repository, restore anything missing on this phone, and save the current state. */
    fun connect(tok: String, log: (String) -> Unit): String {
        val owner = login(tok)
        token = tok
        ensureVault(tok, owner)
        val msgImport = importProjects(tok, log)
        try { syncVault(tok, log) } catch (_: Exception) { }
        return "GitHub connected as $owner. $msgImport"
    }

    /** Downloads a public repository as a zip (no login needed for public repos). */
    private fun zipball(tok: String, owner: String, repo: String): ByteArray {
        for (useTok in listOf(false, true)) {
            val c = URL("https://api.github.com/repos/$owner/$repo/zipball").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15000; c.readTimeout = 60000; c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", "Jarvis-Android"); c.setRequestProperty("Accept", "application/vnd.github+json")
                if (useTok) c.setRequestProperty("Authorization", "Bearer $tok")
                if (c.responseCode in 200..299) return c.inputStream.use { it.readBytes() }
            } catch (_: Exception) { } finally { try { c.disconnect() } catch (_: Exception) { } }
        }
        throw Exception("Could not download $repo")
    }

    /** Brings back every project Jarvis ever uploaded to this GitHub account (repositories named jarvis-app-*). Chats and keys are not stored there. */
    fun importProjects(tok: String, log: (String) -> Unit): String {
        val (c1, t1) = gh(tok, "GET", "/user")
        if (c1 == 401) throw Exception("The GitHub token is invalid or has expired")
        if (c1 !in 200..299) throw Exception("GitHub error $c1: ${msg(t1)}")
        val owner = JSONObject(t1).getString("login")
        val fromVault = try { restoreVault(tok, owner, log) } catch (_: Exception) { 0 }
        val repos = ArrayList<String>()
        var page = 1
        while (page <= 5) {
            val (c, t) = gh(tok, "GET", "/user/repos?per_page=100&page=$page&sort=updated&affiliation=owner")
            if (c !in 200..299) throw Exception("GitHub error $c: ${msg(t)}")
            val a = JSONArray(t)
            for (i in 0 until a.length()) { val o = a.getJSONObject(i); val n = o.optString("name"); if (n != VAULT && (n.startsWith("jarvis-app-") || o.optString("description").startsWith("App built by Jarvis"))) repos.add(n) }
            if (a.length() < 100) break
            page++
        }
        if (repos.isEmpty()) return if (fromVault > 0) "Restored $fromVault project(s) with their chats from your private backup." else "No saved projects were found on the GitHub account $owner yet."
        val have = RunnerStore.list().map { RunnerStore.repoOf(it) }.toSet()
        var added = 0; var skipped = 0
        for (repo in repos) {
            if ("$owner/$repo" in have) { skipped++; continue }
            log("Downloading $repo...")
            val files = LinkedHashMap<String, ByteArray>()
            try {
                java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(zipball(tok, owner, repo))).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        if (e.isDirectory) continue
                        val rel = e.name.substringAfter('/', "")
                        if (rel.isEmpty() || rel.split('/').any { it.startsWith(".") }) continue
                        files[rel] = z.readBytes()
                    }
                }
            } catch (e: Exception) { log("Skipped $repo: ${e.message}"); continue }
            files["project.zip"]?.let { nz ->
                files.remove("project.zip")
                try { java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(nz)).use { z -> while (true) { val e = z.nextEntry ?: break; if (e.isDirectory || e.name.startsWith(".jarvis/")) continue; files[e.name] = z.readBytes() } } } catch (_: Exception) { }
            }
            val www = "app/src/main/assets/www/"
            val web = files.keys.any { it.startsWith(www) }
            val out = LinkedHashMap<String, ByteArray>()
            if (web) { for ((k, v) in files) if (k.startsWith(www)) out[k.removePrefix(www)] = v } else out.putAll(files)
            if (out.isEmpty()) continue
            var name = repo.removePrefix("jarvis-app-").removePrefix("jarvis-")
            files.entries.firstOrNull { it.key.endsWith("res/values/strings.xml") }?.let { en -> Regex("<string\\s+name=\"app_name\"[^>]*>([^<]{2,40})</string>").find(String(en.value))?.groupValues?.get(1)?.trim()?.let { name = it } }
            if (web) out["index.html"]?.let { Regex("<title>([^<]{2,40})</title>", RegexOption.IGNORE_CASE).find(String(it))?.groupValues?.get(1)?.trim()?.let { t -> name = t } }
            val p = RunnerStore.create(name)
            for ((k, v) in out) { val f = RunnerStore.safe(p, k); f.parentFile?.mkdirs(); f.writeBytes(v) }
            RunnerStore.setRepo(p, "$owner/$repo")
            RunnerStore.touch(p, "Restored from GitHub")
            added++
        }
        Backup.saveAsync(true)
        return "Restored ${added + fromVault} project(s)" + (if (fromVault > 0) " ($fromVault with their chats from your private backup)" else "") + (if (skipped > 0) ", $skipped already on this phone" else "") + ". API keys are never stored on GitHub."
    }

    /** Coder: finds or creates THE repository of this project (one project = one repo) and returns owner, repo and whether it already existed. */
    private fun ensureRepo(p: RunnerStore.Proj, tok: String, log: (String) -> Unit): Triple<String, String, Boolean> {
        val (c1, t1) = gh(tok, "GET", "/user")
        if (c1 == 401) throw Exception("The GitHub token is invalid or has expired")
        if (c1 !in 200..299) throw Exception("GitHub error $c1: ${msg(t1)}")
        val owner = JSONObject(t1).getString("login")
        val saved = RunnerStore.repoOf(p)
        val nameSlug = p.name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(28).trim('-').ifEmpty { "project" }
        val derived = "jarvis-$nameSlug-${p.id}"
        val legacy = "jarvis-app-" + p.id
        var repo = derived
        var existing = false
        if (saved.startsWith("$owner/")) { repo = saved.substringAfter('/'); existing = true }
        else if (gh(tok, "GET", "/repos/$owner/$legacy").first == 200) { repo = legacy; existing = true; RunnerStore.setRepo(p, "$owner/$legacy") }
        else if (gh(tok, "GET", "/repos/$owner/$derived").first == 200) { existing = true; RunnerStore.setRepo(p, "$owner/$derived") }
        if (!existing) {
            log("Creating repository: $owner/$repo")
            val (c2, t2) = gh(tok, "POST", "/user/repos", JSONObject().put("name", repo).put("private", false).put("auto_init", true).put("description", "App built by Jarvis: ${p.name.take(60)}"))
            if (c2 == 422 && t2.contains("already exists")) existing = true
            else if (c2 !in 200..299) throw Exception("Could not create the repository ($c2): ${msg(t2)}. The token needs repo and workflow permissions.")
            RunnerStore.setRepo(p, "$owner/$repo")
            if (!existing) Thread.sleep(2500)
        }
        return Triple(owner, repo, existing)
    }

    /** Coder: keeps the project's own repository in step with the project. Creates it the first time, then uploads the current source files (source/...). It does not build an APK. */
    fun pushSource(p: RunnerStore.Proj, tok: String, log: (String) -> Unit): String {
        val raw = LinkedHashMap<String, ByteArray>()
        for (f in RunnerStore.files(p)) raw[f] = RunnerStore.safe(p, f).readBytes()
        if (raw.isEmpty()) throw Exception("The project is empty")
        if (raw.size > 300) throw Exception("Too many files to upload (${raw.size})")
        val (owner, repo, _) = ensureRepo(p, tok, log)
        for ((k, v) in raw) {
            if (!p.dir.isDirectory) throw Exception("The project was deleted; upload stopped")
            putFile(tok, owner, repo, "source/$k", v, true)
        }
        return "https://github.com/$owner/$repo"
    }

    fun build(p: RunnerStore.Proj, tok: String, log: (String) -> Unit): String {
        val raw = LinkedHashMap<String, ByteArray>()
        for (f in RunnerStore.files(p)) raw[f] = RunnerStore.safe(p, f).readBytes()
        if (raw.isEmpty()) throw Exception("The project is empty")
        val slug = p.name.lowercase().replace(Regex("[^a-z0-9]+"), "").take(16).ifEmpty { "app" }.let { if (it[0].isDigit()) "a$it" else it }
        val all: LinkedHashMap<String, ByteArray>
        if (RunnerStore.isAndroidProject(p)) all = androidFiles(raw) else {
            val entry = RunnerStore.webEntry(p) ?: throw Exception("An APK needs an index.html (website) file")
            all = LinkedHashMap()
            for ((k, v) in webWrapper(p.name, "app.jarvis.$slug")) all[k] = v.toByteArray()
            for ((k, v) in raw) all["app/src/main/assets/www/$k"] = v
            if (entry != "index.html") all["app/src/main/assets/www/index.html"] = raw[entry]!!
        }
        if (all.size > 2000) throw Exception("Too many files (${all.size})")
        log("Connecting to GitHub...")
        val (c1, t1) = gh(tok, "GET", "/user")
        if (c1 == 401) throw Exception("The GitHub token is invalid or has expired")
        if (c1 !in 200..299) throw Exception("GitHub error $c1: ${msg(t1)}")
        val owner = JSONObject(t1).getString("login")
        // one project = one repo, always the same one: remembered in the project, and also found again by its fixed name
        val saved = RunnerStore.repoOf(p)
        // a new project gets its own new repository, named after the project (jarvis-<name>-<id>); an existing project always keeps the repository it already has
        val nameSlug = p.name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(28).trim('-').ifEmpty { "project" }
        val derived = "jarvis-$nameSlug-${p.id}"
        val legacy = "jarvis-app-" + p.id
        var repo = derived
        var existing = false
        if (saved.startsWith("$owner/")) { repo = saved.substringAfter('/'); existing = true }
        else if (gh(tok, "GET", "/repos/$owner/$legacy").first == 200) { repo = legacy; existing = true; RunnerStore.setRepo(p, "$owner/$legacy") }
        else if (gh(tok, "GET", "/repos/$owner/$derived").first == 200) { existing = true; RunnerStore.setRepo(p, "$owner/$derived") }
        if (!existing) {
            log("Creating repository: $owner/$repo")
            val (c2, t2) = gh(tok, "POST", "/user/repos", JSONObject().put("name", repo).put("private", false).put("auto_init", true).put("description", "App built by Jarvis: ${p.name.take(60)}"))
            if (c2 == 422 && t2.contains("already exists")) existing = true
            else if (c2 !in 200..299) throw Exception("Could not create the repository ($c2): ${msg(t2)}. The token needs repo and workflow permissions.")
            RunnerStore.setRepo(p, "$owner/$repo")
            if (!existing) Thread.sleep(2500)
        }
        if (existing) log("Updating the existing repository: $owner/$repo")
        val prev = if (existing) latestRunId(tok, owner, repo) else 0L
        if (!p.dir.isDirectory) throw Exception("The project was deleted; build stopped")
        val pm = RunnerStore.meta(p)
        val extra = mapOf(".jarvis/meta.json" to JSONObject().put("name", p.name).put("num", pm.optInt("num")).put("desc", pm.optString("desc")).put("kind", pm.optString("kind")).put("created", pm.optLong("created")).toString().toByteArray())
        val zip = zipOf(all, extra)
        log("Uploading the project as one package (${all.size} files, ${zip.size / 1024} KB)...")
        putFile(tok, owner, repo, "project.zip", zip, existing)
        putFile(tok, owner, repo, ".github/workflows/build.yml", WORKFLOW.toByteArray(), existing)
        log("Starting build...")
        var started = false
        for (i in 0 until 8) {
            val (dc, dt) = gh(tok, "POST", "/repos/$owner/$repo/actions/workflows/build.yml/dispatches", JSONObject().put("ref", "main"))
            if (dc in 200..299) { started = true; break }
            if (i == 7) throw Exception("The build could not be started ($dc): ${msg(dt)}")
            Thread.sleep(3000)
        }
        if (!started) throw Exception("The build could not be started")
        val t0 = System.currentTimeMillis()
        while (true) {
            if (System.currentTimeMillis() - t0 > 15 * 60_000L) throw Exception("The build is taking longer than 15 minutes. Check: https://github.com/$owner/$repo/actions")
            Thread.sleep(8000)
            if (!p.dir.isDirectory) throw Exception("The project was deleted; build stopped")
            val (c, t) = gh(tok, "GET", "/repos/$owner/$repo/actions/runs?per_page=3")
            if (c !in 200..299) continue
            val runs = try { JSONObject(t).optJSONArray("workflow_runs") } catch (_: Exception) { null }
            val r = runs?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optLong("id") > prev } }
            if (r == null) { log("Waiting for the build to start..."); continue }
            if (r.optString("status") == "completed") {
                if (r.optString("conclusion") == "success") break
                throw BuildFailed("Build fail hui. Logs: ${r.optString("html_url")}", failLog(tok, owner, repo, r.optLong("id")))
            }
            log("Build in progress... ${(System.currentTimeMillis() - t0) / 1000}s")
        }
        try { syncAsync(true) } catch (_: Exception) { }
        return "https://github.com/$owner/$repo/releases/download/apk-latest/app-debug.apk"
    }
}

/** The Jarvis Code Runner screen: files, Run (output), Preview (with options that fit the kind of project), APK, and the project's AI chat. */
class CodeRunnerView(private val act: Activity, private val onAi: (RunnerStore.Proj) -> Unit) : FrameLayout(act) {
    private val BG = 0xFFFAFAFA.toInt(); private val TEXT = 0xFF13343B.toInt(); private val DIM = 0xFF6B7B80.toInt()
    private val LINE = 0xFFE4E4E0.toInt(); private val ACCENT = 0xFF20808D.toInt()

    private fun dp(n: Int) = (n * act.resources.displayMetrics.density).toInt()
    private fun round(fill: Int, stroke: Int, r: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke) }
    private fun dlg() = AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
    private fun toast(s: String) = Toast.makeText(act, s, Toast.LENGTH_LONG).show()
    private fun pill(label: String, primary: Boolean = false, f: () -> Unit) = TextView(act).apply {
        text = label; textSize = 13f; typeface = Typeface.create("sans-serif", if (primary) Typeface.BOLD else Typeface.NORMAL)
        setTextColor(if (primary) 0xFFFFFFFF.toInt() else TEXT); gravity = Gravity.CENTER; setPadding(dp(12), dp(9), dp(12), dp(9))
        background = round(if (primary) ACCENT else 0xFFFFFFFF.toInt(), if (primary) 0 else LINE, 18); isClickable = true; setOnClickListener { f() }
    }
    private fun input(hint: String) = EditText(act).apply {
        setTextColor(0xFF000000.toInt()); setHintTextColor(DIM); this.hint = hint; textSize = 15f; setSingleLine(true)
        background = round(0xFFF6F6F3.toInt(), LINE, 12); setPadding(dp(14), dp(10), dp(14), dp(10))
    }
    private fun holder(v: View) = FrameLayout(act).apply { setPadding(dp(20), dp(8), dp(20), dp(4)); addView(v, FrameLayout.LayoutParams(-1, -2)) }

    private var proj: RunnerStore.Proj? = null
    private var cur = ""
    private var focus: String? = null
    private var previewUrl = ""
    private var lanUrl: String? = null
    private var web: WebView? = null
    private var fixTries = 0
    private val busyIds = HashSet<String>()
    private var liveOn = false
    private var lastLive = 0L
    private lateinit var headRow: LinearLayout
    private lateinit var rootCol: LinearLayout
    private lateinit var previewBar: LinearLayout
    private var embedded = false
    private var waitPreview = false
    private lateinit var actsRow: LinearLayout
    private val actTabs = ArrayList<TextView>()

    private val title = TextView(act).apply { setTextColor(TEXT); textSize = 19f; typeface = Typeface.create("sans-serif", Typeface.BOLD); text = "Jarvis Code Runner" }
    private val subtitle = TextView(act).apply { setTextColor(DIM); textSize = 11.5f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val statusTv = TextView(act).apply { textSize = 12.5f; setPadding(dp(12), dp(7), dp(12), dp(7)); visibility = View.GONE }
    private val tabs = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
    private val editor = EditText(act).apply {
        typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(0xFF111111.toInt()); setHintTextColor(DIM); gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        background = round(0xFFFFFFFF.toInt(), LINE, 12); setPadding(dp(10), dp(10), dp(10), dp(10)); hint = "Write code here, or ask the AI to generate it"
    }
    private val stdin = EditText(act).apply {
        typeface = Typeface.MONOSPACE; textSize = 12.5f; setTextColor(0xFF111111.toInt()); setHintTextColor(DIM); hint = "Input (stdin) - agar program input maange"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        background = round(0xFFFFFFFF.toInt(), LINE, 10); setPadding(dp(10), dp(8), dp(10), dp(8)); minLines = 1; maxLines = 3
    }
    private val outTv = TextView(act).apply { typeface = Typeface.MONOSPACE; textSize = 12.5f; setTextColor(0xFF111111.toInt()); setTextIsSelectable(true); setPadding(dp(12), dp(10), dp(12), dp(10)) }
    private val outScroll = ScrollView(act).apply { background = round(0xFFFFFFFF.toInt(), LINE, 12); visibility = View.GONE }
    private val usePane = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(4), dp(4), dp(4)) }
    private val useScroll = ScrollView(act).apply { visibility = View.GONE }
    private val codePane = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private val previewPane = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }

    init {
        isClickable = true; isFocusable = true; setBackgroundColor(BG); fitsSystemWindows = true
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(pill("Back") { onBack() })
        val tt = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        tt.addView(title); tt.addView(subtitle)
        head.addView(tt, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12); rightMargin = dp(8) })
        head.addView(pill("AI Chat", true) { proj?.let { flush(); onAi(it) } ?: toast("Open a project first") })
        col.addView(head)
        headRow = head; rootCol = col
        col.addView(statusTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val acts = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val gp = { LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) } }
        fun tab(label: String, f: () -> Unit): TextView = pill(label, false, f).apply { textSize = 12f; setPadding(dp(4), dp(8), dp(4), dp(8)) }
        val tabList = listOf(tab("Code") { flush(); mode(0) }, tab("Run") { doRun(false) }, tab("Preview") { doPreview() }, tab("Use") { doUse() }, tab("APK") { doApk() })
        actTabs.addAll(tabList)
        for ((ti, tv) in tabList.withIndex()) acts.addView(tv, if (ti < 4) gp() else LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(acts, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        actsRow = acts

        val body = FrameLayout(act)
        codePane.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(tabs) }, LinearLayout.LayoutParams(-1, -2))
        codePane.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(6) })
        codePane.addView(stdin, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        body.addView(codePane, FrameLayout.LayoutParams(-1, -1))
        outScroll.addView(outTv)
        body.addView(outScroll, FrameLayout.LayoutParams(-1, -1))
        useScroll.addView(usePane)
        body.addView(useScroll, FrameLayout.LayoutParams(-1, -1))
        val bar = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val bp = { LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) } }
        bar.addView(pill("Chrome") { openChrome() }, bp())
        bar.addView(pill("Links") { showLinks() }, bp())
        bar.addView(pill("ZIP") { shareZip() }, bp())
        bar.addView(pill("\u21BB") { web?.reload() }, LinearLayout.LayoutParams(-2, -2))
        previewPane.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        previewBar = bar
        body.addView(previewPane, FrameLayout.LayoutParams(-1, -1))
        col.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
        addView(col, FrameLayout.LayoutParams(-1, -1))
        visibility = View.GONE

        JobCenter.stepListener = { id, _ -> post { if (proj?.id == id) refreshStatus() } }
        JobCenter.liveListener = { id, partial -> if (proj?.id == id) liveWrite(partial) }
        JobCenter.doneListener = { id, ok -> post { if (proj?.id == id) afterJob(ok) } }
    }

    private fun mode(m: Int) {
        codePane.visibility = if (m == 0) View.VISIBLE else View.GONE
        outScroll.visibility = if (m == 1) View.VISIBLE else View.GONE
        previewPane.visibility = if (m == 2) View.VISIBLE else View.GONE
        useScroll.visibility = if (m == 3) View.VISIBLE else View.GONE
    }

    fun isOpen() = visibility == View.VISIBLE

    fun onBack(): Boolean {
        if (!isOpen()) return false
        flush()
        val p = proj
        if (p != null && JobCenter.isRunning(p.id)) toast("The task will continue in the background. You will be notified when it completes (status: History > Projects).")
        (web?.parent as? android.view.ViewGroup)?.removeView(web); web?.destroy(); web = null
        visibility = View.GONE
        return true
    }

    fun previewNow() { doPreview() }
    fun apkNow() { doApk() }
    fun runNow() { doRun(false) }

    /** Used inside Coder: the Coder tabs replace this screen's own header, tab strip, status line, stdin box and duplicate preview buttons. */
    fun embed() {
        embedded = true
        headRow.visibility = View.GONE; fitsSystemWindows = false; rootCol.setPadding(0, 0, 0, 0)
        stdin.visibility = View.GONE; statusTv.visibility = View.GONE
        for (k in 0..2) previewBar.getChildAt(k)?.visibility = View.GONE
    }

    /** 1 = Run code (code is shown; a Run button only for programs that can be run on their own), 2 = Preview, 3 = APK / Link. */
    fun embedTab(i: Int) {
        flush(); waitPreview = false
        val p = proj
        val runnable = p != null && !RunnerStore.isAndroidProject(p) && RunnerStore.webEntry(p) == null && RunnerStore.files(p).isNotEmpty()
        actsRow.visibility = if (i == 1 && runnable) View.VISIBLE else View.GONE
        for ((k, v) in actTabs.withIndex()) v.visibility = if (k == 1) View.VISIBLE else View.GONE
        when (i) { 1 -> mode(0); 2 -> doPreview(); 3 -> doUse() }
    }

    /** The project was deleted: close it if it is the one on screen. */
    fun forget(id: String) {
        if (proj?.id != id) return
        (web?.parent as? android.view.ViewGroup)?.removeView(web); web?.destroy(); web = null
        proj = null; cur = ""; visibility = View.GONE
    }

    /** Opens a project (new from a chat answer, or one from history) and optionally runs it right away. */
    fun openProject(p: RunnerStore.Proj, focusFile: String?, autoRun: Boolean) {
        (web?.parent as? android.view.ViewGroup)?.removeView(web); web?.destroy(); web = null
        proj = p; focus = focusFile; liveOn = false
        val fs = RunnerStore.files(p)
        cur = focusFile?.takeIf { it in fs } ?: RunnerStore.webEntry(p) ?: RunnerStore.mainFile(p) ?: fs.firstOrNull() ?: ""
        subtitle.text = RunnerStore.meta(p).optString("kind").ifEmpty { RunnerStore.kindOf(p) } + " \u2022 " + RunnerStore.label(p)
        outTv.text = RunnerStore.readLog(p)
        visibility = View.VISIBLE; bringToFront()
        loadCur(); rebuildTabs(); refreshStatus(); mode(0)
        if (autoRun) doRun(false)
    }

    fun newProject(key: String) {
        val p = RunnerStore.create("Naya " + key)
        val (n, c) = RunnerStore.starter(key)
        RunnerStore.write(p, n, c); RunnerStore.touch(p)
        openProject(p, n, false)
    }

    private fun loadCur() { editor.setText(if (cur.isEmpty()) "" else RunnerStore.read(proj!!, cur)); editor.setSelection(0) }
    private fun flush() { val p = proj ?: return; if (cur.isNotEmpty() && !liveOn) try { RunnerStore.write(p, cur, editor.text.toString()); RunnerStore.touch(p) } catch (_: Exception) { } }

    // ---------- status strip and live code ----------
    private fun refreshStatus() {
        if (embedded) { statusTv.visibility = View.GONE; return }
        val p = proj ?: return
        val m = RunnerStore.meta(p)
        val running = JobCenter.isRunning(p.id)
        val st = if (running) "running" else m.optString("state", "idle")
        val tx = m.optString("stext")
        when {
            running -> { statusTv.text = "In progress: $tx"; statusTv.setTextColor(0xFF8A5A00.toInt()); statusTv.background = round(0xFFFFF3D6.toInt(), 0, 10) }
            st == "running" -> { statusTv.text = "The previous task was interrupted"; statusTv.setTextColor(0xFF8A5A00.toInt()); statusTv.background = round(0xFFFFF3D6.toInt(), 0, 10) }
            st == "done" -> { statusTv.text = "Ready: $tx"; statusTv.setTextColor(0xFF1B5E20.toInt()); statusTv.background = round(0xFFE3F4E5.toInt(), 0, 10) }
            st == "failed" -> { statusTv.text = "Needs attention: $tx"; statusTv.setTextColor(0xFFB3261E.toInt()); statusTv.background = round(0xFFFBE4E1.toInt(), 0, 10) }
            else -> { statusTv.visibility = View.GONE; return }
        }
        statusTv.visibility = View.VISIBLE
    }

    /** While the AI is writing, the code appears in the editor as it is typed. */
    private fun liveWrite(partial: String) {
        val now = System.currentTimeMillis()
        if (now - lastLive < 250) return
        lastLive = now
        val b = BuilderAgent.parsePartial(partial).lastOrNull() ?: return
        val name = Regex("[\\w./\\-]+\\.[A-Za-z0-9]{1,6}").find(b.first)?.value ?: b.first
        post {
            if (!isOpen()) return@post
            if (!liveOn) { liveOn = true; mode(0) }
            statusTv.text = "Writing $name (${b.second.lines().size} lines)"; statusTv.visibility = View.VISIBLE
            editor.setText(b.second); editor.setSelection(editor.text.length)
        }
    }

    /** The background job is over: show the final files; websites open straight away in Use/Preview. */
    private fun afterJob(ok: Boolean) {
        val p = proj ?: return
        val wasLive = liveOn
        liveOn = false
        val fs = RunnerStore.files(p)
        cur = (if (cur in fs && !wasLive) cur else RunnerStore.webEntry(p) ?: RunnerStore.mainFile(p) ?: fs.firstOrNull()) ?: ""
        loadCur(); rebuildTabs(); refreshStatus()
        outTv.text = RunnerStore.readLog(p)
        if (isOpen() && ((wasLive && ok) || (embedded && waitPreview && ok))) { waitPreview = false; doPreview() }
    }

    private fun rebuildTabs() {
        tabs.removeAllViews()
        val p = proj ?: return
        for (f in RunnerStore.files(p)) {
            val sel = f == cur
            val t = TextView(act).apply {
                text = f; textSize = 12.5f; setTextColor(if (sel) 0xFFFFFFFF.toInt() else TEXT); setPadding(dp(12), dp(7), dp(12), dp(7))
                background = round(if (sel) ACCENT else 0xFFFFFFFF.toInt(), if (sel) 0 else LINE, 14); isClickable = true
                setOnClickListener { flush(); cur = f; loadCur(); rebuildTabs() }
                setOnLongClickListener {
                    dlg().setTitle("Delete $f?").setPositiveButton("Yes") { _, _ ->
                        RunnerStore.delete(p, f); val rest = RunnerStore.files(p); cur = rest.firstOrNull() ?: ""; loadCur(); rebuildTabs()
                    }.setNegativeButton("Cancel", null).show(); true
                }
            }
            tabs.addView(t, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
        tabs.addView(pill("+ File") {
            val e = input("naam.ext (jaise style.css)")
            dlg().setTitle("Nayi file").setView(holder(e)).setPositiveButton("Create") { _, _ ->
                val n = e.text.toString().trim()
                if (n.isNotEmpty() && !n.contains("..")) { flush(); try { RunnerStore.write(p, n, ""); cur = n; loadCur(); rebuildTabs() } catch (ex: Exception) { toast("Could not create the file") } }
            }.setNegativeButton("Cancel", null).show()
        })
    }

    private fun clearOut() { outTv.text = "" }
    private fun say(s: String, owner: RunnerStore.Proj? = null) { if (owner != null && proj?.id != owner.id) return; outTv.append(s + "\n"); outScroll.post { outScroll.getChildAt(0)?.let { c -> outScroll.scrollTo(0, c.bottom) } } }
    /** say + keep it in the project's saved log, so it is still there after going back. */
    private fun sayP(s: String, owner: RunnerStore.Proj? = null) { say(s, owner); (owner ?: proj)?.let { RunnerStore.log(it, s.take(600)) } }

    // ---------- Run (with automatic bug fixing) ----------
    private fun doRun(auto: Boolean) {
        if (!auto) fixTries = 0
        flush()
        val p = proj ?: return
        val f = focus
        val fk = f?.let { RunnerStore.keyOfFile(it) }
        val webE = RunnerStore.webEntry(p)
        val target: String? = when {
            f != null && fk != null && fk !in RunnerStore.DATA_ONLY && !(fk == "js" && webE != null) -> f
            webE != null || RunnerStore.isAndroidProject(p) -> null
            else -> RunnerStore.mainFile(p)
        }
        if (target == null) { doPreview(); return }
        val key = RunnerStore.keyOfFile(target) ?: run { mode(1); clearOut(); say("This file type is not recognised."); return }
        val code = RunnerStore.read(p, target)
        mode(1); if (!auto) clearOut()
        sayP("\u2500\u2500 $target \u2500\u2500")
        say(code.lines().take(30).joinToString("\n") + (if (code.lines().size > 30) "\n... (${code.lines().size - 30} lines aur)" else ""))
        sayP("\u2500\u2500 Running \u2500\u2500")
        val needsNode = Regex("require\\(|process\\.|import\\s|module\\.exports|fs\\.").containsMatchIn(code)
        if (key == "js" && !needsNode) { localJs(code, target); return }
        if (!RemoteRunner.supports(key)) { sayP("No runner is available for this language (.${target.substringAfterLast('.')}). Preview and APK apply to HTML/web apps only."); return }
        val inp = stdin.text.toString()
        Thread {
            val o = RemoteRunner.run(key, code, inp)
            post { sayP(o.text, p); sayP(if (o.ok) "Completed" else "Finished with errors", p); if (!o.ok && proj?.id == p.id) failed(o.text, target) }
        }.start()
    }

    /** A run failed: ask the AI to repair the file and run again (up to 2 times). */
    private fun failed(log: String, target: String) {
        val p = proj ?: return
        if (log.startsWith("Could not reach the runner service") || log.startsWith("The runner service") || fixTries >= 2) return
        if (Regex("EOFError|NoSuchElementException|InputMismatch", RegexOption.IGNORE_CASE).containsMatchIn(log) && !Regex("SyntaxError|error:", RegexOption.IGNORE_CASE).containsMatchIn(log)) { say("(The program is waiting for input. Enter it in the stdin box below.)"); return }
        fixTries++
        sayP("\nError detected. Asking the AI to fix it ($fixTries/2)...")
        Thread {
            RunnerStore.snapshot(p)
            val ok = BuilderAgent.applyFix(p, "File: $target\n$log") { false }
            post {
                if (ok) { loadCur(); rebuildTabs(); sayP("Fix applied. Running again..."); doRun(true) }
                else sayP("The AI could not produce a fix. Ask in the project chat for help.")
            }
        }.start()
    }

    /** Plain JavaScript runs on the phone itself (no internet). */
    private fun localJs(code: String, target: String) {
        val w = WebView(act); w.settings.javaScriptEnabled = true
        val wrapper = "(function(){var l=[];window.__logs=l;var f=function(a){return Array.prototype.slice.call(a).map(function(x){try{return typeof x==='string'?x:JSON.stringify(x)}catch(e){return String(x)}}).join(' ')};" +
            "console.log=function(){l.push(f(arguments))};console.info=console.log;console.warn=console.log;console.error=function(){l.push('ERROR: '+f(arguments))};" +
            "window.onerror=function(m){l.push('ERROR: '+m)};try{(0,eval)(" + JSONObject.quote(code) + ")}catch(e){l.push('ERROR: '+e)}})();"
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, u: String?) {
                v.evaluateJavascript(wrapper, null)
                postDelayed({
                    v.evaluateJavascript("JSON.stringify(window.__logs||[])") { r ->
                        val text = try { JSONArray(JSONArray("[$r]").getString(0)).let { a -> (0 until a.length()).joinToString("\n") { a.getString(it) } } } catch (_: Exception) { "" }
                        sayP(if (text.isBlank()) "(No output. Use console.log() to print values.)" else text); sayP("Completed on this device (JavaScript)")
                        v.destroy()
                        if (text.contains("ERROR:")) failed(text, target)
                    }
                }, 1500)
            }
        }
        w.loadDataWithBaseURL("http://localhost/", "<html><body></body></html>", "text/html", "utf-8", null)
    }

    // ---------- Preview (how it looks) and Use (what you can do with it) ----------
    private fun doPreview() {
        flush()
        val p = proj ?: return
        val k = ProjectKind.detect(p)
        when {
            k.type == "web" -> previewWeb(p, null)
            k.type == "program" -> { mode(1); say("This is a text program. Use Run instead of Preview.") }
            RunnerStore.files(p).any { it.equals("preview.html", true) } -> previewWeb(p, "preview.html")
            else -> previewMissing(p, k)
        }
    }


    /** The whole page must be visible: if it is wider (or, for an app with scrolling switched off, taller) than the preview area, it is scaled down to fit. */
    private val FIT_JS = """(function(){try{var d=document.documentElement,b=document.body||d;d.style.zoom='';var vw=window.innerWidth,vh=window.innerHeight,cs=function(e){return getComputedStyle(e)};var hid=['overflow','overflowY'].some(function(k){return cs(d)[k]=='hidden'||cs(b)[k]=='hidden'});var w=Math.max(d.scrollWidth,b.scrollWidth),h=Math.max(d.scrollHeight,b.scrollHeight);var s=Math.min(vw/w,hid?vh/h:1,1);if(s<0.985){d.style.zoom=s}}catch(e){}})()"""

    private fun previewWeb(p: RunnerStore.Proj, entry: String?) {
        val (local, lan) = try { ServerManager.urls(p, entry) } catch (e: Exception) { toast("Could not start the local server: ${e.message}"); return }
        previewUrl = local; lanUrl = lan
        if (web == null) {
            val w = WebView(act)
            with(w.settings) { javaScriptEnabled = true; domStorageEnabled = true; mediaPlaybackRequiresUserGesture = false; mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW; useWideViewPort = true; loadWithOverviewMode = true; setSupportZoom(true); builtInZoomControls = true; displayZoomControls = false }
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView, url: String?) {
                    v.evaluateJavascript(FIT_JS, null)
                    v.postDelayed({ v.evaluateJavascript(FIT_JS, null) }, 800)
                    v.postDelayed({ v.evaluateJavascript(FIT_JS, null) }, 2500)
                }
            }
            w.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean { RunnerStore.log(p, "[console ${m.messageLevel()}] ${m.message()}".take(300)); return true }
            }
            previewPane.addView(w, LinearLayout.LayoutParams(-1, 0, 1f))
            web = w
        }
        if (entry == null) { RunnerStore.addLink(p, "Website (this device)", local); if (lan != null) RunnerStore.addLink(p, "Website (same Wi-Fi)", lan) }
        mode(2); web?.loadUrl(previewUrl)
    }

    /** Android apps / widgets cannot be drawn without installing them, so the AI makes a look-alike preview.html. */
    private fun previewMissing(p: RunnerStore.Proj, k: Kind2) {
        if (embedded) {
            // inside Coder the preview simply opens: it is made automatically, or as soon as the agent has finished
            if (JobCenter.isRunning(p.id)) {
                waitPreview = true
                usePane.removeAllViews()
                usePane.addView(TextView(act).apply { text = "The agent is still working on this project. The preview opens here as soon as it is ready."; textSize = 14f; setTextColor(DIM); setLineSpacing(0f, 1.15f) })
                mode(3)
            } else genPreview(p)
            return
        }
        usePane.removeAllViews()
        val lp = { LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) } }
        usePane.addView(TextView(act).apply { text = "Preview"; textSize = 18f; setTextColor(TEXT); typeface = Typeface.create("sans-serif", Typeface.BOLD) })
        usePane.addView(TextView(act).apply {
            text = "${k.label} runs only after it is installed, so a direct preview is not possible. The AI can generate a look-alike preview (preview.html) from your code, with sample data."
            textSize = 13.5f; setTextColor(DIM); setLineSpacing(0f, 1.15f)
        }, lp())
        usePane.addView(pill("Generate preview with AI", true) { genPreview(p) }, lp())
        usePane.addView(pill("Use / APK options") { doUse() }, lp())
        mode(3)
    }

    private fun genPreview(p: RunnerStore.Proj) {
        if (p.id in busyIds || JobCenter.isRunning(p.id)) { toast("A task is already running on this project"); return }
        busyIds.add(p.id); mode(1); clearOut(); sayP("Generating preview...", p)
        Thread {
            val ok = try { BuilderAgent.makePreview(p) { s -> post { say(s, p) } } } catch (e: Exception) { post { sayP("${e.message}", p) }; false }
            post { busyIds.remove(p.id); if (ok) { sayP("Preview ready", p); if (proj?.id == p.id) { loadCur(); rebuildTabs(); previewWeb(p, "preview.html") } } else sayP("Could not generate the preview. Please try again.", p) }
        }.start()
    }

    private fun doUse() {
        flush()
        val p = proj ?: return
        showUse(p, ProjectKind.detect(p))
    }

    private fun showUse(p: RunnerStore.Proj, k: Kind2) {
        usePane.removeAllViews()
        val lp = { LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) } }
        usePane.addView(TextView(act).apply { text = k.label; textSize = 18f; setTextColor(TEXT); typeface = Typeface.create("sans-serif", Typeface.BOLD) })
        val hint = when (k.type) {
            "web" -> "This is a website / web app. Open it in Chrome, share the link on the same Wi-Fi, add a home-screen shortcut, or build an APK to turn it into an installable app."
            "widget" -> "This is a home-screen widget app.\n1) Build the APK\n2) Install it from the link\n3) When you open the app, Android asks whether to add the widget. Confirm to place it on your home screen."
            "wallpaper" -> "This is a live wallpaper app.\n1) Build the APK and install it\n2) Tap 'Set live wallpaper'. Android shows a preview; tap 'Set' (lock screen, home screen or both)."
            "automation" -> "This is an automation app.\n1) Build the APK and install it\n2) Open the app and create rules\n3) Enable the app in Accessibility settings (Android requires you to do this yourself)."
            "dream" -> "This is a screen-saver app. Install the APK, then select it in Screen saver settings."
            "program" -> "This is a text program. Use Run to execute it."
            else -> "This is an Android app. Build the APK, install it and open the app."
        }
        usePane.addView(TextView(act).apply { text = hint; textSize = 13.5f; setTextColor(DIM); setLineSpacing(0f, 1.15f) }, lp())
        if (k.type == "web") {
            usePane.addView(pill("Open in Chrome", true) { previewWeb(p, null); openChrome() }, lp())
            usePane.addView(pill("Add to home screen") { pinShortcut() }, lp())
            usePane.addView(pill("Build app (APK)") { doApk() }, lp())
            usePane.addView(pill("View / copy links") { try { previewWeb(p, null) } catch (_: Exception) { }; showLinks() }, lp())
            usePane.addView(pill("Share ZIP") { shareZip() }, lp())
            mode(3); return
        }
        val apk = RunnerStore.links(p).firstOrNull { it.first.startsWith("APK") }?.second
        val installed = k.pkg.isNotEmpty() && act.packageManager.getLaunchIntentForPackage(k.pkg) != null
        usePane.addView(pill("Build / update APK", true) { doApk() }, lp())
        if (apk != null) {
            usePane.addView(pill("Install APK (open link)") { try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(apk))) } catch (_: Exception) { toast("No browser found") } }, lp())
            usePane.addView(pill("Copy APK link") { copy(apk) }, lp())
        }
        if (installed) {
            if (k.type == "wallpaper" && k.component.isNotEmpty()) usePane.addView(pill("Set live wallpaper", true) {
                try { act.startActivity(Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, android.content.ComponentName(k.pkg, k.component))) }
                catch (_: Exception) { toast("Could not open the wallpaper screen") }
            }, lp())
            if (k.type == "automation") usePane.addView(pill("Open Accessibility settings") { try { act.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) { } }, lp())
            if (k.type == "dream") usePane.addView(pill("Open screen saver settings") { try { act.startActivity(Intent(android.provider.Settings.ACTION_DREAM_SETTINGS)) } catch (_: Exception) { } }, lp())
            usePane.addView(pill(if (k.type == "widget") "Open app (to add the widget)" else "Open app", k.type == "widget") {
                act.packageManager.getLaunchIntentForPackage(k.pkg)?.let { act.startActivity(it) }
            }, lp())
        } else if (apk != null) usePane.addView(TextView(act).apply { text = "(The app is not installed yet. After installing it, reopen this screen to see the Open app options.)"; textSize = 12f; setTextColor(DIM) }, lp())
        usePane.addView(pill("View / copy links") { showLinks() }, lp())
        usePane.addView(pill("Share ZIP") { shareZip() }, lp())
        mode(3)
    }

    /** Puts a home-screen icon for this website that opens it straight inside Jarvis. */
    private fun pinShortcut() {
        val p = proj ?: return
        val sm = act.getSystemService(android.content.pm.ShortcutManager::class.java)
        if (sm == null || !sm.isRequestPinShortcutSupported) { toast("This launcher does not support pinned shortcuts"); return }
        val i = Intent(act, MainActivity::class.java).setAction("com.bhupendra.jarvis.OPEN_PROJECT").putExtra("project", p.id)
        val info = android.content.pm.ShortcutInfo.Builder(act, "proj_" + p.id).setShortLabel(p.name.take(12)).setLongLabel(p.name)
            .setIcon(android.graphics.drawable.Icon.createWithResource(act, R.mipmap.ic_launcher)).setIntent(i).build()
        sm.requestPinShortcut(info, null)
    }

    private fun openChrome() {
        if (previewUrl.isEmpty()) { toast("Pehle Preview dabaiye"); return }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(previewUrl))
        try { act.startActivity(Intent(i).setPackage("com.android.chrome")) }
        catch (_: Exception) { try { act.startActivity(Intent.createChooser(i, "Browser chuniye")) } catch (_: Exception) { toast("No browser found") } }
    }

    private fun copy(t: String) { (act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("link", t)); toast("Link copy ho gaya") }

    /** Every link of this project (website, Wi-Fi, APK): tap one to copy it. */
    private fun showLinks() {
        val p = proj ?: return
        val all = ArrayList<Pair<String, String>>()
        if (previewUrl.isNotEmpty()) { all.add("Website (this device)" to previewUrl); lanUrl?.let { all.add("Website (same Wi-Fi)" to it) } }
        for (l in RunnerStore.links(p)) if (all.none { it.second == l.second }) all.add(l)
        if (all.isEmpty()) { toast("No links yet. Run Preview or build an APK first."); return }
        dlg().setTitle("Links (tap = copy)")
            .setItems(all.map { it.first + "\n" + it.second }.toTypedArray()) { _, i -> copy(all[i].second) }
            .setNeutralButton("Share all") { _, _ -> act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, all.joinToString("\n") { it.first + ": " + it.second }), "Share links")) }
            .setNegativeButton("Close", null).show()
    }

    private fun shareZip() {
        flush()
        val p = proj ?: return
        Thread {
            try {
                val (uri, path) = ChatPdf.saveAny("${p.name.replace(Regex("[^A-Za-z0-9_-]"), "_")}.zip", "application/zip", RunnerStore.zipBytes(p))
                post {
                    if (uri != null) act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share project ZIP"))
                    else toast("ZIP save hui: $path")
                }
            } catch (e: Exception) { post { toast("Could not create the ZIP: ${e.message}") } }
        }.start()
    }

    // ---------- APK ----------
    private fun doApk() {
        flush()
        val p = proj ?: return
        if (RunnerStore.webEntry(p) == null && !RunnerStore.isAndroidProject(p)) { mode(1); clearOut(); say("An APK can only be built for a website / HTML app or an Android project (with AndroidManifest.xml). Code programs (Python, C++, ...) cannot be packaged as an APK."); return }
        val tok = ApkBuilder.token
        if (tok.isBlank()) askToken { startBuild(p) } else {
            dlg().setTitle("APK banayein?").setMessage("A public repository will be created in your GitHub account (or the existing one updated) and GitHub Actions will compile it (about 3-6 minutes). If an error occurs, the AI fixes it and retries. When ready you receive an installable APK link and a notification.")
                .setPositiveButton("Build") { _, _ -> startBuild(p) }.setNeutralButton("Change token") { _, _ -> askToken { startBuild(p) } }.setNegativeButton("Cancel", null).show()
        }
    }

    private fun askToken(then: () -> Unit) {
        val e = input("ghp_... ya github_pat_...")
        dlg().setTitle("GitHub token chahiye").setMessage("APK builds run on GitHub. Tap 'Create token', tick 'repo' and 'workflow', generate it and paste it here. The token is stored only on this device.")
            .setView(holder(e))
            .setPositiveButton("Save and build APK") { _, _ -> val t = e.text.toString().trim(); if (t.length > 20) { ApkBuilder.token = t; Thread { try { ApkBuilder.connect(t) { } } catch (_: Exception) { } }.start(); then() } else toast("The token does not look valid") }
            .setNeutralButton("Create token") { _, _ -> try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/tokens/new?scopes=repo,workflow&description=Jarvis%20APK"))) } catch (_: Exception) { } }
            .setNegativeButton("Cancel", null).show()
    }

    private fun startBuild(p: RunnerStore.Proj) {
        if (p.id in busyIds || JobCenter.isRunning(p.id)) { toast("A task is already running on this project"); return }
        busyIds.add(p.id); mode(1); clearOut(); sayP("Preparing APK...", p)
        Thread {
            try {
                val link: String? = BuilderAgent.apkOnly(act, p, { s -> post { say(s, p) } }) { false }.links.firstOrNull { it.first.startsWith("APK") }?.second
                if (link == null) { post { sayP("\nThe APK could not be built. See the messages above.", p); busyIds.remove(p.id) }; return@Thread }
                RunnerStore.addLink(p, "APK (install link)", link); RunnerStore.touch(p)
                post {
                    busyIds.remove(p.id)
                    sayP("\nAPK is ready.\n$link", p)
                    dlg().setTitle("APK is ready").setMessage("Installable link:\n$link\n\nOpen the link on your phone, download the APK and install it (you may need to allow installs from unknown apps).")
                        .setPositiveButton("Link copy") { _, _ -> copy(link) }
                        .setNeutralButton("Open download") { _, _ -> try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } catch (_: Exception) { toast("No browser found") } }
                        .setNegativeButton("Share") { _, _ -> act.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), "Share APK link")) }.show()
                }
            } catch (e: Exception) { post { sayP("\n${e.message}", p); busyIds.remove(p.id) } }
        }.start()
    }
}

package com.bhupendra.jarvis

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Deleting project files safely. Every delete is: planned (which file, what is inside it, who uses it), backed up, done,
 * and then checked (the right files are gone, every other file is still there; a wrongly missing file is put back).
 * The agent itself may delete only exact duplicates or empty leftovers; everything else is shown to the user first.
 */
object SafeDelete {
    private val PROTECTED = Regex("(^|/)(AndroidManifest\\.xml|build\\.gradle(\\.kts)?|settings\\.gradle(\\.kts)?|gradle\\.properties|index\\.html)$")
    private val DECL = Regex("^(?:(?:data|sealed|enum|abstract|open|private|internal|inner)\\s+)*(?:class|object|interface)\\s+(\\w+)|^(?:private\\s+|internal\\s+)?(?:fun|val|var|typealias)\\s+(?:<[^>]*>\\s*)?(?:[\\w.]+\\.)?(\\w+)", RegexOption.MULTILINE)
    private val DEL_LINE = Regex("(?m)^\\s*DELETE:\\s*(\\S+)")
    private val YES = Regex("^\\W*(haan|han|ha|yes|yep|ok|okay|kar do|kardo|delete karo|hata do|confirm|confirmed|theek hai|thik hai|sahi hai)\\b")
    private val NO = Regex("^\\W*(nahi|nahin|nhi|no|mat|cancel|ruko|rehne do|rahne do)\\b")
    private val DONE = Regex("^\\W*(ok|okay|done|ho gaya|ho gya|hogaya|kaam ho gaya|kam ho gaya|theek hai|thik hai|sahi hai|perfect|great)\\b")
    private val ASK = Regex("\\b(delete|hatao|hata do|hata de|hatana|remove|mita do|mitao|mita de)\\b")
    private val FILETOK = Regex("([\\w][\\w./-]*\\.[A-Za-z]{1,5})")


    private fun sp() = JarvisApp.app.getSharedPreferences("safedelete", 0)
    private fun rec(p: RunnerStore.Proj): JSONObject = try { JSONObject(sp().getString(p.id, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    private fun save(p: RunnerStore.Proj, o: JSONObject) { sp().edit().putString(p.id, o.toString()).apply() }
    private fun arr(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
    private fun backupDir(p: RunnerStore.Proj) = File(JarvisApp.app.filesDir, "trash/" + p.id + "/last")

    private fun decls(text: String): Set<String> = DECL.findAll(text).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.filter { it.isNotEmpty() }.toSet()
    private fun isCode(f: String) = f.endsWith(".kt") || f.endsWith(".java")

    private fun isStub(text: String): Boolean {
        val s = text.replace(Regex("(?s)/\\*.*?\\*/"), "").lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("//") && !it.startsWith("package ") && !it.startsWith("import ") }
        return s.isEmpty()
    }

    private fun isDuplicate(p: RunnerStore.Proj, f: String): Boolean {
        if (!isCode(f)) return false
        val mine = decls(RunnerStore.read(p, f))
        if (mine.isEmpty()) return false
        val others = HashSet<String>()
        for (o in RunnerStore.files(p)) if (o != f && isCode(o)) others.addAll(decls(RunnerStore.read(p, o)))
        return mine.all { it in others }
    }

    private fun backupAll(p: RunnerStore.Proj) {
        val d = backupDir(p); d.deleteRecursively(); d.mkdirs()
        for (f in RunnerStore.files(p)) { try { val t = File(d, f); t.parentFile?.mkdirs(); RunnerStore.safe(p, f).copyTo(t, true) } catch (_: Exception) { } }
    }

    private fun refusal(p: RunnerStore.Proj, f: String): String? = when {
        f !in RunnerStore.files(p) -> "ye file project mein nahi hai"
        PROTECTED.containsMatchIn(f) -> "ye zaroori file hai (manifest / gradle / index.html)"
        else -> null
    }

    /** Deletes, then checks the result. Returns the plain-language check report. */
    private fun deleteAndCheck(p: RunnerStore.Proj, list: List<String>): Pair<List<String>, String> {
        val real = list.distinct().filter { refusal(p, it) == null }
        if (real.isEmpty()) return emptyList<String>() to "Koi file hatane layak nahi mili."
        val before = RunnerStore.files(p)
        backupAll(p)
        for (f in real) RunnerStore.delete(p, f)
        val kept = before.filter { it !in real }
        val o = JSONObject().put("state", "deleted").put("deleted", JSONArray(real)).put("kept", JSONArray(kept))
        save(p, o)
        try { RunnerStore.journalAdd(p, "Deleted (backed up): " + real.joinToString(", ").take(200)) } catch (_: Exception) { }
        return real to check(p, false)
    }

    /** Verifies the last delete: removed files are gone, nothing else is missing. Fixes any mistake and says so. */
    fun check(p: RunnerStore.Proj, final: Boolean): String {
        val o = rec(p)
        val deleted = arr(o.optJSONArray("deleted")); val kept = arr(o.optJSONArray("kept"))
        if (deleted.isEmpty()) return "Jaanchne ke liye koi pichhla delete nahi mila."
        var now = RunnerStore.files(p).toSet()
        val wrongMissing = kept.filter { it !in now }
        val stillThere = deleted.filter { it in now }
        val notes = ArrayList<String>()
        for (f in wrongMissing) {
            val b = File(backupDir(p), f)
            if (b.isFile) { try { RunnerStore.write(p, f, b.readText()); notes.add("$f galti se hat gayi thi, backup se wapas rakh di") } catch (_: Exception) { notes.add("$f galti se hat gayi thi aur wapas nahi aa payi") } }
            else notes.add("$f missing hai aur backup nahi mila")
        }
        for (f in stillThere) { RunnerStore.delete(p, f); notes.add("$f abhi bhi thi, dobara hata di") }
        now = RunnerStore.files(p).toSet()
        val okDeleted = deleted.filter { it !in now }
        val okKept = kept.count { it in now }
        val clean = notes.isEmpty() && okDeleted.size == deleted.size && okKept == kept.size
        if (final) save(p, JSONObject())
        else { o.put("state", "deleted"); save(p, o) }
        val sb = StringBuilder()
        sb.append(if (clean) "Jaanch poori, sab sahi hai.\n" else "Jaanch mein galti mili aur theek kar di:\n")
        sb.append("- Hataai gayi (${okDeleted.size}/${deleted.size}): ").append(okDeleted.joinToString(", ").ifBlank { "koi nahi" }).append('\n')
        sb.append("- Baaki bachi files sahi hain: $okKept/${kept.size}\n")
        for (n in notes) sb.append("- ").append(n).append('\n')
        val still = deleted.filter { it in now }
        if (still.isNotEmpty()) sb.append("- Ye file nahi hat payi, aap haath se hata dijiye: ").append(still.joinToString(", ")).append('\n')
        return sb.toString().trim()
    }

    // ---------- chat: the user asks, confirms, says done ----------
    fun hasState(p: RunnerStore.Proj): Boolean = rec(p).optString("state").isNotEmpty()
    fun mentionsFile(text: String): Boolean = FILETOK.containsMatchIn(text)

    fun wants(p: RunnerStore.Proj, text: String): Boolean {
        val t = text.lowercase().trim()
        val st = rec(p).optString("state")
        if (st == "proposed" && (YES.containsMatchIn(t) || NO.containsMatchIn(t)) && t.length < 60) return true
        if (st == "deleted" && DONE.containsMatchIn(t) && t.length < 60) return true
        val fileWord = Regex("\\bfiles?\\b").containsMatchIn(t)
        val shortCmd = t.split(Regex("\\s+")).size <= 5 && Regex("^(delete|remove|hatao|hata do|hata de|mita do|mitao)\\b").containsMatchIn(t)
        return ASK.containsMatchIn(t) && FILETOK.containsMatchIn(text) && (fileWord || shortCmd)
    }

    fun handleChat(p: RunnerStore.Proj, text: String): String {
        val t = text.lowercase().trim()
        val o = rec(p); val st = o.optString("state")
        if (st == "proposed" && NO.containsMatchIn(t) && t.length < 60) { save(p, JSONObject()); return "Theek hai, koi file nahi hatayi." }
        if (st == "proposed" && YES.containsMatchIn(t) && t.length < 60) {
            val plan = arr(o.optJSONArray("planned"))
            val (gone, report) = deleteAndCheck(p, plan)
            val remote = mirror(p, gone)
            return "Maine ye files hata di: " + gone.joinToString(", ") + "\n\n" + report + remote + "\n\nAb aap dekh lijiye. Sab theek ho to 'ok' ya 'done' likhiye, main ek baar phir poori jaanch karunga."
        }
        if (st == "deleted" && DONE.containsMatchIn(t) && t.length < 60) {
            val report = check(p, true)
            return report + "\n\nSab jaanch ke baad aage ka kaam bataiye, main wahin se aage badhta hoon."
        }
        val files = RunnerStore.files(p)
        val asked = FILETOK.findAll(text).map { it.groupValues[1] }.distinct().map { RunnerStore.resolveExisting(p, it) }.filter { it in files }.toList()
        if (asked.isEmpty()) {
            val names = FILETOK.findAll(text).map { it.groupValues[1] }.distinct().toList()
            val near = files.filter { f -> names.any { n -> f.substringAfterLast('/').equals(n.substringAfterLast('/'), true) } }
            return "Is naam ki file is project mein nahi mili: " + names.joinToString(", ") + (if (near.isNotEmpty()) ". Milti-julti: " + near.joinToString(", ") else ". Project ki files: " + files.take(25).joinToString(", ")) + ". Sahi naam likhiye, main kuch nahi hataunga."
        }
        val sb = StringBuilder("Maine abhi kuch nahi hataya. Ye files hatane ke liye mili hain:\n")
        val planned = ArrayList<String>()
        for (f in asked) {
            val why = refusal(p, f)
            if (why != null) { sb.append("- $f: nahi hataungi, $why\n"); continue }
            val names = if (isCode(f)) decls(RunnerStore.read(p, f)) else emptySet()
            val users = if (names.isEmpty()) emptyList() else files.filter { it != f && isCode(it) }.filter { o2 -> val tx = RunnerStore.read(p, o2); names.any { n -> Regex("\\b" + Regex.escape(n) + "\\b").containsMatchIn(tx) } }
            val dup = isDuplicate(p, f)
            sb.append("- $f").append(if (names.isNotEmpty()) " (isme: " + names.take(6).joinToString(", ") + ")" else "").append('\n')
            if (dup) sb.append("  Ye sab kuch doosri file mein bhi maujood hai, to hatana surakshit hai.\n")
            else if (users.isNotEmpty()) sb.append("  Dhyan: ye cheezein in files mein use hoti hain: " + users.take(6).joinToString(", ") + ". Hatane par build toot sakta hai.\n")
            planned.add(f)
        }
        if (planned.isEmpty()) return sb.toString().trim()
        save(p, JSONObject().put("state", "proposed").put("planned", JSONArray(planned)))
        sb.append("\nBachi hui ${files.size - planned.size} files waise hi rahengi. Hata doon? 'haan' likhiye, ya 'nahi'.")
        return sb.toString().trim()
    }

    /** Same removal in the project's GitHub copy (source/...), then checked there too. */
    private fun mirror(p: RunnerStore.Proj, rels: List<String>): String {
        if (rels.isEmpty()) return ""
        return try { val r = ApkBuilder.deleteRemote(p, ApkBuilder.token, rels); if (r.isBlank()) "" else "\n\n" + r } catch (e: Exception) { "\n\nGitHub se hatane mein dikkat: " + (e.message ?: "").take(120) + ". Aap GitHub par jaakar ye file haath se hata sakte hain: " + rels.joinToString(", ") }
    }

    /** Called by the agent after it replied with DELETE lines: exact duplicates and empty leftovers are removed and checked; anything else is only proposed to the user. */
    fun runAuto(p: RunnerStore.Proj, reply: String): List<String> {
        val a = autoDeleteCheck(p, reply)
        if (a.isEmpty()) return emptyList()
        try { mirror(p, a) } catch (_: Exception) { }
        return a
    }

    private fun autoDeleteCheck(p: RunnerStore.Proj, reply: String): List<String> {
        val asked = DEL_LINE.findAll(reply).map { RunnerStore.resolveExisting(p, it.groupValues[1].trim('`', '"', '\'')) }.distinct().toList()
        if (asked.isEmpty()) return emptyList()
        val safe = ArrayList<String>(); val prop = ArrayList<String>()
        var simulated = RunnerStore.files(p)
        for (f in asked) {
            if (refusal(p, f) != null) continue
            val text = RunnerStore.read(p, f)
            val others = HashSet<String>()
            for (o in simulated) if (o != f && isCode(o)) others.addAll(decls(RunnerStore.read(p, o)))
            val mine = if (isCode(f)) decls(text) else emptySet()
            val dup = isStub(text) || (mine.isNotEmpty() && mine.all { it in others })
            if (dup) { safe.add(f); simulated = simulated.filter { it != f } } else prop.add(f)
        }
        if (prop.isNotEmpty()) save(p, JSONObject().put("state", "proposed").put("planned", JSONArray(prop)))
        if (safe.isEmpty()) return emptyList()
        val (gone, report) = deleteAndCheck(p, safe)
        try { RunnerStore.journalAdd(p, "Auto-delete check: " + report.lines().first()) } catch (_: Exception) { }
        return gone
    }

    fun proposed(p: RunnerStore.Proj): List<String> = if (rec(p).optString("state") == "proposed") arr(rec(p).optJSONArray("planned")) else emptyList()
}

package com.bhupendra.jarvis

import android.content.ContentUris
import android.content.Intent
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Keeps an encrypted copy of the keys, settings, memory, chats and projects in Downloads/Jarvis.
 * Password-protected exports use PBKDF2; automatic no-password backups are bound to this Android installation.
 */
object Backup {
    private val PREFS = listOf("jarvis", "usermodel", "providers", "runner", "reminders")
    private const val NAME = "jarvis_backup.bin"
    private const val REL = "Download/Jarvis"
    private val cfg get() = JarvisApp.app.getSharedPreferences("backup_cfg", 0)
    @Volatile private var last = 0L
    private val lock = Any()

    var enabled: Boolean
        get() = cfg.getBoolean("on", true)
        set(v) = cfg.edit().putBoolean("on", v).apply()

    class NeedPassword : Exception("This backup is protected with a password")

    /** Optional password chosen by the user. No-password automatic backups are tied to this Android installation. */
    var password: String
        get() = cfg.getString("pw", "") ?: ""
        set(v) = cfg.edit().putString("pw", v).apply()

    private fun keyFor(pw: String): SecretKeySpec {
        val spec = javax.crypto.spec.PBEKeySpec((if (pw.isBlank()) "jarvis-open-backup" else pw).toCharArray(), "jarvis-backup-v2".toByteArray(), 20000, 256)
        return SecretKeySpec(javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }

    /** Stable across reinstall on the same Android user and signing identity; legacy JBK1 backups used this key. */
    private fun legacyKey(): SecretKeySpec {
        val id = Settings.Secure.getString(JarvisApp.app.contentResolver, Settings.Secure.ANDROID_ID) ?: "x"
        return SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(("jarvis-backup-v1:" + id + ":" + JarvisApp.app.packageName).toByteArray()), "AES")
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val pw = password
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = if (pw.isBlank()) legacyKey() else keyFor(pw)
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return "JBK2".toByteArray() + byteArrayOf(if (pw.isBlank()) 0 else 1) + iv + c.doFinal(plain)
    }

    private fun decrypt(b: ByteArray, pwTry: String?): ByteArray {
        require(b.size > 20) { "The backup file is invalid" }
        val magic = String(b, 0, 4)
        if (magic == "JBK1") {
            return try {
                val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, legacyKey(), GCMParameterSpec(128, b.copyOfRange(4, 16)))
                c.doFinal(b, 16, b.size - 16)
            } catch (_: Exception) { throw Exception("This is an older backup that was locked to the previous installation, so it cannot be opened here. Create a new backup from the old installation if it still exists.") }
        }
        require(magic == "JBK2") { "The backup file is invalid" }
        val usesPw = b[4].toInt() == 1
        val pw = if (usesPw) (pwTry ?: password.ifBlank { throw NeedPassword() }) else ""
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        val iv = b.copyOfRange(5, 17)
        val payload = b.copyOfRange(17, b.size)
        if (usesPw) {
            c.init(Cipher.DECRYPT_MODE, keyFor(pw), GCMParameterSpec(128, iv))
            return try { c.doFinal(payload) } catch (_: Exception) { throw Exception("Wrong password") }
        }
        // New no-password backups use the device-bound key. Fall back to the old fixed key
        // solely to keep already-created JBK2 backups readable during this migration.
        try {
            c.init(Cipher.DECRYPT_MODE, legacyKey(), GCMParameterSpec(128, iv))
            return c.doFinal(payload)
        } catch (_: Exception) {
            try {
                c.init(Cipher.DECRYPT_MODE, keyFor(""), GCMParameterSpec(128, iv))
                return c.doFinal(payload)
            } catch (_: Exception) { throw Exception("The backup is damaged or belongs to another Android installation") }
        }
    }

    private fun hasData(): Boolean {
        val app = JarvisApp.app
        return app.getSharedPreferences("providers", 0).all.isNotEmpty() || app.getSharedPreferences("runner", 0).all.isNotEmpty() ||
            File(app.filesDir, "runner").isDirectory && (File(app.filesDir, "runner").list()?.isNotEmpty() == true) ||
            File(app.filesDir, "aichat").isDirectory && (File(app.filesDir, "aichat").list()?.isNotEmpty() == true) ||
            Prefs.keysRaw.isNotBlank()
    }

    /** The encrypted backup as bytes for the private GitHub copy: only when a password is set, so keys never leave the phone in a readable form. */
    fun exportBlob(): ByteArray? = if (password.isBlank() || !hasData()) null else encrypt(pack())

    /** Restores from the GitHub copy using the backup password. */
    fun importBlob(raw: ByteArray, pw: String): String {
        val plain = decrypt(raw, pw)
        val s = inspect(plain)
        if (s.empty) return "The GitHub copy is empty, so nothing was restored."
        unpack(plain)
        try { Brain.reset() } catch (_: Exception) { }
        return "Restored ${s.keys} API keys, ${s.projects} projects, ${s.chats} chats."
    }

    /** Writes the backup to a place the user picked (Drive, any folder). */
    fun saveToUri(uri: Uri): String {
        val bytes = encrypt(pack())
        JarvisApp.app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: return "Could not write the file"
        return "Backup saved (${bytes.size / 1024} KB)"
    }

    /** Restores from a file the user picked. Throws NeedPassword when a password is required. */
    fun restoreFromUri(uri: Uri, pw: String?): String {
        val raw = JarvisApp.app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return "Could not read the file"
        val plain = decrypt(raw, pw)
        val s = inspect(plain)
        if (s.empty) return "This backup file is empty (no keys, projects or chats), so nothing was restored."
        unpack(plain)
        return "Restored ${s.keys} keys, ${s.projects} projects, ${s.chats} chats."
    }

    private fun pack(): ByteArray {
        val app = JarvisApp.app
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            for (n in PREFS) {
                val j = JSONObject()
                for ((k, v) in app.getSharedPreferences(n, 0).all) {
                    val o = JSONObject()
                    when (v) {
                        is String -> o.put("t", "s").put("v", v)
                        is Int -> o.put("t", "i").put("v", v)
                        is Long -> o.put("t", "l").put("v", v)
                        is Boolean -> o.put("t", "b").put("v", v)
                        is Float -> o.put("t", "f").put("v", v.toDouble())
                        is Set<*> -> o.put("t", "set").put("v", JSONArray(v.map { it.toString() }))
                        else -> continue
                    }
                    j.put(k, o)
                }
                z.putNextEntry(ZipEntry("prefs/$n.json")); z.write(j.toString().toByteArray()); z.closeEntry()
            }
            var imgBytes = 0L
            for (root in listOf("aichat", "runner")) {
                val d = File(app.filesDir, root)
                if (!d.isDirectory) continue
                for (f in d.walkTopDown().filter { it.isFile }) {
                    val rel = f.relativeTo(app.filesDir).path.replace(File.separatorChar, '/')
                    if (rel.contains("/.versions/")) continue
                    if (rel.startsWith("aichat/img/")) { if (imgBytes + f.length() > 20L * 1024 * 1024) continue; imgBytes += f.length() }
                    z.putNextEntry(ZipEntry(rel)); z.write(f.readBytes()); z.closeEntry()
                }
            }
        }
        return bo.toByteArray()
    }

    private fun unpack(zipBytes: ByteArray) {
        val app = JarvisApp.app
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val data = z.readBytes()
                if (e.name.startsWith("prefs/")) {
                    val n = e.name.removePrefix("prefs/").removeSuffix(".json")
                    if (n !in PREFS) continue
                    val j = JSONObject(String(data)); val ed = app.getSharedPreferences(n, 0).edit()
                    for (k in j.keys()) {
                        val o = j.getJSONObject(k)
                        when (o.optString("t")) {
                            "s" -> ed.putString(k, o.getString("v")); "i" -> ed.putInt(k, o.getInt("v")); "l" -> ed.putLong(k, o.getLong("v"))
                            "b" -> ed.putBoolean(k, o.getBoolean("v")); "f" -> ed.putFloat(k, o.getDouble("v").toFloat())
                            "set" -> { val a = o.getJSONArray("v"); ed.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet()) }
                        }
                    }
                    ed.commit()
                } else if (e.name.startsWith("aichat/") || e.name.startsWith("runner/")) {
                    val f = File(app.filesDir, e.name).canonicalFile
                    if (!f.path.startsWith(app.filesDir.canonicalPath + File.separator)) continue
                    f.parentFile?.mkdirs(); f.writeBytes(data)
                }
            }
        }
    }

    private fun findUri(): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        val cr = JarvisApp.app.contentResolver
        val c = cr.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Downloads._ID),
            MediaStore.Downloads.DISPLAY_NAME + "=? AND " + MediaStore.Downloads.RELATIVE_PATH + " LIKE ?", arrayOf(NAME, "$REL%"), MediaStore.Downloads.DATE_MODIFIED + " DESC")
        c?.use { if (it.moveToFirst()) return ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, it.getLong(0)) }
        return null
    }

    /** Writes the backup now. Returns a short status text. */
    fun saveNow(): String {
        synchronized(lock) {
            if (Build.VERSION.SDK_INT < 29) return "Backup is not supported on this Android version"
            if (!hasData()) return "Nothing to back up yet (an empty backup would not help)"
            val bytes = encrypt(pack())
            val cr = JarvisApp.app.contentResolver
            var uri = findUri()
            var out = try { uri?.let { cr.openOutputStream(it, "wt") } } catch (_: Exception) { null }
            if (out == null) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, NAME); put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream"); put(MediaStore.Downloads.RELATIVE_PATH, REL)
                }
                uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return "Could not create the backup file"
                out = cr.openOutputStream(uri, "wt") ?: return "Could not write the backup"
            }
            out.use { it.write(bytes) }
            last = System.currentTimeMillis()
            return "Backup completed (${bytes.size / 1024} KB) in Downloads/Jarvis"
        }
    }

    fun saveAsync(force: Boolean) {
        if (!enabled) return
        if (!force && System.currentTimeMillis() - last < 90_000L) return
        last = System.currentTimeMillis()
        Thread { try { saveNow() } catch (_: Exception) { } }.start()
    }

    /** Restores from the backup file. Returns a short status text. */
    fun restoreNow(): String {
        val uri = findUri() ?: return "The automatic backup file is not visible after a reinstall on this Android version. Use \"Restore from file\" and choose Download/Jarvis/jarvis_backup.bin."
        val raw = JarvisApp.app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return "Could not read the backup"
        val plain = decrypt(raw, null)
        val s = inspect(plain)
        if (s.empty) return "The automatic backup is empty (no API keys, projects or chats), so nothing was restored."
        unpack(plain)
        return "Restored ${s.keys} API keys, ${s.projects} projects, ${s.chats} chats from the backup"
    }

    class Summary(val keys: Int, val projects: Int, val chats: Int) { val empty get() = keys == 0 && projects == 0 && chats == 0 }

    /** What a (decrypted) backup actually contains, so an empty file is never restored as if it were a real one. */
    fun inspect(plain: ByteArray): Summary {
        var keys = 0; val projects = HashSet<String>(); var chats = 0
        ZipInputStream(ByteArrayInputStream(plain)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val n = e.name
                when {
                    n == "prefs/jarvis.json" -> { val j = JSONObject(String(z.readBytes())); keys += (j.optJSONObject("key")?.optString("v") ?: "").split(Regex("[\\s,;]+")).count { it.length >= 10 } }
                    n == "prefs/providers.json" -> { val j = JSONObject(String(z.readBytes())); keys += try { JSONArray(j.optJSONObject("keys")?.optString("v") ?: "[]").length() } catch (_: Exception) { 0 } }
                    n.startsWith("runner/") -> { val seg = n.split('/').getOrNull(1).orEmpty(); if (seg.isNotEmpty() && !seg.startsWith(".")) projects.add(seg) }
                    n.startsWith("aichat/") && !n.startsWith("aichat/img/") -> chats++
                }
            }
        }
        return Summary(keys, projects.size, chats)
    }

    private fun fileInfo(uri: Uri): String = try {
        JarvisApp.app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) + " (" + it.getLong(1) / 1024 + " KB)" else ""
        } ?: ""
    } catch (_: Exception) { "" }

    /** Restore from a picked file: shows what is inside first, refuses empty files, then reports what is now on the phone. */
    fun restoreWithUi(act: android.app.Activity, uri: Uri, pw: String?, after: () -> Unit) {
        Thread {
            val plain = try { decrypt(JarvisApp.app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Exception("Could not read the file"), pw) }
            catch (e: NeedPassword) { act.runOnUiThread { askPassword(act, uri, after) }; return@Thread }
            catch (e: Exception) { act.runOnUiThread { android.widget.Toast.makeText(act, "Restore failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show() }; return@Thread }
            val s = try { inspect(plain) } catch (e: Exception) { act.runOnUiThread { android.widget.Toast.makeText(act, "The backup file is damaged: ${e.message}", android.widget.Toast.LENGTH_LONG).show() }; return@Thread }
            val info = fileInfo(uri)
            act.runOnUiThread {
                if (s.empty) {
                    android.app.AlertDialog.Builder(act).setTitle("This backup is empty")
                        .setMessage("$info contains no API keys, projects or chats. It was probably created on a fresh install. Choose another jarvis_backup file (usually the older or larger one).")
                        .setPositiveButton("Choose another file") { _, _ -> act.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 7102) }
                        .setNegativeButton("Cancel", null).show()
                } else {
                    android.app.AlertDialog.Builder(act).setTitle("Restore this backup?")
                        .setMessage("$info\n\n${s.keys} API keys, ${s.projects} projects, ${s.chats} chats")
                        .setPositiveButton("Restore") { _, _ ->
                            Thread {
                                val r = try { unpack(plain); try { Brain.reset() } catch (_: Exception) { }
                                    "Restored. Now on this phone: ${Providers.entries().size} keys, ${RunnerStore.list().size} projects." } catch (e: Exception) { "Restore failed: ${e.message}" }
                                act.runOnUiThread { android.widget.Toast.makeText(act, r, android.widget.Toast.LENGTH_LONG).show(); after() }
                            }.start()
                        }.setNegativeButton("Cancel", null).show()
                }
            }
        }.start()
    }

    private fun askPassword(act: android.app.Activity, uri: Uri, after: () -> Unit) {
        val e = android.widget.EditText(act).apply { hint = "Backup password"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        android.app.AlertDialog.Builder(act).setTitle("Backup password").setView(e)
            .setPositiveButton("Restore") { _, _ -> restoreWithUi(act, uri, e.text.toString(), after) }.setNegativeButton("Cancel", null).show()
    }

    /** At app start: if the app's data is empty (after Clear data / Clear storage) and a backup exists, bring everything back. */
    fun restoreIfNeeded() {
        val app = JarvisApp.app
        if (!enabled || app.getSharedPreferences("jarvis", 0).all.isNotEmpty()) return
        try { restoreNow() } catch (_: Exception) { }
    }

    fun delete(): String {
        enabled = false
        val u = findUri() ?: return "Backup file not found"
        return try { JarvisApp.app.contentResolver.delete(u, null, null); "Backup deleted" } catch (e: Exception) { "Could not delete the backup: ${e.message}" }
    }

    fun status(): String {
        if (!enabled) return "Auto backup is off"
        val u = findUri() ?: return "No backup yet (the first one is created when the app is minimized or closed)"
        val cr = JarvisApp.app.contentResolver
        val c = cr.query(u, arrayOf(MediaStore.Downloads.SIZE, MediaStore.Downloads.DATE_MODIFIED), null, null, null)
        c?.use { if (it.moveToFirst()) return "Backup stored: ${it.getLong(0) / 1024} KB" + java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.US).format(java.util.Date(it.getLong(1) * 1000)) }
        return "Backup is stored"
    }
}

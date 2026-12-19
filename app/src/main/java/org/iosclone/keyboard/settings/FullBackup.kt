package org.iosclone.keyboard.settings

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import org.iosclone.keyboard.clipboard.ClipboardDatabase
import org.iosclone.keyboard.dictionary.UserDictionaryBackupHelper
import org.iosclone.keyboard.dictionary.UserDictionaryDb
import org.iosclone.keyboard.theme.AppearanceConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One-file backup of everything the user set up: settings, themes, per-key images,
 * text replacements, pinned clips and learned words.
 *
 * Android never lets an app install over a copy signed with a different key, so when
 * an update conflicts the app saves this backup to Downloads, has Android remove the
 * old copy, and the new version restores it (Settings › Restore Backup). Nothing is lost.
 */
object FullBackup {
    private const val TAG = "FullBackup"
    const val FILE_NAME = "iOSKeyboard-backup.json"
    private val PREF_FILES = listOf("ios_keyboard_prefs", "ios_text_replacements", "ios_keyboard_learning")
    /** API keys never leave the phone, in backups or anywhere else. */
    val SECRETS = setOf("gemini_api_key", "custom_ai_key", "custom_ai_headers", "custom_ai_extra_json")

    fun export(context: Context): JSONObject {
        val root = JSONObject()
        root.put("format", 1)
        root.put("createdAt", System.currentTimeMillis())
        root.put("appVersion", AppUpdateChecker.currentVersionName(context))

        val prefsJson = JSONObject()
        for (name in PREF_FILES) {
            val entries = JSONObject()
            for ((k, v) in context.getSharedPreferences(name, Context.MODE_PRIVATE).all) {
                if (k in SECRETS) continue // secrets stay on the device (the backup sits in public Downloads)
                val typed = JSONObject()
                when (v) {
                    is Boolean -> typed.put("b", v)
                    is Int -> typed.put("i", v)
                    is Long -> typed.put("l", v)
                    is Float -> typed.put("f", v.toDouble())
                    is String -> typed.put("s", v)
                    is Set<*> -> typed.put("set", JSONArray(v.map { it.toString() }))
                    else -> continue
                }
                entries.put(k, typed)
            }
            prefsJson.put(name, entries)
        }
        root.put("prefs", prefsJson)

        val images = JSONObject()
        File(context.filesDir, "key_images").listFiles()?.forEach { f ->
            if (f.length() < 512 * 1024) images.put(f.name, Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
        }
        root.put("keyImages", images)

        val clips = JSONArray()
        try {
            for (c in ClipboardDatabase(context).getAllClips().filter { it.isPinned }) {
                clips.put(JSONObject().put("text", c.text))
            }
        } catch (_: Exception) {}
        root.put("pinnedClips", clips)

        try {
            UserDictionaryBackupHelper.exportJson(context, UserDictionaryDb.getInstance(context))
                ?.let { root.put("learned", it) }
        } catch (e: Exception) {
            Log.w(TAG, "Learned words not exported", e)
        }
        return root
    }

    /** Restores a backup; returns a short summary for the user. */
    fun restore(context: Context, json: String): String {
        val root = JSONObject(json)
        require(root.optInt("format") == 1) { "Not an iOS Keyboard backup" }
        val imageDir = File(context.filesDir, "key_images").apply { mkdirs() }
        val images = root.optJSONObject("keyImages") ?: JSONObject()
        var imageCount = 0
        for (name in images.keys()) {
            File(imageDir, File(name).name).writeBytes(Base64.decode(images.getString(name), Base64.NO_WRAP))
            imageCount++
        }

        var settingCount = 0
        val prefs = root.optJSONObject("prefs") ?: JSONObject()
        for (file in PREF_FILES) {
            val entries = prefs.optJSONObject(file) ?: continue
            val edit = context.getSharedPreferences(file, Context.MODE_PRIVATE).edit()
            for (k in entries.keys()) {
                val t = entries.getJSONObject(k)
                when {
                    t.has("b") -> edit.putBoolean(k, t.getBoolean("b"))
                    t.has("i") -> edit.putInt(k, t.getInt("i"))
                    t.has("l") -> edit.putLong(k, t.getLong("l"))
                    t.has("f") -> edit.putFloat(k, t.getDouble("f").toFloat())
                    t.has("s") -> edit.putString(k, fixImagePaths(k, t.getString("s"), imageDir))
                    t.has("set") -> {
                        val arr = t.getJSONArray("set")
                        edit.putStringSet(k, (0 until arr.length()).map { arr.getString(it) }.toSet())
                    }
                }
                settingCount++
            }
            edit.commit()
        }

        val clips = root.optJSONArray("pinnedClips")
        if (clips != null) {
            val db = ClipboardDatabase(context)
            for (i in 0 until clips.length()) {
                val id = db.addClip(clips.getJSONObject(i).getString("text"))
                if (id > 0) db.setPinned(id, true)
            }
        }

        val learned = root.optString("learned", "")
        val words = if (learned.isNotEmpty()) UserDictionaryBackupHelper.restoreJson(learned, UserDictionaryDb.getInstance(context)) else 0
        return "Restored $settingCount settings, $imageCount key images and $words learned words."
    }

    /** Per-key image paths point into the old install's files dir; re-point them here. */
    private fun fixImagePaths(key: String, value: String, imageDir: File): String {
        if (key != "appearance_per_key") return value
        val styles = AppearanceConfig.parsePerKey(value).mapValues { (_, s) ->
            s.imagePath?.let { s.copy(imagePath = File(imageDir, File(it).name).absolutePath) } ?: s
        }
        return AppearanceConfig(perKey = styles).perKeyJson()
    }

    /**
     * Writes the backup to the public Downloads folder (survives uninstalling).
     * Returns a display path, or null when it could not be saved.
     */
    fun saveToDownloads(context: Context): String? = try {
        val bytes = export(context).toString().toByteArray()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            uri?.let { u -> context.contentResolver.openOutputStream(u)?.use { it.write(bytes) } }
            uri?.let { "Downloads/$FILE_NAME" }
        } else {
            @Suppress("DEPRECATION")
            val f = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FILE_NAME)
            f.writeBytes(bytes)
            "Downloads/$FILE_NAME"
        }
    } catch (e: Exception) {
        Log.e(TAG, "Backup to Downloads failed", e)
        null
    }

    fun restoreFromUri(context: Context, uri: Uri): String {
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("Can't read that file")
        return restore(context, text)
    }
}

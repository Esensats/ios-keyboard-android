package org.iosclone.keyboard.settings

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Optional downloads (1.6.0, "tiny APK"): word lists for languages other than English,
 * the Chinese / Japanese converters and the iOS emoji font are not in the APK. They are
 * downloaded from this app's own GitHub repository (packs/ folder, public files, nothing
 * about the user is sent), checked against the SHA-256 in the bundled packs_index.json,
 * and kept in the app's private storage.
 *
 * Paths look like "dictionaries/de_words.txt" or "fonts/AppleColorEmoji.ttf".
 */
object Packs {
    private const val TAG = "Packs"
    const val EMOJI_FONT = "fonts/AppleColorEmoji.ttf"

    /** Where packs come from: the repository's packs/ folder (main first, then the test branch). */
    private val SOURCES = listOf(
        "https://raw.githubusercontent.com/qxmcu/ios-keyboard-android/main/packs/",
        "https://raw.githubusercontent.com/qxmcu/ios-keyboard-android/temp/packs/",
        // Fork builds (consolidated release) carry new packs before upstream merges them.
        "https://raw.githubusercontent.com/Esensats/ios-keyboard-android/consolidated/packs/"
    )

    data class Entry(val size: Long, val sha256: String)

    @Volatile private var index: Map<String, Entry>? = null
    private val running = ConcurrentHashMap<String, Boolean>()
    private val listeners = ConcurrentHashMap<String, MutableList<(Boolean) -> Unit>>()
    private val pool = Executors.newSingleThreadExecutor { r -> Thread(r, "packs").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }

    /** Tests: download stand-in (path → bytes, or null to fail). */
    @Volatile var fetchForTest: ((String) -> ByteArray?)? = null
    /** Tests: pretend these pack paths are not on the device / in the APK. */
    @Volatile var unavailablePathsForTest: Set<String> = emptySet()

    fun index(context: Context): Map<String, Entry> {
        index?.let { return it }
        val map = HashMap<String, Entry>()
        try {
            val json = org.json.JSONObject(context.assets.open("packs_index.json").bufferedReader().use { it.readText() })
            for (k in json.keys()) json.getJSONObject(k).let { map[k] = Entry(it.getLong("size"), it.getString("sha256")) }
        } catch (e: Exception) { Log.w(TAG, "no pack index", e) }
        return map.also { index = it }
    }

    fun isPack(context: Context, path: String) = path in index(context)

    private fun dir(context: Context) = File(context.filesDir, "packs")
    private fun local(context: Context, path: String) = File(dir(context), path)

    /** Unit tests read packs straight from the repository (gradle sets packs.dir). */
    private fun devFile(path: String): File? =
        System.getProperty("packs.dir")?.let { File(it, path) }?.takeIf { it.isFile }

    /** The file on this phone, or null while it isn't downloaded. A cached copy that no
     * longer matches the bundled index (pack updated in a new app version) is removed so
     * the next download fetches the current pack instead of keeping stale data. */
    fun file(context: Context, path: String): File? {
        val f = local(context, path)
        if (f.isFile && f.length() > 0) {
            val entry = index(context)[path]
            if (entry == null || f.length() == entry.size) return f
            f.delete()
            return devFile(path)
        }
        return devFile(path)
    }

    fun isAvailable(context: Context, path: String): Boolean =
        path !in unavailablePathsForTest &&
            (file(context, path) != null || try { context.assets.open(path).close(); true } catch (_: Exception) { false })

    /** Opens a pack (or a file still bundled in the APK); null when it needs downloading. */
    fun open(context: Context, path: String): InputStream? {
        file(context, path)?.let { return it.inputStream() }
        return try { context.assets.open(path) } catch (_: Exception) { null }
    }

    fun sizeMb(context: Context, path: String): Int = ((index(context)[path]?.size ?: 0L) / 1_000_000L).toInt().coerceAtLeast(1)

    fun isDownloading(path: String) = running[path] == true

    /** True on Wi-Fi / Ethernet (no mobile data used for downloads nobody asked for). */
    fun unmetered(context: Context): Boolean = try {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    } catch (_: Exception) { false }

    /**
     * Downloads [path] in the background (once at a time) and calls [done] on the main
     * thread with the result. Already on the phone: [done](true) straight away.
     */
    fun download(context: Context, path: String, done: (Boolean) -> Unit = {}) {
        val app = context.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        if (file(app, path) != null) { main.post { done(true) }; return }
        listeners.getOrPut(path) { java.util.Collections.synchronizedList(ArrayList()) }.add(done)
        if (running.putIfAbsent(path, true) != null) return
        pool.execute {
            val ok = try { fetch(app, path) } catch (e: Exception) { Log.w(TAG, "download $path failed", e); false }
            running.remove(path)
            val ls = listeners.remove(path).orEmpty().toList()
            main.post { ls.forEach { it(ok) } }
        }
    }

    /** Runs the download on this thread (tests, workers). */
    fun downloadNow(context: Context, path: String): Boolean = file(context, path) != null || fetch(context.applicationContext, path)

    private fun fetch(context: Context, path: String): Boolean {
        val entry = index(context)[path] ?: return false
        val target = local(context, path)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        fetchForTest?.let { f ->
            val bytes = f(path) ?: return false
            if (sha256(bytes) != entry.sha256) return false
            tmp.writeBytes(bytes)
            return tmp.renameTo(target)
        }
        for (base in SOURCES) {
            try {
                val conn = URL(base + path).openConnection() as HttpURLConnection
                conn.connectTimeout = 15_000; conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", "ios-keyboard-android")
                if (conn.responseCode != 200) { conn.disconnect(); continue }
                val md = MessageDigest.getInstance("SHA-256")
                conn.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            md.update(buf, 0, n); out.write(buf, 0, n)
                        }
                    }
                }
                conn.disconnect()
                if (md.digest().joinToString("") { "%02x".format(it) } == entry.sha256 && tmp.renameTo(target)) return true
                tmp.delete()
            } catch (e: Exception) {
                Log.w(TAG, "$base$path", e); tmp.delete()
            }
        }
        return false
    }

    fun delete(context: Context, path: String) { local(context, path).delete(); File(dir(context), "$path.part").delete() }

    /** Size of the downloaded copy on this phone (0 when not downloaded; bundled files don't count). */
    fun localBytes(context: Context, path: String): Long = local(context, path).takeIf { it.isFile }?.length() ?: 0L

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}

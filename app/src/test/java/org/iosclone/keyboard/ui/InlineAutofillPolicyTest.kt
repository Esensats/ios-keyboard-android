package org.iosclone.keyboard.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import org.iosclone.keyboard.clipboard.ClipboardDatabase
import org.iosclone.keyboard.clipboard.ClipboardManagerHelper
import org.iosclone.keyboard.i18n.I18n
import org.iosclone.keyboard.settings.FullBackup
import org.iosclone.keyboard.settings.ShareSetup
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** i18n completeness, manifest/method XML privacy, backup/share exclusions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InlineAutofillPolicyTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun repoRoot(): File {
        var f: File? = File("").absoluteFile
        while (f != null) {
            if (File(f, "settings.gradle.kts").exists() && File(f, "app").exists()) return f
            f = f.parentFile
        }
        error("repo root not found from ${File("").absolutePath}")
    }

    @Test fun all21LanguagesHaveRawJsonAndKeysIncludingNewStrings() {
        assertEquals(21, I18n.LANGUAGES.size)
        assertEquals("en", I18n.LANGUAGES.first().first)
        val root = repoRoot()
        val keysFile = File(root, "app/src/main/assets/i18n/keys.txt")
        val keys = keysFile.readLines(Charsets.UTF_8).filter { it.isNotEmpty() }
        assertTrue(keys.contains("Paste code"))
        assertTrue(keys.contains("Show Paste for two minutes after copying, including beside autofill."))
        val rawDir = File(root, "tools/i18n")
        val raws = rawDir.listFiles { f -> f.extension == "txt" }!!.sortedBy { it.name }
        assertEquals(20, raws.size)
        val jsonDir = File(root, "app/src/main/assets/i18n")
        val jsons = jsonDir.listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }
        assertEquals(20, jsons.size)
        val placeholders = Regex("""\{\d\}""")
        for (raw in raws) {
            val lines = raw.readText(Charsets.UTF_8).trimEnd('\n').split("\n")
            assertEquals("${raw.name} line count", keys.size, lines.size)
            val code = raw.nameWithoutExtension
            val json = JSONObject(File(jsonDir, "$code.json").readText(Charsets.UTF_8))
            for (i in keys.indices) {
                val k = keys[i]
                val v = lines[i]
                assertTrue("${raw.name}:${i + 1} empty", v.isNotBlank())
                assertEquals("${raw.name}:${i + 1} placeholders", placeholders.findAll(k).map { it.value }.sorted().toList(),
                    placeholders.findAll(v).map { it.value }.sorted().toList())
                assertEquals("${raw.name}:${i + 1} json matches raw", v.replace("\\n", "\n"), json.getString(k.replace("\\n", "\n")))
            }
            assertFalse("${raw.name} translates Paste code", json.getString("Paste code").equals("Paste code", ignoreCase = true))
            assertFalse("${raw.name} translates subtitle",
                json.getString("Show Paste for two minutes after copying, including beside autofill.")
                    .equals("Show Paste for two minutes after copying, including beside autofill.", ignoreCase = true))
        }
    }

    @Test fun mainManifestHasNoNewPermissionsOrDebugFixtureAndMethodXmlOptsInWithoutTouchExploration() {
        val root = repoRoot()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        val permissions = Regex("""<uses-permission\s+android:name="([^"]+)"""").findAll(manifest)
            .map { it.groupValues[1] }.toSet()
        assertEquals(setOf(
            "android.permission.VIBRATE",
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.RECORD_AUDIO",
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
            "android.permission.REQUEST_DELETE_PACKAGES",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.RECEIVE_BOOT_COMPLETED"
        ), permissions)
        assertFalse("no notification listener service", manifest.contains("BIND_NOTIFICATION_LISTENER_SERVICE") ||
            manifest.contains("NotificationListenerService"))
        assertFalse("debug synthetic service not in release manifest", manifest.contains("SyntheticAutofillService"))
        assertFalse("debug test activity not in release manifest", manifest.contains("AutofillTestActivity"))

        val method = File(root, "app/src/main/res/xml/method.xml").readText()
        assertTrue("IME opts into inline suggestions", method.contains("android:supportsInlineSuggestions=\"true\""))
        assertFalse("never opts into touch exploration inline", method.contains("supportsInlineSuggestionsWithTouchExploration"))
        assertTrue("Kazakh subtype preserved", method.contains("kk_KZ"))
        assertTrue("English subtype preserved", method.contains("en_US"))

        val debugManifest = File(root, "app/src/debug/AndroidManifest.xml").readText()
        assertTrue(debugManifest.contains("SyntheticAutofillService"))
        assertTrue(debugManifest.contains("android:permission=\"android.permission.BIND_AUTOFILL_SERVICE\""))
        assertTrue(debugManifest.contains("android:exported=\"true\""))
        assertTrue(debugManifest.contains("android.service.autofill.AutofillService"))
        assertTrue(debugManifest.contains("android:name=\"android.autofill\""))
        assertTrue(debugManifest.contains("android:resource=\"@xml/autofill_service\""))
        assertTrue(debugManifest.contains("android:process=\":editor\""))
        val serviceXml = File(root, "app/src/debug/res/xml/autofill_service.xml").readText()
        assertTrue(serviceXml.contains("android:supportsInlineSuggestions=\"true\""))
    }

    @Test fun helperNeverSendsCodesOrRedactedToBackupAndPinnedCaveatIsPreserved() {
        val db = ClipboardDatabase(app)
        db.writableDatabase.delete("clips", null, null)
        // Ordinary unpinned copy is saved in history but not exported by FullBackup (only pinned).
        val marker = org.iosclone.keyboard.clipboard.ClipboardPrivacyMarker(app).apply { clear() }
        val source = FakeClipSource()
        val now = System.currentTimeMillis()
        val helper = ClipboardManagerHelper(app, source, db, marker, clock = { now }, elapsed = { 1000L })
        helper.isMasked = { false }; helper.historyEnabled = { true }; helper.suggestionsEnabled = { true }
        helper.markContextKnown(); helper.startListening()

        fun fire(text: String, ts: Long, sensitive: Boolean = false) {
            val d = ClipDescription("t", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN))
            try { ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(d, ts) }
            catch (_: Exception) { ClipDescription::class.java.getDeclaredField("mTimeStamp").apply { isAccessible = true }.setLong(d, ts) }
            if (sensitive) d.extras = android.os.PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
            val clip = ClipData(d, ClipData.Item(text))
            source.desc = d; source.clip = clip; source.fire()
        }
        fire("ordinary unpinned text", now - 1000)
        fire("482913", now - 900)
        fire("marked-private", now - 800, sensitive = true)
        fire("4829 1234", now - 700)
        val rows = db.getAllClips().map { it.text }
        assertTrue(rows.contains("ordinary unpinned text"))
        assertFalse(rows.any { it == "482913" || it == "marked-private" || it == "4829 1234" })
        val exported = FullBackup.export(app)
        val pinned = exported.optJSONArray("pinnedClips") ?: org.json.JSONArray()
        assertEquals("unpinned ordinary rows are not exported", 0, pinned.length())
        val share = ShareSetup.exportLink(app)
        assertFalse(share.contains("ordinary unpinned text"))
        // Existing pinned clip remains exported (documented caveat; not silently deleted).
        val id = db.addClip("old pinned code")
        db.setPinned(id, true)
        val exported2 = FullBackup.export(app)
        val pinned2 = exported2.optJSONArray("pinnedClips")!!
        assertEquals(1, pinned2.length())
        assertEquals("old pinned code", pinned2.getJSONObject(0).getString("text"))
        assertTrue("pinned row not silently deleted", db.getAllClips().any { it.text == "old pinned code" && it.isPinned })
    }

    private class FakeClipSource : org.iosclone.keyboard.clipboard.ClipboardSource {
        var desc: ClipDescription? = null
        var clip: ClipData? = null
        var listeners = ArrayList<ClipboardManager.OnPrimaryClipChangedListener>()
        override fun addListener(listener: ClipboardManager.OnPrimaryClipChangedListener) { listeners += listener }
        override fun removeListener(listener: ClipboardManager.OnPrimaryClipChangedListener) { listeners -= listener }
        override fun primaryClipDescription(): ClipDescription? = desc
        override fun primaryClip(): ClipData? = clip
        override fun setPrimaryClip(clip: ClipData) { this.clip = clip; this.desc = clip.description }
        fun fire() { for (l in listeners.toList()) l.onPrimaryClipChanged() }
    }
}

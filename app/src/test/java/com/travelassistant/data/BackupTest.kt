package com.travelassistant.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun File.put(name: String, text: String) = File(this, name).apply { parentFile!!.mkdirs() }.writeText(text)

    private fun zip(vararg names: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip -> names.forEach { zip.putNextEntry(ZipEntry(it)); zip.closeEntry() } }
        return out.toByteArray()
    }

    @Test
    fun whatIsExportedComesBackWithoutTheKeyOrMaps() {
        val from = folder.newFolder()
        val fromDb = folder.newFolder()
        from.put("profile.json", """{"name":"A","geminiKey":"secret"}""")
        from.put("trips.json", "trips")
        from.put("offline/map.db", "big")
        fromDb.put("preferences.db", "prefs")
        val out = ByteArrayOutputStream()
        writeBackup(out, from, fromDb)

        val to = folder.newFolder()
        val toDb = folder.newFolder()
        toDb.put("preferences.db-wal", "stale")
        readBackup(ByteArrayInputStream(out.toByteArray()), to, toDb)

        assertEquals("""{"name":"A"}""", File(to, "profile.json").readText())
        assertEquals("trips", File(to, "trips.json").readText())
        assertEquals("prefs", File(toDb, "preferences.db").readText())
        assertFalse(File(to, "offline").exists())
        assertFalse(File(toDb, "preferences.db-wal").exists())
    }

    @Test
    fun aWrongOrUnsafeFileChangesNothing() {
        val to = folder.newFolder()
        val bad = listOf(
            zip("files/trips.json"),
            zip("travel-assistant-backup", "files/a", "files/../../x"),
            "not a zip".toByteArray(),
        )
        bad.forEach { bytes ->
            assertTrue(runCatching { readBackup(ByteArrayInputStream(bytes), to, to) }.isFailure)
        }
        assertEquals(0, to.listFiles()!!.size)
    }
}

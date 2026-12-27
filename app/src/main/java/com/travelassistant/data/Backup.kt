package com.travelassistant.data

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Marks a zip as one of ours. */
private const val MARK = "travel-assistant-backup"
private const val MOST_BYTES = 50L * 1024 * 1024
private val DATABASES = listOf("preferences.db", "preferences.db-wal", "preferences.db-shm")

/**
 * The user's trips, places and settings as one zip. Left out: downloaded maps, saved conversations
 * (never exported), the Spotify sign-in and any Gemini key.
 */
fun writeBackup(out: OutputStream, files: File, databases: File) {
    ZipOutputStream(out).use { zip ->
        fun add(name: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
        add(MARK, ByteArray(0))
        files.walkTopDown().onEnter { it == files || it.name != "offline" }.filter { it.isFile }.forEach {
            val path = it.relativeTo(files).invariantSeparatorsPath
            add("files/$path", if (path == "profile.json") withoutKey(it.readText()) else it.readBytes())
        }
        DATABASES.map { File(databases, it) }.filter { it.isFile }.forEach { add("databases/${it.name}", it.readBytes()) }
    }
}

private fun withoutKey(profile: String): ByteArray {
    val kept = runCatching { JsonObject(Json.parseToJsonElement(profile).let { it as JsonObject } - "geminiKey") }
    return kept.getOrNull()?.toString().orEmpty().toByteArray()
}

/** Reads the whole zip before changing anything, so a wrong or damaged file does no harm. */
fun readBackup(input: InputStream, files: File, databases: File) {
    val entries = linkedMapOf<String, ByteArray>()
    var total = 0L
    ZipInputStream(input).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val bytes = zip.readBytes()
            total += bytes.size
            require(total <= MOST_BYTES) { "The file is too big" }
            entries[entry.name] = bytes
        }
    }
    require(MARK in entries) { "Not a Travel Companion backup" }
    val targets = entries.filterKeys { it != MARK }.map { (name, bytes) ->
        val folder = when {
            name.startsWith("files/") -> files
            name.startsWith("databases/") && name.substringAfter('/') in DATABASES -> databases
            else -> throw IllegalArgumentException("Not a Travel Companion backup")
        }
        val target = File(folder, name.substringAfter('/'))
        require(target.canonicalPath.startsWith(folder.canonicalPath + File.separator)) { "Unsafe file name" }
        target to bytes
    }
    // An old write-ahead file would be replayed over the restored database.
    if (entries.keys.any { it.startsWith("databases/") }) DATABASES.forEach { File(databases, it).delete() }
    targets.forEach { (target, bytes) ->
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
    }
}

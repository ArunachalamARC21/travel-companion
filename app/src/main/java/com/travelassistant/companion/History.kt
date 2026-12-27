package com.travelassistant.companion

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class Turn(val fromMe: Boolean, val text: String)

@Serializable
data class Conversation(val startedAtMs: Long, val turns: List<Turn>)

@Serializable
data class CompanionSettings(
    /** The version of the consent text accepted. It goes up when more is sent than before. */
    val agreed: Int = 0,
    val saveHistory: Boolean = false,
    val voice: String = "Aoede",
) {
    val consented: Boolean get() = agreed >= CONSENT_VERSION
}

/** 2: area and trip are sent with each question. */
const val CONSENT_VERSION = 2

private val SETTINGS_JSON = Json { ignoreUnknownKeys = true }

private const val KEEP_MS = 30L * 24 * 60 * 60 * 1000
private const val SENT_TURNS = 12
private const val SENT_CHARS = 6000

/**
 * Conversation text and the companion's two settings. [directory] must be one that is never backed up.
 * Only text is kept, never audio, and nothing here is logged.
 */
class CompanionStore(private val directory: File, private val now: () -> Long = System::currentTimeMillis) {
    private val settingsFile = File(directory, "settings.json")
    private val historyFile = File(directory, "history.json")
    private val list = ListSerializer(Conversation.serializer())

    private val settingsState = MutableStateFlow(
        runCatching { SETTINGS_JSON.decodeFromString(CompanionSettings.serializer(), settingsFile.readText()) }
            .getOrDefault(CompanionSettings()),
    )
    val settings: StateFlow<CompanionSettings> = settingsState

    private val historyState = MutableStateFlow(
        recentEnough(runCatching { Json.decodeFromString(list, historyFile.readText()) }.getOrDefault(emptyList())),
    )
    val history: StateFlow<List<Conversation>> = historyState

    init {
        if (historyFile.exists()) write(historyState.value)
    }

    fun update(change: (CompanionSettings) -> CompanionSettings) {
        settingsState.value = change(settingsState.value)
        save(settingsFile, Json.encodeToString(CompanionSettings.serializer(), settingsState.value))
    }

    /** Adds or replaces the conversation that began at [startedAtMs], if saving is on. */
    fun keep(startedAtMs: Long, turns: List<Turn>) {
        if (!settings.value.saveHistory || turns.isEmpty()) return
        write(historyState.value.filterNot { it.startedAtMs == startedAtMs } + Conversation(startedAtMs, turns))
    }

    fun delete(startedAtMs: Long) = write(historyState.value.filterNot { it.startedAtMs == startedAtMs })

    fun deleteAll() = write(emptyList())

    /**
     * The recent part sent with a question: these turns and the ones before. With saving off, the ones
     * before are [remembered], which is held in memory only.
     */
    fun context(startedAtMs: Long, turns: List<Turn>, remembered: List<Turn> = emptyList()): List<Turn> {
        val before = if (!settings.value.saveHistory) remembered
        else recentEnough(historyState.value).filterNot { it.startedAtMs == startedAtMs }.flatMap { it.turns }
        var room = SENT_CHARS
        return (before + turns).takeLast(SENT_TURNS).reversed()
            .takeWhile { turn -> (room >= 0).also { room -= turn.text.length } }
            .reversed()
    }

    private fun recentEnough(all: List<Conversation>) = all.filter { now() - it.startedAtMs < KEEP_MS }

    private fun write(all: List<Conversation>) {
        historyState.value = recentEnough(all).sortedBy { it.startedAtMs }
        if (historyState.value.isEmpty()) historyFile.delete()
        else save(historyFile, Json.encodeToString(list, historyState.value))
    }

    private fun save(file: File, text: String) {
        runCatching {
            directory.mkdirs()
            val part = File(directory, "${file.name}.part")
            part.writeText(text)
            if (!part.renameTo(file)) {
                file.writeText(text)
                part.delete()
            }
        }
    }
}

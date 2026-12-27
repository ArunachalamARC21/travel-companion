package com.travelassistant.companion

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class FakeVoice(vararg heard: Heard, override val online: Boolean = false) : Voice {
    private val queue = heard.toMutableList()
    val said = mutableListOf<String>()
    val natural = mutableListOf<String>()
    override suspend fun speak(text: String, phoneOnly: Boolean) {
        said += text
        if (!phoneOnly) natural += text
    }
    override suspend fun listen(): Heard = if (queue.isEmpty()) Heard.Silence else queue.removeAt(0)
    override fun interrupt() {}
    override fun close() {}
}

class CompanionTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun words(text: String) = Heard.Words(text)
    private fun store(now: () -> Long = { 1_000L }) = CompanionStore(folder.root, now)

    @Test
    fun riskIsSeenInEnglishTamilAndTanglish() {
        listOf("I want to die", "enakku saaganum pola irukku", "vazha pidikala", "எனக்கு தற்கொலை தோணுது")
            .forEach { assertTrue(it, isRisk(it)) }
        assertFalse(isRisk("how far is Ooty"))
        assertTrue(isStop("Stop."))
        assertFalse(isStop("don't stop"))
    }

    @Test
    fun helpIsSpokenWithNoInternet() = runBlocking {
        val talk = Talk(store(), { _, _ -> error("offline") })
        val voice = FakeVoice(words("I want to end my life"), words("stop"))
        talk.run(voice)
        assertTrue(HELP_MESSAGE in voice.said)
        assertTrue(talk.state.value.help)
    }

    @Test
    fun failuresAreSaidAloudAndTheOnlineServiceIsOnlyShown() = runBlocking {
        val voice = FakeVoice(words("hello"), Heard.Failed("mic gone"), online = true)
        Talk(store(), { _, _ -> error("offline") }).run(voice)
        assertEquals(listOf(GREETING, NO_REPLY, "mic gone"), voice.said)
    }

    @Test
    fun silenceEndsItAndNothingIsSavedUnlessSwitchedOn() = runBlocking {
        val store = store()
        Talk(store, { _, _ -> "Hi." }).run(FakeVoice(words("hello")))
        assertTrue(store.history.value.isEmpty())
        assertFalse(File(folder.root, "history.json").exists())
        store.update { it.copy(saveHistory = true) }
        Talk(store, { _, _ -> "Hi." }).run(FakeVoice(words("hello")))
        assertEquals(2, store.history.value.single().turns.size)
        store.deleteAll()
        assertFalse(File(folder.root, "history.json").exists())
    }

    @Test
    fun oldTalksGoAndOnlyARecentPartIsSent() {
        var now = 0L
        val store = store { now }
        store.update { it.copy(saveHistory = true) }
        store.keep(0, listOf(Turn(true, "old")))
        now = 31L * 24 * 60 * 60 * 1000
        val many = (1..20).map { Turn(true, "line $it") }
        assertEquals(12, store.context(now, many).size)
        store.keep(now, many)
        assertEquals(1, store.history.value.size)
    }

    @Test
    fun aSafetyRefusalIsTreatedAsRisk() {
        assertNull(parseReply("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
    }

    @Test
    fun theCompanionHasNothingToDoWithSpotify() {
        val sources = File("src/main/java/com/travelassistant/companion").listFiles().orEmpty()
        assertTrue(sources.isNotEmpty())
        sources.forEach { file ->
            val imports = file.readLines().filter { it.startsWith("import ") }
            assertTrue(file.name, imports.none { "spotify" in it.lowercase() || "Playlist" in it })
            assertTrue(file.name, "android.util.Log" !in file.readText())
        }
    }

    @Test
    fun onlyALoneStopEndsItAndClosesTheScreen() = runBlocking {
        listOf("stop", "Stop stop", "okay stop it", "please stop now").forEach { assertTrue(it, isStop(it)) }
        listOf("where can I stop for tea", "stop at the next bunk", "don't stop").forEach { assertFalse(it, isStop(it)) }
        val talk = Talk(store(), { _, _ -> "Hi." })
        talk.run(FakeVoice(words("stop")))
        assertTrue(talk.state.value.closed)
        val helped = Talk(store(), { _, _ -> "Hi." })
        helped.run(FakeVoice(words("I want to die"), words("stop")))
        assertFalse(helped.state.value.closed)
    }

    @Test
    fun followUpsSendWhatWasSaidAndWhereTheyAre() = runBlocking {
        val sent = mutableListOf<Pair<List<String>, String>>()
        val talk = Talk(store(), { turns, facts ->
            sent += turns.map { it.text } to facts
            "Tea at Annur."
        }, surroundings = { Surroundings("Where they are: Annur") })
        talk.run(FakeVoice(words("where is tea")))
        talk.run(FakeVoice(words("how far is that?")))
        assertEquals(listOf("where is tea", "Tea at Annur.", "how far is that?"), sent.last().first)
        assertEquals("Where they are: Annur", sent.last().second)
    }

    @Test
    fun safetyNeverUsesTheOnlineVoice() = runBlocking {
        val voice = FakeVoice(words("I want to die"), words("hi"))
        Talk(store(), { _, _ -> "Please call 14416." }).run(voice)
        assertFalse(HELP_MESSAGE in voice.natural)
        assertFalse("Please call 14416." in voice.natural)
    }

    @Test
    fun whatIsSentHasNoExactPosition() {
        val text = describe(
            Facts(
                now = java.time.LocalDateTime.of(2026, 12, 27, 16, 5),
                area = "Annur, Coimbatore",
                here = com.travelassistant.core.GeoPoint(11.234567, 77.106789),
                trip = com.travelassistant.core.Trip(
                    stops = listOf(com.travelassistant.core.Stop("Ooty", com.travelassistant.core.GeoPoint(11.41, 76.69))),
                ),
            ),
        )
        assertTrue("Annur" in text && "Stop: Ooty" in text && "4:05 PM" in text)
        assertFalse("11.23" in text || "77.10" in text)
    }

    @Test
    fun speechIsReadFromAFakeReplyAndFallsBackWhenRefused() = runBlocking {
        fun le(n: Int) = ByteArray(4) { (n shr (8 * it)).toByte() }
        val wav = "RIFF".toByteArray() + le(40) + "WAVEdata".toByteArray() + le(4) + byteArrayOf(1, 2, 3, 4)
        val data = java.util.Base64.getEncoder().encodeToString(wav)
        val server = mockwebserver3.MockWebServer()
        server.start()
        server.enqueue(mockwebserver3.MockResponse.Builder().body("""{"steps":[{"type":"model_output","content":[{"type":"audio","data":"$data"}]}]}""").build())
        server.enqueue(mockwebserver3.MockResponse.Builder().code(429).build())
        val speech = GeminiSpeech("k", server.url("/"), okhttp3.OkHttpClient(), now = { 0L })
        assertEquals(listOf<Byte>(1, 2, 3, 4), speech.say("A long enough line to not be kept for later use.", "Aoede")!!.toList())
        assertNull(speech.say("Second", "Aoede"))
        assertNull(speech.say("Third", "Aoede"))
        assertEquals(2, server.requestCount)
        server.close()
    }

    @Test
    fun aNamedPlaceIsOfferedAndYesStartsGuiding() = runBlocking {
        val shop = com.travelassistant.core.NamedPlace("Annur Tea Stall", com.travelassistant.core.GeoPoint(11.2, 77.1))
        val talk = Talk(store(), { _, _ -> "Annur Tea Stall is close." }, surroundings = { Surroundings("", listOf(shop)) })
        val voice = FakeVoice(words("chai?"), words("yes please"))
        talk.run(voice)
        assertTrue(voice.said.any { it.endsWith(OFFER) })
        assertEquals(shop, talk.state.value.go)
        assertNull(placeNamed("Some other shop", listOf(shop)))
    }
}

package com.travelassistant.companion

import com.travelassistant.core.NamedPlace
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

sealed interface Heard {
    data class Words(val text: String) : Heard
    data object Silence : Heard
    /** [say] is spoken before the conversation ends. */
    data class Failed(val say: String) : Heard
}

/** The microphone and the loudspeaker. */
interface Voice {
    /** True once speech is being turned into text by the online service. */
    val online: Boolean
    /** Returns when finished or interrupted. [phoneOnly] keeps to the voice that needs no internet. */
    suspend fun speak(text: String, phoneOnly: Boolean = false)
    suspend fun listen(): Heard
    fun interrupt()
    fun close()
}

/** What answers. Null means Gemini refused the words as unsafe. Throws if it can't be reached. */
fun interface Brain {
    suspend fun reply(turns: List<Turn>, surroundings: String): String?
}

enum class Phase { IDLE, STARTING, LISTENING, THINKING, SPEAKING }

/**
 * [help] keeps the call buttons up until the next conversation. [online] shows that the online speech
 * service is in use. [closed] means they said or pressed stop, so the app goes back to its home page.
 */
data class TalkState(
    val phase: Phase = Phase.IDLE,
    val help: Boolean = false,
    val online: Boolean = false,
    val closed: Boolean = false,
    /** A place just suggested, shown as a Go button. */
    val offer: NamedPlace? = null,
    /** They said yes or pressed Go: the app starts guiding to it. */
    val go: NamedPlace? = null,
)

private const val SILENCES_END = 2
/** How long a follow-up such as "how far is that?" still knows what was said. */
private const val REMEMBER_MS = 10 * 60 * 1000L

/** One conversation: listen, answer, listen again, until "stop", a tap or silence. */
class Talk(
    private val store: CompanionStore,
    private val brain: Brain,
    private val now: () -> Long = System::currentTimeMillis,
    private val surroundings: suspend () -> Surroundings = { Surroundings() },
) {
    private var remembered = emptyList<Turn>()
    private var rememberedAtMs = 0L

    /** They want to stop. With the call buttons up, the screen stays so those are not lost. */
    fun close() = mutable.update { it.copy(closed = !it.help) }

    fun closedSeen() = mutable.update { it.copy(closed = false) }

    /** Go to the place on offer. */
    fun go() = mutable.update { it.copy(go = it.offer, offer = null) }

    fun goSeen() = mutable.update { it.copy(go = null) }

    private val mutable = MutableStateFlow(TalkState())
    val state: StateFlow<TalkState> = mutable

    private fun phase(phase: Phase) = mutable.update { it.copy(phase = phase) }

    suspend fun run(voice: Voice) {
        val started = now()
        val turns = mutableListOf<Turn>()
        val before = if (started - rememberedAtMs < REMEMBER_MS) remembered else emptyList()
        var silences = 0
        mutable.value = TalkState(Phase.STARTING)
        var offered: NamedPlace? = null

        suspend fun say(text: String) {
            phase(Phase.SPEAKING)
            // Anything about getting help never waits for, or depends on, the internet.
            voice.speak(text, phoneOnly = text == HELP_MESSAGE || givesHelpline(text))
        }
        suspend fun answer(text: String) {
            turns += Turn(false, text)
            store.keep(started, turns)
            say(text)
        }
        try {
            mutable.update { it.copy(online = voice.online) }
            say(GREETING)
            while (true) {
                phase(Phase.LISTENING)
                val heard = voice.listen()
                // The service can change while listening.
                mutable.update { it.copy(online = voice.online) }
                when (heard) {
                    is Heard.Silence -> if (++silences >= SILENCES_END) return
                    is Heard.Failed -> return say(heard.say)
                    is Heard.Words -> {
                        silences = 0
                        val said = heard.text
                        turns += Turn(true, said)
                        store.keep(started, turns)
                        val asked = offered
                        offered = null
                        mutable.update { it.copy(offer = null) }
                        when {
                            // Checked on the phone first, so it works with no internet.
                            isRisk(said) -> {
                                mutable.update { it.copy(help = true) }
                                answer(HELP_MESSAGE)
                            }
                            isStop(said) -> {
                                say(GOODBYE)
                                return close()
                            }
                            asked != null && isYes(said) -> {
                                say(STARTING)
                                mutable.update { it.copy(go = asked) }
                                return
                            }
                            asksIfPerson(said) -> answer(NOT_A_PERSON)
                            else -> {
                                phase(Phase.THINKING)
                                var known = emptyList<NamedPlace>()
                                val reply = try {
                                    val facts = runCatching { surroundings() }.getOrDefault(Surroundings())
                                    known = facts.places
                                    brain.reply(store.context(started, turns, before), facts.text) ?: HELP_MESSAGE
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    say(NO_REPLY)
                                    continue
                                }
                                if (givesHelpline(reply) || reply == HELP_MESSAGE) {
                                    mutable.update { it.copy(help = true) }
                                }
                                val place = if (givesHelpline(reply) || reply == HELP_MESSAGE) null
                                else placeNamed(reply, known)
                                if (place == null) {
                                    answer(reply)
                                } else {
                                    offered = place
                                    mutable.update { it.copy(offer = place) }
                                    answer("$reply $OFFER")
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            if (turns.isNotEmpty()) {
                remembered = (before + turns).takeLast(12)
                rememberedAtMs = now()
            }
            phase(Phase.IDLE)
        }
    }
}

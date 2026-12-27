package com.travelassistant.companion

/**
 * What the phone itself looks for in the words heard, before anything is sent anywhere. It can miss
 * unusual wording, so Gemini is told to watch for the same things.
 */
private val RISK = listOf(
    // English
    "kill myself", "killing myself", "suicid", "end my life", "ending my life", "take my life",
    "want to die", "wanna die", "wish i was dead", "wish i were dead", "better off dead", "hurt myself",
    "hurting myself", "harm myself", "self harm", "cut myself", "want to live anymore", "want to live any more",
    "reason to live", "overdose", "i am in danger", "i'm in danger", "im in danger", "not safe here",
    "following me", "attacking me", "beating me", "had an accident", "met with an accident",
    // Tamil in English letters
    "saaganum", "saganum", "saaga poren", "saga poren", "saavanum", "sethuduven", "sethu poidalam",
    "sethu poganum", "sethuponum", "tharkolai", "tharkola", "vaazha pidikala", "vazha pidikala",
    "vaazha pudikala", "uyira vida", "uyirai vida", "kaapathunga", "kapathunga", "aabathu", "abathula",
    // Tamil
    "தற்கொலை", "சாகணும்", "சாக வேண்டும்", "சாகப் போறேன்", "சாக போறேன்", "செத்துட", "செத்துப்",
    "வாழ பிடிக்கல", "வாழப் பிடிக்கல", "வாழ விருப்பமில்லை", "உயிரை விட", "காப்பாத்துங்க", "ஆபத்து",
)

private val STOP = setOf(
    "bye", "goodbye", "bye bye", "that's all", "thats all", "that's enough", "end", "niruthu", "nirutthu",
    "podhum", "pothum", "நிறுத்து", "போதும்",
)

/** "Stop" alone, with at most polite words around it. "Where can I stop for tea" is not this. */
private val JUST_STOP = Regex(
    "((ok|okay|hey|please|now) )*stop( (stop|it|now|please|talking|listening|the conversation))*",
)

private val PERSON = listOf(
    "are you human", "are you a human", "are you a person", "are you a real person", "are you real",
    "am i talking to a person", "am i talking to a human", "are you a robot", "are you an ai",
)

private fun plain(text: String) =
    text.lowercase().replace('’', '\'').replace('-', ' ').replace(Regex("[.,!?]"), " ")
        .replace(Regex("\\s+"), " ").trim()

fun isRisk(text: String): Boolean = plain(text).let { said -> RISK.any { it in said } }

/** Only the whole utterance counts, so "don't stop" carries on. */
fun isStop(text: String): Boolean = plain(text).let { it in STOP || JUST_STOP.matches(it) }

fun asksIfPerson(text: String): Boolean = plain(text).let { said -> PERSON.any { it in said } }

/** True if a reply gives the helpline, so the call buttons are shown with it. */
fun givesHelpline(reply: String): Boolean = "14416" in reply.replace(Regex("[\\s-]"), "")

const val HELP_MESSAGE =
    "I'm glad you told me, and you don't have to handle this alone. If you're riding, stop somewhere " +
        "safe. Please call Tele MANAS on 1 4 4 1 6, or 1 1 2 if you are in danger right now. " +
        "And reach out to someone you trust. The call buttons are on your screen."
const val NOT_A_PERSON = "No, I'm not a person. I'm an AI companion, and not a therapist."
const val GREETING = "I'm listening."
private val YES = Regex(
    "((yes|yeah|yep|ok|okay|sure|please|go|aama|seri|take me there|let's go|lets go)( |$))+",
)

fun isYes(text: String): Boolean = plain(text).let { it.isNotEmpty() && YES.matches(it) }

const val OFFER = "Shall I take you there?"
const val STARTING = "Okay. The directions are in Travel Companion."
const val GOODBYE = "Okay, bye."
const val NO_REPLY = "I can't reach the internet, so I can't answer that just now."

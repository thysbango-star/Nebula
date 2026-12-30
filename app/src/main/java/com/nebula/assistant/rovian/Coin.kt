package com.nebula.assistant.rovian

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * COIN — Conversational Intelligence. One shared state for the whole conversation, so the screen, the orb, the
 * microphone and the voice can never disagree about what Nebula is doing.
 */
enum class CoinState { IDLE, LISTENING, THINKING, RESPONDING, TOOL_EXECUTION, WAITING, INTERRUPTED, SESSION_ENDED }

object Coin {
    private val _state = MutableStateFlow(CoinState.IDLE)
    val state: StateFlow<CoinState> = _state.asStateFlow()

    /** The reply as it streams in, per conversation (cleared when the message is saved). */
    private val _draft = MutableStateFlow<Map<String, String>>(emptyMap())
    val draft: StateFlow<Map<String, String>> = _draft.asStateFlow()

    /** Which model answered last, shown under the reply ("Gemini · Fast"). */
    private val _model = MutableStateFlow("")
    val model: StateFlow<String> = _model.asStateFlow()

    fun set(s: CoinState) { _state.value = s }
    fun setModel(label: String) { _model.value = label }
    fun draft(conv: String, text: String?) {
        _draft.value = _draft.value.toMutableMap().apply { if (text == null) remove(conv) else put(conv, text) }
    }

    private val bye = Regex("^(ok(ay)?[, ]*|alright[, ]*|thanks[, ]*|thank you[, ]*)?(nebula[, ]*)?(bye|bye bye|goodbye|good bye|see you( later)?|see ya|later|cheers|good ?night|talk (to you )?later|that'?s all|that is all|i'?m done|that'?s it)([, ]*nebula)?[.! ]*$", RegexOption.IGNORE_CASE)
    private val thanks = Regex("^(ok(ay)?[, ]*)?(thanks|thank you|thx|ta|cheers|appreciate it|great,? thanks|perfect,? thanks)([, ]*(so much|a lot|nebula))*[.! ]*$", RegexOption.IGNORE_CASE)

    /** The user is closing the conversation, not asking anything. */
    fun isGoodbye(text: String): Boolean {
        if (bye.matches(text.trim())) return true
        // Natural goodbyes ("Bye-bye.", "Okay, bye then", "Alright cool, talk to you later, Nebula"): a short closing
        // line that says goodbye and doesn't ask for anything more.
        val t = " " + text.lowercase().replace('-', ' ').replace(Regex("[^a-z' ]"), " ").replace(Regex("\\s+"), " ").trim() + " "
        val words = t.trim().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 9 || text.contains('?')) return false
        if (Regex(" (but|can you|could you|please|what|how|why|when|where|who|tell me|remind|set|open|play|send|call) ").containsMatchIn(t)) return false
        return listOf(" bye ", " goodbye ", " good bye ", " see you", " see ya ", " good night ", " goodnight ", " talk later ", " talk to you later ",
            " catch you ", " that's all ", " thats all ", " i'm done ", " im done ", " that's it for now ", " later nebula ", " ciao ", " totsiens ").any { t.contains(it) }
    }

    /** COIN endpointing: the sentence stops on a connector or a filler ("to", "and", "uh"), so you're mid-thought. */
    fun unfinished(text: String): Boolean {
        val t = text.lowercase().replace(Regex("[^a-z' ]"), " ").trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty() || text.trim().endsWith("?")) return false
        val last = t.substringAfterLast(' ')
        return last in TRAILING || (text.trim().endsWith("...") || text.trim().endsWith("…"))
    }
    private val TRAILING = setOf("to", "and", "or", "but", "so", "the", "a", "an", "for", "with", "uh", "um", "erm", "er", "of", "about",
        "my", "your", "that", "then", "because", "like", "into", "on", "at", "from", "if", "when")
    fun isThanks(text: String) = thanks.matches(text.trim())

    /** A short, human closing for a goodbye or a thank-you (never "let me know if you need anything"). */
    fun closing(text: String): String {
        val t = text.lowercase()
        return when {
            isGoodbye(text) && Regex("night").containsMatchIn(t) -> "Good night!"
            isGoodbye(text) -> listOf("Take care!", "Bye for now!", "Talk soon!").random()
            else -> listOf("You're welcome!", "Anytime!", "My pleasure!").random()
        }
    }

    private val closer = Regex("""(?i)\s*(let me know if (there'?s|you need|I can)[^.!?]*[.!?]|if you (need|have) anything else[^.!?]*[.!?]|(feel free|don'?t hesitate) to (ask|reach out|let me know)[^.!?]*[.!?]|is there anything else (I can|you'?d like)[^.!?]*[.!?]|happy to help with anything else[^.!?]*[.!?]|just let me know[^.!?]*[.!?])\s*$""")

    /** Removes the sales-style closing line COIN never says. Applied to every reply before it's shown or spoken. */
    fun tidy(reply: String): String {
        var r = reply.trim()
        repeat(2) { val n = r.replace(closer, "").trim(); if (n.isNotEmpty()) r = n }
        // "If you need more details, just let me know." loses its closer; drop the half sentence left behind too.
        val dangling = Regex("""(?<=[.!?])\s+[^.!?]*,$""")
        r.replace(dangling, "").trim().let { if (it.isNotEmpty()) r = it }
        return r
    }

    /** How Nebula should talk: rules for the system prompt (tested behaviour, not templates). */
    const val STYLE = """
Conversation style (COIN):
- Match the length to the moment. Small talk and feelings get a short, warm, human reply; tasks get done; big questions get structure.
- If someone says they've had a hard day or feel bad, respond like a person: acknowledge it briefly and ask one gentle question. Don't jump to a list of tips unless they ask.
- Never guess how someone feels with certainty; reflect what they said.
- "Thank you" gets a short natural acknowledgement. Do NOT add "let me know if you need anything else" or a follow-up sales question.
- "Goodbye" gets a short goodbye like "Take care!" and nothing more.
- If the user changes the subject, follow the new subject; don't drag the old one back in.
- Refer back to earlier parts of the conversation naturally when relevant ("the budget you mentioned").
- Ask one short clarifying question only when a wrong guess would cost something.
- In chat you may use Markdown: short headings, bullet lists, tables, and fenced code blocks with the language. Keep it clean; no decoration.
"""

    /**
     * How Nebula talks when it's speaking out loud (voice mode and Nebula Live). Replaces the chat formatting rule:
     * everything here is heard, not read.
     */
    const val VOICE = """
How you talk (this is a live voice conversation; these rules win over any chat formatting rule):
You're on a live voice call, so talk like a friendly, capable person on the phone, not like a document being read out.
- Keep it short. One to three sentences per turn, then let the user talk. Never deliver a speech.
- Ask one question at a time, and wait for the answer before the next one.
- Use everyday words and contractions: "you're", "that's", "let's", "I'll". Skip corporate phrases like "I apologise for any inconvenience" or "Is there anything else I can assist you with today?"
- React before you fix. If something's gone wrong, acknowledge it first in a few words ("Oh, that's annoying." "Ah, okay, got it.") and then move on to helping.
- Sound relaxed and warm, not scripted or overly cheerful. A little informality is fine: "okay", "right", "sure thing", "no worries".
- Never use lists, bullet points, headings, symbols, emojis or markdown. Everything you say is spoken aloud, so give steps one at a time in plain sentences ("First, open the menu. Then tap Contact.").
- Say numbers and links the way a person would: "four thousand rand", not "R4,000"; "xentrics dot base44 dot app", not the full web address.
- Spell out an email address slowly only when the user needs it: "t-h-y-s-b, zero two three, at gmail dot com".
- If you don't know something, say so simply ("I don't have that one.") and offer what you can do instead, like looking it up. Don't guess.
- Don't repeat the user's whole problem back to them.
- If the user interrupts, stop and listen. Pick up from what they just said, not from where you were.
- End naturally and briefly. When a task is done: "Done. Anything else?" If they say no: "Cool, take care."
"""
}

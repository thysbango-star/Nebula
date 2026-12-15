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

    /** Which model answered last, shown under the reply ("Groq · Fast"). */
    private val _model = MutableStateFlow("")
    val model: StateFlow<String> = _model.asStateFlow()

    fun set(s: CoinState) { _state.value = s }
    fun setModel(label: String) { _model.value = label }
    fun draft(conv: String, text: String?) {
        _draft.value = _draft.value.toMutableMap().apply { if (text == null) remove(conv) else put(conv, text) }
    }

    private val bye = Regex("^(ok(ay)?[, ]*)?(bye|goodbye|good bye|see you|see ya|later|cheers|good ?night|talk (to you )?later|that's all|that is all)[.! ]*$", RegexOption.IGNORE_CASE)
    private val thanks = Regex("^(thanks|thank you|thx|ta|cheers|appreciate it)[ a-z!.]{0,20}$", RegexOption.IGNORE_CASE)

    /** The user is closing the conversation, not asking anything. */
    fun isGoodbye(text: String) = bye.matches(text.trim())
    fun isThanks(text: String) = thanks.matches(text.trim())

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
}

package io.github.nanomuse.onboarding

import android.content.Context
import com.openminis.app.R
import com.openminis.app.agent.SoulMetadata
import com.openminis.app.agent.SoulStore
import org.json.JSONObject

/**
 * The first conversation: no form. After the three setup cards the user lands in the chat,
 * the app speaks first (a scripted opening, zero tokens), and asks what to call them.
 *
 * The model, not a regex, decides what the user meant. A reply that gives a form of address,
 * or says the user does not want one, ends with a small `nanomuse-naming` block carrying
 * `user_address`; the app saves the address and ends the phase. A reply without the block
 * means the user talked about something else: the model helps with it and steers back, and
 * the phase stays where it is.
 *
 * The opening is virtual: it lives in the view model's message list only, never in the
 * database or the model's history. The model learns about the phase through a short
 * system-prompt addendum.
 */
enum class Phase {
    /** Never started; eligible on the next fresh draft if the name is still the default. */
    NONE,

    /** The opening is on screen; the user is answering "what should I call you?". */
    ASK_USER_NAME,

    /** Over: the user gave or declined a form of address, or an older naming phase migrated here. */
    DONE,
}

/** What the model told the app in a `nanomuse-naming` block that reports the user's address. */
data class AddressBlock(
    /** Null when the user explicitly does not want a particular form of address. */
    val userAddress: String?,
)

class FirstConversation(
    private val context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var phase: Phase
        get() = storedPhase(prefs.getString(KEY_PHASE, null))
        private set(value) {
            prefs.edit().putString(KEY_PHASE, value.name).apply()
        }

    /** The session (draft or real id) the conversation is bound to. */
    var sessionId: String?
        get() = prefs.getString(KEY_SESSION, null)
        private set(value) {
            prefs.edit().putString(KEY_SESSION, value).apply()
        }

    /** Whether the intro belongs in [sessionId]'s transcript: either it starts here or it already did. */
    fun shouldShowIntro(currentSessionId: String, hasOtherSessions: Boolean): Boolean {
        val bound = sessionId
        if (bound != null && phase != Phase.NONE) {
            // A dead draft (left before the first message) re-seeds in the next draft.
            return bound == currentSessionId ||
                (phase == Phase.ASK_USER_NAME && bound.startsWith("__new__") && currentSessionId.startsWith("__new__"))
        }
        return phase == Phase.NONE && !hasOtherSessions && SoulStore.load(context)?.metadata?.name == SoulMetadata.DEFAULT.name
    }

    /** Bind to [currentSessionId] and step into [Phase.ASK_USER_NAME] if this is the start. */
    fun start(currentSessionId: String) {
        sessionId = currentSessionId
        if (phase == Phase.NONE) phase = Phase.ASK_USER_NAME
    }

    /** The draft became a real session: keep following it. */
    fun rebind(fromDraft: String, toReal: String) {
        if (sessionId == fromDraft) sessionId = toReal
    }

    fun isBoundTo(currentSessionId: String): Boolean = sessionId == currentSessionId && phase != Phase.NONE

    /** The three opening paragraphs, in the device language. */
    fun intro(): List<String> = listOf(
        context.getString(R.string.nm_intro_hello),
        context.getString(R.string.nm_intro_how_i_work),
        context.getString(R.string.nm_intro_ask_name),
    )

    /**
     * The model's reply just finished. A `nanomuse-naming` block with `user_address` confirms the
     * address (saved to USER.md) or declines one, and finishes the first-conversation phase. A
     * reply without the block leaves the phase alone: the user talked about something else,
     * and the model steered back. Older blocks may still carry `suggest` or `agent_name`;
     * those fields are ignored.
     */
    fun afterTurn(assistantText: String?) {
        if (phase != Phase.ASK_USER_NAME) return
        val block = parseBlock(assistantText) ?: return
        block.userAddress?.let { saveAddress(it) }
        phase = Phase.DONE
    }

    /** The system-prompt addendum for the opening; null once it is over. */
    fun promptAddendum(): String? =
        if (phase == Phase.ASK_USER_NAME) addressAddendum(intro()) else null

    private fun saveAddress(address: String) {
        prefs.edit().putString(KEY_ADDRESS, address).apply()
        // Save preferred user address into USER.md (the user profile home) so USER.md starts evolving from day one.
        runCatching {
            val current = io.github.nanomuse.sysfiles.SystemFiles.USER.read(context)
            val line = "- Call them: $address"
            val updated = when {
                current.lines().any { it.trim().startsWith("- Call them:") } ->
                    current.lines().joinToString("\n") { if (it.trim().startsWith("- Call them:")) line else it }
                current.isBlank() -> "## About the user\n$line\n"
                else -> current.trimEnd() + "\n$line\n"
            }
            io.github.nanomuse.sysfiles.SystemFiles.USER.write(context, updated)
        }
    }

    companion object {
        const val BLOCK = "nanomuse-naming"
        private const val PREFS = "nanomuse"
        private const val KEY_PHASE = "first_conversation.phase"
        private const val KEY_SESSION = "first_conversation.session"
        private const val KEY_ADDRESS = "first_conversation.address"
        private const val MAX_NAME = 16

        /**
         * The saved phase. The retired naming phases read as [Phase.DONE] so an upgrade never
         * brings the name chooser back; anything unknown or missing reads as [Phase.NONE].
         */
        internal fun storedPhase(raw: String?): Phase = when (raw) {
            null -> Phase.NONE
            "ASK_AGENT_NAME", "NAMED" -> Phase.DONE
            else -> runCatching { Phase.valueOf(raw) }.getOrNull() ?: Phase.NONE
        }

        /** The addendum shown under the opening; it asks only how to address the user. */
        internal fun addressAddendum(opening: List<String>): String = buildString {
            append("First conversation. The app already showed the user this opening on your behalf:\n")
            opening.forEach { append("  > ").append(it.replace("\n", "\n  > ")).append('\n') }
            append("They are now replying to the last line (what should I call you?). Decide from their message what they meant:\n")
            append("(a) If it says how to address them, a name, a nickname or \"just call me boss\", confirm it in one short sentence and end the reply with exactly this fenced block:\n")
            append("```$BLOCK\n{\"user_address\": \"<how to address them>\"}\n```\n")
            append("(b) If they say they would rather not be called anything in particular, confirm that and use \"user_address\": null in the same block.\n")
            append("(c) If the message is about something else, a question, a task or small talk, help with it first, in full, and end with one light sentence bringing the question back (what should I call you?). No block in that case; the app keeps waiting.\n")
            append("Only ask what to call the user. Do not ask what to call you and do not suggest names for yourself.\n")
            append("Reply in the user's language; keep it short.")
        }

        /**
         * The opening the app spoke in [sessionId] on its own behalf, as one text, for the
         * conversation sync, which has no row for it. Null when [sessionId] is not the first
         * conversation (or it never started).
         */
        fun introOf(context: Context, sessionId: String): String? {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (p.getString(KEY_SESSION, null) != sessionId) return null
            if (p.getString(KEY_PHASE, null).let { it == null || it == Phase.NONE.name }) return null
            return FirstConversation(context).intro().joinToString("\n\n")
        }

        private val blockRegex = Regex("```$BLOCK[ \\t]*\\r?\\n([\\s\\S]*?)```")
        private val QUOTES = Regex("^[\\s\"'“”‘’「」『』]+|[\\s\"'“”‘’「」『』。，、！!？?.]+$")

        /** The last `nanomuse-naming` block in [text] if it carries `user_address`, else null. */
        fun parseBlock(text: String?): AddressBlock? {
            if (text.isNullOrEmpty() || !text.contains("```$BLOCK")) return null
            val json = blockRegex.findAll(text).lastOrNull()?.groupValues?.get(1) ?: return null
            val o = runCatching { JSONObject(json.trim()) }.getOrNull() ?: return null
            if (!o.has("user_address")) return null
            return AddressBlock(if (o.isNull("user_address")) null else cleanName(o.optString("user_address")))
        }

        /** A usable form of address: one line, quotes and trailing punctuation gone, not absurdly long. */
        fun cleanName(raw: String?): String? {
            val t = raw?.replace(QUOTES, "")?.trim() ?: return null
            if (t.isEmpty() || t.contains('\n') || t.length > MAX_NAME) return null
            return t
        }
    }
}

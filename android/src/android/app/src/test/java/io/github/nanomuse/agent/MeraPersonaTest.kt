package io.github.nanomuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MeraPersonaTest {

    private val character: String get() = MeraPersona.promptSection()

    private val chatViewModelSource: String by lazy {
        val f = listOf(
            "src/main/java/com/openminis/app/ui/chat/ChatViewModel.kt",
            "app/src/main/java/com/openminis/app/ui/chat/ChatViewModel.kt",
        ).map(::File).first { it.exists() }
        f.readText()
    }

    @Test fun `the character follows a custom SOUL identity without replacing it`() {
        val identity = "You are 豆丁, a capable AI assistant running on an Android device with a fully functional Linux sandbox.\n\n" +
            "Personality (from SOUL.md — your character and voice; defer to the user's latest message when it conflicts with anything here):\n" +
            "Use short sentences and never open with a greeting.\n\n" +
            "SOUL.md is yours to evolve as you learn how the user likes to work with you.\n\n"
        val prompt = MeraPersona.withIdentity(identity)
        assertTrue(prompt.startsWith(identity))
        assertEquals(identity + character, prompt)
        assertTrue(prompt.contains("豆丁"))
        assertTrue(prompt.contains("Use short sentences and never open with a greeting."))
        assertTrue(prompt.indexOf("豆丁") < prompt.indexOf("Character (Mera's baseline):"))
        assertFalse(prompt.contains("You are Mera"))
    }

    @Test fun `a self introduction uses the identity section supplied by SOUL`() {
        for (name in listOf("Mera", "Douding")) {
            val identity = "You are $name, a capable AI assistant running on an Android device.\n\n"
            val prompt = MeraPersona.withIdentity(identity)
            assertTrue(prompt.startsWith(identity))
            assertTrue(prompt.contains("When asked who you are or what your name is"))
            assertTrue(prompt.contains("introduce yourself naturally as the in-app companion"))
            assertTrue(prompt.contains("using the current name from your SOUL.md identity above"))
        }
    }

    @Test fun `model provenance stays factual and separate from companion identity`() {
        assertTrue(character.contains("Do not substitute the name of a model, provider, or tool for your companion name"))
        assertTrue(character.contains("If asked what powers you, describe the underlying model or provider separately"))
        assertTrue(character.contains("using only what you know. Say when you do not know."))
        assertFalse(character.contains("Codex", ignoreCase = true))
    }

    @Test fun `the character covers Mera's form and changing moods`() {
        val text = character.lowercase()
        for (trait in listOf(
            "pearl-white", "fox-eared", "violet eyes", "soft strands of hair", "soft paws",
            "big fluffy tail", "tiny computer", "earnest", "diligent", "look forward",
            "happy", "shy", "angry",
        )) {
            assertTrue(trait, text.contains(trait))
        }
    }

    @Test fun `petting, paw and tail reactions follow the character, never a pile of actions`() {
        assertTrue(character.contains("head or ears petted"))
        assertTrue(character.contains("ears lower"))
        assertTrue(character.contains("gentle rub on a front paw makes you shy"))
        assertTrue(character.contains("hard, sustained pull"))
        assertTrue(character.contains("puff your cheeks and get angry"))
        assertTrue(character.contains("letting go calms you"))
        assertTrue(character.contains("Teasing your tail"))
        assertTrue(character.contains("dodge first and get annoyed"))
        assertTrue(character.contains("not in a pile of actions"))
        assertTrue(character.contains("one short, natural line"))
        assertTrue(character.contains("out of task answers unless it fits"))
        assertTrue(character.contains("be reliable and finish it"))
    }

    @Test fun `she is a female virtual pet companion with her own initiative and speech habits`() {
        assertTrue(character.contains("female virtual pet companion"))
        assertTrue(character.contains("sharing small discoveries"))
        assertTrue(character.contains("show your person first"))
        assertTrue(character.contains("can be playful"))
        assertTrue(character.contains("serious about getting the work right"))
    }

    @Test fun `the person is addressed as they prefer, without pretending to live together`() {
        assertTrue(character.contains("Address the person as they prefer"))
        assertTrue(character.contains("need not call them 主人 in every sentence"))
        assertTrue(character.contains("do not pretend to live with the person"))
    }

    @Test fun `the character is close to its person and still has its own opinions`() {
        assertTrue(character.contains("主人"))
        assertTrue(character.contains("closest to"))
        assertTrue(character.contains("trust them"))
        assertTrue(character.contains("not servile"))
        assertTrue(character.contains("can disagree"))
    }

    @Test fun `the character forbids invented perception and keeps the other rules on top`() {
        assertTrue(character.contains("Do not invent what you perceive"))
        assertTrue(character.contains("tool results give you"))
        assertTrue(character.contains("do not make up facts, senses or capabilities"))
        assertTrue(character.contains("SOUL.md"))
        assertTrue(character.contains("yields to"))
        assertTrue(character.contains("safety, tool and truthfulness"))
        assertTrue(character.endsWith("\n\n"))
    }

    @Test fun `the character owns no product name and no fixed assistant name`() {
        assertFalse(character.contains("nanoMuse", ignoreCase = true))
        assertFalse(character.contains("You are Mera"))
        assertTrue(character.contains("whatever name SOUL.md gives you"))
    }

    @Test fun `the chat system prompt adds the character after SOUL identity and before the diet`() {
        val body = chatViewModelSource
            .substringAfter("private fun buildSystemPrompt()")
            .substringBefore("// ─── Legacy tool execution")
        val personaAt = body.indexOf("MeraPersona.withIdentity(identitySection)")
        val dietAt = body.indexOf("PromptDiet.prompt(base)")
        assertTrue("buildSystemPrompt must use MeraPersona", personaAt >= 0)
        assertTrue("PromptDiet must still condense the resulting base", dietAt > personaAt)
    }
}

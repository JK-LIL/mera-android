package io.github.nanomuse.onboarding

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstConversationTest {

    @Test fun `an address block carries the user's address only`() {
        val reply = "好的，Lin，记住了！那我呢——你想叫我什么？\n\n```nanomuse-naming\n{\"user_address\": \"Lin\", \"suggest\": [\"豆丁\", \"小满\"], \"agent_name\": \"豆丁\"}\n```"
        val b = FirstConversation.parseBlock(reply)!!
        assertEquals("Lin", b.userAddress)
    }

    @Test fun `declining an address is still an answer`() {
        val b = FirstConversation.parseBlock("Fine, no name then.\n```nanomuse-naming\n{\"user_address\": null}\n```")!!
        assertNull(b.userAddress)
    }

    @Test fun `detours and retired naming blocks leave the question waiting`() {
        assertNull(FirstConversation.parseBlock("今天上海多云，22 度左右。对了——我该怎么称呼你？"))
        assertNull(FirstConversation.parseBlock(null))
        assertNull(FirstConversation.parseBlock("```nanomuse-naming\nnot json\n```"))
        assertNull(FirstConversation.parseBlock("```nanomuse-naming\n{\"suggest\": [\"豆丁\", \"小满\"]}\n```"))
        assertNull(FirstConversation.parseBlock("```nanomuse-naming\n{\"agent_name\": \"豆丁\"}\n```"))
    }

    @Test fun `names are cleaned and bounded`() {
        assertEquals("豆丁", FirstConversation.cleanName("「豆丁」。"))
        assertEquals("Pip", FirstConversation.cleanName(" \"Pip\" "))
        assertNull(FirstConversation.cleanName(""))
        assertNull(FirstConversation.cleanName("a name that is far too long to be a name"))
        assertNull(FirstConversation.cleanName("two\nlines"))
    }

    @Test fun `the last block decides`() {
        val text = "```nanomuse-naming\n{\"user_address\": \"First\"}\n```\nlater\n```nanomuse-naming\n{\"user_address\": \"Kai\", \"suggest\": [\"a\", \"b\", \"c\", \"d\"]}\n```"
        assertEquals("Kai", FirstConversation.parseBlock(text)?.userAddress)

        val retiredLast = "```nanomuse-naming\n{\"user_address\": \"First\"}\n```\nlater\n```nanomuse-naming\n{\"agent_name\": \"豆丁\"}\n```"
        assertNull(FirstConversation.parseBlock(retiredLast))
    }

    @Test fun `retired naming phases read as done`() {
        assertEquals(Phase.DONE, FirstConversation.storedPhase("ASK_AGENT_NAME"))
        assertEquals(Phase.DONE, FirstConversation.storedPhase("NAMED"))
        assertEquals(Phase.ASK_USER_NAME, FirstConversation.storedPhase("ASK_USER_NAME"))
        assertEquals(Phase.NONE, FirstConversation.storedPhase(null))
        assertEquals(Phase.NONE, FirstConversation.storedPhase("unknown"))
    }

    @Test fun `the addendum asks only for the user's address`() {
        val addendum = FirstConversation.addressAddendum(listOf("Hello", "How I work", "What should I call you?"))
        assertTrue(addendum.contains("\"user_address\""))
        assertTrue(addendum.contains("What should I call you?"))
        assertFalse(addendum.contains("\"suggest\""))
        assertFalse(addendum.contains("\"agent_name\""))
        assertFalse(addendum.contains("豆丁"))
    }

    @Test fun `confirming an address finishes the phase and never renames the agent`() {
        withContext { ctx ->
            val soul = "---\nname: Mera\n---\n# Mera\n"
            ctx.soulFile().apply { parentFile?.mkdirs(); writeText(soul) }
            val fc = FirstConversation(ctx).apply { start("s1") }
            fc.afterTurn("好的，Lin。\n```nanomuse-naming\n{\"user_address\": \"Lin\", \"suggest\": [\"豆丁\"], \"agent_name\": \"豆丁\"}\n```")
            assertEquals(Phase.DONE, fc.phase)
            assertTrue(ctx.userFile().readText().contains("- Call them: Lin"))
            assertEquals(soul, ctx.soulFile().readText())
            assertNull(fc.promptAddendum())
        }
    }

    @Test fun `declining an address finishes the phase without touching the profile`() {
        withContext { ctx ->
            val fc = FirstConversation(ctx).apply { start("s1") }
            fc.afterTurn("不用特意称呼。\n```nanomuse-naming\n{\"user_address\": null}\n```")
            assertEquals(Phase.DONE, fc.phase)
            assertFalse(ctx.userFile().exists())
        }
    }

    @Test fun `a detour or retired agent-name block leaves the phase waiting and SOUL unchanged`() {
        withContext { ctx ->
            val soul = "---\nname: Mera\n---\n# Mera\n"
            ctx.soulFile().apply { parentFile?.mkdirs(); writeText(soul) }
            val fc = FirstConversation(ctx).apply { start("s1") }
            fc.afterTurn("今天有点累。")
            assertEquals(Phase.ASK_USER_NAME, fc.phase)
            fc.afterTurn("豆丁，我喜欢这个名字。\n```nanomuse-naming\n{\"agent_name\": \"豆丁\", \"suggest\": [\"豆丁\", \"小满\"]}\n```")
            assertEquals(Phase.ASK_USER_NAME, fc.phase)
            assertEquals(soul, ctx.soulFile().readText())
        }
    }

    private fun withContext(block: (TestContext) -> Unit) {
        val ctx = TestContext()
        try {
            block(ctx)
        } finally {
            ctx.files.deleteRecursively()
        }
    }

    /** Enough of a Context for preferences and USER.md; this module has no Robolectric. */
    private class TestContext : ContextWrapper(null) {
        private val prefs = MapPrefs()
        val files: File = Files.createTempDirectory("first-conversation").toFile()

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
        override fun getFilesDir(): File = files

        fun userFile() = File(files, "minis-global/memory/USER.md")
        fun soulFile() = File(files, "minis-global/memory/SOUL.md")
    }

    private class MapPrefs : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            @Suppress("UNCHECKED_CAST") (values[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = values.containsKey(key)
        override fun edit(): SharedPreferences.Editor = Editor()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        inner class Editor : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var wipe = false

            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending.remove(key) }
            override fun clear() = apply { wipe = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (wipe) values.clear()
                values.putAll(pending)
                pending.clear()
                wipe = false
            }
        }
    }
}

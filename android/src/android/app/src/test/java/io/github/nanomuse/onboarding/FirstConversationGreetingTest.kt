package io.github.nanomuse.onboarding

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The opening the app speaks for the assistant is part of the first-conversation prompt. It
 * used to introduce itself as nanoMuse in every language while the app and its character are
 * Mera.
 */
class FirstConversationGreetingTest {

    private val res: File = listOf("src/main/res", "app/src/main/res").map(::File).first { it.isDirectory }
    private val greetingRx = Regex("""<string name="nm_intro_hello">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

    @Test fun `the opening greeting introduces Mera, not nanoMuse`() {
        val files = (res.listFiles() ?: emptyArray())
            .filter { it.isDirectory && it.name.startsWith("values") }
            .map { File(it, "nm_strings.xml") }
            .filter { it.exists() }
        assertTrue("expected the locale string files, found ${files.size}", files.size >= 17)
        for (file in files) {
            val greeting = greetingRx.find(file.readText())?.groupValues?.get(1)
            assertTrue("${file.path}: no nm_intro_hello", greeting != null)
            val text = greeting.orEmpty()
            assertFalse("${file.path}: $text", text.contains("nanoMuse"))
            assertTrue("${file.path}: $text", text.contains("Mera"))
        }
    }
}

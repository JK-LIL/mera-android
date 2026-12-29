package io.github.nanomuse.chat

import com.openminis.app.ui.chat.MdBlock
import com.openminis.app.ui.chat.isShortPlainMarkdownParagraph
import com.openminis.app.ui.chat.parseMarkdownBlocks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortPlainMarkdownParagraphTest {
    @Test fun diagnosticRepliesAndMultilingualProseAreUnchangedParagraphs() = runBlocking {
        val replies = (0 until 24).map { "Fixture reply $it. A short local response." }
        val examples = replies + listOf(
            "A",
            "A message with  two spaces, punctuation: (yes)!  ",
            "A".repeat(256),
            "\u4eca\u5929\u4f1a\u4e0b\u96e8\u3002",
            "\u0645\u0631\u062d\u0628\u0627, Mera 42!",
            "The final emoji is \uD83C\uDF27.",
        )
        for (text in examples) {
            assertTrue("Expected plain paragraph: ${text.take(50)}", isShortPlainMarkdownParagraph(text))
            val paragraph = parseMarkdownBlocks(text).single()
            assertTrue("Production parser did not return a paragraph", paragraph is MdBlock.Paragraph)
            assertEquals(text, paragraph.raw)
        }
    }

    @Test fun formattingAndOutOfBoundsTextNeverUsePlainRendering() {
        val fallback = listOf(
            "", " ", " Indented text", "A".repeat(257),
            "# Heading", "> Quote", "- Bullet", "1. Numbered item", "---",
            "A\nsecond line", "A\rsecond line", "A\r\nsecond line",
            "A\u0085next", "A\u2028next", "A\u2029next",
            "A *styled* word", "A _styled_ word", "A ~~removed~~ word",
            "A `code` sample", "A \\*literal asterisk", "A \$x^2\$ result",
            "A \\(x^2\\) result", "A [link](https://example.com)",
            "A ![clip](minis://attachments/demo.mp4)", "A [partially typed link",
        )
        for (text in fallback) {
            assertFalse("Must use normal Markdown path: ${text.take(50)}", isShortPlainMarkdownParagraph(text))
        }
    }
}

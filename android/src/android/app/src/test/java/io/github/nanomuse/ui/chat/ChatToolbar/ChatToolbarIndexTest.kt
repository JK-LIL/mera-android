package io.github.nanomuse.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.random.Random

class ChatToolbarIndexTest {
    private data class Block(
        val id: String,
        val kind: String = "tool",
        val status: String? = "running",
        val content: String = "",
    )
    private data class Message(
        val id: String,
        val blocks: List<Block> = emptyList(),
        val assistant: Boolean = true,
    )
    private data class Delta(val blocks: List<Block>, val text: String = "")

    private fun accepts(block: Block) =
        block.status != null && block.kind != "thinking" && block.kind != "info"

    private fun index(messages: List<Message>) = ChatToolbarIndex(
        messages, Message::id, Message::assistant, Message::blocks, ::accepts,
    )

    private fun reference(messages: List<Message>, streaming: Map<String, Delta>): List<Block> =
        messages.filter { it.assistant }
            .flatMap { streaming[it.id]?.blocks ?: it.blocks }
            .filter(::accepts)

    @Test fun `ordered history and invalid latest tools retain earlier valid fallback`() {
        val old = Block("old")
        val latest = listOf(Block("thinking", "thinking"), Block("info", "info"), Block("pending", status = null))
        val messages = listOf(Message("a", listOf(old)), Message("u", listOf(Block("user")), false), Message("b", latest))
        val result = index(messages).overlay(emptyMap<String, Delta>(), Delta::blocks)
        assertEquals(listOf(old), result)
    }

    @Test fun `concurrent overlays preserve history order regardless of map iteration order`() {
        val messages = listOf(
            Message("a", listOf(Block("a-old"))),
            Message("b", listOf(Block("b"))),
            Message("c"),
            Message("d", listOf(Block("d"))),
        )
        val streaming = linkedMapOf("c" to Delta(listOf(Block("c-live"))), "a" to Delta(listOf(Block("a1"), Block("a2"))))
        assertEquals(reference(messages, streaming), index(messages).overlay(streaming, Delta::blocks))
    }

    @Test fun `empty overlay erases just its own range and removal restores canonical snapshot`() {
        val old = Block("old")
        val latest = Block("latest")
        val index = index(listOf(Message("a", listOf(old)), Message("b", listOf(latest))))
        val canonical = index.overlay(emptyMap<String, Delta>(), Delta::blocks)
        assertEquals(listOf(old), index.overlay(mapOf("b" to Delta(emptyList())), Delta::blocks))
        assertSame(canonical, index.overlay(emptyMap<String, Delta>(), Delta::blocks))
    }

    @Test fun `orphan and nonassistant streams never become toolbar history`() {
        val index = index(listOf(Message("a", listOf(Block("a"))), Message("u", assistant = false)))
        val canonical = index.overlay(emptyMap<String, Delta>(), Delta::blocks)
        val invalid = mapOf("missing" to Delta(listOf(Block("orphan"))), "u" to Delta(listOf(Block("user"))))
        assertSame(canonical, index.overlay(invalid, Delta::blocks))
    }

    @Test fun `unchanged accepted live tools reuse result but status and detail updates publish`() {
        val index = index(listOf(Message("a", listOf(Block("history"))), Message("b")))
        val tool = Block("live", content = "before")
        val first = index.overlay(mapOf("b" to Delta(listOf(tool), "text 1")), Delta::blocks)
        val textOnly = index.overlay(mapOf("b" to Delta(listOf(tool, Block("think", "thinking", content = "growth")), "text 2")), Delta::blocks)
        assertSame(first, textOnly)
        val completed = index.overlay(mapOf("b" to Delta(listOf(tool.copy(status = "success", content = "after")))), Delta::blocks)
        assertNotSame(first, completed)
        assertEquals(listOf(Block("history"), tool.copy(status = "success", content = "after")), completed)
    }

    @Test fun `separate canonical snapshots and sessions never reuse stale history`() {
        val live = mapOf("a" to Delta(listOf(Block("live"))))
        assertEquals(listOf(Block("live")), index(listOf(Message("a"))).overlay(live, Delta::blocks))
        assertEquals(listOf(Block("other")), index(listOf(Message("b", listOf(Block("other"))))).overlay(live, Delta::blocks))
    }

    @Test fun `randomized overlays match full merge and filter including empty and duplicate ranges`() {
        val random = Random(115)
        repeat(120) {
            val messages = List(random.nextInt(1, 55)) { n ->
                Message("m${n / 2}", List(random.nextInt(5)) { b ->
                    Block("$n-$b", listOf("tool", "thinking", "info")[random.nextInt(3)], if (random.nextBoolean()) "running" else null)
                }, assistant = random.nextInt(4) != 0)
            }
            val index = index(messages)
            repeat(12) {
                val streaming = (messages.map { it.id } + "orphan").shuffled(random)
                    .take(random.nextInt(messages.size + 1)).associateWith { id ->
                        Delta(List(random.nextInt(4)) { b -> Block("$id-live-$b", if (random.nextBoolean()) "tool" else "thinking") })
                    }
                assertEquals(reference(messages, streaming), index.overlay(streaming, Delta::blocks))
            }
        }
    }

    @Test fun `text ticks inspect active ranges rather than ten thousand historical messages`() {
        val messages = List(10_000) { Message("m$it", listOf(Block("tool$it"))) }
        var messageReads = 0
        var blockChecks = 0
        val index = ChatToolbarIndex(messages, Message::id, Message::assistant, {
            messageReads++
            it.blocks
        }, {
            blockChecks++
            accepts(it)
        })
        assertEquals(10_000, messageReads)
        assertEquals(10_000, blockChecks)
        messageReads = 0
        blockChecks = 0
        val liveTools = listOf(Block("live"))
        val first = index.overlay(mapOf("m9999" to Delta(liveTools)), Delta::blocks)
        repeat(500) { tick ->
            assertSame(first, index.overlay(mapOf("m9999" to Delta(liveTools, "text $tick")), Delta::blocks))
        }
        assertEquals(0, messageReads)
        assertEquals(1, blockChecks)
        // New lists with changing thinking still compare/filter only the live range.
        repeat(500) { tick ->
            assertSame(first, index.overlay(mapOf("m9999" to Delta(listOf(liveTools.single(), Block("t", "thinking", content = "$tick")))), Delta::blocks))
        }
        assertEquals(0, messageReads)
        assertEquals(1_001, blockChecks)

        // The previous merge/filter pipeline visits the complete history every tick.
        var baselineMessageReads = 0
        var baselineBlockChecks = 0
        repeat(500) {
            val streaming = mapOf("m9999" to Delta(liveTools))
            val merged = messages.map { message ->
                baselineMessageReads++
                streaming[message.id]?.let { message.copy(blocks = it.blocks) } ?: message
            }
            val baseline = merged.filter { it.assistant }.flatMap { it.blocks }.filter {
                baselineBlockChecks++
                accepts(it)
            }
            assertEquals(first, baseline)
        }
        assertEquals(5_000_000, baselineMessageReads)
        assertEquals(5_000_000, baselineBlockChecks)
    }

    @Test fun `manual reading skips geometry and idle following samples without a streaming prerequisite`() {
        var nearReads = 0
        var geometryReads = 0
        fun sample(follow: Boolean, scrolling: Boolean, near: Boolean): Int? = chatLayoutFollowSample(
            follow, scrolling, { nearReads++; near }, { geometryReads++; 42 },
        )
        repeat(500) { assertNull(sample(false, false, true)) }
        assertEquals(0, nearReads)
        repeat(500) { assertNull(sample(true, true, true)) }
        assertEquals(0, nearReads)
        repeat(500) { assertNull(sample(true, false, false)) }
        assertEquals(500, nearReads)
        assertEquals(0, geometryReads)
        // Returning to bottom or finishing a scroll re-enables all layout safety nets.
        assertEquals(42, sample(true, false, true))
        assertEquals(1, geometryReads)
    }
}

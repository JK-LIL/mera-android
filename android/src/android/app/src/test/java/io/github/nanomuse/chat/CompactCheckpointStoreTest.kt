package io.github.nanomuse.chat

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CompactCheckpointStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    private var now = 1_800_000_000_000L
    private fun store(root: File = temporary.root) = CompactCheckpointStore(root) { now }

    private fun checkpoint(key: Char = 'a') = CompactCheckpoint(
        key = key.toString().repeat(64),
        anchorId = "message-anchor",
        active = true,
        recordIndex = 2,
        recordOffset = 9,
        completedSummary = "Synthetic completed summary",
        partialText = "Synthetic continuation \u4e2d\ud83d\udc31",
        ceiling = 8_192,
        segment = 3,
        continuationCount = 1,
        retryCount = 2,
    )

    @Test
    fun `recreation restores exact state and exposes only metadata without the key`() = runBlocking {
        val saved = checkpoint()
        store().save("session-a", saved)
        val reopened = store()
        assertEquals(CompactCheckpointMetadata(saved.key, saved.anchorId, true), reopened.peek("session-a"))
        assertEquals(saved, reopened.load("session-a", saved.key))
        assertNull(reopened.load("session-a", checkpoint('b').key))
        assertNull(reopened.load("session-b", saved.key))
        assertEquals(saved, reopened.load("session-a", saved.key))
    }

    @Test
    fun `conditional clear preserves replacement and other sessions`() = runBlocking {
        val old = checkpoint()
        val fresh = checkpoint('b').copy(active = false, completedSummary = null, partialText = "")
        store().save("one", old)
        store().save("two", old)
        store().save("one", fresh)
        store().clear("one", old.key)
        assertEquals(fresh, store().load("one", fresh.key))
        store().clear("one", fresh.key)
        assertNull(store().peek("one"))
        assertEquals(old, store().load("two", old.key))
        store().clear("two")
        assertNull(store().peek("two"))
        assertTrue(temporary.root.listFiles()!!.isEmpty())
    }

    @Test
    fun `expired and future timestamps are reclaimed on access`() = runBlocking {
        val ttl = 24 * 60 * 60 * 1_000L
        val saved = checkpoint()
        store().save("expired", saved)
        now += ttl - 1
        assertEquals(saved, store().load("expired", saved.key))
        now++
        store().save("current", saved)
        assertNull(store().peek("expired"))
        assertEquals(1, temporary.root.listFiles()!!.size)
        now--
        assertNull(store().peek("current"))
        assertTrue(temporary.root.listFiles()!!.isEmpty())
    }

    @Test
    fun `damaged payload unknown version and interrupted staging are discarded`() = runBlocking {
        val saved = checkpoint()
        store().save("source", saved)
        val slot = temporary.root.listFiles()!!.single()
        RandomAccessFile(slot, "rw").use { file ->
            file.seek(file.length() - 1)
            val last = file.readUnsignedByte()
            file.seek(file.length() - 1)
            file.writeByte(last xor 1)
        }
        assertNull(store().load("source", saved.key))
        assertFalse(slot.exists())

        store().save("source", saved)
        RandomAccessFile(slot, "rw").use { file -> file.seek(4); file.writeInt(99) }
        assertNull(store().peek("source"))
        assertFalse(slot.exists())

        store().save("source", saved)
        val pending = File(temporary.root, ".pending").apply { writeText("interrupted") }
        assertEquals(saved, store().load("source", saved.key))
        assertFalse(pending.exists())
    }

    @Test
    fun `failed staging leaves the prior slot intact`() = runBlocking {
        val saved = checkpoint()
        store().save("source", saved)
        val slot = temporary.root.listFiles()!!.single()
        val before = slot.readBytes()
        val obstruction = temporary.newFolder(".pending")
        val child = File(obstruction, "blocked").apply { writeText("synthetic obstruction") }
        try {
            store().save("source", checkpoint('b'))
            fail("Expected staging failure")
        } catch (_: IOException) {
            assertTrue(before.contentEquals(slot.readBytes()))
        }
        assertTrue(child.delete())
        assertTrue(obstruction.delete())
        assertEquals(saved, store().load("source", saved.key))
    }

    @Test
    fun `a copied slot cannot leak state across sessions`() = runBlocking {
        val saved = checkpoint()
        store().save("first", saved)
        val first = temporary.root.listFiles()!!.single()
        store().save("second", saved.copy(anchorId = "different-anchor"))
        val second = temporary.root.listFiles()!!.single { it != first }
        first.copyTo(second, overwrite = true)
        assertNull(store().peek("second"))
        assertFalse(second.exists())
        assertEquals(saved, store().load("first", saved.key))
    }

    @Test
    fun `bounded storage keeps latest slots and rejects oversize replacement`() = runBlocking {
        val saved = checkpoint()
        repeat(17) { i ->
            now++
            store().save("session-$i", saved)
        }
        assertEquals(16, temporary.root.listFiles()!!.size)
        assertNull(store().peek("session-0"))
        assertEquals(saved, store().load("session-1", saved.key))
        assertEquals(saved, store().load("session-16", saved.key))

        val exactLimit = "\u4e2d".repeat(96 * 1024 - 2) + "\ud83d\udc31"
        val large = saved.copy(completedSummary = exactLimit, partialText = exactLimit)
        store().save("session-16", large)
        assertEquals(large, store().load("session-16", large.key))
        try {
            store().save("session-16", large.copy(partialText = exactLimit + "x"))
            fail("Expected size rejection")
        } catch (_: IllegalArgumentException) {
            assertEquals(large, store().load("session-16", saved.key))
        }
    }

    @Test
    fun `concurrent stores keep independent slots and leave no staging files`() = runBlocking {
        val clock = AtomicLong(now)
        val writers = (0..5).map { CompactCheckpointStore(temporary.root, clock::incrementAndGet) }
        coroutineScope {
            writers.forEachIndexed { i, writer ->
                launch {
                    val saved = checkpoint().copy(recordOffset = i)
                    repeat(3) {
                        writer.save("session-$i", saved)
                        assertEquals(saved, storeWithClock(clock).load("session-$i", saved.key))
                        writer.clear("session-$i", checkpoint('b').key)
                    }
                }
            }
        }
        assertEquals(writers.size, temporary.root.listFiles()!!.size)
        writers.indices.forEach { i ->
            assertEquals(i, storeWithClock(clock).load("session-$i", checkpoint().key)?.recordOffset)
        }
    }

    private fun storeWithClock(clock: AtomicLong) = CompactCheckpointStore(temporary.root, clock::get)
}

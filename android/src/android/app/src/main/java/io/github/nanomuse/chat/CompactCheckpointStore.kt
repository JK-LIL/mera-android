package io.github.nanomuse.chat

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.UTFDataFormatException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.zip.CRC32
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class CompactCheckpointMetadata(val key: String, val anchorId: String, val active: Boolean)

/** Local resume state only: no transcript, provider configuration, or request/response logs. */
internal class CompactCheckpointStore private constructor(
    private val directory: () -> File,
    private val nowMillis: () -> Long,
) {
    constructor(context: Context) : this(
        { File(context.applicationContext.noBackupFilesDir, "compact-checkpoints") },
        System::currentTimeMillis,
    )

    internal constructor(directory: File, nowMillis: () -> Long = System::currentTimeMillis) :
        this({ directory }, nowMillis)

    suspend fun peek(sessionId: String): CompactCheckpointMetadata? = read(sessionId)?.let {
        CompactCheckpointMetadata(it.key, it.anchorId, it.active)
    }

    suspend fun load(sessionId: String, key: String): CompactCheckpoint? {
        if (!KEY.matches(key)) return null
        return read(sessionId)?.takeIf { it.key == key }
    }

    suspend fun save(sessionId: String, checkpoint: CompactCheckpoint) {
        require(validId(sessionId) && valid(checkpoint)) { "Invalid compaction checkpoint" }
        access { root ->
            Files.createDirectories(root.toPath())
            val slot = slot(root, sessionId)
            val now = nowMillis()
            if (now <= 0) throw IOException("Invalid checkpoint clock")
            val remaining = prune(root, now).filterNot { it.file == slot }
            val pending = File(root, PENDING)
            try {
                pending.outputStream().use { output ->
                    output.write(encode(slot.name, now, checkpoint))
                    output.fd.sync()
                }
                // Reserve room before publication without evicting the slot being replaced.
                remaining.sortedWith(compareBy({ it.updated }, { it.file.name }))
                    .take((remaining.size - MAX_SLOTS + 1).coerceAtLeast(0))
                    .forEach { Files.deleteIfExists(it.file.toPath()) }
                // Staging beside the destination permits atomic replacement. No non-atomic fallback.
                Files.move(pending.toPath(), slot.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(pending.toPath())
            }
        }
    }

    suspend fun clear(sessionId: String, expectedKey: String? = null) {
        if (!validId(sessionId) || expectedKey != null && !KEY.matches(expectedKey)) return
        access { root ->
            val now = nowMillis()
            prune(root, now)
            val slot = slot(root, sessionId)
            if (expectedKey == null || readSlot(slot, now)?.key == expectedKey) {
                Files.deleteIfExists(slot.toPath())
            }
        }
    }

    private suspend fun read(sessionId: String): CompactCheckpoint? {
        if (!validId(sessionId)) return null
        return try {
            access { root ->
                val now = nowMillis()
                prune(root, now)
                readSlot(slot(root, sessionId), now)
            }
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun <T> access(block: (File) -> T): T = withContext(Dispatchers.IO) {
        // Chat view models can overlap during recreation; all instances share this process lock.
        lock.withLock { block(directory()) }
    }

    private fun slot(root: File, sessionId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(sessionId.toByteArray(Charsets.UTF_16BE))
        return File(root, digest.joinToString("") { "%02x".format(it.toInt() and 0xff) } + SUFFIX)
    }

    private data class Slot(val file: File, val updated: Long)

    private fun prune(root: File, now: Long): List<Slot> {
        if (Files.notExists(root.toPath(), NOFOLLOW_LINKS)) return emptyList()
        val files = root.listFiles() ?: throw InvalidCheckpoint("Checkpoint directory unavailable")
        Files.deleteIfExists(File(root, PENDING).toPath())
        return files.mapNotNull { file ->
            if (!SLOT_NAME.matches(file.name)) return@mapNotNull null
            recover(file) {
                if (!validSlotFile(file)) throw InvalidCheckpoint()
                val updated = DataInputStream(file.inputStream().buffered()).use { it.readHeader(now) }
                Slot(file, updated)
            }
        }
    }

    private fun readSlot(file: File, now: Long): CompactCheckpoint? {
        if (!Files.exists(file.toPath(), NOFOLLOW_LINKS)) return null
        return recover(file) {
            if (!validSlotFile(file)) throw InvalidCheckpoint()
            val data = file.inputStream().use { input ->
                val size = input.channel.size()
                if (size !in MIN_BYTES.toLong()..MAX_BYTES.toLong()) throw InvalidCheckpoint()
                val bytes = ByteArray(size.toInt())
                DataInputStream(input).readFully(bytes)
                if (input.read() != -1) throw InvalidCheckpoint()
                bytes
            }
            decode(file.name, now, data)
        }
    }

    private inline fun <T> recover(file: File, block: () -> T): T? = try {
        block()
    } catch (failure: IOException) {
        if (failure !is InvalidCheckpoint && failure !is EOFException && failure !is UTFDataFormatException) {
            throw failure
        }
        Files.deleteIfExists(file.toPath())
        null
    }

    private class InvalidCheckpoint(message: String? = null) : IOException(message)

    private fun validSlotFile(file: File): Boolean {
        val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        return attributes.isRegularFile && attributes.size() in MIN_BYTES.toLong()..MAX_BYTES.toLong()
    }

    private fun DataInputStream.readHeader(now: Long): Long {
        if (readInt() != MAGIC || readInt() != VERSION) throw InvalidCheckpoint("Unknown checkpoint format")
        val updated = readLong()
        if (updated <= 0 || updated > now || now - updated >= TTL_MILLIS) {
            throw InvalidCheckpoint("Expired checkpoint")
        }
        return updated
    }

    private fun encode(slotName: String, now: Long, value: CompactCheckpoint): ByteArray {
        val bytes = ByteArrayOutputStream()
        val output = DataOutputStream(bytes)
        output.writeInt(MAGIC)
        output.writeInt(VERSION)
        output.writeLong(now)
        output.writeUTF(slotName)
        output.writeUTF(value.key)
        output.writeText(value.anchorId)
        output.writeBoolean(value.active)
        output.writeInt(value.recordIndex)
        output.writeInt(value.recordOffset)
        output.writeText(value.completedSummary)
        output.writeText(value.partialText)
        output.writeInt(value.ceiling)
        output.writeInt(value.segment)
        output.writeInt(value.continuationCount)
        output.writeInt(value.retryCount)
        val payload = bytes.toByteArray()
        // Detect accidental damage to otherwise parseable text or counters, not authentication.
        output.writeInt(checksum(payload, payload.size))
        return bytes.toByteArray()
    }

    private fun decode(slotName: String, now: Long, data: ByteArray): CompactCheckpoint {
        val payloadSize = data.size - Int.SIZE_BYTES
        val input = DataInputStream(ByteArrayInputStream(data))
        input.readHeader(now)
        if (input.readUTF() != slotName) throw InvalidCheckpoint("Checkpoint session mismatch")
        val key = input.readUTF()
        val anchorId = input.readText(MAX_ID) ?: throw InvalidCheckpoint("Missing checkpoint anchor")
        val active = when (input.readUnsignedByte()) {
            0 -> false
            1 -> true
            else -> throw InvalidCheckpoint("Invalid checkpoint state")
        }
        val value = CompactCheckpoint(
            key = key,
            anchorId = anchorId,
            active = active,
            recordIndex = input.readInt(),
            recordOffset = input.readInt(),
            completedSummary = input.readText(MAX_TEXT),
            partialText = input.readText(MAX_TEXT),
            ceiling = input.readInt(),
            segment = input.readInt(),
            continuationCount = input.readInt(),
            retryCount = input.readInt(),
        )
        if (!valid(value) || input.available() != Int.SIZE_BYTES || input.readInt() != checksum(data, payloadSize)) {
            throw InvalidCheckpoint("Invalid checkpoint payload")
        }
        return value
    }

    // Encode exact UTF-16 units so cursor/length semantics do not change on a round trip.
    private fun DataOutputStream.writeText(text: String?) {
        writeInt(text?.length ?: -1)
        if (text != null) writeChars(text)
    }

    private fun DataInputStream.readText(limit: Int): String? {
        val length = readInt()
        if (length == -1) return null
        if (length !in 0..limit || length * Char.SIZE_BYTES > available()) {
            throw InvalidCheckpoint("Invalid checkpoint text length")
        }
        return String(CharArray(length) { readChar() })
    }

    private companion object {
        val lock = Mutex()
        const val MAGIC = 0x4D43504B // MCPK
        const val VERSION = 1
        const val MAX_SLOTS = 16
        const val TTL_MILLIS = 24L * 60 * 60 * 1_000
        const val MAX_ID = 256
        const val MAX_TEXT = 96 * 1024
        const val MIN_BYTES = 20 // magic, version, timestamp, checksum
        const val MAX_BYTES = 2 * MAX_TEXT * Char.SIZE_BYTES + 1024
        const val PENDING = ".pending"
        const val SUFFIX = ".checkpoint"
        val KEY = Regex("[a-f0-9]{64}")
        val SLOT_NAME = Regex("[a-f0-9]{64}\\.checkpoint")

        fun validId(id: String): Boolean = id.isNotBlank() && id.length <= MAX_ID &&
            id.none { it.isISOControl() || it.isSurrogate() }

        fun valid(value: CompactCheckpoint): Boolean =
            KEY.matches(value.key) && validId(value.anchorId) && value.recordIndex >= 0 &&
                value.recordOffset >= 0 && value.ceiling > 0 && value.segment >= 0 &&
                value.continuationCount >= 0 && value.retryCount >= 0 &&
                (value.completedSummary?.length ?: 0) <= MAX_TEXT &&
                (value.partialText?.length ?: 0) <= MAX_TEXT

        fun checksum(data: ByteArray, size: Int): Int = CRC32().apply { update(data, 0, size) }.value.toInt()
    }
}

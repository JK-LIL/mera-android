// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.store

import io.github.nanomuse.interactions.ActivityScore
import io.github.nanomuse.interactions.InteractionGame
import io.github.nanomuse.interactions.InteractionGameOutcome
import io.github.nanomuse.interactions.InteractionGameResult
import io.github.nanomuse.plugins.api.InstalledPlugin
import io.github.nanomuse.plugins.api.PluginError
import io.github.nanomuse.plugins.api.PluginException
import io.github.nanomuse.plugins.api.PluginImport
import io.github.nanomuse.plugins.api.PluginPermission
import io.github.nanomuse.plugins.api.PluginSession
import io.github.nanomuse.plugins.api.immutablePermissions
import io.github.nanomuse.plugins.api.pluginError
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One instance per private root and process. Use an IO dispatcher for all operations. */
class PluginStore(private val root: File, private val accountKey: () -> String = { "local" }) {
    private data class Candidate(val owner: String, val archive: File, val installed: String?, val expires: Long, val digest: String)
    private data class ImportSlot(val owner: String, val epoch: Long, val archive: File)
    private val staging = File(root, "imports")
    private val candidates = mutableMapOf<PluginImport, Candidate>()
    private val departing = mutableSetOf<String>()
    private var active: Session? = null
    private var observedOwner: String? = null
    private var stagingInitialized = false
    private var epoch = 0L
    private var importsReading = 0

    @Synchronized
    fun list(expectedAccountKey: String? = null): List<InstalledPlugin> = diskCall {
        val owner = owner(expectedAccountKey)
        val installed = directories(owner).mapNotNull { dir ->
            try {
                readPluginState(dir)?.installed()
            } catch (_: PluginException) {
                // One corrupt state must not hide healthy activities or their management actions.
                null
            }
        }
        this.owner(owner)
        installed.sortedWith(compareBy({ it.manifest.name }, { it.manifest.id }))
    }

    fun inspect(source: InputStream, expectedAccountKey: String? = null): PluginImport = diskCall {
        val slot = synchronized(this) {
            val current = owner(expectedAccountKey)
            if (!stagingInitialized) {
                deleteTree(staging)
                stagingInitialized = true
            }
            pruneCandidates()
            if (candidates.size + importsReading >= 2) pluginError(PluginError.LIMIT_EXCEEDED)
            importsReading++
            ImportSlot(current, epoch, File(staging, "${UUID.randomUUID()}.meraplugin"))
        }
        var retained = false
        try {
            slot.archive.atomicWrite { source.copyBounded(it, MAX_ARCHIVE) }
            val inspected = inspectPackage(slot.archive)
            val manifest = inspected.manifest
            synchronized(this) {
                owner(slot.owner, PluginError.STALE_IMPORT)
                if (slot.epoch != epoch) pluginError(PluginError.STALE_IMPORT)
                val dir = directory(slot.owner, manifest.id)
                val existing = readPluginState(dir)
                checkImport(dir, existing, manifest.version, manifest.saveVersion)
                PluginImport(manifest, existing?.installed()).also { candidate ->
                    candidates[candidate] = Candidate(slot.owner, slot.archive, existing?.encode()?.toString(),
                        System.nanoTime() + IMPORT_TTL, inspected.contentFingerprint)
                    retained = true
                }
            }
        } finally {
            synchronized(this) {
                importsReading--
                if (!retained) slot.archive.delete()
            }
        }
    }

    @Synchronized
    fun install(
        candidate: PluginImport,
        grants: Set<PluginPermission> = emptySet(),
        expectedAccountKey: String? = null,
    ): InstalledPlugin = diskCall {
        val owner = owner(expectedAccountKey)
        pruneCandidates()
        val staged = candidates.remove(candidate) ?: pluginError(PluginError.STALE_IMPORT)
        try {
            if (staged.owner != owner) pluginError(PluginError.STALE_IMPORT)
            val manifest = candidate.manifest
            val requested = immutablePermissions(grants)
            if (!manifest.permissions.containsAll(requested)) pluginError(PluginError.PERMISSION_DENIED)
            val dir = directory(owner, manifest.id)
            val existing = readPluginState(dir)
            if (staged.installed != existing?.encode()?.toString()) pluginError(PluginError.STALE_IMPORT)
            checkImport(dir, existing, manifest.version, manifest.saveVersion)
            if (!dir.isDirectory && directories(owner).size >= MAX_PLUGINS) pluginError(PluginError.LIMIT_EXCEEDED)
            dir.mkdirChecked()
            evictArchives(dir, existing)
            val prior = if (existing?.pending == true) existing.previous else existing?.current
            val state = PluginState(existing?.enabled ?: true, PluginRevision(staged.archive.name, manifest, requested, staged.digest), prior, true)
            this.owner(owner)
            Files.move(staged.archive.toPath(), File(dir, staged.archive.name).toPath(), ATOMIC_MOVE)
            // The only commit point. An orphaned archive after a failure never becomes loadable.
            writePluginState(dir, state)
            invalidate(owner, manifest.id)
            evictArchives(dir, state)
            state.installed()
        } finally {
            staged.archive.delete()
        }
    }

    @Synchronized
    fun discard(candidate: PluginImport) {
        candidates.remove(candidate)?.archive?.delete()
    }

    @Synchronized
    fun setEnabled(id: String, enabled: Boolean, expectedAccountKey: String? = null): InstalledPlugin =
        modify(id, expectedAccountKey) { it.copy(enabled = enabled) }

    @Synchronized
    fun setGrants(id: String, grants: Set<PluginPermission>, expectedAccountKey: String? = null): InstalledPlugin =
        modify(id, expectedAccountKey) { state ->
            val selected = immutablePermissions(grants)
            if (!state.current.manifest.permissions.containsAll(selected)) pluginError(PluginError.PERMISSION_DENIED)
            // Explicit revocation must survive fallback. A new grant applies only to the current package.
            val revoked = state.current.grants - selected
            state.copy(current = state.current.copy(grants = selected), previous = state.previous?.let {
                it.copy(grants = it.grants - revoked)
            })
        }

    @Synchronized
    fun rollback(id: String, expectedAccountKey: String? = null): InstalledPlugin = diskCall {
        val owner = owner(expectedAccountKey)
        val dir = directory(owner, id)
        val state = readPluginState(dir) ?: pluginError(PluginError.NOT_FOUND)
        val previous = state.previous ?: pluginError(PluginError.NO_PREVIOUS_VERSION)
        validateRevision(dir, previous)
        val next = state.restore(previous)
        this.owner(owner)
        writePluginState(dir, next)
        invalidate(owner, id)
        evictArchives(dir, next)
        next.installed()
    }

    @Synchronized
    fun uninstall(id: String, deleteSave: Boolean, expectedAccountKey: String? = null): Unit = diskCall {
        val owner = owner(expectedAccountKey)
        val dir = directory(owner, id)
        if (!dir.isDirectory) pluginError(PluginError.NOT_FOUND)
        this.owner(owner)
        if (deleteSave) {
            // A successful unlink of state must not leave a loadable plugin with half-deleted save data.
            val trash = File(dir.parentFile, "${UUID.randomUUID()}.trash")
            Files.move(dir.toPath(), trash.toPath(), ATOMIC_MOVE)
            invalidate(owner, id)
            deleteTree(trash)
        } else {
            deleteFile(File(dir, "state.json"))
            invalidate(owner, id)
            evictArchives(dir, null)
            if (!File(dir, "save.bin").exists()) dir.delete()
        }
    }

    @Synchronized
    fun openIcon(id: String, expectedAccountKey: String? = null): InputStream? = diskCall {
        val dir = directory(owner(expectedAccountKey), id)
        val current = readPluginState(dir)?.current ?: pluginError(PluginError.NOT_FOUND)
        current.manifest.icon?.let { readAsset(dir, current, it) }
    }

    @Synchronized
    internal fun playableGames(expectedAccountKey: String): List<RegisteredPluginGame> = diskCall {
        val owner = owner(expectedAccountKey)
        val games = directories(owner).mapNotNull(::playableGame)
        this.owner(owner)
        games.sortedBy { it.id }
    }

    @Synchronized
    internal fun isGamePlayable(expectedAccountKey: String, game: InteractionGame): Boolean = diskCall {
        val owner = owner(expectedAccountKey)
        val matches = playableGame(directory(owner, game.id))?.matches(game) == true
        this.owner(owner)
        matches
    }

    private fun playableGame(dir: File): RegisteredPluginGame? = try {
        val state = readPluginState(dir)
        state?.current
            ?.takeIf { state.enabled && it.mayBeChatGame() }
            ?.let { it.registeredGame(validateRevision(dir, it)) }
    } catch (_: PluginException) {
        // A damaged package stays available to the management UI and does not hide other games.
        null
    }

    @Synchronized
    fun open(id: String, expectedAccountKey: String? = null): PluginSession =
        openSession(id, expectedAccountKey, expectedGame = null)

    @Synchronized
    internal fun openGame(game: InteractionGame, expectedAccountKey: String): PluginGameSession =
        openSession(game.id, expectedAccountKey, expectedGame = game)

    private fun openSession(id: String, expectedAccountKey: String?, expectedGame: InteractionGame?): Session = diskCall {
        val owner = owner(expectedAccountKey)
        val dir = directory(owner, id)
        val state = readPluginState(dir) ?: pluginError(PluginError.NOT_FOUND)
        if (!state.enabled) pluginError(PluginError.DISABLED)
        val fingerprint = try {
            validateRevision(dir, state.current)
        } catch (failure: PluginException) {
            this.owner(owner)
            if (expectedGame == null) {
                recover(dir, state)
                invalidate(owner, id)
            }
            throw failure
        }
        val registered = state.current.registeredGame(fingerprint)
        if (expectedGame != null && registered?.matches(expectedGame) != true) pluginError(PluginError.STALE_SESSION)
        this.owner(owner)
        clearActive()
        Session(owner, dir, state, registered, expectedGame != null).also { active = it }
    }

    /** Invalidate every live handle before account credentials or other stores move. */
    @Synchronized
    fun accountLeaving(account: String, keep: Boolean) = diskCall {
        departing.add(account)
        epoch++
        if (active?.owner == account) clearActive()
        candidates.filterValues { it.owner == account }.keys.toList().forEach(::discard)
        if (!keep) deleteTree(ownerDir(account))
    }

    @Synchronized
    fun accountEntered(account: String) {
        observeOwner(account)
        departing.remove(account)
    }

    private fun modify(id: String, expected: String?, transform: (PluginState) -> PluginState): InstalledPlugin = diskCall {
        val owner = owner(expected)
        val dir = directory(owner, id)
        val state = readPluginState(dir) ?: pluginError(PluginError.NOT_FOUND)
        val next = transform(state)
        this.owner(owner)
        if (next != state) {
            writePluginState(dir, next)
            invalidate(owner, id)
        }
        next.installed()
    }

    private fun owner(expected: String?, stale: PluginError = PluginError.STALE_SESSION): String {
        val current = accountKey()
        observeOwner(current)
        if (current in departing || (expected != null && expected != current)) pluginError(stale)
        return current
    }

    private fun observeOwner(current: String) {
        if (observedOwner == current) return
        epoch++
        clearActive()
        observedOwner = current
        candidates.filterValues { it.owner != current }.keys.toList().forEach(::discard)
    }

    private fun ownerDir(owner: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(owner.toByteArray(Charsets.UTF_8))
        return File(root, "accounts/${digest.pluginHex()}")
    }

    private fun directories(owner: String): List<File> = ownerDir(owner).listFiles()
        ?.filter { it.isDirectory && validId(it.name) }.orEmpty()

    private fun directory(owner: String, id: String): File {
        if (!validId(id)) pluginError(PluginError.NOT_FOUND)
        return File(ownerDir(owner), id)
    }

    private fun pruneCandidates() {
        val now = System.nanoTime()
        candidates.filterValues { it.expires - now <= 0 }.keys.toList().forEach(::discard)
    }

    private fun deleteTree(dir: File) {
        // Every caller passes a private, host-derived directory; ZIP entries are never extracted.
        if (dir.exists() && !dir.deleteRecursively()) throw IOException("Cannot remove plugin data")
    }

    private fun checkImport(dir: File, state: PluginState?, version: String, saveVersion: Int) {
        if (state != null && !newerVersion(version, state.current.manifest.version)) {
            pluginError(PluginError.VERSION_NOT_NEWER)
        }
        val saved = readSaveBytes(dir)
        if (saved != null && saved.size < Integer.BYTES) pluginError(PluginError.IO)
        if ((state != null && state.current.manifest.saveVersion != saveVersion) ||
            (saved != null && ByteBuffer.wrap(saved).int != saveVersion)) pluginError(PluginError.UNSUPPORTED_SAVE_VERSION)
    }

    private fun invalidate(owner: String, id: String) {
        if (active?.let { it.owner == owner && it.manifest.id == id } == true) clearActive()
    }

    private fun clearActive() {
        active?.invalidate()
        active = null
    }

    private fun recover(dir: File, state: PluginState) {
        val previous = state.previous
        if (previous != null) {
            validateRevision(dir, previous)
            val next = state.restore(previous)
            writePluginState(dir, next)
            evictArchives(dir, next)
        } else if (state.pending) {
            deleteFile(File(dir, "state.json"))
            evictArchives(dir, null)
            if (!File(dir, "save.bin").exists()) dir.delete()
        }
    }

    private fun PluginState.restore(previous: PluginRevision) = copy(current = previous, previous = null, pending = false)

    private fun PluginState.installed() = InstalledPlugin(
        current.manifest, enabled, current.grants, pending, previous?.manifest?.version, previous?.grants.orEmpty(),
    )

    private inner class Session(
        val owner: String,
        private val dir: File,
        private val state: PluginState,
        private val game: RegisteredPluginGame?,
        private val chatLaunch: Boolean,
    ) : PluginGameSession {
        override val manifest = state.current.manifest
        override val activityChat = chatLaunch && manifest.target != null
        override val grants = immutablePermissions(state.current.grants)
        private val mutableValid = MutableStateFlow(true)
        override val valid: StateFlow<Boolean> = mutableValid.asStateFlow()

        fun invalidate() { mutableValid.value = false }

        private var foreground = true
        private var ready = false
        private var reported = false

        private fun current() {
            this@PluginStore.owner(owner)
            if (active !== this) pluginError(PluginError.STALE_SESSION)
        }

        private fun activeForeground() {
            current()
            if (!foreground) pluginError(PluginError.BACKGROUNDED)
        }

        private fun permitted(permission: PluginPermission) {
            activeForeground()
            if (!ready) pluginError(PluginError.NOT_READY)
            if (permission !in grants) pluginError(PluginError.PERMISSION_DENIED)
        }

        private fun <T> locked(block: () -> T): T = synchronized(this@PluginStore) { diskCall(block) }

        override fun ready() = locked {
            activeForeground()
            if (!ready) {
                if (state.pending) writePluginState(dir, state.copy(pending = false))
                ready = true
            }
        }

        override fun fail() = locked {
            if (active === this) {
                try {
                    current()
                    if (!ready && state.pending) recover(dir, state)
                } finally {
                    if (active === this) clearActive()
                }
            }
        }

        override fun close() = locked {
            if (active === this) clearActive()
        }

        override fun setForeground(active: Boolean) = locked {
            current()
            foreground = active
        }

        override fun requirePermission(permission: PluginPermission) = locked { permitted(permission) }

        override fun readSave(): String? = locked {
            permitted(PluginPermission.STORAGE_PRIVATE)
            val bytes = readSaveBytes(dir) ?: return@locked null
            if (bytes.size < Integer.BYTES || ByteBuffer.wrap(bytes).int != manifest.saveVersion) {
                pluginError(PluginError.UNSUPPORTED_SAVE_VERSION)
            }
            decodeUtf8(bytes.copyOfRange(Integer.BYTES, bytes.size))
        }

        override fun writeSave(value: String) = locked {
            permitted(PluginPermission.STORAGE_PRIVATE)
            if (value.length > MAX_SAVE) pluginError(PluginError.LIMIT_EXCEEDED)
            val encoded = try {
                Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value))
            } catch (failure: CharacterCodingException) {
                throw PluginException(PluginError.IO, failure)
            }
            if (encoded.remaining() > MAX_SAVE) pluginError(PluginError.LIMIT_EXCEEDED)
            val header = ByteBuffer.allocate(Integer.BYTES).putInt(manifest.saveVersion).array()
            val bytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
            File(dir, "save.bin").atomicWrite { out ->
                out.write(header)
                out.write(bytes)
            }
        }

        override fun removeSave() = locked {
            permitted(PluginPermission.STORAGE_PRIVATE)
            deleteFile(File(dir, "save.bin"))
        }

        override fun acceptInteraction() {
            report(InteractionGameOutcome.COMPLETED, null, null)
        }

        override fun report(outcome: InteractionGameOutcome, starsLit: Int?, focusSeconds: Int?, score: ActivityScore?) = locked {
            permitted(PluginPermission.INTERACTION_REPORT)
            if (reported) pluginError(PluginError.ALREADY_REPORTED)
            if (!chatLaunch && score != null) pluginError(PluginError.INVALID_REPORT)
            val result = if (chatLaunch || starsLit != null || focusSeconds != null) {
                val registered = game ?: pluginError(PluginError.PERMISSION_DENIED)
                registered.result(outcome, starsLit, focusSeconds, score)
            } else {
                null
            }
            reported = true
            result.takeIf { chatLaunch }
        }

        override fun openAsset(path: String): InputStream = locked {
            current()
            readAsset(dir, state.current, path)
        }
    }

    private companion object {
        const val MAX_PLUGINS = 32
        const val IMPORT_TTL = 15L * 60 * 1_000_000_000
    }
}

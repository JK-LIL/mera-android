// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins

import io.github.nanomuse.plugins.api.PluginError
import io.github.nanomuse.plugins.api.PluginException
import io.github.nanomuse.plugins.api.PluginPermission
import io.github.nanomuse.plugins.api.PluginPermission.CHARACTER_MOOD_READ
import io.github.nanomuse.plugins.api.PluginPermission.INTERACTION_REPORT
import io.github.nanomuse.plugins.api.PluginPermission.STORAGE_PRIVATE
import io.github.nanomuse.plugins.store.PluginStore
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun approvedActivitiesAreDiscoveredAndUpdatesNeedNewGrants() {
        val store = PluginStore(temporary.newFolder())
        val required = setOf(STORAGE_PRIVATE, INTERACTION_REPORT, PluginPermission.CHAT_GAME)
        fun activity(id: String, v: String, target: Int) = bundle(id = id, version = v, permissions = required,
            manifestEdit = { it.replace("\"permissions\":", "\"target\":$target,\"labels\":\"count\",\"permissions\":") })
        val id = "dev.test.court"
        store.add(activity(id, "1.0.0", 7), required - PluginPermission.CHAT_GAME)
        assertTrue(store.playableGames("local").isEmpty())
        store.setGrants(id, required)
        val entry = store.playableGames("local").single()
        val game = io.github.nanomuse.interactions.InteractionGame(id, entry.title, "", "", entry.revision,
            entry.kind, entry.target, entry.labels)
        store.openGame(game, "local").use {
            it.ready()
            assertTrue(it.activityChat)
            it.writeSave("record")
        }
        store.add(activity(id, "1.1.0", 7))
        assertTrue(store.playableGames("local").isEmpty())
        store.setGrants(id, required)
        assertFalse(store.isGamePlayable("local", game))
        store.open(id).use { it.ready(); assertEquals("record", it.readSave()) }
        store.add(activity("dev.test.timer", "1.0.0", 0), required)
        assertEquals(setOf(0, 7), store.playableGames("local").map { it.target }.toSet())
    }

    @Test fun manifestDoesNotGrantCapabilitiesAndReadyDoesNotWriteSave() {
        val store = PluginStore(temporary.newFolder())
        val candidate = store.inspect(bundle(permissions = setOf(STORAGE_PRIVATE, INTERACTION_REPORT)).inputStream())
        assertTrue(store.list().isEmpty())
        assertEquals(setOf(STORAGE_PRIVATE, INTERACTION_REPORT), candidate.manifest.permissions)
        val installed = store.install(candidate)
        assertTrue(installed.pending)
        assertTrue(installed.grants.isEmpty())
        store.open(STARLIGHT).use { session ->
            session.ready()
            assertError(PluginError.PERMISSION_DENIED) { session.readSave() }
            assertError(PluginError.PERMISSION_DENIED) { session.writeSave("would not persist") }
            assertError(PluginError.PERMISSION_DENIED) { session.acceptInteraction() }
        }
        assertFalse(store.list().single().pending)
        store.setGrants(STARLIGHT, setOf(STORAGE_PRIVATE))
        store.open(STARLIGHT).use { session ->
            session.ready()
            assertNull(session.readSave())
        }
    }

    @Test fun reopenPersistsSaveAndPluginAndAccountIdentitiesStaySeparate() {
        val root = temporary.newFolder()
        var account = "account-a"
        val store = PluginStore(root) { account }
        store.add(bundle(), setOf(STORAGE_PRIVATE))
        store.add(bundle(id = FOCUS), setOf(STORAGE_PRIVATE))
        store.open(STARLIGHT).use { session ->
            session.ready()
            session.writeSave("{\"rounds\":3}")
        }
        store.open(FOCUS).use { session ->
            session.ready()
            assertNull(session.readSave())
            session.writeSave("{\"rounds\":1}")
        }
        val reopened = PluginStore(root) { account }
        val starlight = reopened.open(STARLIGHT)
        starlight.ready()
        assertEquals("{\"rounds\":3}", starlight.readSave())
        reopened.open(FOCUS).use { session ->
            session.ready()
            assertEquals("{\"rounds\":1}", session.readSave())
            session.removeSave()
            assertNull(session.readSave())
        }
        account = "account-b"
        assertTrue(reopened.list().isEmpty())
        assertError(PluginError.STALE_SESSION) { starlight.readSave() }
        starlight.close()
        reopened.add(bundle(), setOf(STORAGE_PRIVATE))
        reopened.open(STARLIGHT).use { session ->
            session.ready()
            assertNull(session.readSave())
            session.writeSave("account-b")
        }
        account = "account-a"
        reopened.open(STARLIGHT).use { session ->
            session.ready()
            assertEquals("{\"rounds\":3}", session.readSave())
        }
    }

    @Test fun incompatibleOrBrokenUpdateLeavesTheExistingVersionAndSaveIntact() {
        val store = PluginStore(temporary.newFolder())
        store.add(bundle(), setOf(STORAGE_PRIVATE))
        store.open(STARLIGHT).use { session ->
            session.ready()
            session.writeSave("progress")
        }
        assertError(PluginError.UNSUPPORTED_API) { store.add(bundle(version = "2.0.0", apiVersion = 999)) }
        assertError(PluginError.UNSUPPORTED_SAVE_VERSION) { store.add(bundle(version = "2.0.0", saveVersion = 2)) }
        assertError(PluginError.INVALID_PACKAGE) { store.add(byteArrayOf(1, 2, 3)) }
        assertError(PluginError.VERSION_NOT_NEWER) { store.add(bundle()) }
        store.add(bundle(version = "1.1.0", page = "v2"), setOf(STORAGE_PRIVATE))
        store.open(STARLIGHT).use { candidate ->
            assertEquals("1.1.0", candidate.manifest.version)
            assertEquals("v2", candidate.openAsset("index.html").bufferedReader().use { it.readText() })
            candidate.fail()
        }
        assertRun(store, "1.0.0", "v1", "progress")
    }

    @Test fun compatibleUpdateKeepsProgressAndRollbackUsesThePreviousVersion() {
        val store = PluginStore(temporary.newFolder())
        store.add(bundle(), setOf(STORAGE_PRIVATE))
        store.open(STARLIGHT).use { session ->
            session.ready()
            session.writeSave("first round")
        }
        val pending = store.add(bundle(version = "1.1.0", page = "v2"), setOf(STORAGE_PRIVATE))
        assertTrue(pending.pending)
        assertEquals("1.0.0", pending.previousVersion)
        store.open(STARLIGHT).close()
        assertTrue(store.list().single().pending)
        assertRun(store, "1.1.0", "v2", "first round")
        assertFalse(store.list().single().pending)
        store.open(STARLIGHT).use { session ->
            session.ready()
            session.writeSave("two rounds")
        }
        store.rollback(STARLIGHT)
        assertRun(store, "1.0.0", "v1", "two rounds")
    }

    @Test fun sessionCapabilitiesStopInBackgroundAfterRevocationAndOnExit() {
        val store = PluginStore(temporary.newFolder())
        val permissions = setOf(STORAGE_PRIVATE, CHARACTER_MOOD_READ, INTERACTION_REPORT)
        store.add(bundle(permissions = permissions), permissions)
        val session = store.open(STARLIGHT)
        assertError(PluginError.NOT_READY) { session.readSave() }
        session.ready()
        session.requirePermission(CHARACTER_MOOD_READ)
        session.setForeground(false)
        assertError(PluginError.BACKGROUNDED) { session.readSave() }
        assertError(PluginError.BACKGROUNDED) { session.acceptInteraction() }
        session.setForeground(true)
        session.acceptInteraction()
        assertError(PluginError.ALREADY_REPORTED) { session.acceptInteraction() }
        session.close()
        assertError(PluginError.STALE_SESSION) { session.writeSave("after close") }
        store.open(STARLIGHT).use { revoked ->
            revoked.ready()
            store.setGrants(STARLIGHT, setOf(STORAGE_PRIVATE))
            val failure = assertThrows(PluginException::class.java) { revoked.requirePermission(CHARACTER_MOOD_READ) }
            assertTrue(failure.code in setOf(PluginError.PERMISSION_DENIED, PluginError.STALE_SESSION))
        }
        store.open(STARLIGHT).use { next ->
            next.ready()
            assertError(PluginError.PERMISSION_DENIED) { next.requirePermission(CHARACTER_MOOD_READ) }
            assertError(PluginError.PERMISSION_DENIED) { next.acceptInteraction() }
            assertNull(next.readSave())
        }
    }

    @Test fun disableHidesLaunchAndUninstallHonorsKeepOrDeleteSave() {
        val root = temporary.newFolder()
        val store = PluginStore(root)
        store.add(bundle(), setOf(STORAGE_PRIVATE))
        store.open(STARLIGHT).use { session ->
            session.ready()
            session.writeSave("kept")
        }
        store.setEnabled(STARLIGHT, false)
        assertFalse(store.list().single().enabled)
        assertError(PluginError.DISABLED) { store.open(STARLIGHT) }
        store.setEnabled(STARLIGHT, true)
        store.uninstall(STARLIGHT, deleteSave = false)
        assertTrue(store.list().isEmpty())
        val reopened = PluginStore(root)
        reopened.add(bundle(), setOf(STORAGE_PRIVATE))
        assertRun(reopened, "1.0.0", "v1", "kept")
        reopened.uninstall(STARLIGHT, deleteSave = true)
        reopened.add(bundle(), setOf(STORAGE_PRIVATE))
        assertRun(reopened, "1.0.0", "v1", null)
    }

    @Test fun leavingAnAccountInvalidatesHandlesEvenWhenTheSameAccountReturns() {
        val store = PluginStore(temporary.newFolder()) { "account-a" }
        store.add(bundle(), setOf(STORAGE_PRIVATE))
        val old = store.open(STARLIGHT)
        old.ready()
        old.writeSave("retained on sign out")
        val pending = store.inspect(bundle(version = "1.1.0").inputStream())
        store.accountLeaving("account-a", keep = true)
        assertError(PluginError.STALE_SESSION) { old.readSave() }
        assertError(PluginError.STALE_SESSION) { store.list() }
        store.accountEntered("account-a")
        assertError(PluginError.STALE_IMPORT) { store.install(pending) }
        store.open(STARLIGHT).use { current ->
            current.ready()
            assertEquals("retained on sign out", current.readSave())
            assertError(PluginError.STALE_SESSION) { old.writeSave("stale handle") }
        }
        old.close()
        store.accountLeaving("account-a", keep = false)
        store.accountEntered("account-a")
        assertTrue(store.list().isEmpty())
        store.add(bundle(), setOf(STORAGE_PRIVATE))
        assertRun(store, "1.0.0", "v1", null)
    }

    @Test fun slowImportCannotSurviveSameAccountLeavingAndReturning() {
        val store = PluginStore(temporary.newFolder()) { "account-a" }
        val bytes = bundle()
        val source = object : java.io.ByteArrayInputStream(bytes) {
            private var first = true
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (first) {
                    first = false
                    store.accountLeaving("account-a", keep = true)
                    store.accountEntered("account-a")
                }
                return super.read(buffer, offset, length)
            }
        }
        assertError(PluginError.STALE_IMPORT) { store.inspect(source) }
        assertTrue(store.list().isEmpty())
        store.add(bytes)
        assertEquals(STARLIGHT, store.list().single().manifest.id)
    }

    @Test fun rollbackRestoresOnlyPriorGrantsThatWereNotRevoked() {
        val store = PluginStore(temporary.newFolder())
        val permissions = setOf(STORAGE_PRIVATE, CHARACTER_MOOD_READ, INTERACTION_REPORT)
        store.add(bundle(permissions = permissions), setOf(STORAGE_PRIVATE, CHARACTER_MOOD_READ))
        store.open(STARLIGHT).use { it.ready() }
        store.add(bundle(version = "1.1.0", permissions = permissions), permissions)
        store.setGrants(STARLIGHT, setOf(STORAGE_PRIVATE, INTERACTION_REPORT))
        store.open(STARLIGHT).use { it.fail() }
        assertEquals(setOf(STORAGE_PRIVATE), store.list().single().grants)
        store.open(STARLIGHT).use { restored ->
            restored.ready()
            assertError(PluginError.PERMISSION_DENIED) { restored.requirePermission(CHARACTER_MOOD_READ) }
            assertError(PluginError.PERMISSION_DENIED) { restored.acceptInteraction() }
        }
    }

    @Test fun corruptStateDoesNotHideHealthyPlugin() {
        val root = temporary.newFolder()
        val store = PluginStore(root)
        store.add(bundle())
        store.add(bundle(id = FOCUS), setOf(STORAGE_PRIVATE))
        val damaged = root.walkTopDown().single { it.name == "state.json" && it.parentFile.name == STARLIGHT }
        damaged.writeText("incomplete")
        assertEquals(listOf(FOCUS), store.list().map { it.manifest.id })
        store.open(FOCUS).use { session ->
            session.ready()
            session.writeSave("still usable")
            assertEquals("still usable", session.readSave())
        }
    }

    @Test fun failedFirstLaunchDoesNotLeaveAnInstalledEntry() {
        val store = PluginStore(temporary.newFolder())
        store.add(bundle())
        store.open(STARLIGHT).use { session -> session.fail() }
        assertTrue(store.list().isEmpty())
        assertError(PluginError.NOT_FOUND) { store.open(STARLIGHT) }
    }

    @Test fun dismissedAndOutdatedImportProposalsCannotSilentlyInstall() {
        val store = PluginStore(temporary.newFolder())
        val dismissed = store.inspect(bundle().inputStream())
        store.discard(dismissed)
        assertError(PluginError.STALE_IMPORT) { store.install(dismissed) }
        val older = store.inspect(bundle().inputStream())
        store.add(bundle(version = "1.1.0"))
        assertError(PluginError.STALE_IMPORT) { store.install(older) }
        assertEquals("1.1.0", store.list().single().manifest.version)
    }

    @Test fun invalidManifestAndMissingEntryAreRejectedBeforeInstallation() {
        val store = PluginStore(temporary.newFolder())
        assertError(PluginError.INVALID_MANIFEST) {
            store.add(bundle(manifestEdit = { it.replace("\"apiVersion\":1", "\"apiVersion\":1,\"apiVersion\":1") }))
        }
        assertError(PluginError.INVALID_MANIFEST) {
            store.add(bundle(manifestEdit = { it.replace("storage.private", "unavailable.capability") }))
        }
        assertError(PluginError.INVALID_PACKAGE) {
            store.add(bundle(manifestEdit = { it.replace("index.html", "missing.html") }))
        }
        assertTrue(store.list().isEmpty())
    }

    @Test fun saveLimitCountsUtf8BytesAndRejectingALargerWriteKeepsTheOldValue() {
        val store = PluginStore(temporary.newFolder())
        store.add(bundle(), setOf(STORAGE_PRIVATE))
        store.open(STARLIGHT).use { session ->
            session.ready()
            val atLimit = "\u00e9".repeat(32 * 1024)
            session.writeSave(atLimit)
            assertEquals(atLimit, session.readSave())
            assertError(PluginError.LIMIT_EXCEEDED) { session.writeSave(atLimit + "x") }
            assertEquals(atLimit, session.readSave())
        }
    }

    private fun assertRun(store: PluginStore, version: String, page: String, save: String?) {
        store.open(STARLIGHT).use { session ->
            assertEquals(version, session.manifest.version)
            assertEquals(page, session.openAsset("index.html").bufferedReader().use { it.readText() })
            session.ready()
            assertEquals(save, session.readSave())
        }
    }

    private fun PluginStore.add(bytes: ByteArray, grants: Set<PluginPermission> = emptySet()) =
        install(inspect(bytes.inputStream()), grants)

    private fun assertError(expected: PluginError, action: () -> Unit) {
        assertEquals(expected, assertThrows(PluginException::class.java) { action() }.code)
    }

    private fun bundle(
        id: String = STARLIGHT,
        version: String = "1.0.0",
        page: String = "v1",
        apiVersion: Int = 1,
        saveVersion: Int = 1,
        permissions: Set<PluginPermission> = setOf(STORAGE_PRIVATE),
        manifestEdit: (String) -> String = { it },
    ): ByteArray {
        val manifest = """
            {"id":"$id","name":"Test activity","version":"$version","type":"activity",
             "apiVersion":$apiVersion,"entry":"index.html","saveVersion":$saveVersion,
             "permissions":${permissions.joinToString(",", "[", "]") { "\"${it.wireName}\"" }}}
        """.trimIndent()
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((path, data) in listOf("manifest.json" to manifestEdit(manifest), "index.html" to page)) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(data.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private companion object {
        const val STARLIGHT = "dev.mera.starlight"
        const val FOCUS = "dev.mera.focus"
    }
}

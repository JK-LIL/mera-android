// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.store

import io.github.nanomuse.interactions.ActivityScore
import io.github.nanomuse.interactions.InteractionGame
import io.github.nanomuse.interactions.InteractionGameKind
import io.github.nanomuse.interactions.InteractionGameOutcome
import io.github.nanomuse.interactions.InteractionGameResult
import io.github.nanomuse.plugins.api.PluginError
import io.github.nanomuse.plugins.api.PluginPermission
import io.github.nanomuse.plugins.api.PluginSession
import io.github.nanomuse.plugins.api.pluginError
import java.security.MessageDigest
import kotlinx.coroutines.flow.StateFlow

internal data class RegisteredPluginGame(
    val id: String,
    val revision: String,
    val kind: InteractionGameKind,
    private val reportsProgress: Boolean,
    val title: String = "",
    val target: Int? = null,
    val labels: String = "",
) {
    fun matches(game: InteractionGame): Boolean = id == game.id && revision == game.revision && kind == game.kind &&
        target == game.target && labels == game.labels && (target == null || title == game.title)

    fun result(outcome: InteractionGameOutcome, starsLit: Int?, focusSeconds: Int?, score: ActivityScore? = null): InteractionGameResult {
        val valid = when {
            outcome == InteractionGameOutcome.ABANDONED || !reportsProgress ->
                starsLit == null && focusSeconds == null && score == null
            kind == InteractionGameKind.ACTIVITY -> starsLit == null && focusSeconds == null &&
                target != null && score?.valid(target, labels) == true
            score != null -> false
            kind == InteractionGameKind.STARLIGHT -> starsLit == 3 && focusSeconds == null
            else -> starsLit == null && focusSeconds == 15
        }
        if (!valid) pluginError(PluginError.INVALID_REPORT)
        return InteractionGameResult(revision, outcome, starsLit, focusSeconds, score)
    }
}

internal interface PluginGameSession : PluginSession {
    val valid: StateFlow<Boolean>
    val activityChat: Boolean get() = false
    fun report(outcome: InteractionGameOutcome, starsLit: Int?, focusSeconds: Int?, score: ActivityScore? = null): InteractionGameResult?
}

private data class GamePackage(val kind: InteractionGameKind, val fingerprint: String, val reportsProgress: Boolean = false)

// Hashes of sorted entry paths and their uncompressed bytes, including the manifest.
// Retain previous example hashes so existing approved installations work without reimporting.
private val gamePackages = mapOf(
    ("dev.mera.starlight" to "1.0.0") to GamePackage(
        InteractionGameKind.STARLIGHT, "0eebad0faf9acdf5fd99773e5019174adc816f0253d8c7847c36d6eaec525b4c",
    ),
    ("dev.mera.starlight" to "1.1.0") to GamePackage(
        InteractionGameKind.STARLIGHT, "eb09e35665a57c56f847fd0684b0a203f22e6d073680218d0e82b652158ba7f3",
    ),
    ("dev.mera.starlight" to "1.2.0") to GamePackage(
        InteractionGameKind.STARLIGHT, "30a15dc782408afc887ef18fb987c0a0251a9c8ef61bc273df70f872f7baad5c",
        reportsProgress = true,
    ),
    ("dev.mera.focus" to "1.0.0") to GamePackage(
        InteractionGameKind.FOCUS, "e1b441e9c3e2a9ada3bbae8ed10e05ee31c69e121fde7276a88e9f36b46a1ed8",
    ),
    ("dev.mera.focus" to "1.1.0") to GamePackage(
        InteractionGameKind.FOCUS, "566a6a709c7ba7209385cafbd7f558735688c69da44b5635cbd63e97a888cfab",
        reportsProgress = true,
    ),
)

internal fun PluginRevision.mayBeChatGame(): Boolean =
    (if (manifest.target == null) (manifest.id to manifest.version) in gamePackages
     else PluginPermission.CHAT_GAME in grants && importedDigest != null) &&
        PluginPermission.STORAGE_PRIVATE in grants && PluginPermission.INTERACTION_REPORT in grants

internal fun PluginRevision.registeredGame(fingerprint: String): RegisteredPluginGame? {
    if (!mayBeChatGame()) return null
    val revision = MessageDigest.getInstance("SHA-256")
        .digest("$archive:$fingerprint".toByteArray(Charsets.US_ASCII)).pluginHex()
    if (manifest.target != null) {
        if (importedDigest != fingerprint) return null
        return RegisteredPluginGame(manifest.id, revision, InteractionGameKind.ACTIVITY, true,
            manifest.name, manifest.target, manifest.labels)
    }
    val entry = gamePackages[manifest.id to manifest.version]?.takeIf { it.fingerprint == fingerprint } ?: return null
    return RegisteredPluginGame(manifest.id, revision, entry.kind, entry.reportsProgress)
}

internal fun ByteArray.pluginHex(): String = joinToString("") { "%02x".format(it) }

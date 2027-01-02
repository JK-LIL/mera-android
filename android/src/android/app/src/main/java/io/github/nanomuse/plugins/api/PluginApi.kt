// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.api

import java.io.InputStream
import java.util.Collections

/** Explicit grants, never inferred from an installed manifest. */
enum class PluginPermission(val wireName: String) {
    STORAGE_PRIVATE("storage.private"),
    CHARACTER_MOOD_READ("character.mood.read"),
    INTERACTION_REPORT("interaction.report"),
    CHAT_GAME("chat.game"),
}

enum class PluginError {
    INVALID_PACKAGE, UNSUPPORTED_API, INVALID_MANIFEST, UNSUPPORTED_SAVE_VERSION,
    LIMIT_EXCEEDED, VERSION_NOT_NEWER, NOT_FOUND, DISABLED, STALE_IMPORT, STALE_SESSION,
    PERMISSION_DENIED, NOT_READY, BACKGROUNDED, ALREADY_REPORTED, INVALID_REPORT, NO_PREVIOUS_VERSION, IO,
}

class PluginException(val code: PluginError, cause: Throwable? = null) : RuntimeException(code.name, cause)

class PluginManifest internal constructor(
    val id: String,
    val name: String,
    val version: String,
    val type: String,
    val apiVersion: Int,
    val entry: String,
    permissions: Set<PluginPermission>,
    val icon: String?,
    val saveVersion: Int,
    val target: Int? = null,
    val labels: String = "",
) {
    val permissions: Set<PluginPermission> = immutablePermissions(permissions)
}

class InstalledPlugin internal constructor(
    val manifest: PluginManifest,
    val enabled: Boolean,
    grants: Set<PluginPermission>,
    val pending: Boolean,
    val previousVersion: String?,
    previousGrants: Set<PluginPermission>,
) {
    val grants: Set<PluginPermission> = immutablePermissions(grants)
    val previousGrants: Set<PluginPermission> = immutablePermissions(previousGrants)
}

/** Opaque handle to a single immutable, account-bound import snapshot. */
class PluginImport internal constructor(
    val manifest: PluginManifest,
    val installed: InstalledPlugin?,
)

/** Native runtime handle. All methods may block; call them off the main thread. */
interface PluginSession : AutoCloseable {
    val manifest: PluginManifest
    val grants: Set<PluginPermission>
    fun ready()
    fun fail()
    override fun close()
    fun setForeground(active: Boolean)
    fun requirePermission(permission: PluginPermission)
    fun readSave(): String?
    fun writeSave(value: String)
    fun removeSave()
    fun acceptInteraction()

    /** For the host asset loader only. The caller closes the returned stream. */
    fun openAsset(path: String): InputStream
}

internal fun immutablePermissions(permissions: Set<PluginPermission>): Set<PluginPermission> =
    Collections.unmodifiableSet(permissions.toSet())

internal fun pluginError(code: PluginError): Nothing = throw PluginException(code)

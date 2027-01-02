// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.store

import io.github.nanomuse.plugins.api.PluginError
import io.github.nanomuse.plugins.api.PluginException
import io.github.nanomuse.plugins.api.PluginManifest
import io.github.nanomuse.plugins.api.PluginPermission
import io.github.nanomuse.plugins.api.pluginError
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.zip.CRC32
import java.util.zip.ZipFile

internal val archiveName = Regex("[a-f0-9-]{36}\\.meraplugin")

internal data class PluginRevision(
    val archive: String,
    val manifest: PluginManifest,
    val grants: Set<PluginPermission>,
    val importedDigest: String? = null,
) {
    fun encode(): JSONObject = JSONObject().apply {
        put("archive", archive)
        put("manifest", manifestJson(manifest))
        put("grants", permissionsJson(grants))
        importedDigest?.let { put("digest", it) }
    }

    companion object {
        fun decode(json: JSONObject, id: String): PluginRevision {
            val archive = json.getString("archive")
            val manifest = manifestFromJson(json.getJSONObject("manifest"))
            val grants = permissionsFromJson(json.getJSONArray("grants"))
            if (!archiveName.matches(archive) || manifest.id != id || !manifest.permissions.containsAll(grants)) {
                pluginError(PluginError.IO)
            }
            return PluginRevision(archive, manifest, grants, if (json.has("digest")) json.getString("digest") else null)
        }
    }
}

internal data class PluginState(
    val enabled: Boolean,
    val current: PluginRevision,
    val previous: PluginRevision?,
    val pending: Boolean,
) {
    fun encode(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("pending", pending)
        put("current", current.encode())
        previous?.let { put("previous", it.encode()) }
    }

    companion object {
        fun decode(json: JSONObject, id: String): PluginState {
            val current = PluginRevision.decode(json.getJSONObject("current"), id)
            val previous = json.optJSONObject("previous")?.let { PluginRevision.decode(it, id) }
            if (previous != null && (current.manifest.saveVersion != previous.manifest.saveVersion ||
                    current.archive == previous.archive)) pluginError(PluginError.IO)
            return PluginState(json.getBoolean("enabled"), current, previous, json.getBoolean("pending"))
        }
    }
}

internal inline fun <T> diskCall(block: () -> T): T = try {
    block()
} catch (failure: IOException) {
    throw PluginException(PluginError.IO, failure)
} catch (failure: JSONException) {
    throw PluginException(PluginError.IO, failure)
} catch (failure: SecurityException) {
    throw PluginException(PluginError.IO, failure)
}

internal fun File.mkdirChecked() {
    if (!isDirectory && !mkdirs()) throw IOException("Cannot create plugin directory")
}

internal fun File.atomicWrite(write: (OutputStream) -> Unit) {
    val parent = parentFile ?: throw IOException("No destination directory")
    parent.mkdirChecked()
    val temp = File(parent, "$name.tmp")
    try {
        FileOutputStream(temp).use { out ->
            write(out)
            out.fd.sync()
        }
        Files.move(temp.toPath(), toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}

internal fun File.readBounded(max: Int): ByteArray? {
    return try {
        Files.newInputStream(toPath()).use { input ->
            ByteArrayOutputStream().also { input.copyBounded(it, max) }.toByteArray()
        }
    } catch (_: NoSuchFileException) {
        null
    }
}

internal fun readPluginState(dir: File): PluginState? = diskCall {
    try {
        File(dir, "state.json").readBounded(32 * 1024)?.let {
            PluginState.decode(JSONObject(decodeUtf8(it)), dir.name)
        }
    } catch (failure: PluginException) {
        throw PluginException(PluginError.IO, failure)
    }
}

internal fun writePluginState(dir: File, state: PluginState) {
    File(dir, "state.json").atomicWrite { it.write(state.encode().toString().toByteArray(Charsets.UTF_8)) }
}

/** Never expose a filesystem path. Return a bounded snapshot, so removal can release the ZIP immediately. */
internal fun readAsset(dir: File, revision: PluginRevision, path: String): InputStream {
    if (!validAssetPath(path) || path == "manifest.json") pluginError(PluginError.NOT_FOUND)
    return ZipFile(File(dir, revision.archive)).use { zip ->
        val entry = zip.getEntry(path)?.takeIf { !it.isDirectory } ?: pluginError(PluginError.NOT_FOUND)
        zip.getInputStream(entry).use { input ->
            val out = ByteArrayOutputStream()
            val crc = CRC32()
            val count = input.copyBounded(out, MAX_FILE, crc)
            if (count.toLong() != entry.size || crc.value != entry.crc) pluginError(PluginError.INVALID_PACKAGE)
            out.toByteArray().inputStream()
        }
    }
}

internal fun validateRevision(dir: File, revision: PluginRevision): String {
    val actual = inspectPackage(File(dir, revision.archive))
    if (manifestJson(actual.manifest).toString() != manifestJson(revision.manifest).toString()) {
        pluginError(PluginError.INVALID_PACKAGE)
    }
    if (revision.importedDigest != null && revision.importedDigest != actual.contentFingerprint) {
        pluginError(PluginError.INVALID_PACKAGE)
    }
    return actual.contentFingerprint
}

internal fun evictArchives(dir: File, current: PluginState?) {
    // Only sweep our own managed filenames. A failed cleanup is retried on the next access.
    dir.listFiles()?.forEach {
        if ((archiveName.matches(it.name) && it.name != current?.current?.archive &&
                it.name != current?.previous?.archive) || it.name.endsWith(".tmp")) it.delete()
    }
}

internal fun readSaveBytes(dir: File): ByteArray? = File(dir, "save.bin").readBounded(MAX_SAVE + Integer.BYTES)

internal fun deleteFile(file: File) {
    Files.deleteIfExists(file.toPath())
}

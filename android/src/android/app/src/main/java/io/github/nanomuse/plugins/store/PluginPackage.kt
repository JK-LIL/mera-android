// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.store

import io.github.nanomuse.plugins.api.PluginError
import io.github.nanomuse.plugins.api.PluginException
import io.github.nanomuse.plugins.api.PluginManifest
import io.github.nanomuse.plugins.api.PluginPermission
import io.github.nanomuse.plugins.api.pluginError
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal const val MAX_ARCHIVE = 16 * 1024 * 1024
internal const val MAX_FILE = 4 * 1024 * 1024
internal const val MAX_MANIFEST = 16 * 1024
internal const val MAX_SAVE = 64 * 1024
private const val MAX_ENTRIES = 256
private val idPattern = Regex("[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+")
private val segment = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*")
private val versionPattern = Regex("(?:0|[1-9][0-9]{0,5})(?:\\.(?:0|[1-9][0-9]{0,5})){2}")
private val manifestKeys = setOf("id", "name", "version", "type", "apiVersion", "entry", "permissions", "icon", "saveVersion", "target", "labels")

internal fun validId(id: String): Boolean = id.length <= 80 && idPattern.matches(id)

internal fun validAssetPath(path: String): Boolean = path.length in 1..200 &&
    path.split('/').let { it.size <= 12 && it.all(segment::matches) }

internal fun newerVersion(version: String, old: String): Boolean {
    val newerParts = version.split('.')
    val oldParts = old.split('.')
    for (index in 0..2) {
        val cmp = newerParts[index].toInt().compareTo(oldParts[index].toInt())
        if (cmp != 0) return cmp > 0
    }
    return false
}

internal fun permissionsFromJson(array: JSONArray): Set<PluginPermission> {
    if (array.length() > PluginPermission.entries.size) pluginError(PluginError.INVALID_MANIFEST)
    val permissions = mutableSetOf<PluginPermission>()
    for (index in 0 until array.length()) {
        val wire = array.get(index) as? String ?: pluginError(PluginError.INVALID_MANIFEST)
        val permission = PluginPermission.entries.find { it.wireName == wire }
            ?: pluginError(PluginError.INVALID_MANIFEST)
        if (!permissions.add(permission)) pluginError(PluginError.INVALID_MANIFEST)
    }
    return permissions
}

internal fun permissionsJson(permissions: Set<PluginPermission>): JSONArray =
    JSONArray(permissions.map { it.wireName }.sorted())

internal fun manifestJson(manifest: PluginManifest): JSONObject = JSONObject().apply {
    put("id", manifest.id)
    put("name", manifest.name)
    put("version", manifest.version)
    put("type", manifest.type)
    put("apiVersion", manifest.apiVersion)
    put("entry", manifest.entry)
    put("permissions", permissionsJson(manifest.permissions))
    manifest.icon?.let { put("icon", it) }
    put("saveVersion", manifest.saveVersion)
    manifest.target?.let { put("target", it); put("labels", manifest.labels) }
}

internal fun manifestFromJson(json: JSONObject): PluginManifest {
    fun invalid(): Nothing = pluginError(PluginError.INVALID_MANIFEST)
    fun string(key: String): String = json.opt(key) as? String ?: invalid()
    if (json.keys().asSequence().any { it !in manifestKeys }) invalid()
    val id = string("id")
    val name = string("name")
    val version = string("version")
    val entry = string("entry")
    val type = string("type")
    val apiVersion = json.opt("apiVersion") as? Int ?: invalid()
    val icon = if (json.has("icon")) string("icon") else null
    val saveVersion = if (json.has("saveVersion")) json.opt("saveVersion") as? Int ?: invalid() else 1
    if (!validId(id) || name.isBlank() || name.length > 80 || name.any { it.isISOControl() } ||
        !versionPattern.matches(version) || !validAssetPath(entry) || !entry.endsWith(".html") ||
        (icon != null && (!validAssetPath(icon) || icon.substringAfterLast('.', "").lowercase(Locale.ROOT) !in
            setOf("png", "jpg", "jpeg", "webp")))) invalid()
    if (type != "activity" || apiVersion != 1) pluginError(PluginError.UNSUPPORTED_API)
    if (saveVersion !in 1..999999) pluginError(PluginError.UNSUPPORTED_SAVE_VERSION)
    val permissions = permissionsFromJson(json.optJSONArray("permissions") ?: invalid())
    val target = if (json.has("target")) json.opt("target") as? Int ?: invalid() else null
    val labels = if (json.has("labels")) string("labels") else ""
    if (PluginPermission.CHAT_GAME in permissions) {
        val fields = labels.split(',')
        if (target == null || target !in 0..999 || PluginPermission.STORAGE_PRIVATE !in permissions ||
            PluginPermission.INTERACTION_REPORT !in permissions || fields.size !in 1..12 ||
            fields.distinct().size != fields.size || fields.any { !it.matches(Regex("""[\p{L}\p{N}]{1,14}""")) } ||
            !name.matches(Regex("""[\p{L}\p{N}][\p{L}\p{N} ._-]{0,31}"""))) invalid()
    } else if (target != null || json.has("labels")) invalid()
    return PluginManifest(id, name, version, type, apiVersion, entry, permissions, icon, saveVersion, target, labels)
}

internal fun decodeUtf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    .decode(ByteBuffer.wrap(bytes)).toString()

internal fun InputStream.copyBounded(out: OutputStream, max: Int, crc: CRC32? = null): Int {
    val buffer = ByteArray(8192)
    var count = 0
    while (true) {
        val read = read(buffer, 0, minOf(buffer.size, max - count + 1))
        if (read < 0) return count
        if (read == 0) pluginError(PluginError.IO)
        if (read > max - count) pluginError(PluginError.LIMIT_EXCEEDED)
        out.write(buffer, 0, read)
        crc?.update(buffer, 0, read)
        count += read
    }
}

private val discardBytes = object : OutputStream() {
    override fun write(b: Int) = Unit
    override fun write(b: ByteArray, off: Int, len: Int) = Unit
}

internal data class InspectedPlugin(val manifest: PluginManifest, val contentFingerprint: String)

/** Verify each bounded ZIP entry and identify its actual bytes independently of ZIP metadata. */
internal fun inspectPackage(source: File): InspectedPlugin {
    try {
        if (source.length() > MAX_ARCHIVE) pluginError(PluginError.LIMIT_EXCEEDED)
        ZipFile(source).use { zip ->
            if (zip.size() > MAX_ENTRIES) pluginError(PluginError.LIMIT_EXCEEDED)
            val paths = mutableMapOf<String, Boolean>()
            val folded = mutableMapOf<String, String>()
            val files = sortedMapOf<String, ByteArray>()
            val manifestBytes = ByteArrayOutputStream()
            var expanded = 0
            for (entry in zip.entries()) {
                val path = if (entry.isDirectory) entry.name.dropLast(1) else entry.name
                if (!validAssetPath(path) || paths.put(path, entry.isDirectory) != null) {
                    pluginError(PluginError.INVALID_PACKAGE)
                }
                // Case-only aliasing or a file masquerading as another entry's parent is ambiguous.
                var prefix = path
                while (true) {
                    if (folded.putIfAbsent(prefix.lowercase(Locale.ROOT), prefix)?.let { it != prefix } == true) {
                        pluginError(PluginError.INVALID_PACKAGE)
                    }
                    if ('/' !in prefix) break
                    prefix = prefix.substringBeforeLast('/')
                }
                if (entry.method !in setOf(ZipEntry.DEFLATED, ZipEntry.STORED) || entry.size < 0 || entry.crc < 0 ||
                    (entry.isDirectory && entry.size != 0L)) pluginError(PluginError.INVALID_PACKAGE)
                val max = minOf(if (path == "manifest.json") MAX_MANIFEST else MAX_FILE, MAX_ARCHIVE - expanded)
                if (entry.size > max) pluginError(PluginError.LIMIT_EXCEEDED)
                val crc = CRC32()
                val digest = MessageDigest.getInstance("SHA-256")
                val output = DigestOutputStream(if (path == "manifest.json") manifestBytes else discardBytes, digest)
                val read = zip.getInputStream(entry).use { it.copyBounded(output, max, crc) }
                if (read.toLong() != entry.size || crc.value != entry.crc) pluginError(PluginError.INVALID_PACKAGE)
                expanded += read
                if (!entry.isDirectory) files[path] = digest.digest()
            }
            if (paths.keys.any { path ->
                    var rest = path
                    var clash = false
                    while ('/' in rest) {
                        rest = rest.substringBeforeLast('/')
                        if (rest in files) clash = true
                    }
                    clash
                }) pluginError(PluginError.INVALID_PACKAGE)
            if ("manifest.json" !in files) pluginError(PluginError.INVALID_MANIFEST)
            val manifest = manifestFromJson(parseManifestObject(decodeUtf8(manifestBytes.toByteArray())))
            if (manifest.entry !in files || (manifest.icon != null && manifest.icon !in files)) {
                pluginError(PluginError.INVALID_PACKAGE)
            }
            val content = MessageDigest.getInstance("SHA-256")
            for ((path, digest) in files) {
                content.update(path.toByteArray(Charsets.US_ASCII))
                content.update(0)
                content.update(digest)
            }
            return InspectedPlugin(manifest, content.digest().pluginHex())
        }
    } catch (failure: PluginException) {
        throw failure
    } catch (failure: JSONException) {
        throw PluginException(PluginError.INVALID_MANIFEST, failure)
    } catch (failure: CharacterCodingException) {
        throw PluginException(PluginError.INVALID_MANIFEST, failure)
    } catch (failure: java.io.IOException) {
        throw PluginException(PluginError.INVALID_PACKAGE, failure)
    } catch (failure: IllegalArgumentException) {
        throw PluginException(PluginError.INVALID_PACKAGE, failure)
    }
}

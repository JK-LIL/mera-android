// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.runtime

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import java.util.UUID

/** A fresh reserved origin per launch, even when reopening the same installed version. */
internal class PluginAssets(private val entry: String) {
    private val host = "mera-${UUID.randomUUID()}.invalid"
    val origin = "https://$host"
    val entryUrl = "$origin/$entry"

    fun isBridgeOrigin(url: String): Boolean = url == origin || url == "$origin/"

    fun resolve(url: String, method: String, mainFrame: Boolean): Asset? {
        if (method != "GET" || !url.startsWith("$origin/")) return null
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return null
        }
        if (uri.rawAuthority != host || uri.rawQuery != null || uri.rawFragment != null) return null
        val path = uri.rawPath.removePrefix("/")
        if (!validPath(path)) return null
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (mainFrame) {
            return if (path == entry && ext == "html") Asset(path, "text/html", "UTF-8") else null
        }
        val mime = staticTypes[ext] ?: return null
        val encoding = if (mime.startsWith("text/") || ext == "json" || ext == "svg") "UTF-8" else null
        return Asset(path, mime, encoding)
    }

    data class Asset(val path: String, val mime: String, val encoding: String?)

    private companion object {
        val segment = Regex("[a-zA-Z0-9._-]+")
        val staticTypes = mapOf(
            "css" to "text/css", "js" to "text/javascript", "mjs" to "text/javascript",
            "json" to "application/json", "svg" to "image/svg+xml", "png" to "image/png",
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp",
            "avif" to "image/avif", "gif" to "image/gif", "ico" to "image/x-icon",
            "woff" to "font/woff", "woff2" to "font/woff2", "ttf" to "font/ttf", "otf" to "font/otf",
            "mp3" to "audio/mpeg", "ogg" to "audio/ogg", "wav" to "audio/wav",
            "mp4" to "video/mp4", "webm" to "video/webm",
        )

        fun validPath(path: String): Boolean {
            if (path.length !in 1..200 || path == "manifest.json") return false
            val parts = path.split('/')
            return parts.size <= 12 && parts.all { !it.startsWith('.') && segment.matches(it) }
        }
    }
}

// Enforced in response headers, before the plugin's own markup can execute.
internal val offlineHeaders = mapOf(
    "Cache-Control" to "no-store",
    "Referrer-Policy" to "no-referrer",
    "X-Content-Type-Options" to "nosniff",
    "X-DNS-Prefetch-Control" to "off",
    "X-Frame-Options" to "DENY",
    "Cross-Origin-Resource-Policy" to "same-origin",
    "Permissions-Policy" to "camera=(), microphone=(), geolocation=(), payment=(), usb=()",
    "Content-Security-Policy" to "default-src 'none'; script-src 'self'; style-src 'self'; " +
        "img-src 'self'; font-src 'self'; media-src 'self'; connect-src 'none'; " +
        "child-src 'none'; frame-src 'none'; worker-src 'none'; object-src 'none'; " +
        "manifest-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
)

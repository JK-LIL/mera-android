// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.store

import io.github.nanomuse.plugins.api.PluginError
import io.github.nanomuse.plugins.api.pluginError
import org.json.JSONArray
import org.json.JSONObject

/** The manifest schema has a flat object and one string array. Reject Android JSONTokener's
 * permissive syntax and duplicate fields consistently on Android and the JVM. */
internal fun parseManifestObject(text: String): JSONObject = ManifestReader(text).read()

private class ManifestReader(private val text: String) {
    private var offset = 0

    private fun invalid(): Nothing = pluginError(PluginError.INVALID_MANIFEST)

    private fun next(): Char? {
        while (offset < text.length) {
            when (val char = text[offset]) {
                ' ', '\n', '\r', '\t' -> offset++
                else -> return char
            }
        }
        return null
    }

    private fun take(char: Char): Boolean = (next() == char).also { if (it) offset++ }

    private fun expect(char: Char) {
        if (!take(char)) invalid()
    }

    private fun string(): String {
        expect('"')
        val result = StringBuilder()
        while (offset < text.length) {
            when (val char = text[offset++]) {
                '"' -> return result.toString()
                '\\' -> {
                    result.append(when (val escaped = text.getOrNull(offset++) ?: invalid()) {
                        '"', '\\', '/' -> escaped
                        'b' -> '\b'
                        'f' -> '\u000c'
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        'u' -> {
                            var code = 0
                            repeat(4) {
                                code = code * 16 + when (val digit = text.getOrNull(offset++)) {
                                    in '0'..'9' -> digit!! - '0'
                                    in 'a'..'f' -> digit!! - 'a' + 10
                                    in 'A'..'F' -> digit!! - 'A' + 10
                                    else -> invalid()
                                }
                            }
                            code.toChar()
                        }
                        else -> invalid()
                    })
                }
                else -> if (char < ' ') invalid() else result.append(char)
            }
        }
        invalid()
    }

    private fun number(): Int {
        val start = offset
        if (text.getOrNull(offset) == '-') offset++
        when (text.getOrNull(offset)) {
            '0' -> offset++
            in '1'..'9' -> while (text.getOrNull(offset) in '0'..'9') offset++
            else -> invalid()
        }
        return text.substring(start, offset).toIntOrNull() ?: invalid()
    }

    private fun strings(): JSONArray {
        expect('[')
        val array = JSONArray()
        if (take(']')) return array
        do {
            if (array.length() >= io.github.nanomuse.plugins.api.PluginPermission.entries.size) invalid()
            array.put(string())
        } while (take(','))
        expect(']')
        return array
    }

    fun read(): JSONObject {
        val result = JSONObject()
        expect('{')
        if (!take('}')) {
            do {
                val key = string()
                if (result.has(key)) invalid()
                expect(':')
                when (next()) {
                    '"' -> result.put(key, string())
                    '[' -> result.put(key, strings())
                    '-', in '0'..'9' -> result.put(key, number())
                    else -> invalid()
                }
            } while (take(','))
            expect('}')
        }
        if (next() != null) invalid()
        return result
    }
}

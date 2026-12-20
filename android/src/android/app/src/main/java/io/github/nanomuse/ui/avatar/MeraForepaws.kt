package io.github.nanomuse.ui.avatar

import android.content.res.AssetManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val MERA_FOREPAWS_SCRIPT_ASSET = "mera-avatar-forepaws.js"

/**
 * The forepaw asset is a self-executing function. Leading and trailing statement separators keep
 * it safe if it is ever joined to scripts that do or do not end in a semicolon.
 */
internal fun meraForepawsInjection(script: String): String = ";\n$script\n;"

/** [loaded] is false only while the off-thread asset read is still pending. */
internal data class MeraForepawsScriptState(val loaded: Boolean, val script: String?) {
    companion object {
        val Loading = MeraForepawsScriptState(loaded = false, script = null)
    }
}

/** One-shot cache for the small forepaw asset; the reader is injectable for JVM tests. */
internal class MeraForepawsScriptStore {
    @Volatile private var state = MeraForepawsScriptState.Loading

    fun peek(): MeraForepawsScriptState = state

    fun get(read: () -> String?): MeraForepawsScriptState {
        if (state.loaded) return state
        synchronized(this) {
            if (!state.loaded) {
                val script = runCatching { read() }.getOrNull()?.takeIf { it.isNotBlank() }
                state = MeraForepawsScriptState(loaded = true, script = script)
            }
            return state
        }
    }
}

private object MeraForepawsScriptCache {
    private val store = MeraForepawsScriptStore()

    fun peek(): MeraForepawsScriptState = store.peek()

    /** Called from an IO dispatcher; an absent or unreadable asset resolves to a null script. */
    fun get(assets: AssetManager): MeraForepawsScriptState = store.get {
        assets.open(MERA_FOREPAWS_SCRIPT_ASSET)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
    }
}

/** The cached state, read at page-ready; this never touches the asset itself. */
internal fun peekMeraForepawsScript(): MeraForepawsScriptState = MeraForepawsScriptCache.peek()

/**
 * Starts the one off-thread read of the shared work-forepaw art. Hosts call this when they
 * appear, then consult [peekMeraForepawsScript] at page-ready. A missing, blank or unreadable
 * asset completes with a null script, so the hosts keep the original page instead of waiting.
 */
@Composable
internal fun preloadMeraForepawsScript() {
    val appContext = LocalContext.current.applicationContext
    LaunchedEffect(appContext) {
        if (!MeraForepawsScriptCache.peek().loaded) {
            withContext(Dispatchers.IO) { MeraForepawsScriptCache.get(appContext.assets) }
        }
    }
}

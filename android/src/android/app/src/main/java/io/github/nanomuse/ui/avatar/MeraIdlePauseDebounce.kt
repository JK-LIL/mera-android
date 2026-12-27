package io.github.nanomuse.ui.avatar

/**
 * Debounces idle avatar frame-pausing during scroll and IME motion.
 *
 * At the start of a drag we do not immediately interrupt the WebView render thread with
 * `evaluateJavascript`. If motion stops within [MERAG_IDLE_PAUSE_DEBOUNCE_MS], nothing is
 * sent to the WebView. Once motion lasts past that window the pause is applied immediately
 * (`settle = false`). Lifecycle pause or a hidden host still pauses immediately, and
 * resuming from pause is always immediate.
 *
 * Calls with an unchanged request are idempotent: repeated `syncState()` passes during a
 * drag never reset an already-armed timer.
 */
internal const val MERAG_IDLE_PAUSE_DEBOUNCE_MS = 120L

internal class MeraIdlePauseDebounce(private val delayMs: Long = MERAG_IDLE_PAUSE_DEBOUNCE_MS) {
    sealed interface Action {
        data object None : Action

        data class Send(val targetPause: Boolean) : Action

        data class Schedule(val token: Long, val delayMillis: Long, val targetPause: Boolean) : Action
    }

    private var generation: Long = 0L
    private var pending: Boolean = false

    /** True when a previously scheduled callback still owns the current token. */
    val hasPending: Boolean get() = pending

    fun request(
        appliedPause: Boolean?,
        wantPause: Boolean,
        showing: Boolean,
        immediate: Boolean = false,
    ): Action {
        if (appliedPause == null) {
            pending = false
            generation += 1
            return Action.Send(targetPause = wantPause)
        }
        // Already scheduled for this exact pause and not forced immediate: keep it running.
        if (pending && wantPause && showing && !immediate) return Action.None

        generation += 1
        pending = false
        if (wantPause == appliedPause) return Action.None
        if (!wantPause) return Action.Send(targetPause = false)
        if (immediate || !showing) return Action.Send(targetPause = true)
        pending = true
        return Action.Schedule(generation, delayMs, targetPause = true)
    }

    /** Called by the pending timer. Null means ignore (superseded or already cancelled). */
    fun onTimer(token: Long): Action.Send? {
        if (!pending || token != generation) return null
        pending = false
        generation += 1
        return Action.Send(targetPause = true)
    }

    fun cancelPending() {
        generation += 1
        pending = false
    }
}

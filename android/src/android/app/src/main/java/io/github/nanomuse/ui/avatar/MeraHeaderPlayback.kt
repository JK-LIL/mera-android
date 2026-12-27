package io.github.nanomuse.ui.avatar

import kotlin.random.Random

internal const val MERA_HEADER_BLINK_MIN_MS = 3_500L
internal const val MERA_HEADER_BLINK_MAX_MS = 7_000L
internal const val MERA_HEADER_BLINK_DURATION_MS = 140L

internal fun meraHeaderBlinkDelayMs(random: Random): Long =
    random.nextLong(MERA_HEADER_BLINK_MIN_MS, MERA_HEADER_BLINK_MAX_MS + 1L)

/** One visible work run. Recreate when work, visibility, lifecycle or the cup changes. */
internal class MeraHeaderSipClock(random: Random = Random.Default) {
    private val rhythm = MeraSipRhythm(random)
    private var startAt = rhythm.nextDelay()

    /** Sample the original motion; a draw that missed the whole sip never replays it. */
    fun sample(elapsedMs: Long): Long {
        val position = elapsedMs - startAt
        if (position < 0L) return -1L
        if (position < MERA_CARE_SIP_TOTAL_MS) return position
        rhythm.onSipStarted()
        startAt = elapsedMs + rhythm.nextDelay()
        return -1L
    }
}

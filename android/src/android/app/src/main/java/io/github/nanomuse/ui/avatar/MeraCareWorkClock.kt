package io.github.nanomuse.ui.avatar

import kotlin.math.PI
import kotlin.math.sin

/**
 * Pure-clock helpers for the native fallback animation. They have no Android dependencies so
 * the timing and sip window can be exercised by ordinary JVM tests.
 */

/** The raised paw's 0..1 lift at [elapsedMs]; the right paw is half a cycle out of phase. */
internal fun meraCareTypingLift(elapsedMs: Long, right: Boolean): Float =
    (0.5 + 0.5 * sin(elapsedMs / 155.0 + if (right) PI else 0.0)).toFloat()

/** Whether the sip bubble is visible at [sipMs] within the 4600 ms sip cycle. */
internal fun meraCareSipBubbleAt(sipMs: Long): Boolean =
    sipMs >= MERA_CARE_SIP_BUBBLE_IN_MS && sipMs < MERA_CARE_SIP_BUBBLE_OUT_MS

/**
 * Milliseconds from [elapsedMs] to the next 30 fps sample. The sample instants are 0, 34, 67,
 * 100, 134, ... ms, i.e. three ceil-rounded samples per 100 ms. A sample equal to [elapsedMs]
 * has already happened, so the returned delay is always strictly positive; missed frames are
 * skipped rather than replayed. Before the first sample the next one is t=0.
 */
internal fun meraCareWorkFrameDelayMs(elapsedMs: Long): Long {
    if (elapsedMs < 0L) {
        return if (elapsedMs == Long.MIN_VALUE) Long.MAX_VALUE else -elapsedMs
    }
    val phase = elapsedMs % 100L
    return when {
        phase < 34L -> 34L - phase
        phase < 67L -> 67L - phase
        else -> 100L - phase
    }
}

package io.github.nanomuse.ui.pet

/** Same-resolution modes only: a refresh request must never ask the panel to resize. */
internal fun meraHighRefreshRate(
    modes: List<MeraRefreshMode>,
    width: Int,
    height: Int,
): Float? = meraHighRefreshRate(modes.filter { it.width == width && it.height == height })

/** Identity ignores current mode/rate: our own 60↔120 callbacks must not rewrite the window. */
internal data class MeraRefreshTarget(val displayId: Int, val width: Int, val height: Int, val hz: Float?)

internal fun meraRefreshTarget(displayId: Int, width: Int, height: Int, modes: List<MeraRefreshMode>) =
    MeraRefreshTarget(displayId, width, height, meraHighRefreshRate(modes, width, height))

/** No focus flag: a popup/IME taking focus is not the Activity going into the background. */
internal class MeraRefreshPolicy {
    var resumed = false
    var powerSave = false
    var motionOwners = 0
    var touching = false
    private var boostUntil = 0L

    fun pulse(now: Long, duration: Long = 900L) {
        if (resumed && !powerSave) boostUntil = maxOf(boostUntil, now + duration)
    }

    fun clearInteraction() {
        touching = false
        boostUntil = 0L
    }

    fun wantsHigh(now: Long): Boolean = resumed && !powerSave &&
        (motionOwners > 0 || touching || now < boostUntil)

    fun expiry(now: Long): Long? = boostUntil.takeIf { wantsHigh(now) && it > now }
}

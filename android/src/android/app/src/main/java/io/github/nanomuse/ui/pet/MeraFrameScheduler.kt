package io.github.nanomuse.ui.pet

/**
 * One unexecuted Choreographer frame callback at most, and the generation it belongs to.
 * Every method runs on the GL thread. The post/remove functions are injected so the order of
 * rearming and cancelling can be checked in a JVM unit test without a live display.
 */
internal class MeraFrameScheduler(
    private val post: () -> Unit,
    private val remove: () -> Unit,
) {
    private var pendingGeneration = -1

    val hasPendingCallback: Boolean get() = pendingGeneration >= 0

    /** Post a callback for [generation]. Returns false while another callback is still pending. */
    fun schedule(generation: Int): Boolean {
        if (pendingGeneration >= 0) return false
        pendingGeneration = generation
        post()
        return true
    }

    /** The posted callback has started. Consumes the registration and returns its generation. */
    fun take(): Int {
        val generation = pendingGeneration
        pendingGeneration = -1
        return generation
    }

    /** Remove the callback that has not started yet, if any. */
    fun cancel() {
        if (pendingGeneration < 0) return
        pendingGeneration = -1
        remove()
    }
}

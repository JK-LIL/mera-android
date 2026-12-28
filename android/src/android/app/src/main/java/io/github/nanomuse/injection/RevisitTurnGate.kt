package io.github.nanomuse.injection

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Serialize the one-shot receipt across chats without delaying ordinary unannotated writes. */
internal class RevisitTurnGate(private val tracker: RevisitTracker) {
    private val writes = Mutex()

    suspend fun <T> save(
        origin: InjectionOrigin,
        config: () -> InjectionConfig,
        canStore: (Long) -> Boolean = { true },
        save: suspend (Long?) -> T,
    ): Pair<T, Long?> {
        if (origin != InjectionOrigin.LOCAL) return save(null) to null
        val receipt = writes.withLock {
            currentCoroutineContext().ensureActive()
            val claim = tracker.peek(origin, config()) ?: return@withLock null
            if (!runCatching { canStore(claim.elapsedMillis) }.getOrDefault(false)) return@withLock null
            // This tiny section begins once a real user row is ready to commit. Persist the
            // claim before inserting the receipt: a hard death can omit a reminder, not repeat one.
            withContext(NonCancellable) {
                val previous = tracker.consumedExchange()
                val claimed = withContext(Dispatchers.IO) {
                    try {
                        tracker.commit(claim)
                        true
                    } catch (_: IllegalStateException) {
                        // The optional reminder must never block ordinary chat on a disk failure.
                        false
                    }
                }
                if (!claimed) return@withContext null
                try {
                    save(claim.elapsedMillis) to claim.elapsedMillis
                } catch (error: CancellationException) {
                    // An internally cancelled write may already be durable. Do not re-arm it.
                    throw error
                } catch (error: Exception) {
                    withContext(Dispatchers.IO) {
                        try { tracker.rollback(claim, previous) } catch (_: IllegalStateException) { /* retain the write failure */ }
                    }
                    throw error
                }
            }
        }
        return receipt ?: (save(null) to null)
    }
}

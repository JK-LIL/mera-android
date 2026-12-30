package io.github.nanomuse.care

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** A live, in-process checkout. Only the resumed chat footer can answer its card. */
internal class DrinkRequestGate(
    private val timeoutMs: Long = 90_000L,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    // References are deliberately unforgeable by a tool call, a stored row or a synced message.
    class ChatHost
    class Lease(val host: ChatHost, val generation: Long)
    class Card(val quote: CareDrinkQuote)

    companion object {
        private val pendingCards = java.util.concurrent.atomic.AtomicInteger()

        /** Our own screen operator must not tap this app while a checkout is visible. */
        fun blocksOperatorTap(appPackage: String, targetPackage: () -> String?): Boolean =
            pendingCards.get() > 0 && targetPackage().let { it == null || it == appPackage }
    }

    private enum class Decision { APPROVE, DECLINE, DISMISS, EXPIRED }
    private class Pending(
        val host: ChatHost,
        val card: Card,
        val job: Job,
        val started: Long,
    ) {
        val decision = CompletableDeferred<Decision>()
    }

    private var protectedHost: ChatHost? = null
    private var host: ChatHost? = null

    @Synchronized
    fun showHost(next: ChatHost, protectActions: Boolean) {
        showHost(next)
        if (protectActions && protectedHost == null) pendingCards.incrementAndGet()
        if (!protectActions && protectedHost != null) pendingCards.decrementAndGet()
        protectedHost = next.takeIf { protectActions }
    }

    @Synchronized
    fun canAct(source: ChatHost): Boolean = host === source && protectedHost === source
    private var generation = 0L
    private var pending: Pending? = null
    private val shown = MutableStateFlow<Card?>(null)
    val card = shown.asStateFlow()
    private val failures = MutableSharedFlow<Pair<ChatHost, DrinkRequestOutcome>>(extraBufferCapacity = 1)
    val checkoutFailure = failures.asSharedFlow()

    @Synchronized
    fun isShownTo(source: ChatHost, card: Card): Boolean =
        pending?.let { it.host === source && it.card === card } == true

    @Synchronized
    fun showHost(next: ChatHost) {
        if (host === next) return
        host?.let(::hideHost)
        host = next
    }

    @Synchronized
    fun hideHost(previous: ChatHost) {
        if (host !== previous) return
        if (protectedHost === previous) {
            protectedHost = null
            pendingCards.decrementAndGet()
        }
        host = null
        dismiss()
    }

    @Synchronized
    fun checkoutLease(): Lease? = host?.let { Lease(it, generation) }

    @Synchronized
    private fun isCurrent(lease: Lease): Boolean = host === lease.host && generation == lease.generation

    @Synchronized
    fun dismiss() {
        generation++
        pending?.let { resolve(it, Decision.DISMISS) }
    }

    @Synchronized
    fun answer(source: ChatHost, card: Card, approve: Boolean) {
        val request = pending ?: return
        if (host !== source || request.host !== source || request.card !== card) return
        val decision = when {
            !request.job.isActive -> Decision.DISMISS
            nowNanos() - request.started >= timeoutMs * 1_000_000L -> Decision.EXPIRED
            approve -> Decision.APPROVE
            else -> Decision.DECLINE
        }
        resolve(request, decision)
    }

    suspend fun request(
        lease: Lease,
        quote: CareDrinkQuote,
        purchase: suspend (CareDrinkQuote) -> CareResult,
    ): DrinkRequestOutcome {
        val caller = currentCoroutineContext()
        val job = checkNotNull(caller[Job])
        caller.ensureActive()
        val request = synchronized(this) {
            if (!isCurrent(lease) || pending != null || !job.isActive || quote.blocked != null || quote.balance == null) {
                return DrinkRequestOutcome.UNAVAILABLE
            }
            Pending(lease.host, Card(quote), job, nowNanos()).also {
                pendingCards.incrementAndGet()
                pending = it
                shown.value = it.card
            }
        }
        val decision = try {
            withTimeoutOrNull(timeoutMs) { request.decision.await() } ?: Decision.EXPIRED
        } finally {
            synchronized(this) { resolve(request, Decision.DISMISS) }
        }
        caller.ensureActive()
        return when (decision) {
            Decision.APPROVE -> {
                // A click followed by navigation or Stop before dispatch still cannot commit.
                if (!isCurrent(lease)) return DrinkRequestOutcome.DISMISSED
                caller.ensureActive()
                purchase(request.card.quote).toRequestOutcome().also { outcome ->
                    if (outcome != DrinkRequestOutcome.SERVED && isCurrent(lease)) {
                        failures.tryEmit(lease.host to outcome)
                    }
                }
            }
            Decision.DECLINE -> DrinkRequestOutcome.DECLINED
            Decision.DISMISS -> DrinkRequestOutcome.DISMISSED
            Decision.EXPIRED -> DrinkRequestOutcome.EXPIRED
        }
    }

    private fun resolve(request: Pending, decision: Decision) {
        if (pending !== request) return
        pending = null
        shown.value = null
        pendingCards.decrementAndGet()
        request.decision.complete(decision)
    }
}

internal enum class DrinkRequestOutcome {
    SERVED, DECLINED, DISMISSED, EXPIRED, UNAVAILABLE, TOO_POOR, QUOTE_CHANGED, ERROR,
}

internal fun CareResult.toRequestOutcome(): DrinkRequestOutcome = when (this) {
    CareResult.SERVED -> DrinkRequestOutcome.SERVED
    CareResult.TOO_POOR -> DrinkRequestOutcome.TOO_POOR
    CareResult.QUOTE_CHANGED -> DrinkRequestOutcome.QUOTE_CHANGED
    else -> DrinkRequestOutcome.ERROR
}

/** Shared across every provider step and fallback of one user turn. */
internal class DrinkRequestTurn {
    private val used = java.util.concurrent.atomic.AtomicBoolean(false)
    fun claim(): Boolean = used.compareAndSet(false, true)
}

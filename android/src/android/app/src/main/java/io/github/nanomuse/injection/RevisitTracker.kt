package io.github.nanomuse.injection

internal class RevisitClaim internal constructor(
    internal val openedAt: Long,
    internal val exchangeAt: Long,
) {
    val elapsedMillis: Long get() = openedAt - exchangeAt
}

/** A process-wide foreground episode; only a committed local user row may claim it. */
internal class RevisitTracker(
    private val readLastExchange: () -> Long,
    private val writeLastExchange: (Long) -> Unit,
    private val readConsumedExchange: () -> Long = { 0L },
    private val writeConsumedExchange: (Long) -> Unit = {},
) {
    private var openedAt: Long? = null
    private var pending: RevisitClaim? = null

    @Synchronized
    fun opened(nowMillis: Long) {
        if (openedAt != null) return
        openedAt = nowMillis
        val last = readLastExchange()
        // Preserve the measured opening even if the user has not switched on the reminder yet.
        pending = if (last > 0 && nowMillis > last && last > readConsumedExchange()) RevisitClaim(nowMillis, last) else null
    }

    @Synchronized
    fun closed() {
        openedAt = null
        pending = null
    }

    @Synchronized
    fun peek(origin: InjectionOrigin, config: InjectionConfig): RevisitClaim? =
        pending?.takeIf {
            origin == InjectionOrigin.LOCAL && config.revisitEnabled &&
                it.elapsedMillis >= config.normalized().revisitHours * HOUR_MILLIS
        }

    @Synchronized
    fun consume(claim: RevisitClaim, config: InjectionConfig): Long? {
        if (claim !== peek(InjectionOrigin.LOCAL, config)) return null
        commit(claim)
        return claim.elapsedMillis
    }

    /** A Room row may commit after the owner has left the foreground. */
    @Synchronized
    fun commit(claim: RevisitClaim) {
        if (pending?.exchangeAt == claim.exchangeAt) pending = null
        if (claim.exchangeAt > readConsumedExchange()) writeConsumedExchange(claim.exchangeAt)
    }

    /** Release a claim if Room explicitly rejected the row. Never revive a new episode. */
    @Synchronized
    fun rollback(claim: RevisitClaim, previousConsumed: Long) {
        if (readConsumedExchange() != claim.exchangeAt) return
        writeConsumedExchange(previousConsumed)
        val currentOpen = openedAt ?: return
        if (pending == null && currentOpen > claim.exchangeAt && readLastExchange() == claim.exchangeAt) {
            pending = RevisitClaim(currentOpen, claim.exchangeAt)
        }
    }

    @Synchronized
    fun consumedExchange(): Long = readConsumedExchange()

    @Synchronized
    fun recordExchange(nowMillis: Long, origin: InjectionOrigin) {
        if (origin != InjectionOrigin.LOCAL || nowMillis <= readLastExchange()) return
        // Another completed local exchange supersedes unused evidence from an older chat.
        pending = null
        writeLastExchange(nowMillis)
    }
}

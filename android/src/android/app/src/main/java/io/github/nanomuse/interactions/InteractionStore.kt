// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

import android.content.Context
import io.github.nanomuse.care.CareDrinkQuote
import io.github.nanomuse.care.CareEngine
import io.github.nanomuse.care.CareResult
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.InteractionCareCommand
import io.github.nanomuse.care.InteractionCareReceipt
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface InteractionStorage {
    fun read(scope: InteractionScope): String?
    fun write(scope: InteractionScope, encoded: String): Boolean
    fun removeAccount(account: String) = Unit
}

internal interface InteractionCare {
    suspend fun quoteDrink(drink: Drink): CareDrinkQuote
    suspend fun apply(id: String, command: InteractionCareCommand): InteractionCareReceipt?
    suspend fun acknowledge(ids: Set<String>)

    companion object {
        fun fromEngine(engine: CareEngine): InteractionCare = object : InteractionCare {
            override suspend fun quoteDrink(drink: Drink) = engine.quoteDrink(drink)
            override suspend fun apply(id: String, command: InteractionCareCommand) =
                engine.applyInteraction(id, command)
            override suspend fun acknowledge(ids: Set<String>) = engine.acknowledgeInteractions(ids)
        }
    }
}

/** A single writer persists cards and coordinates care receipts and chat delivery. */
internal class InteractionStore(
    private val storage: InteractionStorage,
    private val care: InteractionCare,
    private val isScopeActive: suspend (InteractionScope) -> Boolean,
    private val isGamePlayable: suspend (InteractionScope, InteractionGame) -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val formatEvent: (InteractionCard, InteractionGameResult?) -> String = ::englishInteractionEvent,
) {
    private class Session(var entries: List<InteractionEntry>) {
        var observers = 0
        var deliveryNeedsSave = false
        val cards = MutableStateFlow(entries.map { it.card })
    }

    private val mutex = Mutex()
    private val sessions = LinkedHashMap<InteractionScope, Session>(16, 0.75f, true)
    private val departing = mutableSetOf<String>()
    private var activeRun: InteractionRun? = null

    fun observe(scope: InteractionScope): Flow<List<InteractionCard>> = flow {
        var attached: Session? = null
        try {
            val state = access(scope, null) { session ->
                session.observers++
                attached = session
                session.cards
            }
            if (state == null) emit(emptyList()) else emitAll(state)
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    attached?.let { it.observers-- }
                    trimSessions()
                }
            }
        }
    }

    suspend fun createGame(anchor: InteractionAnchor, game: InteractionGame): InteractionCard? =
        create(anchor) { id ->
            if (isGamePlayable(anchor.scope, game)) InteractionCard(id, anchor, game, null) else null
        }

    suspend fun createDrink(anchor: InteractionAnchor, drink: Drink): InteractionCard? =
        create(anchor) { id ->
            val quote = care.quoteDrink(drink)
            if (quote.balance == null) null else InteractionCard(id, anchor, null, quote)
        }

    private suspend fun create(
        anchor: InteractionAnchor,
        makeCard: suspend (String) -> InteractionCard?,
    ): InteractionCard? {
        if (anchor.messageId.isBlank() || anchor.toolCallId.isBlank()) return null
        return access(anchor.scope, null) { session ->
            session.entries.firstOrNull { it.card.anchor == anchor }?.card?.let { return@access it }
            val card = makeCard(UUID.randomUUID().toString()) ?: return@access null
            if (commit(anchor.scope, session, session.entries + InteractionEntry(card))) card else null
        }
    }

    suspend fun startGame(scope: InteractionScope, cardId: String, expectedRound: Int): InteractionRun? {
        var startedRun: InteractionRun? = null
        try {
            return access(scope, null) { session ->
                val card = session.card(cardId) ?: return@access null
                val game = card.game ?: return@access null
                if (activeRun != null || card.round != expectedRound || card.round == Int.MAX_VALUE ||
                    card.status !in setOf(InteractionStatus.PENDING, InteractionStatus.COMPLETED)
                ) return@access null
                if (!isGamePlayable(scope, game)) {
                    replace(scope, session, InteractionEntry(card.copy(status = InteractionStatus.INVALIDATED)))
                    return@access null
                }
                currentCoroutineContext().ensureActive()
                val started = card.copy(status = InteractionStatus.RUNNING, round = card.round + 1)
                if (replace(scope, session, InteractionEntry(started))) {
                    InteractionRun(scope, cardId, started.round, game).also {
                        activeRun = it
                        startedRun = it
                    }
                } else null
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { startedRun?.let { cancelGame(it) } }
            throw e
        }
    }

    suspend fun cancelGame(run: InteractionRun): InteractionCard? = access(run.scope, null) { session ->
        val card = liveCard(session, run) ?: return@access null
        activeRun = null
        val next = if (isGamePlayable(run.scope, run.game)) interrupted(card)
            else card.copy(status = InteractionStatus.INVALIDATED)
        if (replace(run.scope, session, InteractionEntry(next))) next else null
    }

    suspend fun finishGame(run: InteractionRun, result: InteractionGameResult): InteractionCard? =
        access(run.scope, null) { session ->
            val card = liveCard(session, run) ?: return@access null
            activeRun = null
            if (!validGameResult(run.game, result) || !isGamePlayable(run.scope, run.game)) {
                val next = card.copy(status = InteractionStatus.INVALIDATED)
                if (!replace(run.scope, session, InteractionEntry(next))) return@access null
                return@access next
            }
            if (result.outcome == InteractionGameOutcome.ABANDONED) {
                val finalStatus = if (card.settlement == null) InteractionStatus.DECLINED else InteractionStatus.COMPLETED
                val next = card.copy(status = finalStatus).withEvent(gameResult = result)
                if (!replace(run.scope, session, InteractionEntry(next))) return@access null
                return@access next
            }
            val intent = InteractionEntry(card, completingGame = result)
            if (!replace(run.scope, session, intent)) return@access null
            settle(session, intent)
        }

    suspend fun declineGame(scope: InteractionScope, cardId: String): InteractionCard? =
        decline(scope, cardId, game = true)

    suspend fun answerDrink(scope: InteractionScope, cardId: String, approve: Boolean): InteractionCard? {
        if (!approve) return decline(scope, cardId, game = false)
        return access(scope, null) { session ->
            val card = session.card(cardId) ?: return@access null
            if (card.quote == null || card.status != InteractionStatus.PENDING) return@access null
            val intent = InteractionEntry(card.copy(status = InteractionStatus.RUNNING), applyingDrink = true)
            if (!replace(scope, session, intent)) return@access null
            settle(session, intent)
        }
    }

    private suspend fun decline(scope: InteractionScope, cardId: String, game: Boolean): InteractionCard? =
        access(scope, null) { session ->
            val card = session.card(cardId) ?: return@access null
            if ((card.game != null) != game || card.status != InteractionStatus.PENDING) return@access null
            val next = card.copy(status = InteractionStatus.DECLINED).withEvent()
            if (replace(scope, session, InteractionEntry(next))) next else null
        }

    suspend fun beginDelivery(scope: InteractionScope, eventId: String, retry: Boolean = false): InteractionEvent? {
        var began = false
        try {
            return access(scope, null) { session ->
                if (session.entries.any { row -> row.card.events.any { it.status == InteractionDelivery.SENDING } }) {
                    return@access null
                }
                val expected = if (retry) InteractionDelivery.FAILED else InteractionDelivery.QUEUED
                updateEvent(scope, session, eventId, InteractionDelivery.SENDING) { it == expected }
                    ?.also { began = true }
            }
        } catch (e: CancellationException) {
            if (began) withContext(NonCancellable) { finishDelivery(scope, eventId, sent = false) }
            throw e
        }
    }

    suspend fun finishDelivery(scope: InteractionScope, eventId: String, sent: Boolean): Boolean =
        access(scope, false) { session ->
            val status = if (sent) InteractionDelivery.SENT else InteractionDelivery.FAILED
            updateEvent(scope, session, eventId, status) { it == InteractionDelivery.SENDING } != null
        }

    /** Used when the durable chat transcript already contains this event's successful reply. */
    suspend fun markDelivered(scope: InteractionScope, eventId: String): Boolean =
        access(scope, false) { session ->
            updateEvent(scope, session, eventId, InteractionDelivery.SENT) { true } != null
        }

    private suspend fun updateEvent(
        scope: InteractionScope,
        session: Session,
        eventId: String,
        status: InteractionDelivery,
        allowed: (InteractionDelivery) -> Boolean,
    ): InteractionEvent? {
        val entry = session.entries.firstOrNull { it.card.events.any { event -> event.id == eventId } } ?: return null
        val event = entry.card.events.first { it.id == eventId }
        if (!allowed(event.status)) return null
        if (event.status == status) return event.takeUnless { session.deliveryNeedsSave }
        val next = event.copy(status = status)
        val card = entry.card.copy(events = entry.card.events.map { if (it.id == eventId) next else it })
        // A claim must be durable before sending. Once the request has ended, release the
        // in-process claim even if the status write fails, and retain the exact outcome.
        val terminal = status == InteractionDelivery.SENT || status == InteractionDelivery.FAILED
        return if (replace(scope, session, entry.copy(card = card), retainDeliveryOutcome = terminal)) next else null
    }

    private fun Session.card(id: String) = entries.firstOrNull { it.card.id == id }?.card

    private fun liveCard(session: Session, run: InteractionRun): InteractionCard? =
        if (activeRun !== run) null else session.card(run.cardId)
            ?.takeIf { it.round == run.round && it.status == InteractionStatus.RUNNING }

    private suspend fun settle(session: Session, entry: InteractionEntry): InteractionCard? {
        val card = entry.card
        val scope = card.anchor.scope
        val result = entry.completingGame
        val command = if (entry.applyingDrink) {
            InteractionCareCommand.ServeDrink(checkNotNull(card.quote))
        } else {
            // A cancelled attempt never earned anything. A completed invitation is a replay.
            if (result == null || result.outcome != InteractionGameOutcome.COMPLETED ||
                !validGameResult(card.game ?: return null, result)) return null
            InteractionCareCommand.CompleteGame(mayEarnReward = card.settlement == null, score = result.score)
        }
        if (!isActive(scope)) return null
        val receipt = care.apply(card.eventId(), command) ?: return null
        val settlement = InteractionSettlement(receipt.coinsBefore, receipt.coinsAfter, result)
        val next = if (receipt.failure == null) {
            card.copy(status = InteractionStatus.COMPLETED, settlement = settlement).withEvent(gameResult = result)
        } else {
            card.copy(status = InteractionStatus.INVALIDATED, settlement = settlement, failure = receipt.failure)
        }
        if (!replace(scope, session, InteractionEntry(next))) return null
        // Keeping a receipt after a failed acknowledgement is safe. Recovery also compacts it.
        care.acknowledge(setOf(card.eventId()))
        return next
    }

    private fun InteractionCard.withEvent(gameResult: InteractionGameResult? = null): InteractionCard {
        val event = InteractionEvent(
            eventId(), id, anchor.scope, round, formatEvent(this, gameResult), InteractionDelivery.QUEUED,
        )
        return copy(events = events + event)
    }

    private suspend fun replace(
        scope: InteractionScope,
        session: Session,
        entry: InteractionEntry,
        retainDeliveryOutcome: Boolean = false,
    ): Boolean = commit(
        scope, session, session.entries.map { if (it.card.id == entry.card.id) entry else it },
        retainDeliveryOutcome,
    )

    private suspend fun commit(
        scope: InteractionScope,
        session: Session,
        entries: List<InteractionEntry>,
        retainDeliveryOutcome: Boolean = false,
    ): Boolean = withContext(NonCancellable) {
        val written = try {
            storage.write(scope, InteractionCodec.encode(scope, entries))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (written || retainDeliveryOutcome) {
            session.deliveryNeedsSave = !written
            session.entries = entries
            session.cards.value = entries.map { it.card }
        }
        written
    }

    private suspend fun <T> access(scope: InteractionScope, fallback: T, action: suspend (Session) -> T): T =
        withContext(io) {
            mutex.withLock {
                if (scope.sessionId.isBlank() || !isActive(scope)) return@withLock fallback
                try {
                    val session = sessions[scope] ?: open(scope) ?: return@withLock fallback
                    // Retry reconciliation after transient storage failure, before another click.
                    if (session.deliveryNeedsSave) commit(scope, session, session.entries)
                    session.entries.filter { it.hasPendingEffect }.forEach { settle(session, it) }
                    session.entries.filter { entry ->
                        entry.card.status == InteractionStatus.RUNNING && !entry.hasPendingEffect &&
                            activeRun?.cardId != entry.card.id
                    }.forEach { entry ->
                        replace(scope, session, entry.copy(card = recoverInterrupted(scope, entry.card)))
                    }
                    currentCoroutineContext().ensureActive()
                    action(session)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    fallback
                } finally {
                    trimSessions()
                }
            }
        }

    private fun trimSessions() {
        val iterator = sessions.entries.iterator()
        while (sessions.size > 16 && iterator.hasNext()) {
            val (scope, session) = iterator.next()
            if (session.observers == 0 && !session.deliveryNeedsSave && activeRun?.scope != scope &&
                session.entries.none { entry -> entry.card.events.any { it.status == InteractionDelivery.SENDING } }
            ) iterator.remove()
        }
    }

    private suspend fun open(scope: InteractionScope): Session? {
        val saved = storage.read(scope)?.let { InteractionCodec.decode(scope, it) }.orEmpty()
        val session = Session(saved)
        val recovered = saved.map { entry ->
            var card = entry.card
            if (card.status == InteractionStatus.RUNNING && !entry.hasPendingEffect) {
                card = recoverInterrupted(scope, card)
            }
            card = card.copy(events = card.events.map {
                if (it.status == InteractionDelivery.SENDING) it.copy(status = InteractionDelivery.FAILED) else it
            })
            entry.copy(card = card)
        }
        if (recovered != saved && !commit(scope, session, recovered)) return null
        val finalizedIds = recovered.mapNotNull { entry ->
            entry.card.eventId().takeIf { !entry.hasPendingEffect &&
                entry.card.status in setOf(InteractionStatus.COMPLETED, InteractionStatus.INVALIDATED) }
        }.toSet()
        care.acknowledge(finalizedIds)
        sessions[scope] = session
        return session
    }

    private suspend fun recoverInterrupted(scope: InteractionScope, card: InteractionCard): InteractionCard =
        if (card.game?.let { isGamePlayable(scope, it) } == false) card.copy(status = InteractionStatus.INVALIDATED)
        else interrupted(card)

    private fun interrupted(card: InteractionCard): InteractionCard =
        card.copy(status = if (card.settlement == null) InteractionStatus.PENDING else InteractionStatus.COMPLETED)

    private suspend fun isActive(scope: InteractionScope): Boolean =
        scope.account !in departing && isScopeActive(scope)

    suspend fun accountLeaving(account: String, keep: Boolean) = withContext(io) {
        mutex.withLock {
            departing.add(account)
            if (activeRun?.scope?.account == account) activeRun = null
            forgetSessions { it.account == account }
            if (!keep) storage.removeAccount(account)
        }
    }

    suspend fun accountEntered(account: String) = mutex.withLock {
        departing.remove(account)
        if (activeRun?.scope?.account != account) activeRun = null
        forgetSessions { it.account != account }
    }

    private fun forgetSessions(matches: (InteractionScope) -> Boolean) {
        val iterator = sessions.entries.iterator()
        while (iterator.hasNext()) {
            val (scope, session) = iterator.next()
            if (!matches(scope)) continue
            session.cards.value = emptyList()
            iterator.remove()
        }
    }

    companion object {
        fun get(context: Context): InteractionStore = InteractionStores.get(context)

        private fun validGameResult(game: InteractionGame, result: InteractionGameResult): Boolean {
            if (result.revision != game.revision) return false
            if (result.outcome == InteractionGameOutcome.ABANDONED) {
                return result.starsLit == null && result.focusSeconds == null && result.score == null
            }
            if (result.score != null && game.kind != InteractionGameKind.ACTIVITY) return false
            return when (game.kind) {
                InteractionGameKind.ACTIVITY -> result.starsLit == null && result.focusSeconds == null &&
                    game.target != null && result.score?.valid(game.target, game.labels) == true
                InteractionGameKind.STARLIGHT -> result.focusSeconds == null &&
                    (result.starsLit == null || result.starsLit == 3)
                InteractionGameKind.FOCUS -> result.starsLit == null &&
                    (result.focusSeconds == null || result.focusSeconds == 15)
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

import io.github.nanomuse.care.CareCodec
import io.github.nanomuse.care.CareEngine
import io.github.nanomuse.care.CareResult
import io.github.nanomuse.care.CareState
import io.github.nanomuse.care.CareStorage
import io.github.nanomuse.care.Drink
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractionTransactionTest {
    private val home = InteractionScope("device", "home")
    private val other = InteractionScope("device", "other")
    private val remote = InteractionScope("second-account", "home")
    private val starlight = InteractionGame(
        "dev.mera.starlight", "Starlight", "Light three stars", "Tap the stars",
        "starlight-revision", InteractionGameKind.STARLIGHT,
    )
    private val completed = InteractionGameResult(starlight.revision, InteractionGameOutcome.COMPLETED, starsLit = 3)

    @Test fun rallyResultsSettleOnceAndKeepTheActualHighlight() = runBlocking {
        val game = starlight.copy(id = "dev.mera.rally", title = "Rally", kind = InteractionGameKind.RALLY)
        for (level in 1..3) for (won in listOf(false, true)) {
            val fixture = Fixture()
            val store = fixture.store()
            val score = RallyResult(level, if (won) 7 else 4, if (won) 4 else 7,
                5, 13, 2, 1, 2, 3, -1, 1, 0)
            val result = InteractionGameResult(game.revision, InteractionGameOutcome.COMPLETED, rally = score)
            val card = checkNotNull(store.createGame(anchor(home, "match"), game))
            val run = checkNotNull(store.startGame(home, card.id, 0))
            val closed = checkNotNull(store.finishGame(run, result))
            val expected = (if (won) listOf(6, 8, 10) else listOf(2, 3, 4))[level - 1]
            assertEquals(expected, closed.settlement?.coinDelta)
            assertNull(store.finishGame(run, result))
            assertEquals(30 + expected, fixture.balance())
            val saved = fixture.store().observe(home).first().single()
            assertEquals(score, saved.settlement?.gameResult?.rally)
            assertTrue(saved.events.single().originalText.contains("Point 2, shot 3: player returned Mera’s left smash. Point: Mera."))
            assertFalse(score.copy(player = 7, mera = 7).valid())
        }
    }

    @Test fun forgedStaleAndDuplicateGameCallbacksCannotMutateWallet() = runBlocking {
        val fixture = Fixture()
        val store = fixture.store()
        val card = checkNotNull(store.createGame(anchor(home, "game"), starlight))
        assertEquals(card, store.createGame(card.anchor, starlight))
        assertNull(store.startGame(other, card.id, 0))
        assertNull(store.startGame(remote, card.id, 0))
        val interrupted = checkNotNull(store.startGame(home, card.id, 0))
        val forged = InteractionRun(home, interrupted.cardId, interrupted.round, interrupted.game)
        assertNull(store.finishGame(forged, completed))
        assertEquals(30, fixture.balance())
        assertEquals(InteractionStatus.PENDING, store.cancelGame(interrupted)?.status)
        assertNull(store.startGame(home, card.id, 0))
        val live = checkNotNull(store.startGame(home, card.id, interrupted.round))
        assertNull(store.finishGame(interrupted, completed))

        val settled = List(8) { async(Dispatchers.Default) { store.finishGame(live, completed) } }
            .awaitAll().filterNotNull().single()
        assertEquals(InteractionStatus.COMPLETED, settled.status)
        assertEquals(3, settled.settlement?.coinDelta)
        assertEquals(33, fixture.balance())
        assertEquals(1, store.observe(home).first().single().events.size)
    }

    @Test fun invalidProgressAndAbandonmentCannotEarnReward() = runBlocking {
        val fixture = Fixture()
        val store = fixture.store()
        val invalidReports = listOf(
            completed.copy(revision = "old-revision"),
            completed.copy(starsLit = 2),
            completed.copy(starsLit = null, focusSeconds = 15),
            completed.copy(outcome = InteractionGameOutcome.ABANDONED),
        )
        for ((index, result) in invalidReports.withIndex()) {
            val card = checkNotNull(store.createGame(anchor(home, "invalid-$index"), starlight))
            val run = checkNotNull(store.startGame(home, card.id, 0))
            val invalid = checkNotNull(store.finishGame(run, result))
            assertEquals(InteractionStatus.INVALIDATED, invalid.status)
            assertTrue(invalid.events.isEmpty())
        }
        val card = checkNotNull(store.createGame(anchor(home, "abandoned"), starlight))
        val run = checkNotNull(store.startGame(home, card.id, 0))
        val abandoned = checkNotNull(store.finishGame(run, completed.copy(
            outcome = InteractionGameOutcome.ABANDONED, starsLit = null,
        )))
        assertEquals(InteractionStatus.DECLINED, abandoned.status)
        assertEquals(1, abandoned.events.size)
        assertEquals(30, fixture.balance())
    }

    @Test fun dailyRewardIsSharedAcrossAccountsAndReplayCannotClaimItNextDay() = runBlocking {
        val fixture = Fixture()
        val store = fixture.store()
        suspend fun settle(card: InteractionCard): InteractionCard {
            val run = checkNotNull(store.startGame(card.anchor.scope, card.id, card.round))
            // Older trusted packages issue a completion without progress data.
            return checkNotNull(store.finishGame(run, completed.copy(starsLit = null)))
        }

        val first = settle(checkNotNull(store.createGame(anchor(home, "first"), starlight)))
        assertEquals(3, first.settlement?.coinDelta)
        fixture.account = remote.account
        store.accountLeaving(home.account, keep = true)
        val second = settle(checkNotNull(store.createGame(anchor(remote, "same-day"), starlight)))
        assertEquals(0, second.settlement?.coinDelta)
        assertTrue(store.observe(home).first().isEmpty())
        assertNull(store.beginDelivery(remote, first.events.single().id))

        fixture.today = fixture.today.plusDays(1)
        fixture.account = home.account
        store.accountEntered(home.account)
        val replay = settle(first)
        assertEquals(0, replay.settlement?.coinDelta)
        assertEquals(first.events.single(), replay.events.first())
        assertNotEquals(replay.events.first().id, replay.events.last().id)
        val fresh = settle(checkNotNull(store.createGame(anchor(other, "next-day"), starlight)))
        assertEquals(3, fresh.settlement?.coinDelta)
        assertEquals(36, fixture.balance())
    }

    @Test fun drinkCommitRecoveryAndDeliveryRetryKeepTheSameDurableEvent() = runBlocking {
        val fixture = Fixture()
        val store = fixture.store()
        val drink = checkNotNull(store.createDrink(anchor(home, "drink"), Drink.ORANGE))
        assertEquals(30, fixture.balance())
        assertNull(store.answerDrink(other, drink.id, true))

        // Permit the durable intent, then fail the card write after CareEngine has charged.
        fixture.cards.successesBeforeFailure = 1
        assertNull(store.answerDrink(home, drink.id, true))
        assertEquals(30 - Drink.ORANGE.price, fixture.balance())
        assertEquals(Drink.ORANGE, fixture.care.snapshot()?.todayDrink)

        fixture.cards.successesBeforeFailure = null
        fixture.restartCare()
        val restarted = fixture.store()
        val recovered = restarted.observe(home).first().single()
        assertEquals(InteractionStatus.COMPLETED, recovered.status)
        assertEquals(-Drink.ORANGE.price, recovered.settlement?.coinDelta)
        assertEquals(30 - Drink.ORANGE.price, fixture.balance())
        assertNull(restarted.answerDrink(home, drink.id, true))
        val event = recovered.events.single()
        assertEquals(recovered.eventId(), event.id)
        assertEquals(InteractionDelivery.QUEUED, event.status)
        assertEquals("Bought and served orange. Coins: -6 (30 → 24).", event.originalText)
        assertEquals(event.copy(status = InteractionDelivery.SENDING), restarted.beginDelivery(home, event.id))
        assertFalse(restarted.finishDelivery(other, event.id, sent = true))

        // Process restart after claiming delivery recovers one failed event with its original text.
        val afterInterruptedDelivery = fixture.store()
        assertEquals(event.copy(status = InteractionDelivery.FAILED),
            afterInterruptedDelivery.observe(home).first().single().events.single())
        assertNull(afterInterruptedDelivery.beginDelivery(home, event.id))
        val attempts = List(8) {
            async(Dispatchers.Default) { afterInterruptedDelivery.beginDelivery(home, event.id, retry = true) }
        }.awaitAll().filterNotNull()
        assertEquals(listOf(event.copy(status = InteractionDelivery.SENDING)), attempts)
        assertTrue(afterInterruptedDelivery.finishDelivery(home, event.id, sent = true))
        assertEquals(listOf(event.copy(status = InteractionDelivery.SENT)),
            fixture.store().observe(home).first().single().events)
        assertEquals(30 - Drink.ORANGE.price, fixture.balance())
    }

    @Test fun failedDeliveryCanRetryWithTheSameEventAfterATerminalWriteFailure() = runBlocking {
        val fixture = Fixture()
        val store = fixture.store()
        val card = checkNotNull(store.createDrink(anchor(home, "served"), Drink.ORANGE))
        val event = checkNotNull(store.answerDrink(home, card.id, true)).events.single()
        val sending = event.copy(status = InteractionDelivery.SENDING)
        assertEquals(sending, store.beginDelivery(home, event.id))

        fixture.cards.successesBeforeFailure = 0
        assertFalse(store.finishDelivery(home, event.id, sent = false))
        val failed = event.copy(status = InteractionDelivery.FAILED)
        assertEquals(listOf(failed), store.observe(home).first().single().events)

        fixture.cards.successesBeforeFailure = null
        assertNull(store.beginDelivery(home, event.id))
        assertEquals(sending, store.beginDelivery(home, event.id, retry = true))
        assertNull(store.beginDelivery(home, event.id, retry = true))
        assertTrue(store.finishDelivery(home, event.id, sent = true))
        assertEquals(listOf(event.copy(status = InteractionDelivery.SENT)),
            fixture.store().observe(home).first().single().events)
        assertEquals(30 - Drink.ORANGE.price, fixture.balance())
    }

    @Test fun sentDeliveryCannotRetryAndDoesNotBlockTheNextEventAfterATerminalWriteFailure() = runBlocking {
        val fixture = Fixture()
        val store = fixture.store()
        val first = checkNotNull(store.createDrink(anchor(home, "first-drink"), Drink.ORANGE))
        val firstEvent = checkNotNull(store.answerDrink(home, first.id, true)).events.single()
        val second = checkNotNull(store.createGame(anchor(home, "later-game"), starlight))
        val queued = checkNotNull(store.declineGame(home, second.id)).events.single()
        val sending = firstEvent.copy(status = InteractionDelivery.SENDING)
        val sent = firstEvent.copy(status = InteractionDelivery.SENT)
        assertEquals(sending, store.beginDelivery(home, firstEvent.id))

        val observing = CompletableDeferred<Unit>()
        val terminal = async {
            withTimeout(5_000) {
                store.observe(home).map { cards -> cards.flatMap { it.events } }.first { events ->
                    if (sending in events) observing.complete(Unit)
                    sent in events
                }
            }
        }
        withTimeout(5_000) { observing.await() }
        fixture.cards.successesBeforeFailure = 0
        assertFalse(store.finishDelivery(home, firstEvent.id, sent = true))
        assertEquals(listOf(sent, queued), terminal.await())
        assertNull(store.beginDelivery(home, firstEvent.id, retry = true))

        fixture.cards.successesBeforeFailure = null
        assertEquals(queued.copy(status = InteractionDelivery.SENDING), store.beginDelivery(home, queued.id))
        assertTrue(store.finishDelivery(home, queued.id, sent = true))
        assertEquals(listOf(sent, queued.copy(status = InteractionDelivery.SENT)),
            fixture.store().observe(home).first().flatMap { it.events })
        assertEquals(30 - Drink.ORANGE.price, fixture.balance())
    }

    @Test fun oldCareOperationsAndBackpackQuoteRevalidationStillWork() = runBlocking {
        val fixture = Fixture()
        val store = fixture.store()
        assertEquals(CareResult.BOUGHT, fixture.care.buy(Drink.ORANGE))
        val stocked = checkNotNull(store.createDrink(anchor(home, "stock"), Drink.ORANGE))
        assertEquals(0, stocked.quote?.price)
        assertEquals(CareResult.SERVED, fixture.care.serve(Drink.ORANGE))
        val invalid = checkNotNull(store.answerDrink(home, stocked.id, true))
        assertEquals(CareResult.QUOTE_CHANGED, invalid.failure)
        assertTrue(invalid.events.isEmpty())
        assertEquals(30 - Drink.ORANGE.price, fixture.balance())

        val pending = checkNotNull(store.createDrink(anchor(home, "decline"), Drink.ORANGE))
        assertEquals(InteractionStatus.DECLINED, store.answerDrink(home, pending.id, false)?.status)
        assertNull(store.answerDrink(home, pending.id, true))
        assertEquals(30 - Drink.ORANGE.price, fixture.balance())
    }

    private fun anchor(scope: InteractionScope, call: String) = InteractionAnchor(scope, "assistant-$call", call)

    private class Fixture {
        var today: LocalDate = LocalDate.of(2026, 12, 30)
        var account = "device"
        val cards = CardDisk()
        private val wallet = WalletDisk(CareCodec.encode(CareState(today, coins = 30)))
        var care = newCare()
            private set

        private fun newCare() = CareEngine(wallet, { today }, Dispatchers.Unconfined)
        fun restartCare() { care = newCare() }
        suspend fun balance() = checkNotNull(care.snapshot()).coins

        fun store() = InteractionStore(
            storage = cards,
            care = InteractionCare.fromEngine(care),
            isScopeActive = { it.account == account },
            isGamePlayable = { _, _ -> true },
        )
    }

    private class CardDisk : InteractionStorage {
        private val scopes = mutableMapOf<InteractionScope, String>()
        var successesBeforeFailure: Int? = null

        override fun read(scope: InteractionScope) = scopes[scope]

        override fun write(scope: InteractionScope, encoded: String): Boolean {
            successesBeforeFailure?.let {
                if (it == 0) return false
                successesBeforeFailure = it - 1
            }
            scopes[scope] = encoded
            return true
        }
    }

    private class WalletDisk(var encoded: String) : CareStorage {
        override fun read() = encoded
        override fun write(text: String): Boolean {
            encoded = text
            return true
        }
        override fun preserveUnreadable(text: String) = error("Unexpected corrupt wallet")
    }
}

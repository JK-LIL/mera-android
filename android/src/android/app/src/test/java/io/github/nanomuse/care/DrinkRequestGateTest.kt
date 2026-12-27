package io.github.nanomuse.care

import java.time.LocalDate
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DrinkRequestGateTest {
    private val day = LocalDate.of(2026, 12, 27)
    private val drink = Drink.ORANGE

    private fun care(coins: Int = 20, stock: Int = 0): CareEngine = CareEngine(
        object : CareStorage {
            var raw = CareCodec.encode(CareState(day, coins = coins, stock = mapOf(drink to stock)))
            override fun read() = raw
            override fun write(text: String): Boolean { raw = text; return true }
            override fun preserveUnreadable(text: String) = false
        },
        { day },
    )

    @Test fun `only matching native host and card approve and double taps debit once`() = runBlocking {
        val engine = care()
        val gate = DrinkRequestGate()
        val host = DrinkRequestGate.ChatHost().also(gate::showHost)
        val quote = engine.quoteDrink(drink)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            gate.request(gate.checkoutLease()!!, quote, engine::approvedDrink)
        }
        val card = gate.card.value!!
        assertSame(quote, card.quote)
        assertEquals(20, card.quote.balance)
        gate.answer(DrinkRequestGate.ChatHost(), card, approve = true)
        gate.answer(host, DrinkRequestGate.Card(quote), approve = true)
        assertSame(card, gate.card.value)
        assertEquals(20, engine.snapshot()!!.coins)
        gate.answer(host, card, approve = true)
        repeat(5) { gate.answer(host, card, approve = true) }
        assertEquals(DrinkRequestOutcome.SERVED, waiting.await())
        val state = engine.snapshot()!!
        assertEquals(20 - drink.price, state.coins)
        assertEquals(drink, state.todayDrink)
        assertNull(gate.card.value)
    }

    @Test fun `decline cannot replay against this or another checkout`() = runBlocking {
        val engine = care()
        val gate = DrinkRequestGate()
        val host = DrinkRequestGate.ChatHost().also(gate::showHost)
        val quote = engine.quoteDrink(drink)
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            gate.request(gate.checkoutLease()!!, quote, engine::approvedDrink)
        }
        val stale = gate.card.value!!
        gate.answer(host, stale, approve = false)
        gate.answer(host, stale, approve = true)
        assertEquals(DrinkRequestOutcome.DECLINED, first.await())
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            gate.request(gate.checkoutLease()!!, quote, engine::approvedDrink)
        }
        gate.answer(host, stale, approve = true)
        gate.dismiss()
        assertEquals(DrinkRequestOutcome.DISMISSED, second.await())
        assertEquals(20, engine.snapshot()!!.coins)
        assertNull(engine.snapshot()!!.todayDrink)
    }

    @Test fun `cancelled stream and hidden host cannot serve a drink`() = runBlocking {
        val engine = care()
        val gate = DrinkRequestGate()
        val host = DrinkRequestGate.ChatHost().also(gate::showHost)
        val lease = gate.checkoutLease()!!
        val quote = engine.quoteDrink(drink)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            gate.request(lease, quote, engine::approvedDrink)
        }
        val card = gate.card.value!!
        waiting.cancelAndJoin()
        gate.answer(host, card, approve = true)
        assertNull(gate.card.value)
        gate.hideHost(host)
        gate.showHost(host)
        assertEquals(DrinkRequestOutcome.UNAVAILABLE, gate.request(lease, quote, engine::approvedDrink))
        assertEquals(20, engine.snapshot()!!.coins)
        assertNull(engine.snapshot()!!.todayDrink)
    }

    @Test fun `navigation after a tap but before dispatch revokes approval`() = runBlocking {
        val engine = care()
        val gate = DrinkRequestGate()
        val host = DrinkRequestGate.ChatHost().also(gate::showHost)
        val quote = engine.quoteDrink(drink)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            gate.request(gate.checkoutLease()!!, quote, engine::approvedDrink)
        }
        gate.answer(host, gate.card.value!!, approve = true)
        gate.hideHost(host)
        gate.showHost(host)
        assertEquals(DrinkRequestOutcome.DISMISSED, waiting.await())
        assertEquals(20, engine.snapshot()!!.coins)
    }

    @Test fun `expiry cannot be approved even before timeout callback executes`() = runBlocking {
        var clock = 0L
        val engine = care()
        val gate = DrinkRequestGate(timeoutMs = 1_000, nowNanos = { clock })
        val host = DrinkRequestGate.ChatHost().also(gate::showHost)
        val quote = engine.quoteDrink(drink)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            gate.request(gate.checkoutLease()!!, quote, engine::approvedDrink)
        }
        clock = 1_000_000_000L
        gate.answer(host, gate.card.value!!, approve = true)
        assertEquals(DrinkRequestOutcome.EXPIRED, waiting.await())
        assertEquals(20, engine.snapshot()!!.coins)
        assertNull(gate.card.value)
    }

    @Test fun `depleted free quote reports failure without charging`() = runBlocking {
        val engine = care(stock = 1)
        val gate = DrinkRequestGate()
        val host = DrinkRequestGate.ChatHost().also(gate::showHost)
        val quote = engine.quoteDrink(drink)
        assertEquals(0, quote.price)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            gate.request(gate.checkoutLease()!!, quote, engine::approvedDrink)
        }
        assertEquals(CareResult.SERVED, engine.serve(drink))
        gate.answer(host, gate.card.value!!, approve = true)
        assertEquals(DrinkRequestOutcome.QUOTE_CHANGED, waiting.await())
        assertEquals(20, engine.snapshot()!!.coins)
    }

    @Test fun `only taps on this app or an unknown target are blocked during checkout`() = runBlocking {
        val engine = care()
        val gate = DrinkRequestGate()
        val host = DrinkRequestGate.ChatHost().also(gate::showHost)
        val app = "io.github.nanomuse.app"
        assertFalse(DrinkRequestGate.blocksOperatorTap(app) { error("Must not inspect without a pending card") })
        val quote = engine.quoteDrink(drink)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            gate.request(gate.checkoutLease()!!, quote, engine::approvedDrink)
        }
        assertTrue(DrinkRequestGate.blocksOperatorTap(app) { app })
        assertTrue(DrinkRequestGate.blocksOperatorTap(app) { null })
        assertFalse(DrinkRequestGate.blocksOperatorTap(app) { "com.example.other" })
        gate.hideHost(host)
        assertEquals(DrinkRequestOutcome.DISMISSED, waiting.await())
        assertFalse(DrinkRequestGate.blocksOperatorTap(app) { app })
        assertEquals(20, engine.snapshot()!!.coins)
    }

    @Test fun `one claim covers retries parallel calls and alternative drinks within a turn`() {
        val turn = DrinkRequestTurn()
        assertTrue(turn.claim())
        repeat(4) { assertFalse(turn.claim()) }
        assertTrue(DrinkRequestTurn().claim())
    }
}

package io.github.nanomuse.care

import java.time.LocalDate
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeraCareDrinkApprovalTest {
    private val day = LocalDate.of(2026, 12, 19)

    private class Storage(var raw: String?) : CareStorage {
        var writes = 0
        var rejectWrites = false

        override fun read() = raw
        override fun preserveUnreadable(text: String) = true
        override fun write(text: String): Boolean {
            writes++
            if (rejectWrites) return false
            raw = text
            return true
        }
    }

    @Test fun `a stock quote does not switch to charging when the last cup is used`() = runBlocking {
        val storage = Storage(CareCodec.encode(CareState(day, coins = 27, stock = mapOf(Drink.BOBA to 1))))
        val care = CareEngine(storage, { day })
        val quote = care.quoteDrink(Drink.BOBA)
        assertNull(quote.blocked)
        assertEquals(0, quote.price)
        assertEquals(27, quote.balance)
        assertEquals(0, storage.writes)
        assertEquals(CareResult.SERVED, care.serve(Drink.BOBA))
        assertEquals(CareResult.QUOTE_CHANGED, care.approvedDrink(quote))
        assertEquals(27, care.snapshot()!!.coins)
        assertEquals(1, storage.writes)
    }

    @Test fun `a paid quote does not consume stock added after the quote and can be used only once`() = runBlocking {
        val storage = Storage(CareCodec.encode(CareState(day, coins = 30)))
        val care = CareEngine(storage, { day })
        val quote = care.quoteDrink(Drink.ORANGE)
        assertNull(quote.blocked)
        assertEquals(Drink.ORANGE.price, quote.price)
        assertEquals(30, quote.balance)
        assertEquals(CareResult.BOUGHT, care.buy(Drink.ORANGE))
        val results = List(12) { async(Dispatchers.Default) { care.approvedDrink(quote) } }.awaitAll()
        assertEquals(1, results.count { it == CareResult.SERVED })
        assertEquals(11, results.count { it == CareResult.QUOTE_CHANGED })
        val state = care.snapshot()!!
        assertEquals(18, state.coins)
        assertEquals(1, state.stock[Drink.ORANGE])
        assertEquals(Drink.ORANGE, state.todayDrink)
        assertEquals(CareMood.HAPPY, state.mood)
        assertEquals(2, storage.writes)
        assertEquals(state, CareCodec.decode(storage.raw))
    }

    @Test fun `quote revalidation checks balance and local date`() = runBlocking {
        var today = day
        val storage = Storage(CareCodec.encode(CareState(day, coins = 10)))
        val care = CareEngine(storage, { today })
        val paid = care.quoteDrink(Drink.BOBA)
        val alsoPaid = care.quoteDrink(Drink.BERRY)
        assertEquals(CareResult.SERVED, care.approvedDrink(paid))
        assertEquals(CareResult.TOO_POOR, care.approvedDrink(alsoPaid))
        assertEquals(CareResult.TOO_POOR, care.quoteDrink(Drink.MATCHA).blocked)
        assertEquals(2, care.snapshot()!!.coins)
        assertEquals(1, storage.writes)

        assertEquals(CareResult.PETTED, care.pet())
        val pending = care.quoteDrink(Drink.MATCHA)
        today = day.plusDays(1)
        assertEquals(CareResult.QUOTE_CHANGED, care.approvedDrink(pending))
        assertEquals(12, care.snapshot()!!.coins)
        assertNull(care.snapshot()!!.todayDrink)
    }

    @Test fun `failed commit does not charge or serve and cannot replay the same approval`() = runBlocking {
        val initial = CareState(day, coins = 12, todayDrink = Drink.BERRY)
        val storage = Storage(CareCodec.encode(initial)).apply { rejectWrites = true }
        val care = CareEngine(storage, { day })
        val quote = care.quoteDrink(Drink.MATCHA)
        assertEquals(CareResult.ERROR, care.approvedDrink(quote))
        assertEquals(initial, care.snapshot())
        assertEquals(initial, CareCodec.decode(storage.raw))
        assertEquals(1, storage.writes)
        storage.rejectWrites = false
        assertEquals(CareResult.QUOTE_CHANGED, care.approvedDrink(quote))
        assertEquals(1, storage.writes)
    }

    @Test fun `cancellation after acquiring the lock but before committing does not charge`() = runBlocking {
        val initial = CareState(day, coins = 12)
        val storage = Storage(CareCodec.encode(initial))
        var cancel: Job? = null
        val care = CareEngine(storage, { day.also { cancel?.cancel() } })
        val quote = care.quoteDrink(Drink.MATCHA)
        val approval = launch(start = CoroutineStart.LAZY) { care.approvedDrink(quote) }
        cancel = approval
        approval.join()
        cancel = null
        assertTrue(approval.isCancelled)
        assertEquals(initial, care.snapshot())
        assertEquals(0, storage.writes)
    }

    @Test fun `an unavailable save is unknown and cannot quote a fake balance`() = runBlocking {
        val storage = Storage("damaged")
        val care = CareEngine(storage, { day })
        assertNull(care.snapshot())
        val quote = care.quoteDrink(Drink.ORANGE)
        assertNull(quote.balance)
        assertEquals(CareResult.ERROR, quote.blocked)
        assertEquals(CareResult.ERROR, care.approvedDrink(quote))
        assertEquals("damaged", storage.raw)
        assertEquals(0, storage.writes)
    }

    @Test fun `old saved inventory and current cup survive removing the bought flag`() = runBlocking {
        val raw = "mera-care/1\nday=$day\ncoins=23\npetted=true\nbought=true\ntoday=boba\nstock=orange:2,matcha:3\nend\n"
        val storage = Storage(raw)
        val care = CareEngine(storage, { day })
        val loaded = care.snapshot()!!
        assertEquals(23, loaded.coins)
        assertTrue(loaded.petted)
        assertEquals(Drink.BOBA, loaded.todayDrink)
        assertEquals(mapOf(Drink.ORANGE to 2, Drink.MATCHA to 3), loaded.stock)
        assertEquals(CareResult.BOUGHT, care.buy(Drink.ORANGE))
        assertEquals(17, care.snapshot()!!.coins)
        assertEquals(mapOf(Drink.ORANGE to 3, Drink.MATCHA to 3), care.snapshot()!!.stock)
        assertEquals(Drink.BOBA, care.snapshot()!!.todayDrink)
        assertFalse(storage.raw!!.contains("bought="))
    }
}

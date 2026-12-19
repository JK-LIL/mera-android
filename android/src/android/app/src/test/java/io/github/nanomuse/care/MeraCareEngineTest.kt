package io.github.nanomuse.care

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the pure care model in CareEngine.kt. They use no Android class, so the same
 * file runs under the Android unit test task and under a standalone kotlinc + JUnit setup.
 */
class MeraCareEngineTest {
    private class MemoryStorage(initial: String? = null) : CareStorage {
        private val text = AtomicReference(initial)
        private val readCount = AtomicInteger()
        private val writeCount = AtomicInteger()
        private val preserveCount = AtomicInteger()
        val threads: MutableSet<Thread> =
            Collections.synchronizedSet(Collections.newSetFromMap(IdentityHashMap<Thread, Boolean>()))

        @Volatile var failReads = false
        @Volatile var failWrites = false
        @Volatile var failPreserve = false
        @Volatile var changeMemoryOnFailedWrite = false
        @Volatile var readDelayMs = 0L
        @Volatile var writeDelayMs = 0L
        @Volatile var damaged: String? = null
        @Volatile var beforeWrite: (() -> Unit)? = null

        override fun read(): String? {
            readCount.incrementAndGet()
            threads.add(Thread.currentThread())
            pause(readDelayMs)
            if (failReads) throw IllegalStateException("read failed")
            return text.get()
        }

        override fun write(text: String): Boolean {
            writeCount.incrementAndGet()
            threads.add(Thread.currentThread())
            beforeWrite?.invoke()
            pause(writeDelayMs)
            if (failWrites) {
                if (changeMemoryOnFailedWrite) this.text.set(text)
                return false
            }
            this.text.set(text)
            return true
        }

        override fun preserveUnreadable(text: String): Boolean {
            preserveCount.incrementAndGet()
            threads.add(Thread.currentThread())
            if (failPreserve) return false
            damaged = text
            return true
        }

        fun raw(): String? = text.get()
        fun reads(): Int = readCount.get()
        fun writes(): Int = writeCount.get()
        fun preserves(): Int = preserveCount.get()

        private fun pause(ms: Long) {
            if (ms > 0) Thread.sleep(ms)
        }
    }

    private val day1 = LocalDate.of(2026, 12, 19)
    private val day2 = day1.plusDays(1)

    private fun engine(
        storage: CareStorage,
        today: () -> LocalDate = { day1 },
        io: CoroutineDispatcher = Dispatchers.Unconfined,
    ): CareEngine = CareEngine(storage, today, io)

    private fun storageOf(state: CareState): MemoryStorage = MemoryStorage(CareCodec.encode(state))

    // --- the day's three facts -----------------------------------------------------------------

    @Test fun `a fresh install starts at zero coins with a normal mood and writes nothing`() {
        val storage = MemoryStorage()
        val engine = engine(storage)
        assertNull(engine.state.value)
        val loaded = runBlocking { engine.load() }
        assertEquals(CareState(day = day1, coins = 0, petted = false, bought = false, stock = emptyMap(), todayDrink = null), loaded)
        assertEquals(CareMood.NORMAL, loaded.mood)
        assertEquals(loaded, engine.state.value)
        assertNull(storage.raw())
        assertEquals(0, storage.writes())
    }

    @Test fun `pet pays ten coins once per local day and repeating it changes nothing`() {
        val storage = MemoryStorage()
        val engine = engine(storage)
        runBlocking {
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(CareState(day = day1, coins = PET_REWARD, petted = true), engine.state.value)
            val afterFirst = storage.raw()
            assertEquals(CareResult.ALREADY_PETTED, engine.pet())
            assertEquals(10, engine.state.value!!.coins)
            assertTrue(engine.state.value!!.petted)
            assertEquals(afterFirst, storage.raw())
        }
    }

    @Test fun `buy deducts the price stores one drink and allows only one purchase in total per day`() {
        val storage = storageOf(CareState(day = day1, coins = 20))
        var today = day1
        val engine = engine(storage, { today })
        runBlocking {
            assertEquals(CareResult.BOUGHT, engine.buy(Drink.ORANGE))
            assertEquals(
                CareState(day = day1, coins = 14, bought = true, stock = mapOf(Drink.ORANGE to 1)),
                engine.state.value,
            )
            assertNull(engine.state.value!!.todayDrink) // buying only stores it; she is not served yet
            val afterBuy = storage.raw()

            assertEquals(CareResult.SOLD_OUT, engine.buy(Drink.MATCHA))
            assertEquals(CareResult.SOLD_OUT, engine.buy(Drink.ORANGE))
            assertEquals(afterBuy, storage.raw())

            today = day2
            val rolled = engine.refresh()
            assertEquals(14, rolled.coins)
            assertEquals(mapOf(Drink.ORANGE to 1), rolled.stock)
            assertFalse(rolled.bought)
            assertEquals(rolled, CareCodec.decode(storage.raw()))

            assertEquals(CareResult.BOUGHT, engine.buy(Drink.BOBA))
            assertEquals(6, engine.state.value!!.coins)
            assertEquals(mapOf(Drink.ORANGE to 1, Drink.BOBA to 1), engine.state.value!!.stock)
        }
    }

    @Test fun `buy refuses without enough coins and the daily sell-out outranks being poor`() {
        val storage = MemoryStorage()
        val engine = engine(storage)
        runBlocking {
            assertEquals(CareResult.TOO_POOR, engine.buy(Drink.ORANGE))
            assertEquals(CareState(day = day1), engine.state.value)
            assertNull(storage.raw())

            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(CareResult.BOUGHT, engine.buy(Drink.MATCHA))
            assertEquals(0, engine.state.value!!.coins)
            assertEquals(mapOf(Drink.MATCHA to 1), engine.state.value!!.stock)
            // A second drink is sold out even though the coins would also be too few.
            assertEquals(CareResult.SOLD_OUT, engine.buy(Drink.ORANGE))
            assertEquals(0, engine.state.value!!.coins)
        }
    }

    @Test fun `serve takes one drink makes her happy until midnight and is once per day`() {
        val storage = storageOf(
            CareState(day = day1, stock = mapOf(Drink.ORANGE to 2, Drink.BOBA to 1)),
        )
        var today = day1
        val engine = engine(storage, { today })
        runBlocking {
            assertEquals(CareResult.EMPTY, engine.serve(Drink.BERRY))
            assertEquals(mapOf(Drink.ORANGE to 2, Drink.BOBA to 1), engine.state.value!!.stock)

            assertEquals(CareResult.SERVED, engine.serve(Drink.ORANGE))
            assertEquals(mapOf(Drink.ORANGE to 1, Drink.BOBA to 1), engine.state.value!!.stock)
            assertEquals(Drink.ORANGE, engine.state.value!!.todayDrink)
            assertEquals(CareMood.HAPPY, engine.state.value!!.mood)

            assertEquals(CareResult.ALREADY_SERVED, engine.serve(Drink.BOBA))
            assertEquals(CareResult.ALREADY_SERVED, engine.serve(Drink.ORANGE))
            assertEquals(mapOf(Drink.ORANGE to 1, Drink.BOBA to 1), engine.state.value!!.stock)

            today = day2
            val rolled = engine.refresh()
            assertNull(rolled.todayDrink)
            assertEquals(CareMood.NORMAL, rolled.mood)
            assertEquals(mapOf(Drink.ORANGE to 1, Drink.BOBA to 1), rolled.stock)

            assertEquals(CareResult.SERVED, engine.serve(Drink.BOBA))
            assertEquals(mapOf(Drink.ORANGE to 1), engine.state.value!!.stock)

            today = day2.plusDays(1)
            assertEquals(CareResult.SERVED, engine.serve(Drink.ORANGE))
            assertEquals(emptyMap<Drink, Int>(), engine.state.value!!.stock)
            assertEquals(Drink.ORANGE, engine.state.value!!.todayDrink)
        }
    }

    @Test fun `an already chosen drink outranks an empty stock`() {
        val storage = storageOf(CareState(day = day1, todayDrink = Drink.BOBA, stock = emptyMap()))
        val engine = engine(storage)
        runBlocking {
            assertEquals(CareMood.HAPPY, engine.load().mood)
            assertEquals(CareResult.ALREADY_SERVED, engine.serve(Drink.ORANGE))
            assertEquals(CareResult.ALREADY_SERVED, engine.serve(Drink.BOBA))
            assertEquals(Drink.BOBA, engine.state.value!!.todayDrink)
        }
    }

    @Test fun `serve ignores whether the drink was bought today because stock carries over`() {
        val storage = storageOf(CareState(day = day1, bought = false, stock = mapOf(Drink.BERRY to 1)))
        val engine = engine(storage)
        runBlocking {
            assertEquals(CareResult.SERVED, engine.serve(Drink.BERRY))
            assertFalse(engine.state.value!!.bought)
            assertEquals(Drink.BERRY, engine.state.value!!.todayDrink)
        }
    }

    // --- midnight, clock and time zone ---------------------------------------------------------

    @Test fun `the day roll-over rule keeps coins and stock and resets the daily facts`() {
        val before = CareState(
            day = day1,
            coins = 37,
            petted = true,
            bought = true,
            stock = mapOf(Drink.ORANGE to 2, Drink.MATCHA to 1),
            todayDrink = Drink.MATCHA,
        )
        assertSame(before, rollCareState(before, day1))
        val after = rollCareState(before, day2)
        assertEquals(
            CareState(
                day = day2,
                coins = 37,
                petted = false,
                bought = false,
                stock = mapOf(Drink.ORANGE to 2, Drink.MATCHA to 1),
                todayDrink = null,
            ),
            after,
        )
        assertEquals(CareMood.NORMAL, after.mood)
    }

    @Test fun `a date change backwards resets the day just like midnight does`() {
        val storage = storageOf(
            CareState(
                day = day1,
                coins = 4,
                petted = true,
                bought = true,
                stock = mapOf(Drink.BERRY to 2),
                todayDrink = Drink.BERRY,
            ),
        )
        var today = day1
        val engine = engine(storage, { today })
        runBlocking {
            assertEquals(day1, engine.load().day)
            assertTrue(engine.state.value!!.petted)
            today = day1.minusDays(1)
            val rolled = engine.refresh()
            assertEquals(
                CareState(
                    day = day1.minusDays(1),
                    coins = 4,
                    petted = false,
                    bought = false,
                    stock = mapOf(Drink.BERRY to 2),
                    todayDrink = null,
                ),
                rolled,
            )
            // The reset was saved, so a reload sees the new local day with the same coins and stock.
            assertEquals(rolled, CareCodec.decode(storage.raw()))
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(4 + PET_REWARD, engine.state.value!!.coins)
        }
    }

    @Test fun `crossing midnight and travelling across zones rolls the local day`() {
        var instant = Instant.parse("2026-12-19T15:59:59Z") // 23:59:59 in Shanghai
        var zone = ZoneId.of("Asia/Shanghai")
        val storage = MemoryStorage()
        val engine = CareEngine(storage, today = { instant.atZone(zone).toLocalDate() }, io = Dispatchers.Unconfined)
        runBlocking {
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(LocalDate.of(2026, 12, 19), engine.state.value!!.day)

            instant = Instant.parse("2026-12-19T16:00:01Z") // 00:00:01 the next day in Shanghai
            engine.refresh()
            assertEquals(LocalDate.of(2026, 12, 20), engine.state.value!!.day)
            assertFalse(engine.state.value!!.petted)
            assertEquals(10, engine.state.value!!.coins)
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(20, engine.state.value!!.coins)

            // The same instant is still 08:00 on 19 December in Los Angeles: a new local day again.
            zone = ZoneId.of("America/Los_Angeles")
            engine.refresh()
            assertEquals(LocalDate.of(2026, 12, 19), engine.state.value!!.day)
            assertFalse(engine.state.value!!.petted)
            assertEquals(20, engine.state.value!!.coins)
            assertEquals(CareCodec.decode(storage.raw()), engine.state.value)
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(30, engine.state.value!!.coins)
        }
    }

    @Test fun `the calendar check wakes just after local midnight and at least once a minute`() {
        val utc = ZoneId.of("UTC")
        assertEquals(30_050L, careCalendarCheckDelayMillis(Instant.parse("2026-12-19T23:59:30Z").toEpochMilli(), utc))
        assertEquals(60L, careCalendarCheckDelayMillis(Instant.parse("2026-12-19T23:59:59.990Z").toEpochMilli(), utc))
        assertEquals(60_000L, careCalendarCheckDelayMillis(Instant.parse("2026-12-19T12:00:00Z").toEpochMilli(), utc))
        assertEquals(60_000L, careCalendarCheckDelayMillis(Instant.parse("2026-12-20T00:00:00.010Z").toEpochMilli(), utc))
        // 2026-12-19T15:59:20Z is 23:59:20 in Shanghai.
        assertEquals(
            40_050L,
            careCalendarCheckDelayMillis(
                Instant.parse("2026-12-19T15:59:20Z").toEpochMilli(),
                ZoneId.of("Asia/Shanghai"),
            ),
        )
        // The night the US clocks spring forward; 23:59:30 EDT is 03:59:30Z the next UTC day.
        assertEquals(
            30_050L,
            careCalendarCheckDelayMillis(
                Instant.parse("2026-03-09T03:59:30Z").toEpochMilli(),
                ZoneId.of("America/New_York"),
            ),
        )
    }

    // --- persistence, restart and failures -----------------------------------------------------

    @Test fun `state survives a restart and a reload rolls a stale day before anything is paid`() {
        val storage = MemoryStorage()
        var today = day1
        runBlocking {
            val first = engine(storage, { today })
            assertEquals(CareResult.PETTED, first.pet())
            assertEquals(CareResult.BOUGHT, first.buy(Drink.ORANGE))
            val saved = first.state.value!!
            assertEquals(CareState(day = day1, coins = 4, petted = true, bought = true, stock = mapOf(Drink.ORANGE to 1)), saved)

            val second = engine(storage, { today })
            assertEquals(saved, second.load())
            assertEquals(saved, second.state.value)
            val readsBeforePet = storage.reads()
            assertEquals(CareResult.ALREADY_PETTED, second.pet())
            assertEquals(readsBeforePet, storage.reads()) // the already loaded engine does not re-read for a tap

            today = day2
            val third = engine(storage, { today })
            val loaded = third.load()
            assertEquals(
                CareState(day = day2, coins = 4, petted = false, bought = false, stock = mapOf(Drink.ORANGE to 1)),
                loaded,
            )
            assertEquals(loaded, CareCodec.decode(storage.raw()))
            assertEquals(CareResult.PETTED, third.pet())
            assertEquals(14, third.state.value!!.coins)
        }
    }

    @Test fun `an unreadable save is preserved before a fresh state is allowed to replace it`() {
        val damaged = "not a care record, maybe from a broken update\n"
        val storage = MemoryStorage(damaged)
        val engine = engine(storage)
        runBlocking {
            assertEquals(CareState(day = day1), engine.load())
            assertEquals(damaged, storage.raw())
            assertEquals(0, storage.preserves())

            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(1, storage.preserves())
            assertEquals(damaged, storage.damaged)
            assertEquals(CareState(day = day1, coins = PET_REWARD, petted = true), CareCodec.decode(storage.raw()))
            assertEquals(CareResult.ALREADY_PETTED, engine.pet())
            assertEquals(1, storage.preserves())
        }
    }

    @Test fun `a truncated or incomplete record is kept aside instead of being reset silently`() {
        val full = CareCodec.encode(
            CareState(
                day = day1,
                coins = 18,
                petted = true,
                bought = true,
                stock = mapOf(Drink.ORANGE to 2),
                todayDrink = Drink.BOBA,
            ),
        )
        val damaged = listOf(
            "", // a zero-byte file is a cut-off record, not a fresh install
            " \n", // blank text still exists and is unreadable
            full.substring(0, full.length - 4), // cut off inside the final end marker
            full.removeSuffix("end\n"), // all fields, but no end marker
            full.substring(0, full.length / 2), // cut off in the middle of the fields
            "mera-care/1\ncoins=10\nend\n", // no day
            "mera-care/1\nday=2026-11-02\nend\n", // no coins
            "mera-care/1\nday=not-a-day\ncoins=10\nend\n",
            "mera-care/1\nday=2026-11-02\ncoins=-3\nend\n",
            "mera-care/1\nday=2026-11-02\ncoins=ten\nend\n",
        ).distinct()
        for (bad in damaged) {
            assertNull("bad record should not decode: $bad", CareCodec.decode(bad))
            val storage = MemoryStorage(bad)
            val engine = engine(storage)
            runBlocking {
                // Merely looking at a damaged record does not overwrite it.
                assertEquals("load must not replace: $bad", CareState(day = day1), engine.load())
                assertEquals("load must not write: $bad", bad, storage.raw())
                assertEquals("no backup before the first save: $bad", 0, storage.preserves())

                assertEquals("pet succeeds once the original is kept: $bad", CareResult.PETTED, engine.pet())
                assertEquals("original text must be preserved: $bad", bad, storage.damaged)
                assertEquals("one backup: $bad", 1, storage.preserves())
                assertEquals("a fresh complete record now replaces it: $bad", engine.state.value, CareCodec.decode(storage.raw()))
            }
        }
    }

    @Test fun `a damaged save is not replaced when keeping a copy fails and the retry succeeds`() {
        val damaged = "mera-care/unknown\nday=2026-12-19\ncoins=999\n"
        val storage = MemoryStorage(damaged).apply { failPreserve = true }
        val engine = engine(storage)
        runBlocking {
            assertEquals(CareResult.ERROR, engine.pet())
            assertEquals(damaged, storage.raw())
            assertNull(storage.damaged)
            assertEquals(1, storage.preserves())
            assertEquals(0, storage.writes())
            assertEquals(CareState(day = day1), engine.state.value)

            storage.failPreserve = false
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(damaged, storage.damaged)
            assertEquals(CareState(day = day1, coins = PET_REWARD, petted = true), CareCodec.decode(storage.raw()))
            assertEquals(2, storage.preserves())
        }
    }

    @Test fun `a successful backup followed by a failed write keeps the original and can be retried`() {
        val damaged = "garbage that is not a care record"
        val storage = MemoryStorage(damaged).apply { failWrites = true }
        val engine = engine(storage)
        runBlocking {
            assertEquals(CareResult.ERROR, engine.pet())
            assertEquals(damaged, storage.raw())
            assertEquals(damaged, storage.damaged)
            assertEquals(CareState(day = day1), engine.state.value)
            assertEquals(1, storage.preserves())

            storage.failWrites = false
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(damaged, storage.damaged)
            assertEquals(1, storage.preserves()) // the copy already exists; it is not duplicated
            assertEquals(CareState(day = day1, coins = PET_REWARD, petted = true), CareCodec.decode(storage.raw()))
        }
    }

    @Test fun `a failed write keeps the committed state and a later pet still pays once`() {
        val storage = MemoryStorage().apply { failWrites = true }
        val engine = engine(storage)
        runBlocking {
            assertEquals(CareResult.ERROR, engine.pet())
            assertEquals(CareState(day = day1), engine.state.value)
            assertNull(storage.raw())
            assertEquals(1, storage.writes())

            storage.failWrites = false
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(CareState(day = day1, coins = PET_REWARD, petted = true), engine.state.value)
            assertEquals(engine.state.value, CareCodec.decode(storage.raw()))
        }
    }

    @Test fun `a failed roll-over save still rolls the day in memory without skipping the new day's pet`() {
        val old = CareState(
            day = day1.minusDays(1),
            coins = 5,
            petted = true,
            bought = true,
            stock = mapOf(Drink.ORANGE to 1),
            todayDrink = Drink.ORANGE,
        )
        val storage = storageOf(old).apply { failWrites = true }
        var today = day1
        val engine = engine(storage, { today })
        runBlocking {
            assertEquals(CareResult.ERROR, engine.pet())
            assertEquals(
                CareState(day = day1, coins = 5, petted = false, bought = false, stock = mapOf(Drink.ORANGE to 1)),
                engine.state.value,
            )
            assertEquals(old, CareCodec.decode(storage.raw())) // the file still holds yesterday until a save succeeds

            storage.failWrites = false
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(
                CareState(day = day1, coins = 15, petted = true, bought = false, stock = mapOf(Drink.ORANGE to 1)),
                engine.state.value,
            )
            assertEquals(engine.state.value, CareCodec.decode(storage.raw()))
        }
    }

    @Test fun `a failed write whose storage still changed in memory is not read back as coins`() {
        val storage = MemoryStorage().apply {
            failWrites = true
            changeMemoryOnFailedWrite = true
        }
        val engine = engine(storage)
        runBlocking {
            assertEquals(CareResult.ERROR, engine.pet())
            assertEquals(CareState(day = day1), engine.state.value)
            // The storage's in-memory text now claims ten coins, as a failed commit can leave
            // its backing memory changed; the engine must not read that back and pay twice.
            assertEquals(10, CareCodec.decode(storage.raw())!!.coins)

            storage.failWrites = false
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(CareState(day = day1, coins = PET_REWARD, petted = true), engine.state.value)
            assertEquals(1, storage.reads())
        }
    }

    @Test fun `cancelling a caller during its blocking successful save still publishes the commit`() {
        val writeStarted = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val storage = MemoryStorage().apply {
            beforeWrite = {
                writeStarted.countDown()
                releaseWrite.await(5, TimeUnit.SECONDS)
            }
        }
        val engine = CareEngine(storage, { day1 }, Dispatchers.IO)
        runBlocking {
            // A real screen has already loaded the snapshot before it launches a transaction.
            assertEquals(CareState(day = day1), engine.load())

            val outcome = AtomicReference<Result<CareResult>>()
            val job = launch(Dispatchers.Default) { outcome.set(runCatching { engine.pet() }) }
            assertTrue(writeStarted.await(5, TimeUnit.SECONDS))
            job.cancel()
            releaseWrite.countDown()
            job.join()

            // The write reached the disk; the memory snapshot and the next decision must agree
            // with it even though the caller's coroutine was cancelled while the write blocked.
            val committed = CareState(day = day1, coins = PET_REWARD, petted = true)
            assertEquals(committed, engine.state.value)
            assertEquals(committed, CareCodec.decode(storage.raw()))
            // A fresh engine reads the cancelled caller's already committed payment back.
            assertEquals(committed, CareEngine(storage, { day1 }, Dispatchers.Unconfined).load())
            val result = outcome.get()
            result.exceptionOrNull()?.let { assertTrue(it is CancellationException) }
            if (result.isSuccess) assertEquals(CareResult.PETTED, result.getOrNull())
            assertEquals(1, storage.writes())

            assertNotEquals(CareResult.PETTED, engine.pet())
            assertEquals(committed, engine.state.value)
            assertEquals(PET_REWARD, engine.state.value!!.coins)
            assertEquals(committed, CareCodec.decode(storage.raw()))
        }
    }

    @Test fun `a failed read is reported as an error and the next attempt recovers`() {
        val storage = MemoryStorage().apply { failReads = true }
        val engine = engine(storage)
        runBlocking {
            assertEquals(CareResult.ERROR, engine.pet())
            assertNull(engine.state.value)
            assertTrue(runCatching { engine.refresh() }.isFailure)
            assertEquals(0, storage.writes())

            storage.failReads = false
            assertEquals(CareResult.PETTED, engine.pet())
            assertEquals(CareState(day = day1, coins = PET_REWARD, petted = true), engine.state.value)
            assertEquals(engine.state.value, CareCodec.decode(storage.raw()))
        }
    }

    @Test fun `negative coins and zero inventory entries from outside are handled without surprises`() {
        val storage = storageOf(
            CareState(
                day = day1,
                coins = 0,
                stock = mapOf(Drink.BOBA to 0, Drink.MATCHA to 2),
            ),
        )
        val engine = engine(storage)
        runBlocking {
            val loaded = engine.load()
            assertEquals(emptyMap<Drink, Int>(), loaded.stock - Drink.MATCHA)
            assertEquals(2, loaded.stock[Drink.MATCHA])
            assertEquals(CareResult.EMPTY, engine.serve(Drink.BOBA))
            assertEquals(CareResult.SERVED, engine.serve(Drink.MATCHA))
            assertEquals(mapOf(Drink.MATCHA to 1), engine.state.value!!.stock)
        }
    }

    @Test fun `coins and stock clamp instead of overflowing`() {
        val coinsStorage = storageOf(CareState(day = day1, coins = Int.MAX_VALUE - 5))
        val coinsEngine = engine(coinsStorage)
        runBlocking {
            assertEquals(CareResult.PETTED, coinsEngine.pet())
            assertEquals(Int.MAX_VALUE, coinsEngine.state.value!!.coins)
        }

        val stockStorage = storageOf(
            CareState(
                day = day1,
                coins = 100,
                stock = mapOf(Drink.ORANGE to Int.MAX_VALUE - 1, Drink.MATCHA to Int.MAX_VALUE),
            ),
        )
        val stockEngine = engine(stockStorage)
        runBlocking {
            assertEquals(CareResult.BOUGHT, stockEngine.buy(Drink.ORANGE))
            assertEquals(Int.MAX_VALUE, stockEngine.state.value!!.stock[Drink.ORANGE])
            assertEquals(94, stockEngine.state.value!!.coins)
            assertEquals(CareResult.SERVED, stockEngine.serve(Drink.MATCHA))
            assertEquals(Int.MAX_VALUE - 1, stockEngine.state.value!!.stock[Drink.MATCHA])
        }
    }

    @Test fun `storage runs on the injected dispatcher and never on the calling thread`() {
        val workers: MutableSet<Thread> =
            Collections.synchronizedSet(Collections.newSetFromMap(IdentityHashMap<Thread, Boolean>()))
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "care-storage-io").also { workers.add(it) }
        }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val storage = MemoryStorage()
            val engine = CareEngine(storage, { day1 }, dispatcher)
            val caller = Thread.currentThread()
            runBlocking {
                assertEquals(CareResult.PETTED, engine.pet())
                assertEquals(CareState(day = day1, coins = PET_REWARD, petted = true), engine.state.value)
            }
            val worker = workers.single()
            assertNotEquals(caller, worker)
            assertEquals(setOf(worker), storage.threads)
            assertFalse(storage.threads.contains(caller))
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    // --- concurrent taps -----------------------------------------------------------------------

    @Test fun `concurrent pets on a cold engine pay exactly once and read the save once`() {
        val storage = MemoryStorage().apply {
            readDelayMs = 5
            writeDelayMs = 5
        }
        val engine = CareEngine(storage, { day1 })
        val results = runBlocking {
            (1..48).map { async(Dispatchers.Default) { engine.pet() } }.awaitAll()
        }
        assertEquals(1, results.count { it == CareResult.PETTED })
        assertEquals(47, results.count { it == CareResult.ALREADY_PETTED })
        val state = engine.state.value!!
        assertEquals(CareState(day = day1, coins = PET_REWARD, petted = true), state)
        assertEquals(1, storage.reads())
        assertEquals(state, CareCodec.decode(storage.raw()))
    }

    @Test fun `concurrent pets purchases and drinks each take effect once and agree with the save`() {
        val storage = storageOf(
            CareState(day = day1, coins = 100, stock = mapOf(Drink.MATCHA to 3, Drink.BOBA to 3)),
        )
        val engine = CareEngine(storage, { day1 })
        val drinks = listOf(Drink.MATCHA, Drink.BOBA)
        runBlocking {
            val pets = (1..24).map { async(Dispatchers.Default) { engine.pet() } }
            val buys = (1..24).map { index ->
                val drink = drinks[index % drinks.size]
                async(Dispatchers.Default) { drink to engine.buy(drink) }
            }
            val serves = (1..24).map { index ->
                val drink = drinks[index % drinks.size]
                async(Dispatchers.Default) { drink to engine.serve(drink) }
            }
            val petResults = pets.awaitAll()
            val buyResults = buys.awaitAll()
            val serveResults = serves.awaitAll()

            assertEquals(1, petResults.count { it == CareResult.PETTED })
            assertEquals(23, petResults.count { it == CareResult.ALREADY_PETTED })

            assertEquals(1, buyResults.count { it.second == CareResult.BOUGHT })
            assertEquals(23, buyResults.count { it.second == CareResult.SOLD_OUT })
            val bought = buyResults.first { it.second == CareResult.BOUGHT }.first

            assertEquals(1, serveResults.count { it.second == CareResult.SERVED })
            assertEquals(23, serveResults.count { it.second == CareResult.ALREADY_SERVED })
            val served = serveResults.first { it.second == CareResult.SERVED }.first

            val state = engine.state.value!!
            assertEquals(100 + PET_REWARD - bought.price, state.coins)
            assertTrue(state.petted)
            assertTrue(state.bought)
            assertEquals(served, state.todayDrink)
            assertEquals(CareMood.HAPPY, state.mood)

            val expectedStock = linkedMapOf(Drink.MATCHA to 3, Drink.BOBA to 3)
            expectedStock[bought] = expectedStock.getValue(bought) + 1
            val left = expectedStock.getValue(served) - 1
            if (left == 0) expectedStock.remove(served) else expectedStock[served] = left
            assertEquals(expectedStock, state.stock)
            assertEquals(state, CareCodec.decode(storage.raw()))
        }
    }

    // --- random multi-day model check ----------------------------------------------------------

    private class Reference(
        var day: LocalDate,
        var coins: Int = 0,
        var petted: Boolean = false,
        var bought: Boolean = false,
        val stock: MutableMap<Drink, Int> = linkedMapOf(),
        var todayDrink: Drink? = null,
    ) {
        fun state(): CareState =
            CareState(day = day, coins = coins, petted = petted, bought = bought, stock = stock.toMap(), todayDrink = todayDrink)

        fun roll(now: LocalDate) {
            if (day != now) {
                day = now
                petted = false
                bought = false
                todayDrink = null
            }
        }

        fun pet(now: LocalDate): CareResult {
            roll(now)
            if (petted) return CareResult.ALREADY_PETTED
            petted = true
            coins += PET_REWARD
            return CareResult.PETTED
        }

        fun buy(now: LocalDate, drink: Drink): CareResult {
            roll(now)
            if (bought) return CareResult.SOLD_OUT
            if (coins < drink.price) return CareResult.TOO_POOR
            coins -= drink.price
            bought = true
            stock[drink] = (stock[drink] ?: 0) + 1
            return CareResult.BOUGHT
        }

        fun serve(now: LocalDate, drink: Drink): CareResult {
            roll(now)
            if (todayDrink != null) return CareResult.ALREADY_SERVED
            val held = stock[drink] ?: 0
            if (held <= 0) return CareResult.EMPTY
            if (held == 1) stock.remove(drink) else stock[drink] = held - 1
            todayDrink = drink
            return CareResult.SERVED
        }
    }

    @Test fun `random commands across many days match an independent reference model`() {
        runBlocking {
            for (seed in 1..16) {
                val random = Random(seed.toLong() * 7919)
                var now = LocalDate.of(2026, 11, 28).plusDays(random.nextInt(5).toLong())
                val initial = CareState(
                    day = now,
                    coins = random.nextInt(0, 31),
                    petted = random.nextBoolean(),
                    bought = random.nextBoolean(),
                    stock = buildMap {
                        for (drink in Drink.entries) {
                            val count = random.nextInt(0, 4)
                            if (count > 0) put(drink, count)
                        }
                    },
                    todayDrink = if (random.nextInt(5) == 0) {
                        Drink.entries[random.nextInt(Drink.entries.size)]
                    } else {
                        null
                    },
                )
                val storage = MemoryStorage(CareCodec.encode(initial))
                var engine = CareEngine(storage, today = { now }, io = Dispatchers.Unconfined)
                val reference = Reference(
                    day = initial.day,
                    coins = initial.coins,
                    petted = initial.petted,
                    bought = initial.bought,
                    stock = initial.stock.toMutableMap(),
                    todayDrink = initial.todayDrink,
                )

                for (step in 0 until 400) {
                    val pick = random.nextInt(100)
                    val label = "seed $seed step $step"
                    when {
                        pick < 5 -> {
                            now = now.plusDays(1L + random.nextInt(2)) // jump one or two local days
                        }

                        pick < 11 -> {
                            // Simulate the process being killed and started again on the same file.
                            engine = CareEngine(storage, today = { now }, io = Dispatchers.Unconfined)
                            val loaded = engine.load()
                            reference.roll(now)
                            assertEquals("$label restart", reference.state(), loaded)
                            assertEquals("$label restart state", reference.state(), engine.state.value)
                            assertEquals("$label restart stored", reference.state(), CareCodec.decode(storage.raw()))
                        }

                        pick < 17 -> {
                            val refreshed = engine.refresh()
                            reference.roll(now)
                            assertEquals("$label refresh", reference.state(), refreshed)
                            assertEquals("$label refresh stored", reference.state(), CareCodec.decode(storage.raw()))
                        }

                        else -> {
                            val drink = Drink.entries[random.nextInt(Drink.entries.size)]
                            val expected: CareResult
                            val actual: CareResult
                            when {
                                pick < 37 -> {
                                    expected = reference.pet(now)
                                    actual = engine.pet()
                                }

                                pick < 73 -> {
                                    expected = reference.buy(now, drink)
                                    actual = engine.buy(drink)
                                }

                                else -> {
                                    expected = reference.serve(now, drink)
                                    actual = engine.serve(drink)
                                }
                            }
                            assertEquals("$label result", expected, actual)
                            assertEquals("$label state", reference.state(), engine.state.value)
                            assertEquals("$label stored", reference.state(), CareCodec.decode(storage.raw()))
                        }
                    }
                }
            }
        }
    }

    // --- text format and the catalogue ---------------------------------------------------------

    private val rich = CareState(
        day = LocalDate.of(2026, 12, 19),
        coins = 18,
        petted = true,
        bought = true,
        stock = linkedMapOf(Drink.MATCHA to 2, Drink.ORANGE to 1, Drink.BERRY to 0),
        todayDrink = Drink.BOBA,
    )

    @Test fun `the stored text is versioned with stable names and round-trips`() {
        assertEquals(
            "mera-care/1\n" +
                "day=2026-12-19\n" +
                "coins=18\n" +
                "petted=true\n" +
                "bought=true\n" +
                "today=boba\n" +
                "stock=orange:1,matcha:2\n" +
                "end\n",
            CareCodec.encode(rich),
        )
        val states = listOf(
            CareState(day = day1),
            CareState(day = day1, coins = 10, petted = true),
            CareState(day = day1, coins = 4, bought = true, stock = mapOf(Drink.ORANGE to 1)),
            CareState(
                day = LocalDate.of(2024, 2, 29),
                coins = Int.MAX_VALUE,
                petted = true,
                bought = true,
                stock = mapOf(Drink.ORANGE to 1, Drink.BOBA to 2, Drink.BERRY to 3, Drink.MATCHA to 4),
                todayDrink = Drink.MATCHA,
            ),
            rich.copy(stock = mapOf(Drink.ORANGE to 1, Drink.MATCHA to 2)),
        )
        for (state in states) {
            val text = CareCodec.encode(state)
            val decoded = CareCodec.decode(text)
            assertEquals(state, decoded)
            assertEquals(text, CareCodec.encode(decoded!!))
            assertFalse(text.contains('\r'))
            assertTrue(text.startsWith("mera-care/1\n"))
            assertTrue(text.endsWith("end\n"))
        }
    }

    @Test fun `a record cut off at any point before its end marker is never read as a smaller save`() {
        val text = CareCodec.encode(
            CareState(
                day = day1,
                coins = 18,
                petted = true,
                bought = true,
                stock = mapOf(Drink.ORANGE to 2, Drink.MATCHA to 1),
                todayDrink = Drink.BOBA,
            ),
        )
        for (cut in 0..text.length - 4) { // the last four characters are "end\n"
            assertNull("a prefix of $cut characters must not decode", CareCodec.decode(text.substring(0, cut)))
        }
        assertEquals(CareState(day = day1), CareCodec.decode("mera-care/1\nday=2026-12-19\ncoins=0\nend\n"))
        assertNull(CareCodec.decode(text + "trailing\n"))
        assertNull(CareCodec.decode("mera-care/2\nday=2026-12-19\ncoins=99\nend\n"))
    }

    @Test fun `decoding tolerates unknown lines from newer builds and rejects damaged known fields`() {
        val raw = "mera-care/1\r\n" +
            "\r\n" +
            " day=2026-12-19 \r\n" +
            "coins=7\n" +
            "petted=1\n" +
            "bought=0\n" +
            "today=pear\n" +
            "stock=orange:2,unknown:5,boba:-1,matcha:0,berry:x,matcha:3\n" +
            "future=thing\n" +
            "malformed line\n" +
            "end\n"
        assertEquals(
            CareState(
                day = LocalDate.of(2026, 12, 19),
                coins = 7,
                petted = true,
                bought = false,
                stock = mapOf(Drink.ORANGE to 2, Drink.MATCHA to 3),
                todayDrink = null,
            ),
            CareCodec.decode(raw),
        )

        val repeated = "mera-care/1\nday=2026-12-19\ncoins=1\ncoins=7\nday=2026-12-20\nstock=orange:1\nstock=boba:2\nend\n"
        val decoded = CareCodec.decode(repeated)!!
        assertEquals(LocalDate.of(2026, 12, 20), decoded.day)
        assertEquals(7, decoded.coins)
        assertEquals(mapOf(Drink.BOBA to 2), decoded.stock)

        // A known field that is damaged is corruption, even when other lines are intact; the
        // record must be backed up rather than quietly reinterpreted.
        assertNull(CareCodec.decode("mera-care/1\nday=2026-12-19\nday=garbage\ncoins=1\nend\n"))
        assertNull(CareCodec.decode("mera-care/1\nday=2026-12-19\ncoins=1\ncoins=ten\nend\n"))
        assertNull(CareCodec.decode("mera-care/1\nday=2026-12-19\ncoins=1\npetted=yes\nend\n"))
        assertNull(CareCodec.decode("mera-care/1\nday=2026-12-19\ncoins=1\nbought=maybe\nend\n"))
    }

    @Test fun `prices storage names reward and result names are the agreed contract`() {
        assertEquals(
            listOf("ORANGE", "BOBA", "BERRY", "MATCHA"),
            Drink.entries.map { it.name },
        )
        assertEquals(listOf(6, 8, 8, 10), Drink.entries.map { it.price })
        assertEquals(listOf("orange", "boba", "berry", "matcha"), Drink.entries.map { it.storageId })
        for (drink in Drink.entries) assertEquals(drink, Drink.fromStorageId(drink.storageId))
        assertNull(Drink.fromStorageId("pear"))
        assertNull(Drink.fromStorageId("BOBA"))
        assertEquals(10, PET_REWARD)
        assertEquals(
            listOf(
                "PETTED", "BOUGHT", "SERVED", "ALREADY_PETTED", "SOLD_OUT",
                "TOO_POOR", "EMPTY", "ALREADY_SERVED", "ERROR",
            ),
            CareResult.entries.map { it.name },
        )
        assertEquals(CareMood.NORMAL, CareState(day = day1).mood)
        assertEquals(CareMood.HAPPY, CareState(day = day1, todayDrink = Drink.ORANGE).mood)
    }
}

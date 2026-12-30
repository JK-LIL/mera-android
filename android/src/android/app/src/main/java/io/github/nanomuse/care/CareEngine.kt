package io.github.nanomuse.care

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Coins paid for the first real head pet of a local calendar day. The one definition. */
const val PET_REWARD: Int = 10

/**
 * A drink in Mera's shop.
 *
 * [storageId] is the stable name written to disk: it never follows enum ordinals, so entries may
 * be reordered or added later without changing what an existing save means.
 */
enum class Drink(val price: Int) {
    ORANGE(6),
    BOBA(8),
    BERRY(8),
    MATCHA(10);

    internal val storageId: String
        get() = when (this) {
            ORANGE -> "orange"
            BOBA -> "boba"
            BERRY -> "berry"
            MATCHA -> "matcha"
        }

    internal companion object {
        fun fromStorageId(id: String): Drink? = entries.firstOrNull { it.storageId == id }
    }
}

enum class CareMood { NORMAL, HAPPY }

/**
 * Mera's care state for one local calendar day.
 *
 * Coins and [stock] carry across days. [lastRewardDay] guards the daily pet reward even if the
 * clock goes back. [mood] follows [todayDrink], the current cup for this day.
 */
data class CareState(
    val day: LocalDate = LocalDate.now(),
    val coins: Int = 0,
    val petted: Boolean = false,
    val stock: Map<Drink, Int> = emptyMap(),
    val todayDrink: Drink? = null,
    internal val lastRewardDay: LocalDate? = if (petted) day else null,
) {
    val mood: CareMood get() = if (todayDrink == null) CareMood.NORMAL else CareMood.HAPPY
}

enum class CareResult { PETTED, BOUGHT, SERVED, ALREADY_PETTED, TOO_POOR, EMPTY, STOCK_FULL, QUOTE_CHANGED, ERROR }

/** An offer for one drink: zero uses the backpack, a positive price buys a fresh cup. */
internal class CareDrinkQuote(
    val day: LocalDate,
    val drink: Drink,
    val price: Int,
    val blocked: CareResult?,
    val balance: Int?,
) {
    // Checked and consumed inside the engine mutex. Replaying the same approval never charges again.
    internal var used: Boolean = false
}

/**
 * The one place the persisted text lives. [read] returns null when nothing has been saved yet and
 * may throw when the storage cannot be read; [write] returns true only after the text is durably
 * committed and must never leave a half-written record behind. [preserveUnreadable] keeps text
 * that could not be decoded before [write] is allowed to replace it, so a damaged save is never
 * silently overwritten. All three are called off the UI thread, one at a time.
 */
internal interface CareStorage {
    fun read(): String?

    fun write(text: String): Boolean

    fun preserveUnreadable(text: String): Boolean
}

/** How close to midnight the calendar check wakes, and the longest it sleeps between checks. */
internal const val CARE_CALENDAR_GRACE_MS: Long = 50L
internal const val CARE_CALENDAR_CHECK_MAX_MS: Long = 60_000L

/**
 * How long the app-level calendar check should sleep from [nowMillis]: until just after the next
 * local midnight in [zone], and at most a minute so a changed clock or time zone is noticed even
 * without a system broadcast.
 */
internal fun careCalendarCheckDelayMillis(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
    val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return (nextMidnight - nowMillis + CARE_CALENDAR_GRACE_MS)
        .coerceAtLeast(CARE_CALENDAR_GRACE_MS)
        .coerceAtMost(CARE_CALENDAR_CHECK_MAX_MS)
}

/**
 * A changed local date clears the current cup and mood, but preserves coins, inventory and the
 * reward high-water mark. Moving the clock backward does not make another reward available.
 */
internal fun rollCareState(state: CareState, today: LocalDate): CareState =
    if (state.day == today) {
        state
    } else {
        state.copy(day = today, petted = state.lastRewardDay?.let { today <= it } == true, todayDrink = null)
    }

/**
 * The on-disk format of one [CareState]: a versioned, line-oriented UTF-8 text whose keys and
 * drink names are stable. The final `end` line is written only after every field, so a cut-off
 * record is never mistaken for a complete one. A record needs that marker plus a valid day and a
 * non-negative coin balance; otherwise it is unreadable and is kept aside before anything
 * overwrites it. Unknown keys and drink names from a newer build are ignored.
 */
internal object CareCodec {
    private const val HEADER = "mera-care/1"
    private const val END = "end"

    fun encode(state: CareState): String = buildString {
        append(HEADER).append('\n')
        append("day=").append(state.day).append('\n')
        append("coins=").append(state.coins.coerceAtLeast(0)).append('\n')
        if (state.petted) append("petted=true\n")
        state.lastRewardDay?.takeIf { it != state.day || !state.petted }
            ?.let { append("lastRewardDay=").append(it).append('\n') }
        state.todayDrink?.let { append("today=").append(it.storageId).append('\n') }
        val held = Drink.entries.mapNotNull { drink ->
            state.stock[drink]?.takeIf { it > 0 }?.let { drink to it }
        }
        if (held.isNotEmpty()) {
            append("stock=")
            append(held.joinToString(",") { (drink, count) -> drink.storageId + ":" + count })
            append('\n')
        }
        append(END).append('\n')
    }

    /** null when [raw] is absent, is not this format, or is not a complete record. */
    fun decode(raw: String?): CareState? {
        if (raw.isNullOrBlank()) return null
        val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size < 2 || lines.first() != HEADER || lines.last() != END) return null
        var day: LocalDate? = null
        var coins: Int? = null
        var petted = false
        var lastRewardDay: LocalDate? = null
        var today: Drink? = null
        var stock: Map<Drink, Int> = emptyMap()
        for (line in lines.subList(1, lines.size - 1)) {
            val equals = line.indexOf('=')
            if (equals <= 0) continue
            val key = line.substring(0, equals).trim()
            val value = line.substring(equals + 1).trim()
            when (key) {
                "day" -> day = runCatching { LocalDate.parse(value) }.getOrNull() ?: return null
                "coins" -> coins = value.toIntOrNull()?.takeIf { it >= 0 } ?: return null
                "petted" -> petted = parseBoolean(value) ?: return null
                "lastRewardDay" -> lastRewardDay = runCatching { LocalDate.parse(value) }.getOrNull() ?: return null
                "today" -> Drink.fromStorageId(value)?.let { today = it }
                "stock" -> stock = parseStock(value)
                // Obsolete bought flag is ignored; old balances and inventory still decode.
            }
        }
        val storedDay = day ?: return null
        val rewardedOn = lastRewardDay ?: storedDay.takeIf { petted }
        return CareState(
            day = storedDay,
            coins = coins ?: return null,
            petted = rewardedOn?.let { storedDay <= it } == true,
            stock = stock,
            todayDrink = today,
            lastRewardDay = rewardedOn,
        )
    }

    private fun parseBoolean(value: String): Boolean? = when (value.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }

    private fun parseStock(value: String): Map<Drink, Int> {
        val out = LinkedHashMap<Drink, Int>()
        for (pair in value.split(',')) {
            val separator = pair.indexOf(':')
            if (separator <= 0) continue
            val drink = Drink.fromStorageId(pair.substring(0, separator).trim()) ?: continue
            val count = pair.substring(separator + 1).trim().toIntOrNull() ?: continue
            if (count <= 0) {
                out.remove(drink)
            } else {
                out[drink] = count
            }
        }
        return out
    }
}

/**
 * The single source of truth for Mera's care state.
 *
 * One [Mutex] serializes loading, day roll-over and every transaction, so concurrent taps are
 * decided one after another and each result describes the state it actually committed. A
 * successful change is written to [storage] before the [state] flow is updated. Storage work runs
 * on [io], never on the caller's thread. Once a transaction's decision is made, the save and the
 * flow update run together in a non-cancellable section: a caller that is cancelled while a
 * blocking write is in flight cannot abandon a save that reached the disk without publishing it,
 * so the next tap never decides from stale memory. When a save fails, the flow keeps the last
 * committed state and the caller gets [CareResult.ERROR]. The flow is the only snapshot the UI
 * reads.
 */
internal class CareEngine(
    private val storage: CareStorage,
    private val today: () -> LocalDate = { LocalDate.now() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow<CareState?>(null)
    private val _state: StateFlow<CareState?> = mutableState.asStateFlow()

    /** Text that was on disk but could not be decoded; preserved before this engine overwrites it. */
    private var unreadable: String? = null
    private var unreadablePreserved = false
    private var interactionLedger: InteractionCareLedger? = InteractionCareLedger()
    private var unreadableLedgerLine: String? = null

    /** The committed state, or null until the first successful load. */
    val state: StateFlow<CareState?> get() = _state

    /** The engine's idea of today, so a screen derives the same day roll-over as its transaction. */
    fun calendarDay(): LocalDate = today()

    /** Loads the saved state once, rolling it to the local day. Safe to call from any thread. */
    suspend fun load(): CareState = mutex.withLock { rollLocked(loadLocked()) }

    /** Applies a day change (midnight, manual clock or time zone) if one happened. */
    suspend fun refresh(): CareState = mutex.withLock { rollLocked(loadLocked()) }

    /** An unreadable record is not a zero balance. */
    suspend fun snapshot(): CareState? = mutex.withLock {
        val current = loadLocked()
        if (unreadable != null) null else rollLocked(current)
    }

    suspend fun pet(): CareResult = mutate { current ->
        if (current.petted) {
            CareResult.ALREADY_PETTED to null
        } else {
            CareResult.PETTED to current.copy(
                petted = true, coins = addCoins(current.coins, PET_REWARD), lastRewardDay = current.day,
            )
        }
    }

    suspend fun buy(drink: Drink): CareResult = mutate { current ->
        when {
            current.coins < drink.price -> CareResult.TOO_POOR to null
            current.stock[drink] == Int.MAX_VALUE -> CareResult.STOCK_FULL to null
            else -> CareResult.BOUGHT to current.copy(
                coins = current.coins - drink.price,
                stock = current.stock.withDrink(drink, 1),
            )
        }
    }

    suspend fun buyAndServe(drink: Drink): CareResult = mutate { buyAndServe(it, drink) }

    suspend fun serve(drink: Drink): CareResult = mutate { serveFromStock(it, drink) }

    suspend fun quoteDrink(drink: Drink): CareDrinkQuote {
        val current = snapshot() ?: return unavailableDrinkQuote(drink, today())
        val price = if (current.stock.hasDrink(drink)) 0 else drink.price
        val blocked = if (current.coins < price) CareResult.TOO_POOR else null
        return CareDrinkQuote(current.day, drink, price, blocked, current.coins)
    }

    suspend fun approvedDrink(quote: CareDrinkQuote): CareResult = mutate { current ->
        when {
            unreadable != null -> CareResult.ERROR to null
            quote.blocked != null -> quote.blocked to null
            quote.used || quote.day != current.day -> CareResult.QUOTE_CHANGED to null
            else -> {
                quote.used = true
                val drink = quote.drink
                when (quote.price) {
                    0 -> if (current.stock.hasDrink(drink)) serveFromStock(current, drink)
                        else CareResult.QUOTE_CHANGED to null
                    drink.price -> buyAndServe(current, drink)
                    else -> CareResult.QUOTE_CHANGED to null
                }
            }
        }
    }

    suspend fun applyInteraction(id: String, command: InteractionCareCommand): InteractionCareReceipt? =
        mutex.withLock {
            val current = loadLocked()
            val ledger = interactionLedger ?: return@withLock null
            if (unreadable != null) return@withLock null
            ledger.receipts[id]?.let { return@withLock it }
            val rolled = rollLocked(current)
            currentCoroutineContext().ensureActive()
            val mayReward = command is InteractionCareCommand.CompleteGame && command.mayEarnReward &&
                ledger.rewardedThrough?.let { rolled.day > it } != false
            val (result, updated) = when (command) {
                is InteractionCareCommand.ServeDrink -> decideInteractionDrink(rolled, command.quote)
                is InteractionCareCommand.CompleteGame -> null to if (mayReward) {
                    rolled.copy(coins = addCoins(rolled.coins, INTERACTION_GAME_REWARD))
                } else rolled
            }
            val next = updated ?: rolled
            val receipt = InteractionCareReceipt(rolled.coins, next.coins, result?.takeUnless { it == CareResult.SERVED })
            val nextLedger = ledger.copy(
                rewardedThrough = if (mayReward) rolled.day else ledger.rewardedThrough,
                receipts = ledger.receipts + (id to receipt),
            )
            withContext(NonCancellable) {
                if (!write(next, nextLedger)) return@withContext null
                interactionLedger = nextLedger
                mutableState.value = next
                receipt
            }
        }

    /** Called only after the chat store has committed the corresponding terminal state. */
    suspend fun acknowledgeInteractions(ids: Set<String>) = mutex.withLock {
        if (ids.isEmpty()) return@withLock
        val current = loadLocked()
        val ledger = interactionLedger ?: return@withLock
        if (unreadable != null || ids.none(ledger.receipts::containsKey)) return@withLock
        val next = ledger.copy(receipts = ledger.receipts - ids)
        withContext(NonCancellable) {
            if (write(current, next)) interactionLedger = next
        }
    }

    private fun decideInteractionDrink(current: CareState, quote: CareDrinkQuote): Pair<CareResult, CareState?> {
        val drink = quote.drink
        val currentPrice = if (current.stock.hasDrink(drink)) 0 else drink.price
        return when {
            quote.day != current.day || quote.price != currentPrice -> CareResult.QUOTE_CHANGED to null
            quote.blocked != null -> quote.blocked to null
            currentPrice == 0 -> serveFromStock(current, drink)
            else -> buyAndServe(current, drink)
        }
    }

    private fun buyAndServe(current: CareState, drink: Drink): Pair<CareResult, CareState?> =
        if (current.coins < drink.price) CareResult.TOO_POOR to null
        else CareResult.SERVED to current.copy(coins = current.coins - drink.price, todayDrink = drink)

    private fun serveFromStock(current: CareState, drink: Drink): Pair<CareResult, CareState?> =
        if (!current.stock.hasDrink(drink)) CareResult.EMPTY to null
        else CareResult.SERVED to current.copy(todayDrink = drink, stock = current.stock.withDrink(drink, -1))

    private suspend fun mutate(decide: (CareState) -> Pair<CareResult, CareState?>): CareResult =
        mutex.withLock {
            val current = try {
                rollLocked(loadLocked())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@withLock CareResult.ERROR
            }
            currentCoroutineContext().ensureActive()
            val (result, next) = decide(current)
            if (next == null) return@withLock result
            commit(result, next)
        }

    /**
     * Writes [next] and publishes it as one non-cancellable step. The decision has already been
     * made from the current [state]; if the caller is cancelled while the blocking storage write
     * is running and that write succeeds, the new state must still be published or the next tap
     * would be decided from a snapshot older than the disk.
     */
    private suspend fun commit(result: CareResult, next: CareState): CareResult =
        withContext(NonCancellable) {
            if (!write(next)) {
                CareResult.ERROR
            } else {
                mutableState.value = next
                result
            }
        }

    private suspend fun loadLocked(): CareState {
        mutableState.value?.let { return it }
        val raw = withContext(io) { storage.read() }
        val decoded = CareCodec.decode(raw)
        interactionLedger = runCatching { InteractionCareLedger.decode(raw) }.getOrNull()
        if (interactionLedger == null) {
            unreadableLedgerLine = raw?.lineSequence()?.firstOrNull { it.startsWith("interactionLedger=") }
        }
        // Absent storage is a fresh install; any existing text that does not decode (even an
        // empty file, as after a cut-off write) is kept before it can be replaced.
        if (decoded == null && raw != null) unreadable = raw
        val restored = decoded ?: CareState(day = today())
        mutableState.value = restored
        return restored
    }

    private suspend fun rollLocked(current: CareState): CareState {
        val rolled = rollCareState(current, today())
        if (rolled == current) return current
        mutableState.value = rolled
        // A failed roll-over write does not stop the day from changing in memory. The next
        // successful save writes the rolled state, and a reload would roll the old record again
        // while keeping its coins and stock, so no daily task or limit can be paid twice.
        write(rolled)
        return rolled
    }

    /**
     * Keeps undecodable text first, then commits the new record. If either step fails no new
     * state is exposed, and a later retry still has the original text to preserve.
     */
    private suspend fun write(next: CareState, ledger: InteractionCareLedger? = interactionLedger): Boolean {
        val damaged = unreadable
        if (damaged != null && !unreadablePreserved) {
            val kept = try {
                withContext(io) { storage.preserveUnreadable(damaged) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!kept) return false
            unreadablePreserved = true
        }
        return try {
            val encoded = when {
                ledger != null && ledger != InteractionCareLedger() -> ledger.encodeInto(next)
                unreadableLedgerLine != null -> CareCodec.encode(next).removeSuffix("end\n") +
                    unreadableLedgerLine + "\nend\n"
                else -> CareCodec.encode(next)
            }
            withContext(io) { storage.write(encoded) }.also { written ->
                if (written) unreadable = null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
}

private fun addCoins(coins: Int, added: Int): Int =
    (coins.toLong() + added).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

internal fun unavailableDrinkQuote(drink: Drink, day: LocalDate): CareDrinkQuote =
    CareDrinkQuote(day, drink, drink.price, CareResult.ERROR, balance = null)

private fun Map<Drink, Int>.hasDrink(drink: Drink): Boolean = (this[drink] ?: 0) > 0

/** A new map with [drink] adjusted by [delta]; a zero balance is removed rather than kept as an entry. */
private fun Map<Drink, Int>.withDrink(drink: Drink, delta: Int): Map<Drink, Int> {
    val count = ((this[drink] ?: 0).toLong() + delta).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    val out = LinkedHashMap(this)
    if (count == 0) out.remove(drink) else out[drink] = count
    return out
}

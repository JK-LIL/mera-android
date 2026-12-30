package io.github.nanomuse.care

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Folder and file names under the app's private files directory. */
internal const val CARE_DIRECTORY = "mera_care"
internal const val CARE_FILE = "care-state.txt"

/**
 * Stores the care record in a private file. A write is staged in a sibling temporary file, synced
 * to disk and then renamed over the old record, so the stored text is always either the old
 * record or the new one, never a partial one. [write] returns false and leaves the old record
 * untouched when any step fails; nothing is read back from the storage after a failed write.
 */
internal class FileCareStorage(private val file: File) : CareStorage {
    private val damagedFile = File(file.parentFile, file.name + ".corrupt")

    override fun read(): String? = if (file.isFile) file.readText(Charsets.UTF_8) else null

    override fun write(text: String): Boolean = replace(file, text)

    override fun preserveUnreadable(text: String): Boolean = replace(damagedFile, text)

    private fun replace(destination: File, text: String): Boolean {
        val directory = destination.parentFile ?: return false
        val staged = File(directory, destination.name + ".tmp")
        return try {
            if (!directory.isDirectory && !directory.mkdirs()) return false
            FileOutputStream(staged).use { output ->
                output.write(text.toByteArray(Charsets.UTF_8))
                output.flush()
                output.fd.sync()
            }
            if (!staged.renameTo(destination)) {
                staged.delete()
                return false
            }
            true
        } catch (_: IOException) {
            staged.delete()
            false
        } catch (_: SecurityException) {
            staged.delete()
            false
        }
    }
}

/**
 * Mera's local care model: one source for coins, the pet task, the backpack and the current cup.
 *
 * Screens collect [state] in composition and call suspend mutations from a coroutine. Successful
 * mutations return only once committed, without UI-thread storage access. The flow is
 * refreshed at the next local midnight, on a system date, clock or time zone change, when a
 * screen comes to the foreground, and before every transaction, so re-entering the app or
 * changing the phone's date never shows yesterday's tasks as today's.
 */
object MeraCare {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var production: CareEngine? = null

    /**
     * The current care state. Collects the engine's single [kotlinx.coroutines.flow.StateFlow];
     * the first load, every save and the midnight refresh run on background coroutines, so the
     * UI and render threads never wait for a disk.
     */
    @Composable
    fun state(): CareState {
        val context = LocalContext.current
        val engine = remember(context) { activeEngine(context) }
        val stored by engine.state.collectAsState()
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner, engine) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_START) {
                    scope.launch { runCatching { engine.refresh() } }
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        // The engine's day, not a second clock read, so a test clock rolls over here too.
        val today = engine.calendarDay()
        return stored?.let { rollCareState(it, today) } ?: CareState(day = today)
    }

    /** Today's first real head pet; pays [PET_REWARD] once and returns [CareResult.PETTED]. */
    suspend fun pet(context: Context): CareResult = perform(context) { it.pet() }

    /** Pays for one drink and puts it into the backpack, leaving the current cup alone. */
    suspend fun buy(context: Context, drink: Drink): CareResult = perform(context) { it.buy(drink) }

    /** Pays for and replaces the current cup in one transaction, without using the backpack. */
    suspend fun buyAndServe(context: Context, drink: Drink): CareResult = perform(context) { it.buyAndServe(drink) }

    /** Uses one drink from the backpack and replaces the current cup at no cost. */
    suspend fun serve(context: Context, drink: Drink): CareResult = perform(context) { it.serve(drink) }

    /** The same committed, date-adjusted care state used by the UI, or null if unavailable. */
    internal suspend fun snapshot(context: Context): CareState? = withEngine(context, null) { it.snapshot() }

    internal suspend fun quoteDrink(context: Context, drink: Drink): CareDrinkQuote =
        withEngine(context, unavailableDrinkQuote(drink, java.time.LocalDate.now())) { it.quoteDrink(drink) }

    /** Only call after the user approves this exact quote. Never substitutes the other source. */
    internal suspend fun approvedDrink(context: Context, quote: CareDrinkQuote): CareResult =
        perform(context) { it.approvedDrink(quote) }

    internal suspend fun applyInteraction(
        context: Context,
        id: String,
        command: InteractionCareCommand,
    ): InteractionCareReceipt? = withEngine(context, null) { it.applyInteraction(id, command) }

    internal suspend fun acknowledgeInteractions(context: Context, ids: Set<String>) =
        withEngine(context, Unit) { it.acknowledgeInteractions(ids) }

    private suspend fun perform(context: Context, action: suspend (CareEngine) -> CareResult): CareResult =
        withEngine(context, CareResult.ERROR, action)

    private suspend fun <T> withEngine(context: Context, fallback: T, action: suspend (CareEngine) -> T): T =
        try {
            action(activeEngine(context))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            fallback
        }

    private fun activeEngine(context: Context): CareEngine {
        production?.let { return it }
        return synchronized(lock) {
            production ?: createEngine(context).also { created ->
                production = created
                val app = context.applicationContext ?: context
                watchCalendar(app, created)
                scope.launch { runCatching { created.load() } }
                scope.launch { tick(created) }
            }
        }
    }

    private fun createEngine(context: Context): CareEngine {
        val app = context.applicationContext ?: context
        val directory = File(app.filesDir, CARE_DIRECTORY)
        return CareEngine(FileCareStorage(File(directory, CARE_FILE)))
    }

    /**
     * System date, clock and time zone changes refresh at once, without waiting for the next
     * calendar check. These are protected system broadcasts, so a non-exported receiver gets them.
     */
    private fun watchCalendar(context: Context, engine: CareEngine) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                scope.launch { runCatching { engine.refresh() } }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
        }
    }

    /** Sleeps until just after the next local midnight and no longer than a minute. */
    private suspend fun tick(engine: CareEngine) {
        while (true) {
            delay(careCalendarCheckDelayMillis(System.currentTimeMillis()))
            runCatching { engine.refresh() }
        }
    }
}

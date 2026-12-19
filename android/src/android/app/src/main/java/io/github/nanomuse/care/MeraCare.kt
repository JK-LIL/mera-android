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
 * Mera's local care model: one source of truth for coins, the day's pet task, the daily drink
 * purchase limit, the inventory and the drink she was served today.
 *
 * A screen reads [state] in composition and calls [pet], [buy] and [serve] from
 * `rememberCoroutineScope().launch`. All three are suspend functions and return only after the
 * transaction's decision is on disk; they never touch the UI thread for storage. The flow is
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

    /** Buys one drink into the inventory; one purchase in total per local calendar day. */
    suspend fun buy(context: Context, drink: Drink): CareResult = perform(context) { it.buy(drink) }

    /** Gives Mera one drink from the inventory; one drink in total per local calendar day. */
    suspend fun serve(context: Context, drink: Drink): CareResult = perform(context) { it.serve(drink) }

    private suspend fun perform(context: Context, action: suspend (CareEngine) -> CareResult): CareResult =
        try {
            action(activeEngine(context))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Storage unavailable before the engine could even be built; the engine itself
            // already reports its own failed reads and writes as ERROR.
            CareResult.ERROR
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

package io.github.nanomuse.care

import android.content.Context
import com.openminis.app.R
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.tools.ToolExecutionResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal object DrinkRequestTool {
    const val NAME = "mera_request_drink"
    private const val DRINK_ID = "drink_id"

    val definition = AgentToolDefinition(
        name = NAME,
        description = "Ask the person for one drink you would like. The app shows a local card with the drink and game-coin price or free inventory option. Only the person's tap authorizes giving you the drink. Use naturally when relevant, never repeatedly or after a decline. Continue the conversation after the result.",
        parameters = mapOf(DRINK_ID to AgentToolParam(
            type = "string",
            description = "One drink from the local care shop, by its exact ID.",
            enumValues = Drink.entries.map { it.storageId },
        )),
        required = listOf(DRINK_ID),
    )

    suspend fun execute(
        context: Context,
        gate: DrinkRequestGate,
        turn: DrinkRequestTurn?,
        args: JSONObject,
    ): ToolExecutionResult {
        val title = context.getString(R.string.nm_drink_request_title)
        fun noAction(message: String) = ToolExecutionResult(
            "$message No drink was served or coins spent. Do not retry in this turn.",
            false,
            toolTitle = title,
        )
        if (turn == null) return noAction("Drink requests are only available in local interactive chat.")
        val lease = gate.checkoutLease() ?: return noAction("The local chat is not open.")
        if (!turn.claim()) return noAction("Only one drink request is allowed per user turn.")
        // Never let tool input supply a price, a consent flag, or any displayed text.
        val drink = (args.opt(DRINK_ID) as? String)?.let(Drink::fromStorageId)
        if (args.length() != 1 || drink == null) return noAction("Invalid drink choice.")
        currentCoroutineContext().ensureActive()
        val quote = MeraCare.quoteDrink(context, drink)
        val outcome = quote.blocked?.toRequestOutcome()
            ?: gate.request(lease, quote) { approved -> MeraCare.approvedDrink(context, approved) }
        return when (outcome) {
            DrinkRequestOutcome.SERVED -> ToolExecutionResult(
                if (quote.price == 0) "Approved: ${drink.storageId} was served from inventory. No coins spent."
                else "Approved: ${drink.storageId} was purchased for ${quote.price} game coins and served.",
                true,
                toolTitle = title,
            )
            DrinkRequestOutcome.DECLINED -> noAction("The person declined. Respect their choice.")
            DrinkRequestOutcome.DISMISSED -> noAction("The request was dismissed without confirmation.")
            DrinkRequestOutcome.EXPIRED -> noAction("The request expired without confirmation.").copy(timedOut = true)
            DrinkRequestOutcome.UNAVAILABLE -> noAction("The local chat cannot show a drink request now.")
            DrinkRequestOutcome.TOO_POOR -> noAction("There are not enough game coins for this drink.")
            DrinkRequestOutcome.QUOTE_CHANGED -> noAction("The quoted option is no longer available.")
            DrinkRequestOutcome.ERROR -> noAction("The app could not save or read the drink transaction.")
        }
    }
}

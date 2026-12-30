package io.github.nanomuse.care

import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam

internal object DrinkRequestTool {
    const val NAME = "mera_request_drink"
    const val DRINK_ID = "drink_id"

    val definition = AgentToolDefinition(
        name = NAME,
        description = "Ask for one drink with a native chat card. Call this by itself after any text. This ends your turn. A card does not mean the person approved it, the drink was served or coins were spent. Never ask repeatedly or after a decline.",
        parameters = mapOf(DRINK_ID to AgentToolParam(
            type = "string",
            description = "One drink from the local care shop, by its exact ID.",
            enumValues = Drink.entries.map { it.storageId },
        )),
        required = listOf(DRINK_ID),
    )
}

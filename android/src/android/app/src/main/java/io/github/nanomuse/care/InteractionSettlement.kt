// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.care

import java.time.LocalDate
import org.json.JSONObject

internal const val INTERACTION_GAME_REWARD = 3

internal sealed interface InteractionCareCommand {
    data class ServeDrink(val quote: CareDrinkQuote) : InteractionCareCommand
    data class CompleteGame(
        val mayEarnReward: Boolean,
        val rally: io.github.nanomuse.interactions.RallyResult? = null,
    ) : InteractionCareCommand {
        val reward: Int get() = when {
            rally == null -> INTERACTION_GAME_REWARD
            rally.player == 7 -> 4 + 2 * rally.level
            else -> 1 + rally.level
        }
    }
}

/** Written in the same record as the resulting wallet, backpack and cup. */
internal data class InteractionCareReceipt(
    val coinsBefore: Int,
    val coinsAfter: Int,
    val failure: CareResult? = null,
)

internal data class InteractionCareLedger(
    val rewardedThrough: LocalDate? = null,
    val receipts: Map<String, InteractionCareReceipt> = emptyMap(),
) {
    fun encodeInto(state: CareState): String {
        val rows = JSONObject()
        for ((id, receipt) in receipts) {
            rows.put(id, JSONObject().put("before", receipt.coinsBefore)
                .put("after", receipt.coinsAfter).put("failure", receipt.failure?.name))
        }
        val metadata = JSONObject().put("rewardedThrough", rewardedThrough?.toString()).put("receipts", rows)
        // Older readers ignore added keys. Keep the existing end marker and all care fields.
        return CareCodec.encode(state).removeSuffix("end\n") + PREFIX + metadata + "\nend\n"
    }

    companion object {
        private const val PREFIX = "interactionLedger="

        fun decode(raw: String?): InteractionCareLedger {
            val line = raw?.lineSequence()?.firstOrNull { it.startsWith(PREFIX) }
                ?: return InteractionCareLedger()
            val metadata = JSONObject(line.removePrefix(PREFIX))
            val day = if (metadata.isNull("rewardedThrough")) null
                else LocalDate.parse(metadata.getString("rewardedThrough"))
            val rows = metadata.getJSONObject("receipts")
            val receipts = rows.keys().asSequence().associateWith { id ->
                val row = rows.getJSONObject(id)
                val failure = if (row.isNull("failure")) null else CareResult.valueOf(row.getString("failure"))
                InteractionCareReceipt(row.getInt("before"), row.getInt("after"), failure)
            }
            return InteractionCareLedger(day, receipts)
        }
    }
}

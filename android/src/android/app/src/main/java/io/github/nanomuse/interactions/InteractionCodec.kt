// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

import io.github.nanomuse.care.CareDrinkQuote
import io.github.nanomuse.care.CareResult
import io.github.nanomuse.care.Drink
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

internal object InteractionCodec {
    fun encode(scope: InteractionScope, entries: List<InteractionEntry>): String =
        JSONObject().put("version", 1).put("account", scope.account).put("session", scope.sessionId)
            .put("cards", JSONArray(entries.map(::encodeEntry))).toString()

    fun decode(scope: InteractionScope, text: String): List<InteractionEntry> {
        val root = JSONObject(text)
        require(root.getInt("version") == 1 && root.getString("account") == scope.account &&
            root.getString("session") == scope.sessionId)
        return root.getJSONArray("cards").objects().map { decodeEntry(scope, it) }
    }

    private fun encodeEntry(entry: InteractionEntry): JSONObject {
        val card = entry.card
        return JSONObject()
            .put("id", card.id)
            .put("message", card.anchor.messageId)
            .put("call", card.anchor.toolCallId)
            .put("round", card.round)
            .put("status", card.status.name)
            .put("game", card.game?.let(::encodeGame))
            .put("quote", card.quote?.let(::encodeQuote))
            .put("settlement", card.settlement?.let(::encodeSettlement))
            .put("failure", card.failure?.name)
            .put("events", JSONArray(card.events.map(::encodeEvent)))
            .put("applyingDrink", entry.applyingDrink)
            .put("completingGame", entry.completingGame?.let(::encodeGameResult))
    }

    private fun decodeEntry(scope: InteractionScope, data: JSONObject): InteractionEntry {
        val id = data.getString("id")
        return InteractionEntry(
            card = InteractionCard(
                id = id,
                anchor = InteractionAnchor(scope, data.getString("message"), data.getString("call")),
                game = data.optJSONObject("game")?.let(::decodeGame),
                quote = data.optJSONObject("quote")?.let(::decodeQuote),
                status = InteractionStatus.valueOf(data.getString("status")),
                round = data.getInt("round"),
                settlement = data.optJSONObject("settlement")?.let(::decodeSettlement),
                events = data.getJSONArray("events").objects().map { event ->
                    InteractionEvent(event.getString("id"), id, scope, event.getInt("round"),
                        event.getString("text"), InteractionDelivery.valueOf(event.getString("status")))
                },
                failure = data.optionalString("failure")?.let(CareResult::valueOf),
            ),
            applyingDrink = data.optBoolean("applyingDrink"),
            completingGame = data.optJSONObject("completingGame")?.let(::decodeGameResult),
        )
    }

    private fun encodeGame(game: InteractionGame): JSONObject =
        JSONObject().put("id", game.id).put("title", game.title).put("description", game.description)
            .put("rules", game.rules).put("revision", game.revision).put("kind", game.kind.name)
            .put("target", game.target).put("labels", game.labels)

    private fun decodeGame(data: JSONObject): InteractionGame = InteractionGame(
        data.getString("id"), data.getString("title"), data.getString("description"), data.getString("rules"),
        data.getString("revision"), InteractionGameKind.valueOf(data.getString("kind")),
        data.optionalInt("target"), data.optString("labels", ""),
    )

    private fun encodeQuote(quote: CareDrinkQuote): JSONObject =
        JSONObject().put("drink", quote.drink.storageId).put("day", quote.day.toString())
            .put("price", quote.price).put("balance", quote.balance).put("blocked", quote.blocked?.name)

    private fun decodeQuote(data: JSONObject): CareDrinkQuote = CareDrinkQuote(
        LocalDate.parse(data.getString("day")),
        checkNotNull(Drink.fromStorageId(data.getString("drink"))),
        data.getInt("price"),
        data.optionalString("blocked")?.let(CareResult::valueOf),
        data.optionalInt("balance"),
    )

    private fun encodeSettlement(settlement: InteractionSettlement): JSONObject =
        JSONObject().put("before", settlement.coinsBefore).put("after", settlement.coinsAfter)
            .put("gameResult", settlement.gameResult?.let(::encodeGameResult))

    private fun decodeSettlement(data: JSONObject): InteractionSettlement =
        InteractionSettlement(data.optionalInt("before"), data.optionalInt("after"),
            data.optJSONObject("gameResult")?.let(::decodeGameResult))

    private fun encodeGameResult(result: InteractionGameResult): JSONObject =
        JSONObject().put("revision", result.revision).put("outcome", result.outcome.name)
            .put("starsLit", result.starsLit).put("focusSeconds", result.focusSeconds)
            .put("score", result.score?.let { JSONArray(it.numbers()) })

    private fun decodeGameResult(data: JSONObject): InteractionGameResult =
        InteractionGameResult(data.getString("revision"), InteractionGameOutcome.valueOf(data.getString("outcome")),
            data.optionalInt("starsLit"), data.optionalInt("focusSeconds"),
            data.optJSONArray("score")?.let { a -> requireNotNull(ActivityScore.parse(List(a.length(), a::getInt))) })

    private fun encodeEvent(event: InteractionEvent): JSONObject =
        JSONObject().put("id", event.id).put("round", event.round)
            .put("text", event.originalText).put("status", event.status.name)

    private fun JSONObject.optionalString(key: String): String? = if (isNull(key)) null else getString(key)
    private fun JSONObject.optionalInt(key: String): Int? = if (isNull(key)) null else getInt(key)
    private fun JSONArray.objects(): List<JSONObject> = List(length(), ::getJSONObject)
}

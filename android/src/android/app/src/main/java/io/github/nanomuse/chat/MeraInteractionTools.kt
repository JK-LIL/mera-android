package io.github.nanomuse.chat

import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.DrinkRequestTool
import io.github.nanomuse.interactions.InteractionAnchor
import io.github.nanomuse.interactions.InteractionCard
import io.github.nanomuse.interactions.InteractionGame
import io.github.nanomuse.interactions.InteractionStore
import org.json.JSONArray
import org.json.JSONObject

internal object MeraInteractionTools {
    const val LIST_GAMES = "mera_list_games"
    const val INVITE_GAME = "mera_invite_game"
    const val CARD_POSTED = "Mera interaction card posted. No consent was given and nothing was started or served."
    const val CARD_UNAVAILABLE = "No interaction card was posted."
    const val CARD_BATCH_SKIPPED = "This tool was skipped because a chat interaction must be requested by itself."
    private const val GAME_ID = "game_id"

    val definitions = listOf(
        AgentToolDefinition(
            name = LIST_GAMES,
            description = "List games currently available in this app, including how to play. Share these facts when discussing which game to play. This never starts a game.",
            parameters = emptyMap(),
        ),
        AgentToolDefinition(
            name = INVITE_GAME,
            description = "Offer one available game with a card. Use the exact ID from mera_list_games. Call this by itself, after any invitation text. This ends your turn. The card does not mean the person accepted or the game started.",
            parameters = mapOf(GAME_ID to AgentToolParam(type = "string", description = "Exact game ID from mera_list_games.")),
            required = listOf(GAME_ID),
        ),
        DrinkRequestTool.definition,
    )

    fun isCardTool(name: String): Boolean = name == INVITE_GAME || name == DrinkRequestTool.NAME

    fun endsCardTurn(name: String, result: String): Boolean =
        isCardTool(name) && (result == CARD_POSTED || result == CARD_UNAVAILABLE)

    fun listResult(games: List<InteractionGame>): String = JSONArray().apply {
        for (game in games) put(JSONObject()
            .put("id", game.id)
            .put("title", game.title)
            .put("description", game.description)
            .put("rules", game.rules))
    }.toString()

    suspend fun createCard(
        store: InteractionStore,
        anchor: InteractionAnchor,
        name: String,
        args: JSONObject,
        playableGames: suspend () -> List<InteractionGame>,
    ): InteractionCard? {
        if (args.length() != 1) return null
        return when (name) {
            INVITE_GAME -> {
                val id = args.opt(GAME_ID) as? String ?: return null
                val game = playableGames().firstOrNull { it.id == id } ?: return null
                store.createGame(anchor, game)
            }
            DrinkRequestTool.NAME -> {
                val drink = (args.opt(DrinkRequestTool.DRINK_ID) as? String)?.let(Drink::fromStorageId) ?: return null
                store.createDrink(anchor, drink)
            }
            else -> null
        }
    }
}

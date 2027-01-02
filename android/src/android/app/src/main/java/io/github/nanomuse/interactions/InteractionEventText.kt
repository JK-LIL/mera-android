// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

import io.github.nanomuse.care.Drink
import java.util.Locale

internal enum class InteractionPhrase(val english: String) {
    GAME_COMPLETED("Game finished: %s."),
    GAME_DECLINED("Game declined: %s."),
    GAME_ABANDONED("Game ended early: %s."),
    RALLY_NORMAL("Normal"),
    RALLY_HARD("Hard"),
    RALLY_HELL("Hell"),
    RALLY_SCORE("%s. Player %d:%d Mera. Best: %d shots. Smash returns: %d. Wide returns: %d."),
    RALLY_LEFT("left"),
    RALLY_RIGHT("right"),
    RALLY_SMASH("smash"),
    RALLY_SHOT("shot"),
    RALLY_HIGHLIGHT("Point %d, shot %d: player returned Mera’s %s %s. Point: %s."),
    RALLY_PLAYER("player"),
    STARS("%d stars lit."),
    FOCUS("Focused for %d seconds."),
    DRINK_STOCK("Served %s from the backpack."),
    DRINK_PURCHASE("Bought and served %s."),
    DRINK_DECLINED("Drink declined: %s."),
    COINS("Coins: %s (%d → %d)."),
}

internal fun englishInteractionEvent(card: InteractionCard, result: InteractionGameResult?): String =
    interactionEventText(card, result, { it.title }, { it.name.lowercase() }) { phrase, arguments ->
        String.format(Locale.ROOT, phrase.english, *arguments)
    }

/** Only the host's fixed vocabulary and validated fields enter the model-visible event. */
internal fun interactionEventText(
    card: InteractionCard,
    result: InteractionGameResult?,
    gameName: (InteractionGame) -> String,
    drinkName: (Drink) -> String,
    text: (InteractionPhrase, Array<out Any>) -> String,
): String = buildList {
    fun addPhrase(phrase: InteractionPhrase, vararg arguments: Any) = add(text(phrase, arguments))

    card.game?.let { game ->
        val outcome = when (result?.outcome) {
            InteractionGameOutcome.COMPLETED -> InteractionPhrase.GAME_COMPLETED
            InteractionGameOutcome.ABANDONED -> InteractionPhrase.GAME_ABANDONED
            null -> InteractionPhrase.GAME_DECLINED
        }
        addPhrase(outcome, gameName(game))
        result?.rally?.let { r ->
            fun word(phrase: InteractionPhrase) = text(phrase, emptyArray())
            val level = when (r.level) {
                1 -> InteractionPhrase.RALLY_NORMAL
                2 -> InteractionPhrase.RALLY_HARD
                else -> InteractionPhrase.RALLY_HELL
            }
            addPhrase(InteractionPhrase.RALLY_SCORE, word(level), r.player, r.mera, r.best, r.smashes, r.corners)
            if (r.point != 0) {
                val lane = when (r.side) {
                    -1 -> word(InteractionPhrase.RALLY_LEFT)
                    1 -> word(InteractionPhrase.RALLY_RIGHT)
                    else -> ""
                }
                val shot = if (r.smash == 1) InteractionPhrase.RALLY_SMASH else InteractionPhrase.RALLY_SHOT
                val winner = if (r.wonPoint == 1) word(InteractionPhrase.RALLY_PLAYER) else "Mera"
                addPhrase(InteractionPhrase.RALLY_HIGHLIGHT, r.point, r.stroke, lane, word(shot), winner)
            }
        }
        result?.starsLit?.let { addPhrase(InteractionPhrase.STARS, it) }
        result?.focusSeconds?.let { addPhrase(InteractionPhrase.FOCUS, it) }
    }
    card.quote?.let { quote ->
        val outcome = when {
            card.status == InteractionStatus.DECLINED -> InteractionPhrase.DRINK_DECLINED
            quote.price == 0 -> InteractionPhrase.DRINK_STOCK
            else -> InteractionPhrase.DRINK_PURCHASE
        }
        addPhrase(outcome, drinkName(quote.drink))
    }
    if (card.status == InteractionStatus.COMPLETED && result?.outcome != InteractionGameOutcome.ABANDONED) {
        val before = card.settlement?.coinsBefore
        val after = card.settlement?.coinsAfter
        if (before != null && after != null) {
            val change = after - before
            addPhrase(InteractionPhrase.COINS, if (change > 0) "+$change" else change.toString(), before, after)
        }
    }
}.joinToString(" ")

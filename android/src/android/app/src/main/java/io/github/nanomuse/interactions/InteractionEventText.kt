// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

import io.github.nanomuse.care.Drink
import java.util.Locale

internal enum class InteractionPhrase(val english: String) {
    GAME_COMPLETED("Game finished: %s."),
    GAME_DECLINED("Game declined: %s."),
    GAME_ABANDONED("Game ended early: %s."),
    SCORE("Level %d. Player %d:%d Mera."),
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

/** Only approved manifest labels and validated numeric fields describe activity results. */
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
        result?.score?.let { score ->
            if (score.level > 0) addPhrase(InteractionPhrase.SCORE, score.level, score.player, score.opponent)
            add(score.summary(game.labels))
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

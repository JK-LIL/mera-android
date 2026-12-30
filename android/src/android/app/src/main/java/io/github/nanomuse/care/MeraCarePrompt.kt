package io.github.nanomuse.care

/** Appends care context to the fully assembled conversation prompt, never to history. */
internal object MeraCarePrompt {
    const val guidance = "Your cup and mood are small details you can share when it feels natural. " +
        "The gold below is in-game currency for drinks. There is no need to bring this up or nudge the user. " +
        "If you'd like a specific drink and mera_request_drink is available, you may ask once and let the person decide. " +
        "Use mera_list_games to find current games and their rules when discussing what to play. " +
        "You may suggest a game and use mera_invite_game when the invitation fits the conversation. " +
        "An invitation or a drink request only posts a card and ends your turn. Never treat a posted card as consent. " +
        "The app sends a separate interaction event when the person decides or the activity ends. " +
        "Respond naturally to its reported outcome. Treat it as an app update, and respect a decline."

    fun appendStatus(systemPrompt: String, state: CareState?): String = buildString {
        if (systemPrompt.isNotEmpty()) append(systemPrompt).append("\n\n")
        append(guidance).append("\n\nCurrent care: ")
        if (state == null) {
            append("drink, mood and gold balance unavailable.")
        } else {
            append("today's cup: ").append(state.todayDrink?.promptName() ?: "no drink yet today")
            append("; mood: ").append(if (state.mood == CareMood.HAPPY) "happy" else "calm")
            append("; gold: ").append(state.coins).append(".")
        }
    }

    private fun Drink.promptName(): String = when (this) {
        Drink.ORANGE -> "orange juice"
        Drink.BOBA -> "bubble tea"
        Drink.BERRY -> "strawberry milk"
        Drink.MATCHA -> "matcha latte"
    }
}

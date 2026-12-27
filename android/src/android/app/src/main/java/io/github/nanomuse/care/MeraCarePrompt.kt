package io.github.nanomuse.care

/** Appends care context to the fully assembled conversation prompt, never to history. */
internal object MeraCarePrompt {
    const val guidance = "Your cup and mood are small details you can share when it feels natural. " +
        "The gold below is in-game currency for drinks. There is no need to bring this up or nudge the user. " +
        "If you'd like a specific drink and mera_request_drink is available, you may ask once and let the user decide."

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

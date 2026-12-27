package io.github.nanomuse.care

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeraCarePromptTest {
    @Test fun `care updates only the final suffix of an existing custom chat prompt`() {
        val base = "Custom SOUL identity\n\nMemory and tools\n\nRuntime context: local date"
        val before = MeraCarePrompt.appendStatus(base, CareState(coins = 21))
        val after = MeraCarePrompt.appendStatus(base, CareState(coins = 13, todayDrink = Drink.BOBA))
        val stablePrefix = "$base\n\n${MeraCarePrompt.guidance}\n\nCurrent care: "
        assertTrue(before.startsWith(stablePrefix))
        assertTrue(after.startsWith(stablePrefix))
        assertEquals("today's cup: no drink yet today; mood: calm; gold: 21.", before.removePrefix(stablePrefix))
        assertEquals("today's cup: bubble tea; mood: happy; gold: 13.", after.removePrefix(stablePrefix))
    }

    @Test fun `unavailable care does not impersonate a zero balance or known mood`() {
        val text = MeraCarePrompt.appendStatus("SOUL", null)
        assertTrue(text.endsWith("Current care: drink, mood and gold balance unavailable."))
        assertFalse(text.contains("gold: 0"))
        assertFalse(text.contains("mood: calm"))
    }
}

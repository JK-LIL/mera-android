package io.github.nanomuse.ui.avatar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Android 16 care-scene reveal gate is decided from plain ARGB pixels. */
class MeraCareFrameTest {
    private val transparent = 0
    private val gray = 0xFF808080.toInt()
    private val skin = 0xFFE7B98F.toInt()
    private val hair = 0xFF4A3028.toInt()
    private val ink = 0xFF1E2428.toInt()
    private val juice = 0xFFF29A38.toInt()

    @Test fun `the verdict separates empty, flat, cup-only and character frames`() {
        assertEquals(MeraCareFrameVerdict.EMPTY, verdict(transparentFrame()))
        assertEquals(MeraCareFrameVerdict.FLAT, verdict(IntArray(100 * 100) { gray }))
        assertEquals(MeraCareFrameVerdict.CUP_ONLY, verdict(cupOnlyFrame()))
        assertEquals(MeraCareFrameVerdict.CHARACTER, verdict(characterFrame()))

        assertFalse(meraCareFrameHasCharacter(transparentFrame(), 100, 100))
        assertFalse(meraCareFrameHasCharacter(IntArray(100 * 100) { gray }, 100, 100))
        assertFalse(meraCareFrameHasCharacter(cupOnlyFrame(), 100, 100))
        assertTrue(meraCareFrameHasCharacter(characterFrame(), 100, 100))
    }

    @Test fun `Android 16 reveals only a character and falls back after four failed samples`() {
        assertEquals(
            MeraCareFrameAction.REVEAL,
            meraCareFrameNextAction(36, MeraCareFrameVerdict.CHARACTER, attemptsUsed = 1),
        )
        for (verdict in listOf(
            MeraCareFrameVerdict.EMPTY,
            MeraCareFrameVerdict.FLAT,
            MeraCareFrameVerdict.CUP_ONLY,
        )) {
            for (attempt in 1 until MERA_CARE_FRAME_MAX_ATTEMPTS) {
                assertEquals(
                    "$verdict after $attempt samples",
                    MeraCareFrameAction.RETRY,
                    meraCareFrameNextAction(36, verdict, attempt),
                )
            }
            assertEquals(
                "$verdict after $MERA_CARE_FRAME_MAX_ATTEMPTS samples",
                MeraCareFrameAction.FALLBACK,
                meraCareFrameNextAction(36, verdict, MERA_CARE_FRAME_MAX_ATTEMPTS),
            )
        }

        // Other releases, and Android 16's already-verified character, reveal immediately.
        for (sdk in listOf(26, 35, 37, 40)) {
            for (verdict in MeraCareFrameVerdict.entries) {
                assertEquals(
                    "SDK $sdk $verdict",
                    MeraCareFrameAction.REVEAL,
                    meraCareFrameNextAction(sdk, verdict, attemptsUsed = MERA_CARE_FRAME_MAX_ATTEMPTS),
                )
            }
        }
        assertEquals(
            MeraCareFrameAction.REVEAL,
            meraCareFrameNextAction(
                36,
                MeraCareFrameVerdict.CHARACTER,
                attemptsUsed = MERA_CARE_FRAME_MAX_ATTEMPTS,
            ),
        )
    }

    private fun verdict(argb: IntArray): MeraCareFrameVerdict =
        meraCareFrameVerdict(argb, width = 100, height = 100)

    private fun transparentFrame(): IntArray = IntArray(100 * 100) { transparent }

    /** Only the resting cup's lower-right artwork is visible; the upper-middle window is empty. */
    private fun cupOnlyFrame(): IntArray = transparentFrame().also { frame ->
        for (y in 75 until 95) for (x in 75 until 95) frame[y * 100 + x] = juice
    }

    /** A three-colour head in the central window: hair, skin and facial features. */
    private fun characterFrame(): IntArray = transparentFrame().also { frame ->
        for (y in 0 until 40) {
            for (x in 20 until 80) {
                frame[y * 100 + x] = when {
                    y < 12 -> hair
                    y >= 26 && y < 34 && (x in 33 until 41 || x in 59 until 67) -> ink
                    else -> skin
                }
            }
        }
    }
}

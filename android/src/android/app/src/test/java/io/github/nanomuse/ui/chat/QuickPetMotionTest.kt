package io.github.nanomuse.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickPetMotionTest {
    private val avatar = QuickPetBounds(left = 18f, top = 51f, width = 37f, height = 39f)

    @Test
    fun fitsTheLargerStageAtCenterWhenWidthAllows() {
        val target = quickPetTarget(1_100f, 1_200f)

        assertEquals(840f, target.height, 0.001f)
        assertEquals(1.07f, target.width / target.height, 0.001f)
        assertCentered(target, 1_100f, 1_200f)
    }

    @Test
    fun tallPortraitUsesNearlyAllWidthAndKeepsVerticalDismissSpace() {
        val target = quickPetTarget(360f, 800f)

        assertEquals(7.2f, target.left, 0.001f)
        assertEquals(345.6f, target.width, 0.001f)
        assertEquals(1.07f, target.width / target.height, 0.001f)
        assertEquals(0.29813f, target.top / 800f, 0.00001f)
        assertCentered(target, 360f, 800f)
    }

    @Test
    fun shortLandscapeKeepsVerticalDismissSpace() {
        val target = quickPetTarget(1_000f, 320f)

        assertEquals(48f, target.top, 0.001f)
        assertEquals(224f, target.height, 0.001f)
        assertCentered(target, 1_000f, 320f)
    }

    @Test
    fun sceneAspectRatioMayDifferFromNativeStage() {
        val target = quickPetTarget(360f, 480f, sceneAspectRatio = 0.75f)

        assertEquals(252f, target.width, 0.001f)
        assertEquals(336f, target.height, 0.001f)
        assertCentered(target, 360f, 480f)
    }

    @Test
    fun unusableViewportProducesEmptyBounds() {
        val empty = QuickPetBounds(0f, 0f, 0f, 0f)
        assertEquals(empty, quickPetTarget(0f, 720f))
        assertEquals(empty, quickPetTarget(360f, -1f))
        assertEquals(empty, quickPetTarget(Float.NaN, 720f))
        assertEquals(empty, quickPetTarget(360f, Float.POSITIVE_INFINITY))
        assertEquals(empty, quickPetTarget(360f, 720f, sceneAspectRatio = 0f))
    }

    @Test
    fun endpointsAreExactAndOvershootStaysInsideThePath() {
        val target = quickPetTarget(440f, 800f)

        assertSame(avatar, avatar.interpolateTo(target, -0.1f))
        assertSame(avatar, avatar.interpolateTo(target, 0f))
        assertSame(avatar, avatar.interpolateTo(target, Float.NaN))
        assertSame(target, avatar.interpolateTo(target, 1f))
        assertSame(target, avatar.interpolateTo(target, 1.1f))
    }

    @Test
    fun reversingMidFlightRetainsItsPositionAndCanLandBackOnTheAvatar() {
        val target = quickPetTarget(440f, 800f)
        val openingFraction = 0.42f
        val interruption = avatar.interpolateTo(target, openingFraction)

        assertBounds(interruption, target.interpolateTo(avatar, 1f - openingFraction))
        assertBounds(
            avatar.interpolateTo(target, openingFraction / 2f),
            interruption.interpolateTo(avatar, 0.5f),
        )
        assertSame(avatar, interruption.interpolateTo(avatar, 1f))
        assertSame(target, interruption.interpolateTo(target, 1f))
    }

    @Test
    fun recordedAvatarHandsOffOnlyNearTheChatAnchor() {
        // An opening and a closing frame at the same progress use the same mix.
        val progress = listOf(0f, 0.04f, 0.08f, 0.12f, 0.16f, 0.5f, 1f)
        val mix = progress.map(::quickPetHandoffMix)
        assertEquals(0f, mix.first(), 0f)
        assertTrue("The sources should overlap only near the anchor", mix[1] in 0.01f..0.99f)
        assertTrue(mix.zipWithNext().all { (previous, next) -> previous <= next })
        assertEquals(listOf(1f, 1f, 1f), mix.takeLast(3))
    }

    @Test
    fun lateFirstFrameSwitchesWhileOpeningButNotAfterDismiss() {
        assertFalse(quickPetUsesNativeFrame(frameReady = false, failed = false, closing = false, hadNativeAtClose = false))
        assertTrue(quickPetUsesNativeFrame(frameReady = true, failed = false, closing = false, hadNativeAtClose = false))
        assertFalse(quickPetUsesNativeFrame(frameReady = true, failed = false, closing = true, hadNativeAtClose = false))
    }

    @Test
    fun closingKeepsTheLiveFrameUnlessTheRendererFails() {
        assertTrue(quickPetUsesNativeFrame(frameReady = true, failed = false, closing = true, hadNativeAtClose = true))
        assertFalse(quickPetUsesNativeFrame(frameReady = true, failed = true, closing = true, hadNativeAtClose = true))
        assertFalse(quickPetUsesNativeFrame(frameReady = true, failed = true, closing = false, hadNativeAtClose = false))
    }

    @Test
    fun fullBodyStartsAtAvatarEyesAndReachesTheUnchangedStageWithoutStretching() {
        val target = quickPetTarget(439f, 787f)
        val avatarEyes = QuickPetBounds(10f, 16f, 17f, 2f)
        val stageEyes = QuickPetBounds(141f, 84f, 91f, 5f)
        val start = quickPetSceneBounds(avatar, target, 0f, avatarEyes, stageEyes)
        val scale = start.width / target.width

        assertEquals(avatarEyes.width, stageEyes.width * scale, 0.001f)
        assertEquals(avatar.left + avatarEyes.left + avatarEyes.width / 2f,
            start.left + (stageEyes.left + stageEyes.width / 2f) * scale, 0.001f)
        assertEquals(avatar.top + avatarEyes.top + avatarEyes.height / 2f,
            start.top + (stageEyes.top + stageEyes.height / 2f) * scale, 0.001f)
        for (progress in listOf(0f, 0.16f, 0.5f, 0.97f, 1f)) {
            val bounds = quickPetSceneBounds(avatar, target, progress, avatarEyes, stageEyes)
            assertEquals("The scene and its cup must scale uniformly at progress=$progress",
                target.width / target.height, bounds.width / bounds.height, 0.001f)
        }
        assertBounds(target, quickPetSceneBounds(avatar, target, 1f, avatarEyes, stageEyes))
    }

    private fun assertCentered(bounds: QuickPetBounds, width: Float, height: Float) {
        assertEquals(width / 2f, bounds.left + bounds.width / 2f, 0.001f)
        assertEquals(height / 2f, bounds.top + bounds.height / 2f, 0.001f)
    }

    private fun assertBounds(expected: QuickPetBounds, actual: QuickPetBounds) {
        assertEquals(expected.left, actual.left, 0.001f)
        assertEquals(expected.top, actual.top, 0.001f)
        assertEquals(expected.width, actual.width, 0.001f)
        assertEquals(expected.height, actual.height, 0.001f)
    }
}

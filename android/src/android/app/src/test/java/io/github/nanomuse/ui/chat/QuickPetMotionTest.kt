package io.github.nanomuse.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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

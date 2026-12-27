package io.github.nanomuse.ui.avatar

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.care.Drink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 26)
class QuickPetPortraitRecordingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun idleAvatarRecordsPortraitAndDetachedCupPoseOnTap() {
        val drink = mutableStateOf<Drink?>(null)
        val recording = mutableStateOf(false)
        lateinit var capture: MeraAvatarTransitionCapture
        compose.setContent {
            MinisTheme {
                val layer = rememberGraphicsLayer()
                val transition = remember(layer) { MeraAvatarTransitionCapture(layer) }
                SideEffect { capture = transition }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(180.dp, 120.dp).background(Color.White).testTag(HEADER),
                        contentAlignment = Alignment.Center,
                    ) {
                        MeraChatAvatarHeader(
                            discSize = 60.dp,
                            scale = WORKING_CAPSULE_SCALE,
                            state = MeraAvatarVisualState.IDLE,
                            drink = drink.value,
                            onClick = { recording.value = true },
                            contentDescription = AVATAR,
                            avatarVisible = true,
                            deferIdleMotion = true,
                            lifecycleResumed = false, // Do not blink between screenshots.
                            transitionCapture = if (recording.value) transition else null,
                        )
                    }
                }
            }
        }
        val header = compose.onNodeWithTag(HEADER).assertIsDisplayed()
        fun frame(): Bitmap = header.captureToImage().asAndroidBitmap()

        val initial = frame()
        compose.runOnIdle { drink.value = Drink.ORANGE }
        compose.waitUntil(10_000) { !initial.sameAs(frame()) }
        val orange = frame()
        compose.runOnIdle { drink.value = null }
        val noCup = frame()

        // The face might have finished decoding during the first wait. Re-baseline with no
        // cup, then require a third appearance before tapping, not a transient loading frame.
        compose.runOnIdle { drink.value = Drink.MATCHA }
        compose.waitUntil(10_000) {
            val candidate = frame()
            !noCup.sameAs(candidate) && !orange.sameAs(candidate)
        }

        val matcha = frame()
        compose.runOnIdle {
            assertFalse("The portrait starts unrecorded", capture.recorded)
            assertNull(capture.cupPose)
        }
        // Trigger the same recording callback without the pointer ripple over the artwork.
        // The chat integration test exercises real pointer input.
        compose.onNodeWithContentDescription(AVATAR).performClick()
        compose.waitUntil(5_000) { capture.recorded }
        val headerDuringCapture = frame()
        compose.runOnIdle {
            assertTrue("The avatar tap must request recording", recording.value)
            assertTrue("The tap must finish recording", capture.recorded)
            val size = capture.portrait.size
            assertTrue("The tap must record a nonempty layer", size.width > 0 && size.height > 0)
            val pad = with(compose.density) { (size.height * 0.01f).coerceIn(1.dp.toPx(), 3.dp.toPx()) }
            val expected = meraCupFrame(size.width.toFloat(), size.height.toFloat(), pad)
            val cup = checkNotNull(capture.cupPose) { "The decoded drink needs a separate pose" }
            assertEquals(expected.restX + expected.cupSize / 2f, cup.x, 0.01f)
            assertEquals(expected.restY + expected.cupSize / 2f, cup.y, 0.01f)
            assertEquals(expected.cupSize, cup.size, 0.01f)
        }
        assertTrue("Recording must leave the visible header and drink unchanged", matcha.sameAs(headerDuringCapture))
    }

    private companion object {
        const val AVATAR = "Quick pet fixture avatar"
        const val HEADER = "quick-pet-fixture-header"
    }
}

package io.github.nanomuse.ui.avatar

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.openminis.app.ui.theme.MinisTheme
import io.github.nanomuse.care.Drink
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 26)
class QuickPetPortraitRecordingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun idleAvatarRecordsDecodedCupOnTap() {
        val drink = mutableStateOf<Drink?>(null)
        val recording = mutableStateOf(false)
        lateinit var portrait: GraphicsLayer
        compose.setContent {
            MinisTheme {
                val layer = rememberGraphicsLayer()
                SideEffect { portrait = layer }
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
                            transitionLayer = if (recording.value) layer else null,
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

        // Keep the pre-handoff state: the tap requests recording while the header still draws.
        // On the unfixed implementation, a decoded cup overflows here on 1.dp.toPx().
        compose.runOnIdle { assertTrue("The portrait starts unrecorded", portrait.size.width == 0) }
        compose.onNodeWithContentDescription(AVATAR).performTouchInput { click() }
        val recorded = frame()
        compose.runOnIdle {
            assertTrue("The avatar tap must request recording", recording.value)
            assertTrue("The tap must record a nonempty layer", portrait.size.width > 0 && portrait.size.height > 0)
        }
        assertTrue("The recorded portrait must still draw the decoded cup", !noCup.sameAs(recorded))
    }

    private companion object {
        const val AVATAR = "Quick pet fixture avatar"
        const val HEADER = "quick-pet-fixture-header"
    }
}

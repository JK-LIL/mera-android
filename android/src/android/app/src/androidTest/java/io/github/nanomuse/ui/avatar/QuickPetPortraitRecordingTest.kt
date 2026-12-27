package io.github.nanomuse.ui.avatar

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.testTag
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
        compose.setContent {
            MinisTheme {
                val portrait = rememberGraphicsLayer()
                Box(Modifier.size(180.dp, 120.dp).testTag(HEADER), contentAlignment = Alignment.Center) {
                    MeraChatAvatarHeader(
                        discSize = 60.dp,
                        scale = WORKING_CAPSULE_SCALE,
                        state = MeraAvatarVisualState.IDLE,
                        drink = drink.value,
                        onClick = { recording.value = true },
                        contentDescription = AVATAR,
                        avatarVisible = true,
                        deferIdleMotion = true,
                        lifecycleResumed = false, // Deterministic idle art; drawing is still enabled.
                        transitionLayer = if (recording.value) portrait else null,
                    )
                }
            }
        }
        val header = compose.onNodeWithTag(HEADER)
        val emptyCupArea = cupArea(header.captureToImage().asAndroidBitmap())
        compose.runOnIdle { drink.value = Drink.ORANGE }
        // Prove that async decoding completed before requesting capture. This crop is to the
        // right of the circular avatar, so delayed loading of the face alone cannot pass it.
        compose.waitUntil(5_000) {
            !emptyCupArea.sameAs(cupArea(header.captureToImage().asAndroidBitmap()))
        }

        // Hold the real pre-handoff header state: a tap requests a portrait recording, but the
        // dialog does not yet own the avatar. The unfixed recorder overflows here on 1.dp.toPx().
        compose.onNodeWithContentDescription(AVATAR).performTouchInput { click() }
        val recordedCupArea = cupArea(header.captureToImage().asAndroidBitmap())
        compose.runOnIdle { assertTrue("The avatar tap must request recording", recording.value) }
        assertTrue("The recorded portrait must still draw the decoded cup", !emptyCupArea.sameAs(recordedCupArea))
    }

    private fun cupArea(frame: Bitmap): Bitmap {
        // The 120 dp diameter ends at x = 150 dp, centred in the 180 dp slot. The resting
        // cup's artwork extends outside that circle into the lower-right of the slot.
        val left = frame.width * 17 / 20 // Start a few dp beyond the edge, even after pixel rounding.
        val top = frame.height / 2
        return Bitmap.createBitmap(frame, left, top, frame.width - left, frame.height - top)
    }

    private companion object {
        const val AVATAR = "Quick pet fixture avatar"
        const val HEADER = "quick-pet-fixture-header"
    }
}

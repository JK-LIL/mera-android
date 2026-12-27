// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.pet

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QuickPetSceneInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun hiddenStageAcquiresFrameThenShowsTransparentPetAndReleasesTexture() {
        val mounted = mutableStateOf(true)
        val visible = mutableStateOf(false)
        val interactive = mutableStateOf(false)
        val ready = AtomicBoolean(false)
        val failed = AtomicBoolean(false)
        compose.setContent {
            Box(Modifier.size(214.dp, 200.dp).background(Color.Magenta).testTag("quick_pet_fixture")) {
                if (mounted.value) {
                    QuickPetScene(
                        modifier = Modifier.fillMaxSize(),
                        interactive = interactive.value,
                        transitionAlpha = { if (visible.value) 1f else 0f },
                        onFirstFrame = { ready.set(true) },
                        onFailure = { failed.set(true) },
                    )
                }
            }
        }
        compose.waitUntil(15_000) { ready.get() || failed.get() }
        assertTrue("Hidden stage never acquired a usable native frame", ready.get())
        assertFalse(failed.get())
        val stage = compose.runOnIdle { checkNotNull(compose.activity.window.decorView.findNativePet()) }
        val texture = compose.runOnIdle {
            assertFalse("The hidden stage must not accept touches", stage.touchReady)
            checkNotNull(stage.surfaceTexture).also { check(it.timestamp != 0L) }
        }

        val fixture = compose.onNodeWithTag("quick_pet_fixture")
        val hidden = fixture.captureToImage().toPixelMap()
        for (y in 0 until hidden.height step 4) {
            for (x in 0 until hidden.width step 4) assertEquals(Color.Magenta, hidden[x, y])
        }

        compose.runOnIdle { visible.value = true }
        val shown = fixture.captureToImage().toPixelMap()
        assertEquals("The corner must remain transparent", Color.Magenta, shown[0, 0])
        var changedPixels = 0
        for (y in 0 until shown.height step 4) {
            for (x in 0 until shown.width step 4) if (shown[x, y] != Color.Magenta) changedPixels++
        }
        assertTrue("The ready stage did not paint the pet", changedPixels > shown.width * shown.height / 160)
        compose.runOnIdle {
            assertFalse("A visible opening frame must not accept touches", stage.touchReady)
            interactive.value = true
        }
        compose.runOnIdle {
            assertTrue("The settled native stage must accept touches", stage.touchReady)
            assertSame("Enabling touch must not replace the surface", texture, stage.surfaceTexture)
            interactive.value = false
        }
        compose.runOnIdle {
            assertFalse("A visible closing frame must not accept touches", stage.touchReady)
            mounted.value = false
        }
        compose.onNodeWithTag("quick_pet_native").assertDoesNotExist()
        compose.waitUntil(5_000) { texture.isReleased }
    }

    private fun View.findNativePet(): MeraNativePetView? {
        if (this is MeraNativePetView) return this
        if (this is ViewGroup) {
            for (index in 0 until childCount) getChildAt(index).findNativePet()?.let { return it }
        }
        return null
    }
}

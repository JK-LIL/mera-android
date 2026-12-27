// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.pet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.MeraCare
import io.github.nanomuse.care.artRes
import kotlin.math.roundToInt

/** A transparent, control-free pet stage, mounted only for this opening of the quick layer. */
@Composable
internal fun QuickPetScene(
    modifier: Modifier,
    interactive: Boolean,
    visible: Boolean = true,
    onFailure: () -> Unit = {},
    onFirstFrame: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current
    val currentReady by rememberUpdatedState(onFirstFrame)
    val currentFailure by rememberUpdatedState(onFailure)
    val currentPetHead by rememberUpdatedState(rememberPetHeadAction())
    key(lifecycle) {
        var failed by remember { mutableStateOf(false) }
        var ready by remember { mutableStateOf(false) }
        if (!failed) {
            val drink = MeraCare.state().todayDrink
            Box(modifier) {
                AndroidView(
                    modifier = Modifier.matchParentSize().testTag("quick_pet_native"),
                    factory = { context ->
                        // The chat window's refresh policy stays under its existing owner. This
                        // transient stage doesn't install another window or view refresh vote.
                        MeraNativePetView(context, lifecycle, window = null, awaitTextureFrame = true).also { view ->
                            view.setInteractionEnabled(false)
                            view.setTransitionVisibility(visible)
                            view.observeHeadPet { currentPetHead() }
                            view.onReady = {
                                if (!ready) {
                                    ready = true
                                    currentReady()
                                }
                            }
                            view.onFailed = {
                                // Hide and stop this same view immediately. There is no secondary
                                // WebView or retry loop behind the parent's transition image.
                                view.setTransitionVisibility(false)
                                view.dispose()
                                failed = true
                                currentFailure()
                            }
                        }
                    },
                    onRelease = MeraNativePetView::dispose,
                    update = { view ->
                        view.setInteractionEnabled(interactive && visible)
                        view.setTransitionVisibility(visible)
                    },
                )
                if (visible && ready && drink != null) QuickPetCup(drink)
            }
        }
    }
}

/** Read-only current cup. Scale and position with the same world camera as the character. */
@Composable
private fun QuickPetCup(drink: Drink) {
    val cup = ImageBitmap.imageResource(drink.artRes)
    Canvas(Modifier.fillMaxSize()) {
        val camera = MeraPetTouchGeometry.forNative(size.width.roundToInt(), size.height.roundToInt())
            ?: return@Canvas
        val pixels = (200.0 * camera.scale).roundToInt().coerceAtLeast(1)
        val left = (camera.translateX + 588.0 * camera.scale).toFloat()
        val top = (camera.translateY + 620.0 * camera.scale).toFloat()
        withTransform({ translate(left, top) }) {
            drawImage(cup, dstSize = IntSize(pixels, pixels))
        }
    }
}

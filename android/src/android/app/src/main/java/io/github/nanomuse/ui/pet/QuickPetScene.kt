// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.pet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner

/** A transparent, control-free pet stage, mounted only for this opening of the quick layer. */
@Composable
internal fun QuickPetScene(
    modifier: Modifier,
    interactive: Boolean,
    transitionAlpha: () -> Float,
    onFailure: () -> Unit,
    onFirstFrame: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current
    val currentReady by rememberUpdatedState(onFirstFrame)
    val currentFailure by rememberUpdatedState(onFailure)
    val currentPetHead by rememberUpdatedState(rememberPetHeadAction())
    key(lifecycle) {
        AndroidView(
            modifier = modifier.testTag("quick_pet_native"),
            factory = { context ->
                // Leave the chat window's refresh policy under its existing owner.
                MeraNativePetView(context, lifecycle, window = null, awaitTextureFrame = true).also { view ->
                    view.setInteractionEnabled(false)
                    view.setQuickPetTextureOpacity(0f)
                    view.observeHeadPet { currentPetHead() }
                    view.onReady = { currentReady() }
                    view.onFailed = {
                        view.setQuickPetTextureOpacity(0f)
                        view.dispose()
                        currentFailure()
                    }
                }
            },
            onRelease = MeraNativePetView::dispose,
            update = { view ->
                view.setQuickPetTextureOpacity(transitionAlpha())
                view.setInteractionEnabled(interactive)
            },
        )
    }
}

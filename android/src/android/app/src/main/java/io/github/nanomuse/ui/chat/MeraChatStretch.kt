package io.github.nanomuse.ui.chat

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Transcript-only elastic edge stretch using the platform stretch overscroll effect.
 *
 * nanoMuse: this replaces our custom scaleY + spring interceptor with the same native
 * `StretchOverscrollEffect` that upstream nanoMuse uses (`AlwaysStretchOverscrollBox`):
 * - normal drags and flings run through LazyColumn's own physics with full inertia;
 * - edge pulls are rendered by Android's hardware `EdgeEffect` matrix stretch, no custom
 *   graphicsLayer wrapping the list at rest and no swallowed fling velocity;
 * - the outer no-op scrollable keeps empty or short transcripts stretchable too.
 *
 * The box wraps only the transcript viewport, so the header and composer stay still.
 */
@Composable
internal fun MeraChatStretchBox(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (OverscrollEffect?) -> Unit,
) {
    val effect = if (enabled) rememberOverscrollEffect() else null
    val noopState = rememberScrollableState { 0f }
    val boxModifier = if (effect != null) {
        modifier
            .fillMaxSize()
            .scrollable(
                state = noopState,
                orientation = Orientation.Vertical,
                overscrollEffect = effect,
            )
            .overscroll(effect)
    } else {
        modifier.fillMaxSize()
    }
    Box(modifier = boxModifier) {
        content(effect)
    }
}

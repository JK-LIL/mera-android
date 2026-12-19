package io.github.nanomuse.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

private const val TRANSCRIPT_ROWS = 60
private const val SCROLLED_ROW = 30
private val TRANSCRIPT_ROW_HEIGHT = 28.dp

/**
 * Guards the subcompose slot reuse that keeps the IME animation from rebuilding the
 * transcript and composer. Height steps are driven directly instead of through the
 * frame clock: what matters is that a changed parent height remeasures the layout
 * without replacing either slot's content lambda.
 */
@RunWith(AndroidJUnit4::class)
class NmChatBottomLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun imeHeightStepsAndFooterGrowthKeepSubcomposedState() {
        val density = InstrumentationRegistry.getInstrumentation().targetContext
            .resources.displayMetrics.density
        // If the test activity gives this pane less height than requested, the measured
        // baseline below drives the steps. That keeps the test usable in landscape.
        val startingPaneHeightPx = (300f * density).roundToInt()
        val paneHeightPx = mutableStateOf(startingPaneHeightPx)
        // Read only by the footer slot, like a composer or tool preview that grows for
        // its own state rather than from a ChatScreen recomposition.
        val footerHeight = mutableStateOf(48.dp)
        val bottomInset = 8.dp
        val probe = LayoutProbe()

        fun snapshot(): LayoutSnapshot = compose.runOnIdle { probe.snapshot() }

        compose.setContent {
            Box(
                Modifier
                    // IME padding resizes a pane during measure. Read the simulated
                    // height here, not in composition, so stepping it remeasures the
                    // layout just as the keyboard does, without new content lambdas.
                    .layout { measurable, constraints ->
                        val height = paneHeightPx.value.coerceIn(0, constraints.maxHeight)
                        val width = constraints.maxWidth
                        val placeable = measurable.measure(
                            Constraints(
                                minWidth = width,
                                maxWidth = width,
                                minHeight = height,
                                maxHeight = height,
                            ),
                        )
                        layout(placeable.width, placeable.height) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    .onSizeChanged { probe.paneHeightPx.set(it.height) },
            ) {
                NmChatBottomLayout(
                    bottomInset = bottomInset,
                    modifier = Modifier.fillMaxSize(),
                    content = { bottomChromeHeight ->
                        TranscriptProbe(bottomChromeHeight, probe)
                    },
                    bottomContent = {
                        FooterProbe(footerHeight, probe)
                    },
                )
            }
        }

        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("row-$SCROLLED_ROW")
        compose.waitUntil(5_000) {
            probe.paneHeightPx.get() > 0 &&
                probe.footerHeightPx.get() > 0 &&
                probe.bodyLaunches.get() > 0 &&
                probe.footerLaunches.get() > 0 &&
                probe.listState.get() != null
        }
        compose.waitForIdle()

        val initial = snapshot()
        assertTrue("test pane should have a measurable height", initial.paneHeightPx > 0)
        assertTrue("test footer should have a measurable height", initial.footerHeightPx > 0)
        assertTrue(
            "transcript should be scrolled into history before measuring state retention",
            initial.firstVisibleItemIndex > 0,
        )
        assertTrue("transcript effect should have started", initial.bodyLaunches > 0)
        assertTrue("footer effect should have started", initial.footerLaunches > 0)

        // Shrink and grow like the IME's height animation. The footer height is stable
        // throughout, so both slot lambdas and the subcomposed content must be reused.
        val heightSteps = listOf(85, 70, 85).map { percent ->
            initial.paneHeightPx * percent / 100
        }
        for (height in heightSteps) {
            compose.runOnIdle { paneHeightPx.value = height }
            compose.waitUntil(5_000) { probe.paneHeightPx.get() == height }
            compose.waitForIdle()
            val afterHeightStep = snapshot()
            assertEquals(
                "pane should follow the simulated IME height",
                height,
                afterHeightStep.paneHeightPx,
            )
            assertStable("IME height $height", initial, afterHeightStep)
        }

        // Growing the footer is a real content change: the footer must recompose and
        // the transcript receives a new bottom obstruction. It must not reset either
        // slot or the transcript's scroll state.
        val grownFooterHeight = 72.dp
        compose.runOnIdle { footerHeight.value = grownFooterHeight }
        compose.waitForIdle()
        compose.waitUntil(5_000) {
            probe.footerHeightPx.get() > initial.footerHeightPx &&
                (probe.bodyBottomChromeHeight.get()?.value ?: 0f) >
                (initial.bottomChromeHeight?.value ?: 0f)
        }
        compose.waitForIdle()
        val afterFooterGrowth = snapshot()
        assertTrue(
            "footer should grow with its content",
            afterFooterGrowth.footerHeightPx > initial.footerHeightPx,
        )
        val initialChrome = requireNotNull(initial.bottomChromeHeight).value
        val grownChrome = requireNotNull(afterFooterGrowth.bottomChromeHeight).value
        assertTrue(
            "transcript should receive the larger footer obstruction",
            grownChrome > initialChrome,
        )
        assertRetained("footer growth", initial, afterFooterGrowth)

        // The new footer height gets its own cached body slot. Further pane resizes
        // with that footer stable must again reuse both slots without recomposition.
        val heightAfterFooterGrowth = afterFooterGrowth.paneHeightPx * 85 / 100
        compose.runOnIdle { paneHeightPx.value = heightAfterFooterGrowth }
        compose.waitUntil(5_000) { probe.paneHeightPx.get() == heightAfterFooterGrowth }
        compose.waitForIdle()
        val afterSecondHeightStep = snapshot()
        assertEquals(
            "pane should follow the simulated IME height after footer growth",
            heightAfterFooterGrowth,
            afterSecondHeightStep.paneHeightPx,
        )
        assertStable("IME height after footer growth", afterFooterGrowth, afterSecondHeightStep)
    }
}

/**
 * A [remember] token identifies a surviving subcomposition; a [LaunchedEffect] count
 * detects a restart without depending on how many frames Compose used. Composition
 * counts come from [SideEffect], so they only change when the content actually
 * recomposes, not when its constraints change.
 */
@Composable
private fun TranscriptProbe(
    bottomChromeHeight: Dp,
    probe: LayoutProbe,
) {
    val token = remember { Any() }
    val listState = rememberLazyListState()
    SideEffect {
        probe.bodyToken.set(token)
        probe.listState.set(listState)
        probe.bodyCompositions.incrementAndGet()
        probe.bodyBottomChromeHeight.set(bottomChromeHeight)
    }
    LaunchedEffect(token) { probe.bodyLaunches.incrementAndGet() }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomChromeHeight + 12.dp),
    ) {
        items(count = TRANSCRIPT_ROWS, key = { "row-$it" }) { index ->
            Text(
                text = "row $index",
                modifier = Modifier.fillMaxWidth().height(TRANSCRIPT_ROW_HEIGHT),
            )
        }
    }
}

@Composable
private fun FooterProbe(
    footerHeight: State<Dp>,
    probe: LayoutProbe,
) {
    val token = remember { Any() }
    SideEffect {
        probe.footerToken.set(token)
        probe.footerCompositions.incrementAndGet()
    }
    LaunchedEffect(token) { probe.footerLaunches.incrementAndGet() }
    Box(
        Modifier
            .fillMaxWidth()
            .height(footerHeight.value)
            .onSizeChanged { probe.footerHeightPx.set(it.height) },
    ) {
        Text("composer", Modifier.fillMaxSize())
    }
}

private data class LayoutSnapshot(
    val bodyToken: Any?,
    val footerToken: Any?,
    val bodyCompositions: Int,
    val footerCompositions: Int,
    val bodyLaunches: Int,
    val footerLaunches: Int,
    val listState: LazyListState?,
    val firstVisibleItemIndex: Int,
    val firstVisibleItemScrollOffset: Int,
    val bottomChromeHeight: Dp?,
    val paneHeightPx: Int,
    val footerHeightPx: Int,
)

private class LayoutProbe {
    val bodyToken = AtomicReference<Any?>(null)
    val footerToken = AtomicReference<Any?>(null)
    val bodyCompositions = AtomicInteger()
    val footerCompositions = AtomicInteger()
    val bodyLaunches = AtomicInteger()
    val footerLaunches = AtomicInteger()
    val paneHeightPx = AtomicInteger()
    val footerHeightPx = AtomicInteger()
    val bodyBottomChromeHeight = AtomicReference<Dp?>(null)
    val listState = AtomicReference<LazyListState?>(null)

    // Called on the UI thread; reading LazyListState is only valid there.
    fun snapshot(): LayoutSnapshot {
        val list = listState.get()
        return LayoutSnapshot(
            bodyToken = bodyToken.get(),
            footerToken = footerToken.get(),
            bodyCompositions = bodyCompositions.get(),
            footerCompositions = footerCompositions.get(),
            bodyLaunches = bodyLaunches.get(),
            footerLaunches = footerLaunches.get(),
            listState = list,
            firstVisibleItemIndex = list?.firstVisibleItemIndex ?: -1,
            firstVisibleItemScrollOffset = list?.firstVisibleItemScrollOffset ?: -1,
            bottomChromeHeight = bodyBottomChromeHeight.get(),
            paneHeightPx = paneHeightPx.get(),
            footerHeightPx = footerHeightPx.get(),
        )
    }
}

/** State that must survive both a height remeasure and a real footer height change. */
private fun assertRetained(
    label: String,
    expected: LayoutSnapshot,
    actual: LayoutSnapshot,
) {
    assertSame("$label: transcript remember token changed", expected.bodyToken, actual.bodyToken)
    assertSame("$label: footer remember token changed", expected.footerToken, actual.footerToken)
    assertSame(
        "$label: transcript LazyListState was recreated",
        expected.listState,
        actual.listState,
    )
    assertEquals(
        "$label: transcript LaunchedEffect restarted",
        expected.bodyLaunches,
        actual.bodyLaunches,
    )
    assertEquals(
        "$label: footer LaunchedEffect restarted",
        expected.footerLaunches,
        actual.footerLaunches,
    )
    assertEquals(
        "$label: transcript first visible row changed",
        expected.firstVisibleItemIndex,
        actual.firstVisibleItemIndex,
    )
    assertEquals(
        "$label: transcript scroll offset changed",
        expected.firstVisibleItemScrollOffset,
        actual.firstVisibleItemScrollOffset,
    )
}

/** Stable footer: no slot state changed, and neither slot was recomposed. */
private fun assertStable(
    label: String,
    expected: LayoutSnapshot,
    actual: LayoutSnapshot,
) {
    assertRetained(label, expected, actual)
    assertEquals(
        "$label: transcript recomposed while its bottom height was stable",
        expected.bodyCompositions,
        actual.bodyCompositions,
    )
    assertEquals(
        "$label: footer recomposed while its height was stable",
        expected.footerCompositions,
        actual.footerCompositions,
    )
    assertEquals("$label: footer height changed", expected.footerHeightPx, actual.footerHeightPx)
    assertEquals(
        "$label: transcript bottom height changed",
        expected.bottomChromeHeight?.value,
        actual.bottomChromeHeight?.value,
    )
}

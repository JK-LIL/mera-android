package io.github.nanomuse.ui.chat

import android.view.KeyEvent
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.R
import com.openminis.app.ui.chat.ChatViewModel.CompactInterruption
import com.openminis.app.ui.chat.ChatViewModel.CompactInterruptionReason
import com.openminis.app.ui.chat.ChatViewModel.CompactPhase
import com.openminis.app.ui.chat.ChatViewModel.CompactProgress
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatCompactionPanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun streamingMetricsAreOptInAndExpansionDoesNotFollowTheConversation() {
        val session = mutableStateOf("first")
        val visible = mutableStateOf(true)
        val firstRun = CompactProgress(startedAtMs = 1L, callsIssued = 3, callBudget = 9)
        val secondRun = CompactProgress(startedAtMs = 1L, phase = CompactPhase.SAVING, receivedChars = 99)
        val progressA = MutableStateFlow<CompactProgress?>(firstRun)
        val progressB = MutableStateFlow<CompactProgress?>(secondRun)
        val interruption = MutableStateFlow<CompactInterruption?>(null)
        compose.setContent {
            MaterialTheme {
                if (visible.value) {
                    ChatCompactionHost(
                        session.value, if (session.value == "first") progressA else progressB, interruption,
                        onStop = {}, onResume = {}, onDismiss = {},
                    )
                }
            }
        }

        text(R.string.nm_compact_preparing).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        text(R.string.nm_compact_chars, 0).assertDoesNotExist()
        action(R.string.nm_compact_show_details).performClick()
        text(R.string.nm_compact_chars, 0).assertIsDisplayed()
        text(R.string.nm_compact_no_delta).assertIsDisplayed()
        text(R.string.nm_compact_segment_total, 3, 9).assertDoesNotExist()

        compose.runOnIdle {
            progressA.value = firstRun.copy(phase = CompactPhase.STREAMING, receivedChars = 50, segmentIndex = 2)
        }
        text(R.string.nm_compact_streaming).assertIsDisplayed()
        text(R.string.nm_compact_segment, 2).assertIsDisplayed()
        text(R.string.nm_compact_chars, 50).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))

        compose.runOnIdle {
            progressA.value = firstRun.copy(
                phase = CompactPhase.CONTINUING,
                receivedChars = 80,
                segmentIndex = 2,
                segmentCount = 4,
                // A future timestamp makes the nonnegative elapsed counter deterministic.
                lastDeltaAtMillis = System.currentTimeMillis() + 60_000L,
                continuationAttempts = 1,
                retryCount = 2,
            )
        }
        text(R.string.nm_compact_continuing).assertIsDisplayed()
        text(R.string.nm_compact_segment_total, 2, 4).assertIsDisplayed()
        text(R.string.nm_compact_chars, 80).assertIsDisplayed()
        text(R.string.nm_compact_delta_age, 0L).assertIsDisplayed()
        text(R.string.nm_compact_attempts, 1).performScrollTo().assertIsDisplayed()
        text(R.string.nm_compact_retries, 2).performScrollTo().assertIsDisplayed()

        compose.runOnIdle { session.value = "second" }
        text(R.string.nm_compact_saving).assertIsDisplayed()
        text(R.string.nm_compact_chars, 80).assertDoesNotExist()
        text(R.string.nm_compact_chars, 99).assertDoesNotExist()
        action(R.string.nm_compact_show_details).performClick()
        text(R.string.nm_compact_chars, 99).assertIsDisplayed()
        compose.runOnIdle { visible.value = false }
        text(R.string.nm_compact_saving).assertDoesNotExist()
        compose.runOnIdle { visible.value = true }
        text(R.string.nm_compact_saving).assertIsDisplayed()
        text(R.string.nm_compact_chars, 99).assertDoesNotExist()
    }

    @Test fun stopAndResumeAreIndependentAndResumeRequiresAValidCheckpoint() {
        val progress = MutableStateFlow<CompactProgress?>(CompactProgress(startedAtMs = 1L))
        val interruption = MutableStateFlow<CompactInterruption?>(null)
        val stopped = CompactInterruption(false, CompactInterruptionReason.CANCELED, progress.value)
        var stops = 0
        var resumes = 0
        var dismisses = 0
        compose.setContent {
            MaterialTheme {
                ChatCompactionHost(
                    "session", progress, interruption,
                    onStop = { stops++; progress.value = null; interruption.value = stopped },
                    onResume = { resumes++ },
                    onDismiss = { dismisses++; interruption.value = null },
                )
            }
        }
        text(R.string.nm_compact_resume).assertDoesNotExist()
        action(R.string.nm_compact_stop).performClick()
        text(R.string.nm_compact_canceled).assertIsDisplayed()
        action(R.string.nm_compact_stop).assertDoesNotExist()
        text(R.string.nm_compact_resume).assertDoesNotExist()
        compose.runOnIdle { interruption.value = stopped.copy(canResume = true) }
        text(R.string.nm_compact_resume).performClick()
        compose.runOnIdle { interruption.value = stopped.copy(reason = CompactInterruptionReason.INCOMPLETE) }
        text(R.string.nm_compact_resume).assertDoesNotExist()
        text(R.string.nm_context_compact_incomplete).assertIsDisplayed()
        action(R.string.common_close).performClick()
        text(R.string.nm_context_compact_incomplete).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(1, 1, 1), listOf(stops, resumes, dismisses)) }
    }

    @Test fun unusedSummaryExplainsWhyAndKeepsControlsReachableOnANarrowPane() {
        val progress = MutableStateFlow<CompactProgress?>(null)
        val rejection = CompactInterruption(
            canResume = false,
            reason = CompactInterruptionReason.NO_REDUCTION,
            progress = CompactProgress(startedAtMs = 1L, receivedChars = 400),
            beforeTokens = 60_000,
            afterTokens = 61_000,
        )
        val interruption = MutableStateFlow<CompactInterruption?>(rejection)
        var dismisses = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.6f)) {
                    ChatCompactionHost(
                        "session", progress, interruption,
                        onStop = {}, onResume = {},
                        onDismiss = { dismisses++; interruption.value = null },
                        modifier = Modifier.width(240.dp),
                    )
                }
            }
        }

        val reason = text(R.string.nm_context_compact_no_gain)
        val estimate = text(R.string.nm_compact_context_token_estimates, 60_000, 61_000)
        val close = action(R.string.common_close)
        text(R.string.nm_compact_summary_not_used).assertIsDisplayed()
        close.assertIsDisplayed()
        text(R.string.nm_compact_resume).assertDoesNotExist()
        reason.performScrollTo().assertIsDisplayed()
        estimate.performScrollTo().assertIsDisplayed()
        action(R.string.nm_compact_show_details).performClick()
        text(R.string.nm_compact_chars, 400).performScrollTo().assertIsDisplayed()
        action(R.string.nm_compact_hide_details).assertIsDisplayed()
        close.assertIsDisplayed()

        listOf(rejection.copy(beforeTokens = null), rejection.copy(afterTokens = null)).forEach { missingEstimate ->
            compose.runOnIdle { interruption.value = missingEstimate }
            estimate.assertDoesNotExist()
            reason.performScrollTo().assertIsDisplayed()
        }
        compose.runOnIdle { interruption.value = rejection.copy(reason = CompactInterruptionReason.INTERRUPTED) }
        text(R.string.nm_compact_interrupted).assertIsDisplayed()
        text(R.string.nm_compact_summary_not_used).assertDoesNotExist()
        reason.assertDoesNotExist()
        estimate.assertDoesNotExist()
        close.performClick()
        compose.runOnIdle { assertEquals(1, dismisses) }
    }

    @Test fun optionalDirectSendDisappearsAtHardLimitWithoutChangingOtherChoices() {
        val directAllowed = mutableStateOf(true)
        val actions = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                ChatCompactBeforeSendDialog(
                    directAllowed.value,
                    onCancel = { actions += "cancel" },
                    onCompact = { actions += "compact" },
                    onEnableAuto = { actions += "enable-auto" },
                    onDirect = { actions += "direct-once" },
                )
            }
        }
        text(R.string.nm_compact_send_estimated).assertIsDisplayed()
        text(R.string.nm_compact_send_once).performScrollTo().performClick()
        compose.runOnIdle { directAllowed.value = false }
        text(R.string.nm_compact_send_once).assertDoesNotExist()
        text(R.string.nm_compact_send_blocked).performScrollTo().assertIsDisplayed()
        text(R.string.context_compact_and_send).performScrollTo().performClick()
        text(R.string.context_compact_and_enable_auto).performScrollTo().performClick()
        text(R.string.cancel).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("direct-once", "compact", "enable-auto", "cancel"), actions) }
    }

    @Test fun backDismissalInvokesOnlyDraftCancellation() {
        val visible = mutableStateOf(true)
        val actions = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                if (visible.value) {
                    ChatCompactBeforeSendDialog(
                        directAllowed = true,
                        onCancel = { actions += "cancel"; visible.value = false },
                        onCompact = { actions += "compact" },
                        onEnableAuto = { actions += "enable-auto" },
                        onDirect = { actions += "direct-once" },
                    )
                }
            }
        }
        text(R.string.nm_compact_send_estimated).assertIsDisplayed()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        text(R.string.nm_compact_send_estimated).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("cancel"), actions) }
    }

    private fun text(id: Int, vararg args: Any) = compose.onNodeWithText(label(id, *args))

    private fun action(id: Int) = compose.onNodeWithContentDescription(label(id))

    private fun label(id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
}

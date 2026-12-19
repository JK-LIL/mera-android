// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.pet

import io.github.nanomuse.care.CareResult

/** The only feedback a head pet itself shows; the HUD reads the rest from care state. */
internal enum class MeraPetTouchFeedback { REWARD, ERROR }

/**
 * The first pet of the local day pays [MeraPetTouchFeedback.REWARD] once. Every other outcome,
 * including a second pet, an empty shop result or an already-served day, is silent. Only a real
 * failure shows the error toast. The HUD owns all other wording and state.
 */
internal fun meraPetTouchFeedback(result: CareResult): MeraPetTouchFeedback? = when (result) {
    CareResult.PETTED -> MeraPetTouchFeedback.REWARD
    CareResult.ERROR -> MeraPetTouchFeedback.ERROR
    else -> null
}

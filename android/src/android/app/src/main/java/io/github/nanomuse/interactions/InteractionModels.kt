// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

import io.github.nanomuse.care.CareDrinkQuote
import io.github.nanomuse.care.CareResult
import java.util.UUID

internal data class InteractionScope(val account: String, val sessionId: String)

internal data class InteractionAnchor(
    val scope: InteractionScope,
    val messageId: String,
    val toolCallId: String,
)

internal enum class InteractionGameKind { STARLIGHT, FOCUS, ACTIVITY }

internal data class InteractionGame(
    val id: String,
    val title: String,
    val description: String,
    val rules: String,
    val revision: String,
    val kind: InteractionGameKind,
    val target: Int? = null,
    val labels: String = "",
)

internal enum class InteractionGameOutcome { COMPLETED, ABANDONED }

/** Issued by the native plugin host after validating the package, permission and live run. */
internal data class InteractionGameResult(
    val revision: String,
    val outcome: InteractionGameOutcome,
    val starsLit: Int? = null,
    val focusSeconds: Int? = null,
    val score: ActivityScore? = null,
)

internal enum class InteractionStatus { PENDING, RUNNING, COMPLETED, DECLINED, INVALIDATED }

internal enum class InteractionDelivery { QUEUED, SENDING, SENT, FAILED }

internal data class InteractionEvent(
    val id: String,
    val cardId: String,
    val scope: InteractionScope,
    val round: Int,
    val originalText: String,
    val status: InteractionDelivery,
)

internal data class InteractionSettlement(
    val coinsBefore: Int?,
    val coinsAfter: Int?,
    val gameResult: InteractionGameResult? = null,
) {
    val coinDelta: Int? get() = coinsBefore?.let { before -> coinsAfter?.minus(before) }
}

internal data class InteractionCard(
    val id: String,
    val anchor: InteractionAnchor,
    val game: InteractionGame?,
    val quote: CareDrinkQuote?,
    val status: InteractionStatus = InteractionStatus.PENDING,
    val round: Int = 0,
    val settlement: InteractionSettlement? = null,
    val events: List<InteractionEvent> = emptyList(),
    val failure: CareResult? = null,
)

/** Identity is held by the store while this particular native game is running. */
internal class InteractionRun internal constructor(
    val scope: InteractionScope,
    val cardId: String,
    val round: Int,
    val game: InteractionGame,
)

/** Persisted before care is touched. An interrupted commit can recover the same receipt. */
internal data class InteractionEntry(
    val card: InteractionCard,
    val applyingDrink: Boolean = false,
    val completingGame: InteractionGameResult? = null,
) {
    val hasPendingEffect: Boolean get() = applyingDrink || completingGame != null
}

internal const val INTERACTION_EVENT_ID_PREFIX = "mera-interaction-"

internal fun isInteractionEventId(id: String): Boolean = id.startsWith(INTERACTION_EVENT_ID_PREFIX)

internal fun InteractionCard.eventId(): String = INTERACTION_EVENT_ID_PREFIX +
    UUID.nameUUIDFromBytes("$id:$round".toByteArray(Charsets.UTF_8))

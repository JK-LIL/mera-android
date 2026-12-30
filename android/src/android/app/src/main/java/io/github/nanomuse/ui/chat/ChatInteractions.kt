// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.ui.chat

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.ui.chat.AssistantBlock
import com.openminis.app.ui.chat.ChatViewModel
import com.openminis.app.ui.chat.FlatChatItem
import com.openminis.app.ui.chat.ToolBlockStatus
import io.github.nanomuse.account.AccountData
import io.github.nanomuse.care.DrinkRequestGate
import io.github.nanomuse.chat.MeraInteractionTools
import io.github.nanomuse.interactions.InteractionCard
import io.github.nanomuse.interactions.InteractionDelivery
import io.github.nanomuse.interactions.InteractionEvent
import io.github.nanomuse.interactions.InteractionGameResult
import io.github.nanomuse.interactions.InteractionRun
import io.github.nanomuse.interactions.InteractionStatus
import io.github.nanomuse.interactions.InteractionStore
import io.github.nanomuse.interactions.isInteractionEventId
import io.github.nanomuse.ui.plugins.PluginGameScreen
import io.github.nanomuse.ui.plugins.pluginAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal fun isChatInteractionTool(name: String): Boolean = MeraInteractionTools.isCardTool(name)

internal fun showChatInteractionToolStep(block: AssistantBlock): Boolean =
    block.content != MeraInteractionTools.CARD_POSTED && when (block.toolStatus) {
        ToolBlockStatus.PENDING, ToolBlockStatus.STREAMING, ToolBlockStatus.RUNNING -> false
        else -> true
    }

internal data class ChatInteractionPosition(val messageId: String, val toolCallId: String)

private val runCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

private fun finishInteractionRun(context: Context, run: InteractionRun, result: InteractionGameResult? = null) {
    runCleanupScope.launch {
        val store = InteractionStore.get(context)
        if (result == null) store.cancelGame(run) else store.finishGame(run, result)
    }
}

@Stable
internal class ChatInteractions(
    val cards: State<Map<ChatInteractionPosition, InteractionCard>>,
    val messageIdForTool: (String, String) -> String,
    val events: State<Map<String, InteractionEvent>>,
    val eventMessageIds: State<Set<String>>,
    val canRead: State<Boolean>,
    val canAct: State<Boolean>,
    val onAccept: (InteractionCard) -> Unit,
    val onDecline: (InteractionCard) -> Unit,
    val onOpen: (String, String) -> Unit,
) {
    var protectedRows by mutableIntStateOf(0)
}

@Composable
internal fun rememberChatInteractions(
    viewModel: ChatViewModel,
    sessionId: String,
    conversationVisible: Boolean,
    isStreaming: Boolean,
    items: List<FlatChatItem>,
): ChatInteractions {
    val context = LocalContext.current.applicationContext
    val account = pluginAccount()?.takeIf { it == AccountData.key(context) }
    val cards = key(viewModel, account, sessionId) {
        if (account == null) emptyList() else {
            val flow = remember { viewModel.nmInteractionCards(sessionId) }
            flow.collectAsState(initial = emptyList()).value
        }
    }
    val cardsByPosition = rememberUpdatedState(remember(cards) {
        cards.associateBy { ChatInteractionPosition(it.anchor.messageId, it.anchor.toolCallId) }
    })
    val eventsById = rememberUpdatedState(remember(cards) {
        cards.asSequence().flatMap { it.events.asSequence() }.associateBy(InteractionEvent::id)
    })
    val eventMessageIds = rememberUpdatedState(remember(items, eventsById.value.isNotEmpty()) {
        if (eventsById.value.isEmpty()) emptySet()
        else items.asSequence().filterIsInstance<FlatChatItem.UserBubble>()
            .map { it.message.id.substringBefore('#') }.filter(::isInteractionEventId).toSet()
    })

    return key(viewModel, account, sessionId, conversationVisible) {
        val owner = LocalLifecycleOwner.current
        val host = remember(owner) { DrinkRequestGate.ChatHost() }
        val scope = rememberCoroutineScope()
        var resumed by remember(owner) { mutableStateOf(owner.lifecycle.currentState == Lifecycle.State.RESUMED) }
        var hostReady by remember(host) { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var activeRun by remember { mutableStateOf<InteractionRun?>(null) }
        var openEvent by remember { mutableStateOf<Pair<String, String>?>(null) }
        val canRead = rememberUpdatedState(account != null && conversationVisible && resumed)
        val canAct = rememberUpdatedState(canRead.value && hostReady && !isStreaming && !busy && activeRun == null)

        fun currentSession(): Boolean = account != null && AccountData.key(context) == account &&
            viewModel.displayedSessionId.value == sessionId

        fun canActNow(): Boolean = canAct.value && hostReady && !busy && !viewModel.isStreaming.value &&
            activeRun == null && currentSession()

        val interactions = remember(host) {
            ChatInteractions(
                cards = cardsByPosition,
                messageIdForTool = viewModel::nmInteractionMessageId,
                events = eventsById,
                eventMessageIds = eventMessageIds,
                canRead = canRead,
                canAct = canAct,
                onAccept = { card ->
                    if (canActNow()) {
                        busy = true
                        scope.launch {
                            try {
                                if (card.game == null) {
                                    viewModel.nmAnswerDrink(host, card, approve = true)
                                } else {
                                    val run = viewModel.nmStartGame(host, card)
                                    if (run != null && (!hostReady || !currentSession())) {
                                        finishInteractionRun(context, run)
                                    } else {
                                        activeRun = run
                                    }
                                }
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
                onDecline = { card ->
                    if (canActNow()) {
                        busy = true
                        scope.launch {
                            try {
                                if (card.game == null) viewModel.nmAnswerDrink(host, card, approve = false)
                                else viewModel.nmDeclineGame(host, card)
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
                onOpen = { id, text -> if (canRead.value && currentSession()) openEvent = id to text },
            )
        }

        val event = openEvent?.let { (id, _) -> eventsById.value[id] }
        val protectActions = account != null && conversationVisible && (interactions.protectedRows > 0 ||
            event?.status == InteractionDelivery.FAILED || activeRun != null || busy)
        val gate = viewModel.nmInteractionHost
        DisposableEffect(owner, gate, host, protectActions) {
            val lifecycle = owner.lifecycle
            fun update() {
                resumed = lifecycle.currentState == Lifecycle.State.RESUMED
                hostReady = protectActions && resumed
                if (hostReady) gate.showHost(host, protectActions = true) else gate.hideHost(host)
            }
            val observer = LifecycleEventObserver { _, _ -> update() }
            lifecycle.addObserver(observer)
            update()
            onDispose {
                hostReady = false
                lifecycle.removeObserver(observer)
                gate.hideHost(host)
            }
        }

        DisposableEffect(host) {
            onDispose {
                val run = activeRun
                activeRun = null
                if (run != null) finishInteractionRun(context, run)
            }
        }
        activeRun?.let { run ->
            key(run) {
                PluginGameScreen(
                    run = run,
                    onFinished = { result ->
                        if (activeRun === run) {
                            activeRun = null
                            finishInteractionRun(context, run, result.takeIf { currentSession() })
                        }
                    },
                    onCancel = {
                        if (activeRun === run) {
                            activeRun = null
                            finishInteractionRun(context, run)
                        }
                    },
                )
            }
        }
        val selection = openEvent
        if (selection != null && conversationVisible) {
            val (id, originalText) = selection
            key(id) {
                ChatInteractionEventDialog(
                    eventId = id,
                    originalText = event?.originalText ?: originalText,
                    status = event?.status ?: InteractionDelivery.SENT,
                    retryEnabled = event != null && canAct.value,
                    onRetry = {
                        if (event != null && canActNow()) {
                            busy = true
                            scope.launch {
                                try {
                                    viewModel.nmRetryInteractionEvent(host, event)
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    onDismiss = { openEvent = null },
                )
            }
        }
        interactions
    }
}

@Composable
internal fun ChatInteractionAnchorRow(
    interactions: ChatInteractions,
    position: ChatInteractionPosition,
    fallback: @Composable () -> Unit,
) {
    val card by remember(interactions, position) {
        derivedStateOf {
            val cards = interactions.cards.value
            val messageId = interactions.messageIdForTool(position.messageId, position.toolCallId)
            cards[position.copy(messageId = messageId)]
        }
    }
    val current = card
    if (current == null) {
        fallback()
        return
    }
    val actionable = current.status == InteractionStatus.PENDING ||
        (current.game != null && current.status == InteractionStatus.COMPLETED)
    if (actionable) {
        DisposableEffect(interactions, current.id) {
            interactions.protectedRows++
            onDispose { interactions.protectedRows-- }
        }
    }
    Column {
        ChatInteractionCard(
            card = current,
            enabled = interactions.canAct.value,
            onAccept = { interactions.onAccept(current) },
            onDecline = { interactions.onDecline(current) },
        )
        // A failed attempt can exist before its message write. Once the message appears,
        // the line follows that transcript row's own chronology and key.
        for (event in current.events) {
            key(event.id) {
                val hasMessage by remember(event.id, interactions) {
                    derivedStateOf { event.id in interactions.eventMessageIds.value }
                }
                if (!hasMessage) {
                    ChatInteractionEventRow(
                        eventId = event.id,
                        status = event.status,
                        onOpen = { interactions.onOpen(event.id, event.originalText) },
                        enabled = interactions.canRead.value,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChatInteractionMessageRow(interactions: ChatInteractions, eventId: String, originalText: String) {
    // The flattener suffixes duplicate rows; the unique persisted event owns the line.
    if ('#' in eventId) return
    val event = rememberChatRowValue(interactions.events, eventId).value
    ChatInteractionEventRow(
        eventId = eventId,
        status = event?.status ?: InteractionDelivery.SENT,
        onOpen = { interactions.onOpen(eventId, event?.originalText ?: originalText) },
        enabled = interactions.canRead.value,
    )
}

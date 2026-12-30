package io.github.nanomuse.chat

import android.content.Context
import com.openminis.app.data.repository.ChatRepository
import io.github.nanomuse.account.AccountData
import io.github.nanomuse.care.DrinkRequestGate
import io.github.nanomuse.feed.FeedFlow
import io.github.nanomuse.guard.AppAccess
import io.github.nanomuse.guard.SessionAccess
import io.github.nanomuse.interactions.InteractionAnchor
import io.github.nanomuse.interactions.InteractionScope
import io.github.nanomuse.interactions.InteractionStore
import io.github.nanomuse.sync.ConversationSync
import kotlinx.coroutines.flow.flowOf

internal class MeraChatInteractions(
    private val context: Context,
    private val repository: ChatRepository,
    private val currentSessionId: () -> String,
) {
    val store get() = InteractionStore.get(context)
    val host = DrinkRequestGate()

    fun scope(sessionId: String) = InteractionScope(AccountData.key(context), sessionId)

    fun canAccess(scope: InteractionScope): Boolean =
        scope.sessionId.isNotEmpty() && scope.sessionId == currentSessionId() &&
            scope.account == AccountData.key(context) &&
            scope.sessionId !in ConversationSync.hidden.value && scope.sessionId !in FeedFlow.hidden.value &&
            !AppAccess.locked.value && !SessionAccess.isLocked(scope.sessionId)

    fun observe(scope: InteractionScope) = if (canAccess(scope)) store.observe(scope) else flowOf(emptyList())

    suspend fun anchorExists(anchor: InteractionAnchor): Boolean {
        if (!canAccess(anchor.scope)) return false
        val row = repository.dao.messageById(anchor.messageId) ?: return false
        return row.sessionId == anchor.scope.sessionId && row.hasInteractionTool(anchor.toolCallId) &&
            canAccess(anchor.scope)
    }
}

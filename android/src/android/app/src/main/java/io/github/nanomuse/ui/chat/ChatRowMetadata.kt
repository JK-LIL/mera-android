package io.github.nanomuse.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy

/** A row observes only its own metadata, even when the shared map changes for another row. */
@Composable
internal fun <T> rememberChatRowValue(source: State<Map<String, T>>, messageId: String): State<T?> =
    remember(source, messageId) {
        derivedStateOf(structuralEqualityPolicy()) { source.value[messageId] }
    }

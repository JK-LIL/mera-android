// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

import android.content.Context
import com.openminis.app.R
import io.github.nanomuse.account.AccountData
import io.github.nanomuse.care.Drink
import io.github.nanomuse.care.FileCareStorage
import io.github.nanomuse.care.InteractionCareCommand
import io.github.nanomuse.care.MeraCare
import io.github.nanomuse.care.nameRes
import io.github.nanomuse.plugins.store.PluginStores
import java.io.File
import java.security.MessageDigest

/** Private per-account files share the lifecycle of local chat, and stay out of Android backups. */
internal object InteractionStores {
    private const val DIRECTORY = "mera-interactions-v1"
    private var shared: InteractionStore? = null

    @Synchronized
    fun get(context: Context): InteractionStore = shared ?: context.applicationContext.let { app ->
        InteractionStore(
            storage = FileInteractionStorage(File(app.noBackupFilesDir, DIRECTORY)),
            care = object : InteractionCare {
                override suspend fun quoteDrink(drink: Drink) = MeraCare.quoteDrink(app, drink)
                override suspend fun apply(id: String, command: InteractionCareCommand) =
                    MeraCare.applyInteraction(app, id, command)
                override suspend fun acknowledge(ids: Set<String>) = MeraCare.acknowledgeInteractions(app, ids)
            },
            isScopeActive = { scope -> AccountData.key(app) == scope.account },
            isGamePlayable = { scope, game -> PluginStores.isGamePlayable(app, scope.account, game) },
            formatEvent = { card, result ->
                interactionEventText(card, result, { game ->
                    app.getString(when (game.kind) {
                        InteractionGameKind.STARLIGHT -> R.string.nm_plugin_game_starlight_title
                        InteractionGameKind.RALLY -> R.string.nm_plugin_game_rally_title
                        InteractionGameKind.FOCUS -> R.string.nm_plugin_game_focus_title
                    })
                }, { drink -> app.getString(drink.nameRes) }) { phrase, arguments ->
                    app.getString(phrase.resource, *arguments)
                }
            },
        ).also { shared = it }
    }

    suspend fun accountLeaving(context: Context, account: String, keep: Boolean) {
        get(context).accountLeaving(account, keep)
    }

    suspend fun accountEntered(context: Context, account: String) {
        get(context).accountEntered(account)
    }
}

private val InteractionPhrase.resource: Int
    get() = when (this) {
        InteractionPhrase.GAME_COMPLETED -> R.string.nm_interaction_event_game_completed
        InteractionPhrase.GAME_DECLINED -> R.string.nm_interaction_event_game_declined
        InteractionPhrase.GAME_ABANDONED -> R.string.nm_interaction_event_game_abandoned
        InteractionPhrase.RALLY_NORMAL -> R.string.nm_rally_normal
        InteractionPhrase.RALLY_HARD -> R.string.nm_rally_hard
        InteractionPhrase.RALLY_HELL -> R.string.nm_rally_hell
        InteractionPhrase.RALLY_SCORE -> R.string.nm_rally_score
        InteractionPhrase.RALLY_LEFT -> R.string.nm_rally_left
        InteractionPhrase.RALLY_RIGHT -> R.string.nm_rally_right
        InteractionPhrase.RALLY_SMASH -> R.string.nm_rally_smash
        InteractionPhrase.RALLY_SHOT -> R.string.nm_rally_shot
        InteractionPhrase.RALLY_HIGHLIGHT -> R.string.nm_rally_highlight
        InteractionPhrase.RALLY_PLAYER -> R.string.nm_rally_player
        InteractionPhrase.STARS -> R.string.nm_interaction_event_stars
        InteractionPhrase.FOCUS -> R.string.nm_interaction_event_focus
        InteractionPhrase.DRINK_STOCK -> R.string.nm_interaction_event_drink_stock
        InteractionPhrase.DRINK_PURCHASE -> R.string.nm_interaction_event_drink_purchase
        InteractionPhrase.DRINK_DECLINED -> R.string.nm_interaction_event_drink_declined
        InteractionPhrase.COINS -> R.string.nm_interaction_event_coins
    }

private class FileInteractionStorage(private val root: File) : InteractionStorage {
    override fun read(scope: InteractionScope): String? = file(scope).read()

    override fun write(scope: InteractionScope, encoded: String): Boolean = file(scope).write(encoded)

    override fun removeAccount(account: String) {
        check(accountDirectory(account).deleteRecursively())
    }

    private fun file(scope: InteractionScope): FileCareStorage =
        FileCareStorage(File(accountDirectory(scope.account), digest(scope.sessionId) + ".json"))

    private fun accountDirectory(account: String) = File(root, digest(account))

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

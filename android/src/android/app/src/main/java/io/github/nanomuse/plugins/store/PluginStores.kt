// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.store

import android.content.Context
import com.openminis.app.R
import io.github.nanomuse.account.AccountData
import io.github.nanomuse.interactions.InteractionGame
import io.github.nanomuse.interactions.InteractionGameKind
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Android binding. Plugin data stays off backups and outside the agent's file workspace. */
object PluginStores {
    private const val DIRECTORY = "mera-plugins-v1"
    private var shared: PluginStore? = null
    private val departures = mutableSetOf<String>()

    fun accountKey(context: Context): String = AccountData.key(context)

    @Synchronized
    fun get(context: Context): PluginStore = shared ?: context.applicationContext.let { app ->
        PluginStore(File(app.noBackupFilesDir, DIRECTORY)) { accountKey(app) }.also { store ->
            departures.forEach { store.accountLeaving(it, keep = true) }
            shared = store
        }
    }

    internal suspend fun playableGames(context: Context, account: String): List<InteractionGame> =
        withContext(Dispatchers.IO) { get(context).playableGames(account) }.map { game ->
            val (title, description, rules) = when (game.kind) {
                InteractionGameKind.STARLIGHT -> Triple(
                    R.string.nm_plugin_game_starlight_title,
                    R.string.nm_plugin_game_starlight_description,
                    R.string.nm_plugin_game_starlight_rules,
                )
                InteractionGameKind.ACTIVITY -> {
                    val target = requireNotNull(game.target)
                    val rulesText = if (target == 0) context.getString(R.string.nm_game_task)
                        else context.getString(R.string.nm_game_target, target)
                    return@map InteractionGame(game.id, game.title, game.labels, rulesText,
                        game.revision, game.kind, target, game.labels)
                }
                InteractionGameKind.FOCUS -> Triple(
                    R.string.nm_plugin_game_focus_title,
                    R.string.nm_plugin_game_focus_description,
                    R.string.nm_plugin_game_focus_rules,
                )
            }
            InteractionGame(
                id = game.id,
                title = context.getString(title),
                description = context.getString(description),
                rules = context.getString(rules),
                revision = game.revision,
                kind = game.kind,
            )
        }

    internal suspend fun isGamePlayable(context: Context, account: String, game: InteractionGame): Boolean =
        withContext(Dispatchers.IO) { get(context).isGamePlayable(account, game) }

    @Synchronized
    internal fun accountLeaving(context: Context, account: String, keep: Boolean) {
        departures.add(account)
        // On a device that has never used plugins, signing out does not initialize a store.
        val store = shared ?: if (keep || !File(context.noBackupFilesDir, DIRECTORY).isDirectory) return else get(context)
        store.accountLeaving(account, keep)
    }

    @Synchronized
    internal fun accountEntered(account: String) {
        departures.remove(account)
        shared?.accountEntered(account)
    }
}

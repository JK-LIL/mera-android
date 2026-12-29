// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins.store

import android.content.Context
import io.github.nanomuse.account.AccountData
import java.io.File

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

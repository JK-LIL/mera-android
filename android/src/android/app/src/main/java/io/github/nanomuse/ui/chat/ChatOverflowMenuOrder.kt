package io.github.nanomuse.ui.chat

import androidx.annotation.StringRes
import com.openminis.app.R

/**
 * Stable identifiers for the items shown in the chat overflow menu.
 */
// nanoMuse: Layout, persistence, and editor implementation live in ChatMenuLayout.kt and ChatMenuOrderSheet.kt.
enum class ChatMenuItemId(@StringRes val labelRes: Int) {
    SESSION_LOCK(R.string.nm_menu_item_session_lock),
    NEW_CHAT(R.string.chat_menu_new_chat),
    RENAME(R.string.nm_chat_menu_rename),
    MODEL(R.string.nm_chat_menu_model),
    COMPACT_NOW(R.string.nm_chat_menu_compact_now),
    CLEAR_CHAT(R.string.chat_menu_clear_chat),
    TERMINAL(R.string.chat_menu_open_terminal),
    BROWSER(R.string.chat_menu_open_browser),
    CHAT_FILES(R.string.chat_menu_browse_chat_files),
    SKILLS(R.string.session_skills_title),
    MCPS(R.string.session_mcps_title),
    MEMORY(R.string.session_memory_title),
    READ_REPLIES(R.string.voice_panel_read_replies),
    TOKEN_USAGE(R.string.settings_token_usage),
    ENHANCED_CACHE(R.string.chat_menu_enhanced_cache),
    FAST_MODE(R.string.chat_menu_fast_mode),
    AUTO_COMPACT(R.string.chat_menu_auto_compact),
    REVISIT_REMINDER(R.string.nm_injection_revisit_title),
}

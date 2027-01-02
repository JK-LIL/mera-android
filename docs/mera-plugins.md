# Mera activity plugins

This guide is for trusted internal development on Android. A plugin is an offline activity with its own UI and save. Use a Mera APK that already supports plugins. Developing or updating an activity against this API does not require rebuilding that APK. Adding a new native capability still requires a host change.

## Build and run {#build-and-run}

From the repository root, run these commands with Python 3.9 or newer. No npm or bundler is needed for the activities.

```sh
python3 scripts/mera/plugins/pack.py examples/mera-plugins/starlight-v1 /tmp/starlight-v1.meraplugin
python3 scripts/mera/plugins/pack.py examples/mera-plugins/starlight-v2 /tmp/starlight-v2.meraplugin
python3 scripts/mera/plugins/pack.py examples/mera-plugins/focus /tmp/focus.meraplugin
python3 scripts/mera/plugins/pack.py examples/mera-plugins/starlight-v3 /tmp/starlight-v3.meraplugin
python3 scripts/mera/plugins/pack.py examples/mera-plugins/focus-v2 /tmp/focus-v2.meraplugin
```

You can import and run plugins without signing in or configuring a model. On the welcome screen, tap the gear to open **Settings**. Plugins use a separate local save when you are signed out.

1. Make the files available in the Android file picker. Open **Settings → Plugin manager → Import plugin**, choose `starlight-v1.meraplugin` and confirm **Install plugin**. For the full example, select all requested permissions. Declaring them does not grant them.
2. Open **Settings → Plugin manager → Activities**. From chat, you can also tap Mera's name while she is idle to open her pet page, then open **Activities** there. Open **Mera Starlight**, light three stars and tap **Finish**. Go back using the native Back control to see Mera's response. Reopen the activity and check that the round count is `1`.
3. Import `starlight-v2.meraplugin`, select the requested permissions again and confirm **Update plugin**. It has the same ID and a higher version (`1.1.0`). Open it on the same APK: the count stays `1`, and lit stars draw connecting lines. Finish another round and check for `2`.
4. Import `focus.meraplugin`, grant its declared permissions and open **Mera Focus**. This activity starts at `0` even with Starlight installed. Start its 15-second timer, try pausing it by backgrounding Mera, and return to finish the countdown. Tap **Finish** and use Back for the host response. The focus count becomes `1` and the Starlight count is unchanged.

To make an edit, copy an example source directory, change its HTML, CSS or JS and increase `version` in `manifest.json`. Package the edited directory and import the new file. There is no hot reload. Change `id` only for a separate activity with a separate save.

## Play from chat {#play-from-chat}

On a Mera APK with chat games, an existing installation of Starlight (`1.0.0` or `1.1.0`) or Focus (`1.0.0`) works without importing it again. Enable the plugin and grant `storage.private` and `interaction.report` for chat invitations. Mera checks the contents of the installed package at discovery and when you start a game. Edited packages can run from Activities with their approved permissions.

Ask Mera to play one of the installed games. Start from the chat card, then tap **Finish** in the full-screen game to send the result back to that conversation. Press Back to leave the game and return to the invitation without reporting a result. If you change the plugin version or revoke a required permission, ask for a new invitation when the game is playable again. Only the first completed chat game each local day earns coins. Legacy games still earn 3. Replays and abandoned games earn no coins.

### Register an activity without an APK change

Use trusted internal packages only. Request `storage.private`, `interaction.report` and `chat.game`. Declare integer `target` and `labels`, a comma-separated list of 1 to 12 distinct metric names (1 to 14 letters or digits each). Review the name, metrics and reward policy before granting all three permissions. Updates need a higher version and fresh consent. Saves persist; old invitations do not carry over. Content must match the import digest. Legacy games retain their previous registration rules.

`ready` returns `chat` when invited and `null` in practice. For a match set `target` to the winning score (1 to 999). In chat call `interaction.report` with `{"outcome":"completed","score":"3,7,4,16,2"}`. The fields are level, player score, Mera score, then the declared counters, e.g. `Best,Saves`. Levels 1/2/3 earn 6/8/10 coins on a win and 2/3/4 on a loss. Tasks set `target` and the first three numbers to zero, earning 3 coins. Each number has 1 to 7 decimal digits. No free text or payout is accepted in the report. The host checks the live invitation, package and score structure, not the gameplay itself.

Starlight `1.2.0` (`starlight-v3`) and Focus `1.1.0` (`focus-v2`) add a count of the stars lit or the seconds focused to the completion event. They use the same IDs and saves as the original examples. Older packages can report whether the game was completed or abandoned. Import an enhanced package as a normal update and approve its requested permissions to use it in chat.

## Package format {#package-format}

A `.meraplugin` file is a ZIP with a UTF-8 `manifest.json` at its root, not a ZIP of an enclosing folder. For example:

```json
{
  "id": "dev.mera.starlight",
  "name": "Mera Starlight",
  "version": "1.1.0",
  "type": "activity",
  "apiVersion": 1,
  "entry": "index.html",
  "permissions": ["storage.private", "character.mood.read", "interaction.report"],
  "saveVersion": 1
}
```

Use a stable lowercase reverse-DNS ID (up to 80 characters). `version` is a three-part numeric string, with no leading zeros. `entry` points to a local `.html` file. Optional `icon` points to a local PNG, JPEG or WebP image. File paths are case-sensitive and use only ASCII letters, digits, dots, underscores and hyphens in each segment. No hidden segments or case-only aliases. Keep external CSS, JS and other assets in the package and refer to them by relative paths. The host enforces package limits: 256 entries, 4 MiB per file, 16 KiB for the manifest, and 16 MiB each for the archive itself and the total expanded content.

`saveVersion` defaults to `1` and must stay the same for compatible updates. Keep the old data readable and increment the plugin version. The packer rejects malformed layouts and produces the same bytes for the same inputs and Python/zlib toolchain. The Android importer validates the package and compatibility again.

## Host bridge {#host-bridge}

Register `window.MeraNative.onmessage` to parse incoming `event.data` as JSON. After wiring up the UI, call `window.MeraNative.postMessage(JSON.stringify(request))`. Start with `{ "v": 1, "id": "1", "method": "ready", "params": {} }` and wait for its response before calling other methods. Send one request at a time and give each request a distinct string ID. Replies include `v`, `id`, and either `ok: true` with `result` or `ok: false` with `error.code`. The examples include a small bridge client; handle rejections without repeating writes or reports automatically.

| Permission | Methods and results |
| --- | --- |
| `storage.private` | `storage.get({})` returns a string or `null`. `storage.set({value})` and `storage.remove({})` return `null` on success. One UTF-8 string up to 64 KiB per plugin and account. Use JSON if you need structured data. |
| `character.mood.read` | `character.mood.read({})` returns `normal` or `happy`. Treat missing permission as optional if your activity can still run. |
| `interaction.report` | `interaction.report({outcome})` accepts `completed` or `abandoned` and returns `null` on success. At most one result per opening. A native activity shows Mera’s feedback on return to Activities. The registered enhanced examples send `{outcome: "completed", starsLit: 3}` or `{outcome: "completed", focusSeconds: 15}` for their respective game. In chat, the host validates the result, records the event and handles any coin reward. |

The bridge also sends `{ "v": 1, "event": "pause" }` and `{ "v": 1, "event": "resume" }`. Pause active timers or animation loops while hidden. Navigation and Back belong to the host. Pages use packaged resources without network access or inline scripts. The bridge does not expose browser storage, chat, secrets, arbitrary files, devices, coins, inventory or memory. Only import packages from sources you trust.

## Manage and troubleshoot {#manage-and-troubleshoot}

Disabling a plugin hides its activity and keeps its save. Uninstalling lets you choose whether to keep or delete its save. An invalid or incompatible update does not replace the current version. If an update fails to start before reporting ready, the host can restore the previous version. On a load error, use the activity's native **Reload** or go back to **Activities**.

Updates do not inherit grants. On automatic or manual rollback, the host restores only the permissions you approved for the previous version, excluding any you explicitly revoked. The manual rollback confirmation lists the grants that will be restored. You can change them afterward under **Permissions** in **Plugin manager**. Rollback changes the plugin code, not the save: progress from a compatible update stays.

Plugin data is separate for each account, including the local profile when signed out. When signing out, choosing to keep local data keeps that account's plugin data on this phone. Choosing to delete local data removes it.

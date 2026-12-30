# The Android app

## Mera on this branch {#mera}

This branch builds Mera as a standalone Android app from the nanoMuse Android
tree. The application id is `io.github.jklil.mpet`, the launcher label is Mera and
links from other apps use `mera://`; links inside the app keep `minis://`. Build
and licence notes are in [README.md](../README.md), and the bundled Mera Lab page
is described in [MERALAB.md](../MERALAB.md).

- **Activity plugins.** Import a trusted local `.meraplugin` package in
  **Settings → Plugin manager**. Open enabled plugins from **Activities** on
  Mera's pet page. For a sample, permissions, updates and saves, see
  [Mera activity plugins](mera-plugins.md).
- **Game invitations and drink requests in chat.** Ask Mera to play Starlight or
  Focus after enabling the corresponding example under **Plugin manager**. Start
  from the invitation card to play full-screen. A reported result returns you to
  the same chat. Tap the event to see the details. Back during a game lets you
  return to the invitation before reporting a result. The first successful
  non-replay game each local day can add up to 3 coins to the care wallet.
  A drink card shows whether serving uses a cup from the backpack or costs
  coins. You can confirm or decline the request in chat. If the quote changes,
  ask for a new one. Game and drink results use the same wallet as the pet page.
- **Quick interaction in chat.** Tap Mera's round avatar in ordinary chat,
  whether she is idle or working. She moves from the avatar to the center over
  the dimmed chat, where you can pet her without leaving the conversation. Tap
  the empty area or press Back to send her back to the avatar. The daily head
  pat reward is shared with the full pet page. To open that page from here,
  use the icon in the upper right.
- **Header capsule.** Outside quick interaction, tapping Mera's name in chat
  or her face or name in other main tabs still opens the full pet page when
  she is at rest. While the agent works, the face keeps its working size, a
  short random line appears beside it now and then, and those taps do not leave
  the page. When the work finishes successfully, the completion line stays
  beside the face, and the name and status are replaced by a “Got it” button.
  Tap that button to play the existing shy reaction and one particle burst, without
  opening the full page. Repeated taps during playback do not restart it or navigate.
  The chat avatar still opens quick interaction without acknowledging the result;
  closing quick interaction leaves the receipt available within its original window.
  Without confirmation, the name returns after 60 seconds. A running completion
  timer is not restarted by recomposition. If the avatar is hidden in Appearance,
  the name remains a navigation target and does not play the celebration.
- **Header avatar.** Chat and other tab headers draw Mera from local artwork
  without loading a WebView. The round avatar, name and status keep the same
  layout. Mera blinks occasionally at rest and still types or sips her served
  drink while working. The avatar animation pauses when the header is hidden or
  the app goes into the background. You can still hide her face in Appearance
  settings.
- **Fixed Mera avatar.** The chat header, character profile, quick interaction and
  full pet page always use the built-in Mera. There is no avatar editor, and existing
  custom avatar files are left in place. The profile's pen menu still lets you edit
  the name. Older `avatar` and `face` settings links open the character profile.
- **Interaction refresh requests.** One main-window coordinator requests the highest
  supported refresh rate at the current display's physical resolution during touch and
  key input, navigation, tab changes and drawer transitions, with a 900 ms tail. Chat
  flings and keyboard motion hold the same request while moving; the full-screen pet's
  visible animation also shares it. A popup or keyboard taking focus does not cancel the
  request. When no interaction or animation needs it, the app returns control to Android;
  backgrounding the app or enabling battery saver also releases it. The request never
  selects a different display resolution. Android, device settings, power and thermal
  limits still decide the actual refresh rate. A high refresh request is not a measurement
  of presented frames and does not guarantee 100 fps or 120 fps.
- **Chat scrolling and keyboard.** Dragging past the top or bottom uses the platform's
  native stretch overscroll (the same `StretchOverscrollEffect` as upstream nanoMuse),
  preserving normal fling inertia and stretching only the message list, never the header
  or composer. When Mera starts working, the header makes room for the larger face and
  the name and status below it. It returns to its resting height once the face shrinks
  back, without changing the list's top padding on every animation frame. The keyboard
  moves along its existing bottom inset, fades read alpha during drawing, and verbose
  scroll logs stay off. While you touch or scroll the list or read away from the latest
  message, the automatic-follow layout observer skips visible-item geometry walks. It
  resumes sampling after returning to idle at the bottom, including asynchronous content
  size and keyboard changes.
- **Streaming and hidden UI work.** The tool step bar indexes saved tool history per
  message snapshot and overlays only active streaming messages. Text or thinking updates
  with unchanged tools reuse the existing tool list rather than rescanning all history;
  tool order, status, details and actions stay available. The non-chat header collects a
  short request summary rather than the full message list, and pauses its reply and
  summary subscriptions on the chat tab. Its status line is composed only with the
  actual tab header, so a hidden header no longer tracks avatar, tool or risk status.
  A closed side-chat drawer pauses its session,
  device, goal and badge subscriptions while keeping its search text and list state, then
  resumes collection when opening. These changes do not throttle model text collection
  or change stop, retry or persistence behavior.
- **Chat history rendering.** Frozen, single-line text of up to 256 UTF-16 code units
  uses the final selectable paragraph renderer directly when a conservative check
  rules out Markdown syntax. Complex or streaming text keeps its existing path.
  The current message list shares one subscription per source for device captions
  and routine labels; each row observes only its own entry.
- **Chat menu.** By default, session lock, new chat, rename, model selection,
  compact now and clear chat stay at the top level when available. The other
  options are grouped under *Tools* (terminal, browser and chat files),
  *Conversation* (skills, MCP servers and memory) and *More options* (read
  replies, token usage, enhanced cache, fast mode and auto-compact). These groups
  start collapsed. Tap a group to open or close it without leaving the menu.
  This only changes the current opening. Groups with no visible items are hidden
  from the chat menu but are still available in the editor.

  At the bottom of the chat menu, choose *Customize menu order* to open
  *Order and collapse*. Use the drag handles or up and down buttons to reorder
  items within the same group or at the top level. Moving a group keeps its
  items together. Tap an item name or its folder icon to move it to another
  group or to *Main menu*.
  Use each group's *Collapsed by default* switch to choose how it starts the
  next time you open the chat menu. Changes are saved as you make them. If you
  customized the order in a previous version, the menu keeps that flat order
  until you move items into groups or choose *Reset* to restore the grouped layout.
- **Pet page.** The full character runs locally in C++ and OpenGL ES 3. Touch
  the head or ears, chase the tail, rub a front paw or pull and release it. The
  stage requests a high refresh rate while visible. The system and device decide
  the actual rate. *Back to main screen* keeps the existing home screen when
  available, or opens home above a chat. System Back pops one screen.
- **Care.** The pet page adds a local care layer above the character with her
  mood, coins, the daily petting task, shop, backpack and today's drink, on both
  the native renderer and the offline fallback. Petting her head on the stage
  for the first time each local calendar day automatically adds 10 coins and
  completes the petting task, with no claim step. The *Shop* has two tabs:
  *Drinks* sells freshly squeezed orange juice for 6 coins, bubble tea for 8,
  strawberry milk for 8 and matcha latte for 10. *Clothes* is reserved and
  shows that no clothes are available. *Buy to store* spends coins to put a
  cup in *Backpack* > *Food* without changing her current drink or mood.
  *Buy and serve* or *Buy to replace* spends coins to give her the drink
  right away without adding it to stock. *Give from backpack* or *Replace from
  backpack* uses one stored cup and costs no coins. These stock actions are
  available from *Food* or through the *Today’s drink* shortcut. The *Items*
  and *Decor* tabs are empty, and there is no separate drinks stock tab.
  Giving her a cup sets or replaces today's drink and makes her happy until
  local midnight. The previous cup
  does not return to stock. There is no daily limit on buying or changing
  drinks; purchases still require enough coins and taking a cup from *Food*
  requires stock. At a new local date, the petting reward and task reset,
  today's drink clears and her mood returns to normal. Coins and remaining
  stock stay. Care state is kept on this phone.
- **Header drink.** After a drink is served, the main-screen header shows today's
  drink at rest across the lower-right rim of Mera's avatar circle, clear of
  the face and title controls; the circle does not clip the cup. The header
  leaves room around the avatar for the resting cup and the sip, while the
  circle and its tap target stay the same size. While she works, she
  occasionally takes a sip with the matching cup using only the same two paws
  she types with: she stops typing, pushes the laptop visibly aside, reaches
  for the cup, brings it inside the circle, raises it to her mouth, drinks,
  sets it back across the lower-right rim, pulls the laptop back and resumes
  typing. No second pair of paws or extra hands appear at any point, and the
  laptop stays visible while it is pushed aside. The short bubble *A little break~*
  accompanies the sip. The animation follows her working state: when the run
  ends, pauses or stops, or the avatar or served drink is no longer available,
  it stops and the avatar returns to its normal pose for that state instead of
  holding a partial gesture. The cup is decorative and does not use stock or
  change coins, today's drink or mood.
- **Performance details.** Tap *Character settings* for the character profile.
  Hold the same button to show or hide the native timing panel. Compare the display
  rate reported by Android with the TextureView update rate and the renderer
  callback rate. None of these counters checks individual scanouts. CPU submission time excludes GPU completion and display
  composition. While this panel is open, the native renderer also shows the
  wall time of its last successful `eglSwapBuffers` call; that includes waiting
  for a free buffer, is not a GPU timer, and is cleared when the panel closes,
  the session pauses or resets. The frame loop queues its next `Choreographer`
  callback before drawing and swapping, so a wait inside `eglSwapBuffers` does not by
  itself leave the next callback unposted at the next display vsync. The
  fixed-step simulation and the existing counters keep their meaning. If the
  native renderer cannot start, the bundled offline WebGL2 page takes over and
  can fall back to SVG.
- **Working avatar.** The header avatar shows the typing paws and the lit laptop
  screen while the agent streams. The two typing paws have rounded toes and soft,
  pearl-white fur at the wrists, and the same paws reach for the cup during the
  sip. Her hind paws stay hidden while she works. The resting paws keep their
  original art; they are hidden in the working pose and return when work ends.
  Both wrists stay clear of the screen through the typing cycle.
- **Chat character.** The chat system prompt adds Mera's baseline after the name,
  style and personality from `SOUL.md`: a pearl-white, violet-eyed, fox-eared
  female virtual pet companion who types on a small computer, is earnest and
  diligent, gets shy when praised, can get annoyed by rough handling, and is close
  to her 主人 while still able to disagree. These traits show in how she speaks,
  not in a pile of actions, and yield to `SOUL.md`, the person's settings and the
  safety, tool and truthfulness rules. `SOUL.md`'s default body and its sync stay
  unchanged, so existing accounts and custom characters keep working. The
  first-conversation greeting is a longer, three-part introduction in all 17
  languages. Mera describes herself as a little white fox who lives on the phone,
  explains what each ear listens for and what she can help with, and asks what to
  call the person. The greeting also says that her Linux sandbox and browser run on
  the phone, that files and photos come only from what the person chooses to share,
  that important steps are confirmed first, that conversations go to the configured
  model, and that nanoMuse Cloud sync can be switched off in Data controls.
- **Chat identity.** In ordinary chat, the assistant introduces herself by the
  current name in `SOUL.md`, or as Mera when no name is set. The model or service
  behind the chat is not the character's name. If you explicitly ask which model
  or service is answering, the assistant uses the information it has and says
  when it does not know. Existing custom names and personalities are unchanged.
- **Prompt Injection Assistant.** Open **Settings → Prompt Injection Assistant**.
  The options are saved on this phone and work independently. They are off by
  default and apply to new messages you send from chat on this phone. Tap
  **Save** under a field after editing the interval, city or custom text.

  **Revisit time reminder** can also be switched on or off from the chat's
  top-right **⋯ → More options** menu, below **Auto Compact** by default.
  In Settings, **Reminder threshold (hours)** accepts 1 to
  168, with 3 as the default. When the app returns to the foreground, it measures
  the gap since the last completed reply to a message you sent on this phone.
  If the gap meets the threshold, the first eligible new send adds a one-time
  reminder for the model.
  Opening the app alone does not send anything, and leaving it in the foreground
  does not count as reopening it. Drafts, retries, scheduled runs and remote
  messages do not trigger the reminder. The chat shows a read-only tool record
  next to the message you sent, not a separate message or a model tool call.
  The record stays visible in chat history, but the reminder itself does not
  become part of the history sent on later turns. Reopening again cannot repeat
  the reminder for the same completed reply.

  **Device time** and **City weather** each offer **Off**, **On-demand tool**
  and **Persistent prompt**. In tool mode, a model that supports tools can ask
  for the data when needed. In persistent prompt mode, the app adds available
  data to the request without asking the model to call a tool. Device time uses
  the phone's clock and time zone. Turning it off leaves the app's existing date
  information unchanged.

  Enter a city by hand for weather. The app sends the city name to Open-Meteo
  and uses the resulting city coordinates to get the current temperature and
  conditions. It does not read your device's location or ask for location
  permission. In persistent prompt mode, the app uses a fresh cached result and
  sends without waiting if there is none. If the city is blank or data is
  unavailable, chat still works without weather. An on-demand tool call that
  cannot get data reports it as unavailable.

  **Custom persistent prompt** has its own switch. Under **Custom prompt
  placement**, **After the persona** adds your text after the character
  description in the system prompt, before the conversation history. **At the
  bottom of context** adds it at the end of the current user message in the
  request. In either position it goes to your configured model without changing
  the saved message text or `SOUL.md`.
- **Drink requests in chat.** In an ordinary chat open on this phone, Mera can
  ask for a specific drink when the model supports tool calls. The card shows
  the drink's name and icon, and what approving it will do. If the backpack has
  a cup of that drink, *Serve from backpack* uses one without spending coins.
  Otherwise the card shows the price in game coins and *Pay and serve* buys
  the drink for her to have right away. Approval applies only to the action
  on the card; it cannot switch to charging coins if the stored cup is no
  longer available. Tapping *Decline* or leaving the request unapproved spends
  no coins and uses no stock. Ordinary chat adds the current drink, mood and
  coin balance to the end of the system prompt for Mera to use when relevant.
- **App updates.** In-app update checks and update prompts are off for Mera. Settings and Settings → About show the installed Mera version and build details without checking `nanomuse.cn` or upstream nanoMuse releases, and never offer to download the stock nanoMuse APK (whose plain version tag sorts above `1.0.12-mera.N`). Install updates manually from this fork's GitHub Releases. Tapping the version block on About still copies its build details.
- **First conversation.** The scripted opening still asks how to address the
  person. Once they confirm a name or nickname, or explicitly decline one, the
  conversation continues directly: Mera no longer asks what the person would
  like to call her, and no name card is shown. First-conversation progress that
  an older version saved at the naming step is treated as finished, so that
  step is skipped; an existing name in `SOUL.md` and the chat history stay
  unchanged. A name can still be changed later.
- **Checks.** The host JVM checks cover the chat-motion gate, the chat edge
  stretch and its rebound, the shared window refresh lease, the capsule timer,
  the bottom-layout slot cache, the native frame scheduler and the header
  drink's working and cancel conditions. Tool-index checks compare ordered overlays
  against the full-history implementation, including concurrent, empty and orphan
  overlays, and count history visits for text/thinking updates. The follow-layout
  checks count skipped geometry reads. These are correctness and operation-count
  checks, not Android frame-rate measurements.
  `node --test scripts/mera/avatar-frame-gate.test.mjs scripts/mera/avatar-sip.test.mjs`
  checks the bundled SVG page, not the native header renderer. It covers the
  avatar frame gate, the sip animation and the working
  avatar's typing-paw art, including the sip's reuse of the same two paws;
  desktop Chromium sampling of the packaged page confirms that parked idle
  frames stop their SVG callbacks and mutations with identical frozen pixels.
  Those checks do not measure Android WebView, keyboard-open time, dropped
  frames or presented frames. The native C++ and offscreen EGL suites are in
  [MERALAB.md](../MERALAB.md).

  To check the native header in chat and on the Ideas tab, run from
  `android/src/android` on a disposable x86_64 emulator (API 26 or newer):

  ```sh
  ./gradlew :app:connectedDebugAndroidTest -Pnm.abi=x86_64 \
    -Pandroid.testInstrumentationRunnerArguments.class=io.github.nanomuse.perf.ChatAvatarRenderingTest
  ```

  This checks that the visible header does not mount a WebView, and covers
  scrolling, taps, avatar visibility and animation pausing. It does not measure frame rates.

  On a fresh, disposable x86_64 emulator (API 26 or newer), run the real Compose
  chat fixture from `android/src/android`:

  ```sh
  ./gradlew :app:connectedDebugAndroidTest -Pnm.abi=x86_64 \
    -Pandroid.testInstrumentationRunnerArguments.class=io.github.nanomuse.perf.ChatComposeFrameLoadTest
  ```

  It needs the Android build toolchain and native/AAR dependencies, including JDK 21,
  SDK 36, NDK 27.2 and CMake 3.22.1. The fixture opens the real `ChatScreen` with 24
  local short-message turns in an in-memory database, sends no model request, and
  checks message anchors while scrolling to stable keys through history and back.
  It reports window `FrameMetrics.TOTAL_DURATION` count, p50, p90, p95 and maximum
  after warmup, with unknown delay reported separately. Zero samples invalidate the
  measurement. Compare repeated baseline and candidate runs with the same emulator
  image, density, renderer, animation settings and build type. These diagnostics are
  not continuous-gesture FPS, real-device high-refresh evidence or a performance
  threshold. They do not cover streaming, tool updates, keyboard motion or pointer
  follow behavior. On a physical device, check those interactions, late content
  growth and edge stretch separately with the system frame timeline; also check tab/drawer/navigation
  transitions, idle, background/resume and battery saver. Record the device, Android
  version, build type and display settings rather than inferring presented frames
  from the requested refresh rate.

The rest of this page is the Android documentation shared with nanoMuse; where it
names the nanoMuse application id, the `nanomuse://` scheme or the rebranding
script, the values above apply. This branch does not run `scripts/rebrand.py`.

Bundled skills in Settings → Skills can be read, exported and switched off. Their name, content and files are managed by the app, so Edit, Update and Delete are unavailable. To customize one, export it and import a copy with a different name. The bundled `skill-creator` guide uses provider-neutral instructions.

Open **Settings → Permissions → Safety level** to choose Cautious, Balanced or
Unattended. Fresh installations start in Unattended. An update keeps your
previous safety level, and Reset All selects Balanced. If you enabled the
original Unattended mode in an earlier build, select it again to allow eligible
first-use actions.

Unattended tasks do not open approval or question cards. Only a missing
sign-in or verification code in a local task can prompt you to take over.
Payments, orders, deletions and steps requiring new permission stop quietly.
The agent can continue other authorized work and report skipped steps.

Screen tasks started in your chat use its safety level when Hands reaches a
button such as Send. Background screen selects where Hands operates. The task
reports what completed and which step needs separate permission, if any.

To check a permission without reading your data or opening a prompt, run
`status` with `android-calendar`, `android-contacts`, `android-location`,
`android-photos`, `android-notification` or `android-speech`. For example,
`android-calendar status` reports read and write access separately. `granted`
refers to basic Android access, such as reading events or posting notifications.
`not_requested` means the tools have no record of asking for that permission.
`not_granted` means they asked and access is currently off. Neither means a
permanent refusal. If a call fails, `scope` distinguishes Android from the
agent's own permissions and `fix` points to the relevant settings.

Turn on **Settings → Appearance → Conversation → Show message times** to see when
you sent a message or received a reply. Times are hidden by default. The last
seven days use relative times. Tap a time for the date, seconds and time zone.

You can drag the read-aloud button up or down between the chat header and the
bottom controls. A saved position in the way of the menu moves back into reach.

Scheduled tasks can start with the screen off. When the alarm fires, nanoMuse
requests a foreground service and continues loading settings and waiting for
connectivity after the alarm receiver returns. Android still controls background
execution and network access. If a run starts late, compare the alarm time with
the dispatch time in the `ScheduledTaskRecv` and `ScheduledAgentRunner` logs.

When a task sends a new message or reruns a saved one, it reports success only
after its own final reply is saved. It skips busy chats and unsent drafts.
If you deleted the selected message or sent another one after it, the rerun
skips that chat to preserve your history. Messages you send during the run
wait for a separate turn. If the task is interrupted,
check the chat before trying again: a tool may already have run.

Opening a new side chat with a default thinking level leaves it as a draft.
The first message saves the chat and the chosen thinking level together.
Mixed-language chat text follows the writing direction of each paragraph.
Code blocks stay left to right.

When preparing a chat, the app reads up to 6,000 characters of global memory and up to 4,000 per daily log, with 8,000 in total across the daily logs. The original files stay intact.

During screen tasks, the app keeps the four newest screenshots in the request.
Older screenshots drop out silently. If the 25 MB limit leaves out one of your attachments,
the app tells you once for that picture while the chat is open.

On a background screen, Hands checks keyboard isolation before launching an app.
When typing in an ordinary field, Hands checks the value on the same field.
If Android cannot confirm it, check the screen before trying again or submitting.
The built-in browser reports an error when a field is read-only or rejects an edit.

The model sees every skill enabled for the current conversation, including its name, up to 1024 Unicode characters of its description and its actual `SKILL.md` path. Full instructions stay on disk until needed. Importing or updating a skill preserves its complete source, including license, allowed tools and nested metadata. Quoted and multiline descriptions are parsed as text; nested fields cannot replace top-level names or descriptions. File viewing shows the actual source, and editing a skill keeps its existing directory ID. Names without ASCII letters also receive a stable directory ID.

Fields already discarded by an older import need the original file or URL to restore them. Updating from that source keeps the existing skill's enablement and conversation overrides.

`android/` is nanoMuse for the phone: [OpenMinis](https://github.com/OpenMinis/OpenMinis)
1.13 (GPL-3.0): a native app whose agent runs **on the phone**, with a Linux shell, a
browser, MCP servers, skills and scheduled tasks inside the APK, with nanoMuse's own
identity, design and features on top. Everything of nanoMuse's lives in
`io.github.nanomuse.*`; edits inside OpenMinis files are marked `// nanoMuse:`. The
application id is `io.github.nanomuse.app` and the URL scheme the system knows the app by is
`nanomuse://`, so a phone that also has OpenMinis installed never has two apps claiming one
scheme; inside the app, links stay `minis://…` (upstream's vocabulary, shared with the sandbox,
the system prompt and the model), a `nanomuse://` link arriving from the system is read as its
`minis://` form, and every link of the app's own that the app opens itself is addressed to
`MainActivity` by name, never resolved by the system
(`io.github.nanomuse.deeplink.OwnScheme`). The sandbox's offload socket, the abstract socket
proot talks to the app through, is the app's own too: `io.github.nanomuse.app.native-offload`
rather than upstream's `native-offload`, since abstract sockets are one namespace for every
app on the device and whichever app bound the shared name second would die at start; when
even that name is still held by a previous process of ours, the server binds a per-process
name and tells proot that one (`io.github.nanomuse.sandbox.OffloadSocketName`). The
history of this choice is in [roadmap.md](roadmap.md); what came before it (a WebView
around a Python server, two APK flavours) is kept as a design record in
[archive/android-python-line.md](archive/android-python-line.md) and is not what you
download today.

One APK, one architecture: `nanoMuse-<version>-arm64.apk` (arm64-v8a, Android 8.0 / API 26
or newer, `targetSdk` 35). Every release is signed with the same key, so a newer APK
installs over the old one and keeps its data. No Play Store listing: *Settings → Version* shows
the installed build next to the newest release (`nanomuse.cn/dl/index.json` first, this
repository's GitHub Releases second: *Latest 0.1.x, you have it* / *0.1.x is out, tap to
update*) and offers the download. On the Mera branch these checks are disabled and both places show only the installed version.

In **Settings → About**, tap the version to copy the build number, build type,
source revision (when available) and signing certificate fingerprint. Keep the
installed app if Android reports a different signature.

An in-app update checks the published SHA-256, package name, version and current
signer before opening the installer. If verification fails, tap the status to
check again. If Android asks for permission to install apps, return and tap
**Install** again. The app checks the file again before installation. To test
a new build with the same version name, open the signed APK manually.

When you retry a long chat with nanoMuse Cloud for one turn, the summary uses
that turn's model. The saved model stays the same. On the background screen,
Hands checks the destination window for payment steps even when the foreground
app has not changed.

## Install

1. Download `nanoMuse-<version>-arm64.apk` from the
   [latest release](https://github.com/nano-muse/nanoMuse/releases/latest). Verify with
   `sha256sum -c nanoMuse-<version>-arm64.apk.sha256` if you like.
2. Open it. Android asks once to allow installs from your browser or file manager.
3. **Sign in.** The first screen is the account: a phone number or an e-mail address,
   a code, or a password once you have set one. It is what lets your devices work as one
   ([hub.md](hub.md)) and brings a model to start with ([cloud.md](cloud.md): a free pool per
   account (¥10 at the time of writing) and more for each friend invited, and for them,
   once the friend makes a first request; the app prints the relay's current figures; then [your own key](own-key.md)). Then choose which model answers: the account's
   own, or a key of your own (any OpenAI-compatible endpoint, or the OAuth sign-ins the
   app ships with). Four models are set, not one, and they live on one page, **Settings →
   Models** (the card at the top of Settings opens it): **Chat**, the model that talks with
   you; **Operating the screen**, the one that looks at the screen; **Making pictures** and
   **Making clips**. The hosted chat model is `deepseek-v4.1-flash-1017` and the hands use `qwen3.5-397b-a17b`. Version 1.0.10 uses the [Cloud web tools](cloud.md) for hosted pictures and character video.
   Each row shows `<provider> · <model>` and opens a picker: the *nanoMuse Cloud* group first
   when signed in only on rows its live menu covers, then one group per provider of your own
   with only the models that fit the row. A group shows eight models until you tap *Show N more* (the catalogue's default
   for the row first, then the one in use, then the rest as the provider lists them); past
   eight models in all, a *Search models* field above the groups filters every group live by
   id or name, and *No model matches* says when nothing does; the search and the opened
   groups survive a rotation and the trip through *Add a provider*. A chat pick there, or in the
   chat's own `•••` menu, is the default for new chats and moves the main chat
   (*Applies to the main chat and to new chats; a side chat keeps its model.*); a side
   chat already open keeps its model. The other three pickers
   open with *Automatic* (*Currently nanoMuse Cloud · qwen3.5-397b-a17b* for screen
   operation, for example), which forgets a choice
   made there and lets the row follow the order below again. Signed in, the page opens with
   one switch, *Use nanoMuse Cloud models*: off, the account leaves every picker and the
   automatic order, no side call (titles, memory or screen operation) runs on it, and only the
   *Use nanoMuse Cloud this time* button on a refused turn does; the sign-in stays for sync and
   your devices. If the chat model is still the account's at that moment, the Chat row moves
   to your first own chat model (the catalogue's default for that provider), as every client
   does, and the page says *Applies to the main chat and to new chats*. Switching off is
   refused with one sentence while the chat model is still the account's and you have no
   chat model of your own, since nothing else could answer: the switch stays on and *Add a
   provider of your own first; with nanoMuse Cloud off, nothing else could answer.* appears
   under it. The Cloud provider's own page (Settings → *Manage Providers*) follows the same
   rule; a provider of your own switched off there while the chat ran on it hands the chat
   to the next source, and when none is left a send says *No model can answer right now.
   Choose one under Settings › Models.* A phone with a key of
   its own works signed out: the welcome page offers *Use your own API key instead*. Running
   everything yourself with no account at all is the runtime's `cloud.required = false`.
4. Optional: the two permissions that let the agent use your phone's apps (skippable and
   revocable). *Settings → Hands* keeps its row for the screen model, which opens the same
   picker; *More picture and clip options* at the foot of the Models page is the old *Image &
   video models* page (typing a model name, what stops without each model, re-checking which
   video models a key can use), also at `minis://settings/media`.

**Use it for.** When a provider of your own is saved, a new one or a key added to one that
had none, a card asks what this key should handle: one switch per capability the catalogue
gives the vendor (chat, operating the screen, making pictures, making clips), all on. *Use
it* switches the ticked rows to this provider, each on the catalogue's default for that job
(`defaults.chat` and friends in `providers.json`), or on the first model of its list that
fits when the default is not there; *Not now* changes nothing, and so does an unticked switch.
The other model choices stay as they are. The page is the place to change it later.

**When you have not chosen.** Chat is the relay's recommended model when signed in, else the
first provider of your own. The screen, pictures and clips follow the chat provider when it is
a provider of your own with that capability (its catalogue default); else the relay's model
when signed in and its live menu offers that job; else the first provider of your own that
can. Version 1.0.10 uses the [Cloud web tools](cloud.md) for hosted pictures and character video. A choice
always wins, and nanoMuse Cloud never steps in front of a provider you chose. When a model of your own fails,
nothing falls back on its own: the error card gets *Use nanoMuse Cloud this time* (signed in
only) for a chat or screen turn, which runs that one turn on the relay's chat model and
changes no row. Failed media has no Cloud retry; choose or fix a provider of your own.

**Your own relay.** The sign-in screen talks to nanoMuse Cloud unless you tell it
otherwise: *Use a different server* under the sign-in form takes the address of a relay
you run yourself ([cloud.md](cloud.md), `cloud/docker-compose.yml`), *Check* asks its
`/healthz` and shows the version it answers with, *Use this server* keeps the address
across launches. `https://` is required for anything outside your own network; plain
`http://` is accepted for an address on your own network, judged by the same rule as a
model server's (below: the private ranges as parsed addresses, `localhost`, a name without
a dot, a `.local`, `.lan`, `.home`, `.internal`, `.home.arpa`, `.localdomain` or `.ts.net` name). Settings → Account shows *Server: `<host>`* with *Change*, which signs the phone out first: the key it holds belongs to the
server that issued it. Everything the app does with the account (sign-in, the hub, sync,
usage, the model menu) goes to that address.

## What the phone does

Give a goal a deadline when creating it, or edit the date in Goals. The Feed shows one approaching or recently missed deadline with its next unchecked step. Mark the step done, open the goal, bring the card back tomorrow or dismiss that deadline. These cards work offline. The separate local notification is on by default unless you previously turned it off in Feed settings. With system notifications allowed, it can point you back to the Feed during the day without putting the goal title on the lock screen. Android controls alarm delivery.

To write your first post, open the sliders in Feed, enter a topic such as “What should I check before a bike ride?” and tap *Write it now*. This saves the edit and asks your configured model for a short checklist using only the topic and language. You can do this even with no chats or goals and with the daily routine off.

The daily Feed can also prepare a draft, checklist, brief or question. An active goal or a concrete upcoming commitment in a recent diary entry can give it a subject. A separate related note or preference supplies a detail. For example, a note about tomorrow’s factory visit and a preference for printed checklists can become a packing list. Open the card to check its sources. The scheduled run can add one preparation per day. Select the text to copy it or choose Discuss. The preparation call has no tools.

*Use recent chats for Feed* is on by default in Feed settings. An earlier saved choice to turn it off stays off after an update. It starts with new messages you send in chats where memory is enabled; protected chats are excluded. For example, mention that you promised to send the museum a visit request on Friday and save a separate preference about step-free access. The Feed can use both to prepare an inquiry. If you change the date, cancel, or say you already sent it, it checks the updated chat before showing the card. A dated commitment can still surface in the week it is due when you mentioned it the previous week. You can turn the setting off at any time.

Chat check-ins are on by default. They work locally with new commitments you type in unlocked, memory-enabled chats. Turning them off in Feed settings saves that choice for this account, including across updates. Using those chats for model-assisted Feed preparation is a separate choice. On the day it is due, nanoMuse can ask how it is going and offer help in the chat where you made the commitment. You can answer there. It checks locally, after at least an hour since the commitment or its latest change. It can send one message per account on this phone per day between 09:00 and 20:00. If Android notifications are enabled, tapping the notification opens that chat. If you are busy, return to the home screen and answer in the same chat later. Battery restrictions can delay the background check.

With *Message me when busy times in my visible phone calendars change or overlap* enabled in Feed settings, Android can follow your calendar even when you have never mentioned an event in chat. Allow calendar read access. On this phone it first records the busy times in the next 48 hours without sending a message. If a new overlap appears or a previously observed one-off event moves, it can ask you about the actual times in your main chat. It uses visible calendars, skips all-day, free, cancelled and declined events, and does not read titles, notes or guests. Calendar and chat check-ins share the same daily limit. The main chat must already exist, have chat lock turned off and have been idle for at least 15 minutes. Android schedules the next check about 30 minutes later during delivery hours and can delay it to save power. Turning the calendar option off clears the saved times.

Shell progress updates preserve text beyond a shorter rewrite. Terminal color and title codes are removed before those updates, so they cannot leave escape fragments in the output.

The shell reads each script in full before running it. An unmatched quote returns a syntax error instead of waiting for more input.

If a shell command times out or you stop it, the next command in that chat starts in a fresh shell. Your workspace files and the environment variables saved in Settings are still available. Changes made with `cd` or `export` in the previous shell do not carry over. A process started by the command may still be running, so check its progress before retrying.

The agent's system prompt keeps its safety, tool and phone-operation instructions in a stable
prefix. Session-dependent material (skills and MCP metadata, model/device state,
conversation-specific steering, memory and `USER.md`) is appended in a deterministic suffix, with
the date, language and available-model count in its final runtime-context section. Updating memory
or crossing into a new day therefore leaves the static prefix available to providers that support
prefix caching.

The phone budgets each request against the active model's context window, including a smaller
window configured for its model group. `ContextBudget` reserves the smaller of the requested
output limit and `max(4096, 15% of the window)`, bounded by the window itself. It then subtracts
system instructions and tool definitions to find the space available for conversation history.
Old tool content is eligible for offloading at 75% of that space; summarization starts at 90%,
and maintenance aims for 50%. The fixed prompt is added back to each threshold. These are
maintenance watermarks: the actual output limit is calculated separately from the space left
by the outgoing request. There is no universal 32k compaction limit.

Context checks include ordinary message text, structured content, summaries, reasoning sent
back to the provider, system instructions, tool definitions and images. Non-ASCII text has its
own estimate. Successful responses calibrate that estimate up or down gradually; calibration
is saved separately for each provider configuration and model and survives **Continue** or an
app restart. For an unchanged request prefix, the latest reported input usage takes precedence,
with an estimate added for new messages. Changing the provider, instructions, tool definitions
or old content invalidates that usage anchor. Invalid usage samples are ignored. Estimates for
new or rewritten input are still heuristics, not the model's own tokenizer. Native audio uses provider-reported accounting rather than treating its base64
transport as text. Requests are measured again after offloading or summarization.

Before requesting a summary, the phone can remove older reasoning from the outgoing request
and move older tool results and large tool arguments to files the model can read. It protects
the latest user request and, normally, the latest three tool iterations; under tighter pressure,
it keeps at least the latest iteration. A single oversized result in that latest completed
iteration can be saved to a file while its call, reasoning and result reference remain paired. A failed file write
leaves the original content in place. If summarization cannot make enough room, eligible older
tool steps can also be archived with a file reference. Saved conversation history retains its
original messages. Removing reasoning and replacing older history with a summary are lossy:
the model no longer receives every original detail on each call.

### Compact a long chat {#chat-compaction}

- Use **Compact now** in the chat menu to summarize older history without sending a new
  chat message. **Auto-compact**, under **More options** in the default menu, lets the app
  attempt a summary as an outgoing request approaches the active model's limit.
- With auto-compact off, the capacity prompt offers **Compact & Send** for this turn or
  **Compact & Enable Auto-Compact** to remember the setting. **Send once without compacting**
  skips model summarization for this turn. It is offered only if the app estimates the
  request still has room. Local trimming and the outgoing capacity check still apply.
- The compaction panel shows its current stage. Expand it to see the segment, characters
  received, time since the last update, and continuation and retry counts as available.
  **Stop compaction** cancels the current work. If a saved checkpoint is still valid,
  **Resume compaction** picks up the summary work from saved progress and may make new
  model requests to finish it. It does not resend your original chat message or rerun
  the original answer. A new **Compact now** starts a fresh summary attempt. Closing the
  interruption panel discards the saved progress.

Generating a summary does not guarantee that it can replace the original context. If the
summary and the messages kept with it are not shorter than the original, the panel reports
**Summary generated but not used** and keeps the original context. When both estimates are
available, it shows the before and proposed token counts. These are estimates of conversation
context, including the summary as it would be sent and any images, but not fixed instructions
or tool definitions. They are not model-reported usage. This result is distinct from an
interrupted or failed summary. If the outgoing request still fits, the turn can continue
without a new summary. Requests that cannot be reduced enough are blocked.

When only the calibrated estimate crosses the reserve and the uncalibrated estimate still
fits, the run can make one request to check the estimate. A run can attempt automatic summarization up
to three times. Each summary attempt can make up to six model calls, times out after 120
seconds without a stream chunk and has a 900-second limit covering segments and retries.

For a smaller model window, the app recalculates how much history fits after setting aside
room for instructions, the current task, the previous summary and the new output. It can
split a single long history entry. Checkpoints are stored on the phone and can be reused
only for the matching conversation, model, task and history while they remain valid.
Only a complete, accepted summary replaces the previous one. The saved messages stay intact.

For side chats, an incomplete title response falls back to the opening request. Opening a
chat whose title was saved as a JSON fragment repairs it locally when a prompt is available.

A summary separates background and completed work from the current request, its unfinished
steps and the next action. When no task is active, those task sections say so instead of
reviving old requests. After summarization, the app can include some older messages alongside
the summary, but only within the active model's budget and using part of the space actually
freed by the summary. If including older messages prevents a reduction, the app checks the
summary with only the required history, without asking the model for another summary. The app
uses the same replay rules for newly saved summaries when reopening the chat and preparing
later requests.
Messages after the summary's cutoff are not replaced by the summary. For a long task, the
checkpoint replaces covered older steps while the full user request, its attachments and recent
complete tool iterations remain. If required history alone is too large, the capacity check
still decides whether it can be sent. Structured follow-ups and attachments also carry the summary.
Notices follow the app language. This Android loop is independent of the Python runtime's
task budgets.

Reopening or refreshing a conversation replaces its restored model history instead of appending another copy. Restoration converts raw database rows in bounded pages under one read transaction and keeps only small row headers for checkpoint recovery; tool output strings are shared with the parsed model history. Compaction validates persisted anchors with an ID-only query. The saved transcript remains intact. Automated chat actions wait for restored history within their existing five-second readiness budget and refuse before attaching files or dispatching if it is not ready. Home ideas and goals use the existing not-ready notice without starting their flow. The UI and unsummarized model history still grow with a conversation; loading older UI content directly from disk is separate work. These changes reduce duplicate memory use but do not establish the cause of a device freeze or reboot.

In the Android terminal, `minis-sessions-cli usage --id <session_id>` lists saved assistant
messages by time, with the model and token counts when available. It omits message text, tools
and reasoning content. Use `--offset` and `--limit` to page through the results. `--start` and
`--end` take inclusive local dates in `YYYY-MM-DD` format. Invalid dates stop the query.
For Codex, `latestContextTokens` is the total input including cache hits, `inputTokens` is the
uncached input and `cacheReadTokens` is the cached input. Missing counts are unknown.
Reasoning tokens are part of output. The message count cannot tell you how many requests or
retries ran. Only your own visible, unprotected chats are available while the app is unlocked.

`PromptDiet` shortens the `browser_use` schema descriptions while keeping every action and
parameter, and condenses the `minis-*` paragraphs in the Android tools section. Each CLI's
`--help` provides its full usage instructions.

With the default thinking rules, Qwen3.8-Max summary requests explicitly send `enable_thinking: false`. Omitting that
field leaves the provider's default in control even though the app requested thinking off.
The switch is documented in [Alibaba Cloud's thinking guide](https://help.aliyun.com/zh/model-studio/deep-thinking).
A timeout still does not identify whether the delay was in the network or at the provider.

While a turn has no first token yet, a small line sits under the typing dots (`NmWaitLine`):
nothing for ten seconds, then *Waiting for the model, 15 s so far* with *Cancel*; and when
nanoMuse Cloud has said the request is waiting for one of its provider slots (relay 0.31
sends a chunk with no `choices` and a `nanomuse: {phase, ahead}` field every five seconds,
[cloud.md](cloud.md#protocol)), *3 ahead of you* or *You are next* instead, as soon as that
is known (`NmStreamStatus`, one marked line in `OpenAIProvider`). Each step of a tool-using
turn counts its own wait.

| | |
| --- | --- |
| **The agent, on the phone** | A sandboxed Alpine Linux, a real shell, files, a browser, MCP servers, skills in the Agent Skills format, memory, scheduled tasks; approvals before deleting, sending or paying. The model is the account's or your own; with your own key the chat itself goes from the phone to that provider and never through the project's relay, and from 1.0.7 the finished turn is added to your account's record afterwards (the model's id and the turn, never the key) so your other devices have it ([cloud.md](cloud.md#the-record)). |
| **Hands** (`hands/`) | With *Hands* on and the accessibility service enabled, the agent looks at the phone's screen and taps, types and swipes in its apps: the last rung after APIs, fetches and the browser. In the default foreground mode, a stage over the app shows where it is about to tap and a capsule with the step and **Stop**; a glow breathes along the screen's edges (blue working, amber waiting; 2.4 s in, 2.4 s out, like every working light on every client since round 9: nothing runs round the rim or slides down the screen, and the capsule's ring and bars breathe at the same pace; everything holds still under the system's reduce-motion setting); when a tap would send, post or delete, the capsule itself asks (**Allow** / **Deny**, the same request the chat card and the notification show), so you are not pulled back into nanoMuse (money is confirmed with the screen lock in the chat card; the capsule offers *Open* for that one); the capsule only ever answers its own request, never a shell or browser card of another conversation, and **Stop** while a card is waiting denies it and ends the run at once. Passwords and codes are always yours to type. `HandsLoopWatch` checks screenshot progress and short navigation cycles before input. Repeated proposals are blocked and persistent loops end as *infeasible*, as described in [Screen progress checks](#hands-progress). Every step's screenshot is written next to the run's trace under the session's `attachments/hands/<run>/`; the ten newest runs keep all of theirs, an older run keeps its trace and the last screen (the one the chat shows), and past 200 runs the oldest is removed (`HandsTraces`). [gui.md](gui.md) is the design record; the app's own hands are in `io.github.nanomuse.hands`. |
| **Reach** (`reach/`) | Your computers, from the phone: "say it on the phone, it gets done there" (a shell command, a file, the computer's screen, or a whole task for the nanoMuse running there). The way in is the hub (next row): install nanoMuse Desktop on the computer and sign in with the same account, and it is under *Account → Devices* within seconds, on any network, the only way since 0.1.24 (the local-network host script is gone). *Settings → Computers* lists the account's computers and says which account the phone uses, since a missing computer has nearly always signed in with another one. Approvals are decided on the phone before anything is sent. [every-device.md](every-device.md). |
| **The hub** (`hub/`) | Every signed-in device of the account meets on the relay's hub: the phone sees your computers, asks them to do things, gets their approvals as cards, and can be asked by them. A foreground service keeps it reachable in the background (Android 13+ asks for the notification permission for that). [hub.md](hub.md). |
| **Coding agents** (`ui/coding/`) | The Cursor, Codex and Claude Code sessions on your computers, seen and steered from the phone. [coding-agents.md](coding-agents.md). |
| **Account** (`ui/cloud/`) | Who is signed in, the password, every device holding a key, usage by kind and by model, the ways out. When the free pool is spent or past 80 %, the account page and the refused turn show the ways on: your own key, that is, the providers of the catalogue, the region's first (Alibaba Cloud Bailian for people in mainland China: the UI in simplified Chinese, a phone-number sign-in, or the relay saying so; OpenRouter and OpenAI everywhere else), each saying what it covers; a subscription you already pay for (ChatGPT, Claude, Kimi, OpenRouter sign in instead of a key); and an invitation. See [Your own key](#your-own-key) below. A phone shows and syncs the signed-in account's conversations only: since 0.1.40 every chat has an owner, synced or not, and a sign-out asks *Keep this account's chats on this device* (off by default: the account's chats, memory, feed, goals, routines and face leave the phone; on: put aside until it returns); deleting the account removes all of it; a key the relay refuses (`401 bad_key`) puts the account's data aside as *Keep* would and the sign-in page says so until the next sign-in; only `401 account_deleted` removes it; signed out, only the chats made while signed out show ([sync.md](sync.md)). |
| **The browser handed over** (`browser/`) | A page that needs you (a login, a verification code, a payment, a CAPTCHA) is handed over instead of described: `browser_use`'s `hand_over` action opens the agent's own tab (same WebView, same session) in the browser sheet with the agent's hold released, a **Your turn** card above the composer says what the page asks of you with *Open the page* and *Done, continue*, the sheet carries the same line and button, and the tool call waits for *Done* (fifteen minutes at most) before the agent goes on from the page as it is. `io.github.nanomuse.browser.BrowserHandOver`. |
| **Connectors** (`connectors/`, `ui/connectors/`) | The services the agent can be let into: the desktop's catalogue of 78 remote MCP servers (Notion, Linear, GitHub, GitLab, Slack, Stripe, Miro, …), shipped as `assets/nanomuse/connectors.json`. The only Settings row for all of this is *Connectors*; the upstream MCP editor (by address, by command, imported JSON) is *Your own servers* at the end of the page. Open servers add with a tap; a key service takes the key; an OAuth service runs the MCP authorization flow (discovery, dynamic client registration, PKCE in a Custom Tab) and the token goes into the entry's `Authorization` header for the in-guest MCP client, refreshed at app start; a service whose authorization server registers no clients (`clientIdRequired`: GitHub, Slack, Discord, Asana, HubSpot, Render, Bitrise, PagerDuty, Box) asks for an OAuth client ID and any client secret required by the provider, registered on the vendor's developer page with the app's callback address, which the sheet shows and copies. A connected service is an MCP server entry under the same id; *Your own servers* manages it too. What is connected is shared with the account's other devices through the relay profile, the entries (id, label, address, kind of auth, which device, when), never a token, so the page also lists *On your other devices*: a service connected on the desktop shows as *Connected on <device>. Sign in here to use it on this phone*, one tap into the same sheet. |
| **The chat, plain** | While the agent works, the line under its avatar names the step under way (*nanoMuse is using Shell*, *Writing the reply*, *On it: book the table*), never a state of mind. The tool pills, the Computer sheet and the floating step bar are **on by default** since 0.1.37; *Settings → Appearance → Show the agent's steps* turns them off. With them on, a finished step reads *nanoMuse used Shell · Done*, and its sheet closes on ×, swipe or Back. |

By default, the chat sits on the same canvas as the pill bar, the menus and the drawer: pure black in the
dark theme, pure white in the light one. Your messages are white pills with black text (black
pills with white text in light), the agent's replies sit in a pill a shade off the canvas
(`#1C1C1E` / `#F2F2F7`), and the send button and the scroll-to-latest disc are white with a
black arrow (inverted in light); there is no blue in the conversation apart from links. The
header is not a bar but a scrim: the conversation scrolls under it and dissolves into the
canvas, and a second fade appears at the top edge while you read older messages. The palette
is upstream's `com/openminis/app/ui/theme/ChatColors.kt`, written by `scripts/rebrand.py`.

The message composer stays above the floating navigation pill, and the pill is as wide as the
composer (the same 16 dp margins; 420 dp at most, centred on a wider screen), so the two
capsules stack with one edge. While the agent uses tools,
the step bar sits above the composer; the latest message and tool pills can scroll fully
above both. The conversation still scrolls behind the navigation pill for its frosted blur.
The spacing follows the actual footer height when the composer expands or a tool preview
or approval card appears. The approval card itself takes at most two thirds of the screen:
a command longer than six lines is folded behind *Show all*, the description and the
preview scroll in the middle, and Allow and Deny stay in view at the bottom. When reading
older messages, a slightly lighter fade follows
the composer's rounded outline. Live browser controls hide it; historical tool pills and
other tools keep it. In dark-mode home and side chats, the selected chat background surrounds the navigation
pill and fills the gap below the composer. The default is pure black. Its glass stays open to the scrolling content
for live frosted blur. Other tabs keep their navigation appearance. With the keyboard
open the composer sits on the keyboard and the pill is behind it. The Feed, Ideas, Goals and
Library lists end above the pill as well, so their last row is never under it.

Consecutive tool steps appear together when the assistant has only sent whitespace between them. Text before or after a step keeps its Markdown formatting, including when you reopen the chat.

In replies, a line like `#123` or `#topic` stays plain text. Use a space after the `#` for a heading, as in `# Notes`.

While a reply streams, scrolling towards older messages pauses automatic following immediately.
New text, tool cards and keyboard layout changes do not resume it. Use the down-arrow
button, scroll back to the latest message, or send a message to follow the conversation again.

The web console of the same account is at the relay (`/app`), the desktop app in
[desktop.md](desktop.md); the phone, the desktop and the web share the design language
described in [brand.md](brand.md).

**Settings → Appearance → Chat background** offers Default, Warm, Blue, Green and Purple.
The choice applies immediately to all chats on this device and is kept when the app restarts.
Each color follows the app's light or dark mode; the header and footer fades and the area
around the navigation pill follow the same background. Choose **Default** to restore the
original canvas. Message bubbles, text, accent colors and other screens keep their existing
colors. Background images, gradients and theme imports are not included.

Under **Settings → Appearance**, the font-size labels for **Chat Input**, **Message Text** and **App Base** follow the app's language.

## Announcements

Official service announcements appear in a separate card below the main chat header. Tap a card to read it or close its prompt. Settings → Announcements shows all current notices, including ones you dismissed. Dismissal is saved for the selected relay, account and announcement revision. An updated notice can appear again.

The app checks the selected relay on launch and when returning to the foreground, at most once every 15 minutes. Refresh in Settings checks immediately. A failed refresh keeps cached, unexpired notices and does not interrupt a conversation. Notices are plain text, never conversation messages or model instructions; a link opens only when tapped. The app lock also protects this screen.

## Public sources on this phone

Open the Feed settings to follow a public source on this phone. Android checks when the app is open and when a scheduled job gets network access. A new issue, paper or feed entry can start a conversation, including when your computer is off. [Public sources and reminder settings](app.md#following-public-sources-over-time)

## Your own key

**Gateway logs.** If you use a custom OpenAI-compatible API key provider, save the base URL
first. In **Settings → Manage Providers**, open the provider and turn on **Send a chat ID to this
gateway**. The default is off. Chat Completions and Responses requests for a saved chat then
carry an opaque `X-Session-Id` for that provider on this phone. It stays the same across restarts
and does not include the chat title or local ID. Turning the switch off or changing the endpoint
clears the setting. The label does not follow redirects to a different URL. This option is not
available for nanoMuse Cloud, OAuth or Azure.

The vendors the app knows are one file, `assets/nanomuse/providers.json`, a copy of the
runtime's `nanomuse/llm/providers.json` written by `node scripts/providers-json.mjs`, the same
catalogue every client reads ([own-key.md](own-key.md)). Each entry says where the endpoint is,
where a key is made, which sign-ins it has, where it signs people up (`cn`, `global`) and what
its models can do: `chat`, `vision` (the hands' screen), `image` (pictures), `video` (clips).

**The card.** When the allowance is spent or nearly, *Use your own model key* lists the
catalogue, the region's vendors first: Alibaba Cloud Bailian on the mainland (one key covers
all four; it signs up accounts from mainland China only), OpenRouter and OpenAI elsewhere;
then the rest, three at a time behind *More providers*. Every row says what the vendor covers
(*chat · screen · pictures · clips*); *Add* opens the provider form pre-filled with its name,
endpoint and `/v1` setting (`minis://settings/providers/add?preset=<id>`), *Get a key* opens
the vendor's key page. No vendor is recommended. *A subscription you already pay for* lists
the vendors whose plan signs in instead of a key: ChatGPT (OpenAI's Codex OAuth), Claude,
Kimi (a device code) and OpenRouter; *Sign in* opens the same form on the sign-in button
(`?preset=<id>:oauth`), which runs OpenMinis' own `OpenAIOAuthManager`, `ClaudeOAuthManager`,
`KimiOAuthManager` or `OpenRouterOAuthManager`. The ChatGPT row carries the line that
OpenAI's terms cover a ChatGPT plan inside OpenAI's own Codex, that other apps have had this
access cut off before (OpenCode, January 2026), and that an API key works if it stops.
Anthropic and Gemini open on OpenMinis' own provider types for them; everything else on the
OpenAI-compatible form. The Claude sign-in needs an identifier Anthropic expects at the start
of every request; it is read at build time from `app/provider-customization.properties`, which
is not in this repository, so the published APK does not have it. A build without it does not
list the Claude sign-in (not on this card, not under *Add a provider*, and `?preset=anthropic:oauth`
opens the API key form), and a Claude sign-in saved by an earlier build answers each send with
*This build cannot use a Claude sign-in. Add Anthropic with an API key instead.* rather than
closing the app (`io.github.nanomuse.cloud.ClaudeSignIn`).

When you sign in with ChatGPT, the model picker reads your account's Codex catalogue.
If it cannot refresh, it labels the saved or built-in list. The built-in list includes
GPT-6.2 Sol and Astra. GPT Image 2, GPT Image 2.5 Sunburst and GPT Image 2.5 Flare use
the separate image-generation tool in Codex. The account determines which requests succeed.

For direct Gemini chats, Android sends tool signatures back to Gemini even if you
chose a model alias. Parallel calls stay together when only the first has a
signature. For Gemini 3 and later, an older batch missing that first signature
and its results are included as text.

Tap **Details** on a red chat error banner to read, select or copy the diagnostic. For a
Gemini HTTP error the viewer retains up to 32,768 characters returned by the service.
If a local message cannot be saved, chat shows a setup error and restores the unsent draft.

**Where the list comes from.** The relay's `/v1/me` carries `spend.guidance` (relay 0.21,
[cloud.md](cloud.md)): the providers for the person's region in the relay's order, each with
what it covers, the plans one can sign in with and which clients they are for, the local
servers, the docs link and the honest line about the ChatGPT sign-in. `cloud/Guidance.kt`
parses it, `Ways.resolve` prefers it, and the card and Settings → nanoMuse Cloud read the
bundled catalogue only when the relay sent none (an older relay), so a vendor added on the
relay shows before the app is updated, and a provider the relay no longer lists is gone the same
day. A `429 allowance_exhausted` carries the same block beside the figures.

**What each covers.** The capabilities decide what the app offers (`cloud/Capabilities.kt`):
pictures (Settings → Models → Making pictures, `nanomuse-media image`) pick a
provider only among those whose vendor has `image`; clips among those with `video` that the
app can drive (Bailian's video API); the screen's model and its picker list only models of
vendors with `vision`. A ChatGPT plan signed in through Codex is chat and vision (the Codex
backend has no image or video endpoints), so it is never offered for pictures. A vendor the
catalogue does not know (a gateway, a relay of your own, nanoMuse Cloud) is taken at its
models' word, as before. When no configured provider has a capability, the page says so in one
sentence (*Pictures need a provider with image models: Bailian, OpenAI, Gemini or
OpenRouter.*) instead of failing.

nanoMuse Cloud's WizShot character video is made in its web form, which takes HTTPS links
for a portrait, an optional shot and a WAV voice sample. `nanomuse-media video` returns
that form and its requirements instead of accepting a local path and ending in a generic
`video_failed`.

**Which video models a key has.** Bailian's `/models` list names no video models, so the app
asks the host about each of the models this build knows (`VideoGen.KNOWN_DASHSCOPE_MODELS`,
Wan 2.2 Flash first) with an empty task that bills nothing, and remembers the answer for a day.
The *Video* picker offers that answer plus every model you listed on the provider yourself — an
entry whose name says video (`t2v`, `i2v`, …) or whose output modalities say `video` in its
details, whatever its name — as it is, probe or no probe. The remembered answer is asked again
as soon as the models to ask about change (an entry you added, a build that knows a newer
model), not only after the day is up. *Image & video models* keeps a field for typing any model
id. ([#508](https://github.com/nano-muse/nanoMuse/issues/508))

**When the provider cannot be reached** (`net/ProviderReach.kt`, `ui/chat/ProviderReachCard.kt`).
A failed turn whose error is the transport's (OkHttp's *failed to connect to chatgpt.com/… (port
443)*, *Unable to resolve host*, a TLS or timeout line) or OpenAI's *region not supported* is
shown as a card instead of the red banner: what happened, what helps (a VPN on this phone, the
proxy under *Settings → Network*, another provider with a key of your own), *Try again*, and the
raw line behind *Details*. The 401/403/429 whose bodies upstream's `mapHttpError` drops are
kept for a few seconds by `ReachSignal` (one `// nanoMuse:` spot in `OpenAIProvider`) and
written into the message as a canonical `nm_reach:` line, so an expired ChatGPT sign-in reads
*Sign in again* and a spent plan window reads *The ChatGPT plan has nothing left for now* with
OpenAI's own sentence and the reset time; a plain *Invalid API key* on a key provider stays
upstream's. The relay's `daily_cap` 429 is now read like `allowance_exhausted` and the card
says today's share is spent and comes back with the day. The allowance card also lists a model
of your own (Ollama, LM Studio, vLLM on a computer you own) and, for a signed-in account, your
computer: *@* and its name in the chat runs the turn there.

**When the relay refuses a turn** (`cloud/RelayRefusal.kt`, `ui/chat/RelayRefusalCard.kt`).
Every refusal nanoMuse Cloud sends is one plain sentence in the phone's language and the button
that fits, never a status code, the relay's JSON or upstream's *Rate limited*. The reply is
read where the body is still whole (`AllowanceSignal.noteHttpError`, through the same
`// nanoMuse:` spot in `OpenAIProvider`), stored in the message as a canonical `nm_relay:` line
and drawn by the card: `413 too_large` (also a proxy's plain 413 from the relay's host) → *That
message is too large for the model. Shorten it, leave out some attachments, or start a new
chat.* with *New chat*; `400 content_rejected` (the provider's content check declined the
words; also a provider's own `DataInspectionFailed` on a key of one's own) → *The model
provider's content check declined this request. Try different words, or start a new chat if it
keeps happening: the words it objects to can be earlier in the conversation.* with *New chat*
and *Try again*, and the compaction's split-retry (`ChatViewModel.shouldSplitOnError`) leaves it
alone, since the same words come back refused however small the request; `401 bad_key` /
`account_deleted` → *Sign in*; `403 not_invited` /
`account_disabled` / `signup_closed` → *Open Settings*; `429 too_many_in_flight` / `locked` /
`rate_limited` and `provider_busy` (with the wait from `retry_after`) → *Try again*; `404
model_not_offered` → *Open Settings*; `503 service_paused`, `sync_paused`, `hub_paused` and any
5xx or empty answer → *Try again*. `429 allowance_exhausted` and `daily_cap` keep the allowance
card; with `paused: true` (relay 0.22) its lead says the allowance is *paused on this relay for
now, not used up* and that what is left stays as it is. The sentences are
`NanoMuseCloud.describe`'s, the same ones the sign-in and account pages use, in all 17 locales
(`nm_cloud_err_*`). Unit tests: `RelayRefusalTest`, `GuidanceTest`.

**Settings → Network** (`net/OwnProviderProxy.kt`, `ui/net/NetworkScreen.kt`,
`minis://settings/network`). The HTTP proxy for own providers: host, port, optional user name
and password, off by default, on this phone only: the settings in `SharedPreferences`, the
password in an `EncryptedSharedPreferences` file of its own (`nanomuse_proxy_secrets`, the way
the provider keys are kept; a password a 1.0.3 phone saved in the plain file is moved over on
the first read). It is installed in
`MinisApp.onCreate` as the process's default `ProxySelector`, so every OkHttp client asks it per
request; it answers the proxy for the catalogue's hosts, `chatgpt.com`, `auth.openai.com` and
the custom base URLs of the provider instances (never the relay's, never a LAN address), and the
system's answer for every other host: the hub, the relay, the sandbox mirrors are untouched.
Provider clients carry `OwnProviderProxy.authenticator` for a proxy that asks for a password.
*Test* fetches `https://chatgpt.com/` through the proxy as entered and reports the status and the
milliseconds. Unit tests: `ProviderReachTest`, `OwnProviderProxyTest`.

Leaving sign-in or the Network page ends its pending request, even if the server has
started to answer but has not finished sending the response.

A stream that ends before its terminal frame, even after text has arrived, is a transient failure. The chat retries the current model request within its existing bounded retry budget. Partial tool-call arguments are discarded before retry, and no tool runs until that model response completes. This restarts generation rather than resuming an SSE byte offset. If every attempt fails, the chat keeps the received reply and shows an error with recovery controls. Stopping the turn cancels retries. The current OpenAI-compatible socket read timeout is 600 seconds; a shorter timeout may also come from a proxy or an older installed build.

## Voice input

Long-press a message and tap **Read aloud** to play that message even when automatic
reply narration is off. Muting speech or recording with the microphone suppresses playback.

System playback needs an Android text-to-speech engine. If none is visible,
**Settings → Appearance → Conversation** and the system voice picker say so. Search for
*text-to-speech* in device settings to enable or install an engine, or choose a provider voice.
`android-speak --status` distinguishes a missing engine (`no_engine`), a failed check (`probe_failed`)
and an engine that is not ready (`engine_not_ready`). If a newly installed engine stays
unavailable, restart nanoMuse and check again.

You can choose voice input and voice output separately from the chat model, including
models from different providers, using the voice groups and the voice picker.
For Alibaba Model Studio, `paraformer-realtime-v2` transcribes recorded speech through
the native DashScope WebSocket API. Read-aloud supports `cosyvoice-v2` through that API
and `qwen3-tts-flash` through the native HTTP API. The provider's selected region and
workspace are retained. The API key, model and voice must be available in that region;
the default CosyVoice voice is `longxiaochun_v2`, and Qwen uses `Cherry`.
Qwen TTS supplies WAV audio; the app requests that format and plays the returned file
without relabelling it as MP3. An explicit old CosyVoice `longxiaochun` voice selection
is normalized to `longxiaochun_v2`.

These adapters transcribe a completed recording or generate a reply's audio. They do
not provide a full-duplex voice conversation. Qwen ASR Realtime, Qwen TTS Realtime and
Omni Realtime session protocols are not supported by these voice controls. These
models are rejected before a provider request; read-aloud keeps its existing fallback
to the device's speech engine when provider synthesis fails.
See Alibaba's [Paraformer protocol](https://help.aliyun.com/en/model-studio/websocket-for-paraformer-real-time-service),
[CosyVoice protocol](https://help.aliyun.com/en/model-studio/cosyvoice-websocket-api) and
[Qwen TTS HTTP API](https://help.aliyun.com/en/model-studio/qwen-tts-api).

On Android 13 and later, continuous system dictation keeps feeding audio when the recognizer
starts its next segment. A write that fails on the previous segment's closed pipe cannot
disable the new segment's audio stream.

Provider voice input returns to idle when a silent session reaches its limit or a very short
utterance expires without enough speech to transcribe. A transcription already in progress
still delivers its result before the session finishes.

System voice input can prefer on-device recognition. If the phone has no usable on-device
service, it falls back to the default recognition service. A language error from that
default service is shown in the voice panel. A running on-device recognizer whose language
pack is unavailable still falls back once to the default service.

The voice detector releases its allocated recorder if recording cannot start or is cancelled
before capture begins. You can retry voice input without leaving that recorder allocated.

A segment that closes on silence is transcribed and the microphone stops, and that stop used
to free the voice detector's native object from inside its own callback, on the same thread,
while the detector was still running: the app died with a native crash the moment a take of
two seconds or more fell silent (1.0.8 fixes this; upstream OpenMinis 1.14 has the same
change). A stop from inside a callback now takes effect once the detector has handed the
frame back.

## Privacy and permissions

If you delete synced conversations on another device and start a new main chat,
Android keeps previously synced messages on the phone without uploading them again
when it reconnects. Only pending messages from the old main chat go to the new one.
If the main or a side chat is still missing, Android retries pending messages once
without restoring its old title or earlier attachments online. The name stays on
your phone. Renaming a side chat still syncs the new name.

Deleting the main chat itself clears its messages on this phone. The empty chat
stays local until you send a new message. It then starts a new synced chat
without copying the previous name or welcome message.

The relay keeps an account id, a masked identifier, usage counts and the agent's name and
look (so your devices match); of your chats, the record (every turn with the relay's models
in full, and from 1.0.7 the turns on your own key too, readable by your devices and by
whoever runs the relay, deleted from *Data controls* with one tap), conversation sync (on by
default when signed in, switched off under *Data controls*), and the training set only
while *Help improve* is on ([privacy.md](privacy.md), [cloud.md](cloud.md#the-record),
[sync.md](sync.md)); the first conversation says so in its fourth line. *Data controls* shows
what the record holds of your account (turns, those on your own keys, pictures) and how long
this relay keeps a turn. On the phone, API keys and the account key
are in `EncryptedSharedPreferences`, and so is the proxy password of *Settings → Network*
(since 1.0.4; on this phone only); since 0.1.40 the app takes no part in
the device backup at all (`allowBackup="false"`: chats, memory and keys never go to Google,
a reinstall starts empty and the account's chats come back through sync; the two rule files
under `res/xml/` are kept for the day the switch is turned on again). Hands needs the accessibility service
and the overlay permission, both optional and both revocable from the same screen (the first
run's Hands page asks for them under the app's mark, as the sign-in does); a
step that sends something (a tap on *Send*, or Enter in a message field of a messenger)
is approved one at a time, and *for this chat* answers stay bound to the app or address
they were given for. Another device of your account that wants to run, read or write
something on the phone (hub `shell`, `files`, `open`, `screen`…) is approved by the person
holding the phone first: *once* or *always for that device*, revocable under Permissions.
A path another device or the agent names (hub `files`, `nanomuse-media`, `nanomuse-pc put`)
is resolved inside the sandbox only (`io.github.nanomuse.sandbox.SandboxPaths`): `..` and a
symlink out of the rootfs lead nowhere, so the app's own private files stay out of reach.
The app allows plain `http://` only for addresses on your own network (the private ranges
`10/8`, `172.16/12`, `192.168/16`, the carrier-grade `100.64/10` Tailscale hands out, link-local,
IPv6 ULA, `localhost`, a name without a dot, and the suffixes `.local`, `.lan`, `.home`,
`.internal`, `.home.arpa`, `.localdomain`, `.ts.net`), a model server or a computer of your own,
and refuses it at the provider URL field for anything else (`io.github.nanomuse.net.LanOnly`).
The address is parsed before it is judged, so a public name such as `10.foo.example.com` is
not taken for a private address. The same rule decides whether a relay of your own may be
`http://`; nanoMuse Cloud and the hub to it are TLS only. The in-app web view is not exported
to other apps. Voice input through a provider's speech model keeps the microphone open only
while a recording is on: stopping or cancelling the recording closes the recorder at once, and a
cancelled recording's audio is dropped, never sent to the provider.

**What the record is told beyond the turn itself** (relay 0.31). A chat request to nanoMuse
Cloud carries, next to the device and the conversation, where the call sits: who started the
turn (`X-NanoMuse-Run`: you, a scheduled task, the feed's routine, a goal's check, a task
another device asked for through the hub), the turn's number in the conversation as the chat
counts it, the call's number within the turn, the screen task's run and step while the hands
work, and `X-NanoMuse-Platform: android`; a turn run on a key of your own goes up with the
same fields ([cloud.md](cloud.md#provenance); `io.github.nanomuse.cloud.Provenance`, read
from the chat's coroutine so a typed message, a retry, a routine's prompt, a hub task and a
hands step all say the same). While signed in, the phone also sends short records of what
happened around a turn (`POST /v1/events`, `io.github.nanomuse.cloud.ClientEvents`): what
the risk gate decided on each shell command, browser tap or screen step and how its card was
answered, each step of the hands and how the run closed, a turn stopped by hand or ended in
an error, and the two thumbs under the newest reply and the one question after a Stop
(*Why did you stop it?*, five one-word answers and *Skip*; a routine's or another device's turn
is not asked about). Codes and numbers only — the tool's kind, the risk's tier, who answered,
how long — never the command, the page, the screen or any words of the conversation
([cloud.md](cloud.md#client-events)); *Data controls*' delete removes them with the turns.

## Building it yourself

JDK 21 (what CI uses) and the Android SDK (Android Studio installs both); `scripts/android/env.sh` sets
the environment on a bare machine. The project is under `android/src/android`:

```bash
bash scripts/android/build-natives.sh   # once: proot, the Alpine rootfs and rclone.aar (NDK r27c, Go 1.25+)
cd android/src/android
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease      # signed with android/keystore.properties when present
./gradlew :app:testDebugUnitTest --tests 'io.github.nanomuse.*'   # our unit tests
./gradlew :app:lintDebug            # Android lint; the report is app/build/reports/lint-results-debug.html
```

Lint runs on a newer lint than AGP 8.7.3 bundles (`android.experimental.lint.version` in
`gradle.properties`): the Compose and lifecycle libraries ship checks the bundled one cannot
load. The upstream tree carries lint findings of its own; read the report for `io.github.nanomuse`.

`rclone.aar` is built with Go, which fetches its modules through Go's default proxy
(`https://proxy.golang.org,direct`); on a mainland-China network set
`export GOPROXY=https://goproxy.cn,direct` first, and `env.sh` keeps whatever you exported.

`scripts/rebrand.py` carries the version (`VERSION_NAME`, `VERSION_CODE`) and applies
nanoMuse's naming to the OpenMinis tree; `android/BUILDING.md` covers the native pieces.
Without a signing key the release build is signed with the debug key, which installs but
cannot update a properly signed build. To sign, create a key once and keep it outside the
repository:

```bash
keytool -genkeypair -keystore ~/.nanomuse-release/nanomuse.jks -alias nanomuse \
        -keyalg RSA -keysize 4096 -validity 10950
```

and put its four values in `android/keystore.properties` (git-ignored: `storeFile`,
`storePassword`, `keyAlias`, `keyPassword`).

The arm64 build checks the finished APK for the PRoot executable, its loaders and the Alpine root filesystem. If the check reports a missing file, run `bash scripts/android/build-natives.sh` from the repository root and assemble the APK again.

The build also checks 16 KiB ELF LOAD and RELRO alignment in the 64-bit native libraries,
including compressed libraries that `zipalign` cannot inspect. JNI, PRoot and Go/rclone
builds use explicit linker alignment flags, and `build-natives.sh` rebuilds cached PRoot
or rclone artifacts that fail this check. The legacy ARM32 PRoot loader is outside this
64-bit check. You can inspect an APK or AAR with
`python3 scripts/android/native_alignment.py <path>` from the repository root. Passing
alignment checks does not replace installation and runtime testing on a 16 KiB device.

If Android only says *App not installed*, the message does not identify the cause. With
an already-authorized ADB connection, `adb install -r nanoMuse-<version>-arm64.apk` reports
the package manager's failure code, and `adb shell getconf PAGE_SIZE` reports the device's
page size. Share those results and whether this is a first install or an update. Do not
uninstall an existing copy to diagnose an update failure, as that can remove local data.

The chat-only emulator build (`-Pnm.abi=x86_64`) excludes cached arm64 proot and Alpine root filesystem assets. Switching back to the default arm64 build includes those assets again; no cache deletion is needed.

### Windows with WSL {#windows-wsl}

On x64 Windows, use an x86_64 Ubuntu environment in WSL 2 for the complete build.
The native build scripts support Linux and macOS hosts, not Windows shells.
[Install WSL](https://learn.microsoft.com/en-us/windows/wsl/install) first if needed,
then open Ubuntu. Only this first command runs in an administrator PowerShell:

```powershell
wsl --install -d Ubuntu
```

Run the remaining commands in Ubuntu. Keep the checkout, SDK and caches in its Linux
filesystem, rather than under `/mnt/c`, and keep shell scripts as LF text:

```bash
sudo apt update
sudo apt install -y git curl unzip zip build-essential pkg-config openjdk-21-jdk-headless
mkdir -p ~/src
git clone --config core.autocrlf=false https://github.com/nano-muse/nanoMuse.git ~/src/nanoMuse
cd ~/src/nanoMuse
git submodule update --init android/deps/proot
```

Install [Go for Linux](https://go.dev/doc/install) and put its `go` command on
Ubuntu's `PATH`; the [Android workflow](https://github.com/nano-muse/nanoMuse/blob/main/.github/workflows/android.yml)
uses Go 1.26. Download the **Linux** Android SDK Command-Line Tools and follow the
[sdkmanager setup](https://developer.android.com/tools/sdkmanager), using
`$HOME/Android/Sdk` as the SDK directory. The executable must end up at
`$HOME/Android/Sdk/cmdline-tools/latest/bin/sdkmanager`. The SDK installed by
Windows Android Studio does not contain the Linux NDK executables this build needs.

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
export GOROOT="$(go env GOROOT)"
export GOPATH="$(go env GOPATH)"
export PATH="$GOPATH/bin:$PATH"
export GOTOOLCHAIN=auto

java -version
go version                         # must report linux/amd64
sdkmanager --sdk_root="$ANDROID_HOME" --licenses
sdkmanager --sdk_root="$ANDROID_HOME" "platform-tools" "platforms;android-36" \
  "build-tools;35.0.0" "cmake;3.22.1" "ndk;27.2.12479018"

bash scripts/android/build-natives.sh
cd android/src/android
./gradlew :app:assembleDebug --console=plain --no-daemon
```

The APK is `app/build/outputs/apk/debug/app-debug.apk` relative to the Gradle
directory. Copy the completed APK to Windows if needed; keep the build tree in Linux.

Gradle creates the debug signing key at `$HOME/.android/debug.keystore` inside
Ubuntu. Preserve that key outside the checkout if later debug builds need to update
this APK. It may differ from the key in your Windows home. A debug APK cannot update
an official APK signed with another key; use the release-signing instructions above
for your own release key.

If Kotlin runs out of Java heap, check the memory available to WSL with `free -h`.
On a machine with enough memory for both Windows and WSL, a build can raise the Gradle
and Kotlin daemon limits without editing the repository. For example, from the same
Gradle directory:

```bash
./gradlew :app:assembleDebug --console=plain --no-daemon \
  '-Dorg.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8' \
  '-Pkotlin.daemon.jvmargs=-Xmx6g'
```

These are optional heap ceilings, not minimum requirements. Choose limits that fit
the memory available to WSL and leave room for the other processes.


## Releases

`.github/workflows/android.yml` builds the debug APK on every change under `android/`
(the "debug APK · arm64-v8a" check). A release is made from a tag by
`scripts/release-apk.sh <version>`: it checks the version against `rebrand.py` and
Gradle, builds `:app:assembleRelease` with the release key, writes
`dist/nanoMuse-<version>-arm64.apk` and its `.sha256`, and with `--publish` tags
`v<version>` and attaches both to the GitHub release with the notes from
`docs/releases/v<version>.md`. Publishing refuses a working tree with uncommitted changes
and a commit that is not on `main`. A debug-signed APK never goes on a release, because it
could not be updated by a properly signed one. The `versionName` must match the tag,
like the Python package's version does.

## Where things are

| Path (`android/src/android/app/src/main/java/io/github/nanomuse/`) | Does |
| --- | --- |
| `cloud/NanoMuseCloud.kt` | The account: sign-in with a code or a password, the key in the encrypted store, `/v1/me`, usage, sessions, the localized error sentences; the relay's menu and its two defaults (`for: chat` / `for: gui`) |
| `cloud/Region.kt`, `cloud/ProviderCatalogue.kt`, `cloud/Capabilities.kt`, `cloud/OwnKeyPresets.kt`, `cloud/ProfileSync.kt` | Which region's vendors come first (mainland → Bailian, else OpenRouter and OpenAI); the own-key catalogue read from `assets/nanomuse/providers.json` and which vendor a configured provider is; what a provider covers and the one-sentence "unavailable" lines; the pre-filled provider forms (`?preset=<id>[:oauth]`); the relay profile (name, look, connectors) pulled and pushed |
| `sync/` | Conversation sync (contracts C7–C10): `SyncEngine` (what goes up and comes down; `owner` per mapping, the account's only), `ConversationSync` (when; `hidden`: the chats of another account, left out of `ChatRepository.observeSessions()`), `LocalChats`, the Room store `nanomuse_sync.db` (with the `session_owners` table of C12) |
| `account/` | Contract C12 (0.1.40, [sync.md](sync.md)): `AccountScope` (the rules: whose chat a session is, the account's key, what the lists leave out, what a refused key keeps (`keepOnRefusedKey`: everything, unless the relay says `account_deleted`); unit-tested), `AccountData` (applies them: every chat an owner row, `leave` puts the account's chats, memory, feed, goals, routines, face and preferences aside or deletes them, `enter` brings an account's back). The Library tab follows the same rule: it lists the workspaces of the sessions the chat list shows, so another account's files stay off a shared phone (`library/LibraryIndex.shows`, unit-tested) |
| `hub/` | `Hub` (state, device identity, settings), `HubClient` (the socket with backoff; a refused key is retried once a minute and shown as such, a replaced connection waits 30 s, a hub the operator paused waits two minutes and is shown as such), `HubService` (the foreground service), `HubActions` (what other devices may ask this phone; `stop {call | conversation}` ends a task the asking device started here, bookkept in `HubTasks`, unit-tested), `HubErrors` (failures in words) |
| `reach/` | `Computers` (the account's devices as the hub lists them, and the calls to them; no pairing and no tokens of its own since 0.1.24), the offload handler that sends work to a computer |
| `models/` | Settings → Models behind the screens: `ModelSlots` (the four slots, what each is set to and where that is kept, the groups a picker shows, `followPick` for the chat default, `applyProvider` for the *Use it for* card), `SlotOrder` (the resolution order and the catalogue default, pure Kotlin, unit-tested), `PickerList` (the picker's eight-row groups, their order and the search filter, pure Kotlin, unit-tested) |
| `ui/models/` | The Models page, the picker behind each row, the *Use it for* card (`minis://settings/models`) |
| `chat/CloudRetry.kt` | *Use nanoMuse Cloud this time*: whether the card offers it and the one-turn provider `ChatViewModel.retryLast` uses |
| `chat/RoutineWakes.kt`, `ui/chat/NmRoutineWakeRow.kt` | `ChatViewModel` marks the saved prompt of an accepted task with its routine name and time. The chat shows *Routine · 〈label〉 · 08:00*. Only this turn tells the model to open with the result of the routine. |
| `feed/` | The Feed: `FeedFlow` keeps the daily scheduled task and the conversation it writes in, which is the agent's working room and stays out of the drawer, the chat list and the main-chat fallback (`FeedFlow.hidden`, read by `ChatRepository.observeSessions()`, `MainChat` and the move-to sheet); `FeedStore` holds the posts, newest day first and, inside a day, the newest batch first with each batch in the model's order (a batch shares its `created` time; `FeedStore.DAY_ORDER`, unit-tested). The agent reads the posts, with `liked: true` on the ones you tapped, at `/var/minis/feed/YYYY-MM-DD/NN.md`: a read-only copy (`FeedSandboxScope`, refreshed before each shell command and on every like) rather than the app's own directory, since PRoot cannot bind a folder read-only and a like is the person's, not the agent's to change; a post without `liked` is one not reacted to, which the prompt says is not a dislike. When the task has written posts while the app is in the background, one notification names them and opens the Feed tab (`minis://feed`), in place of the generic "task done" notice with the model's text that up to 1.0.4 opened the conversation |
| `chat/TurnReply` | Which assistant message a finished turn produced: the last assistant row only when it follows the last user row and carries no error. The feed, the goals and the first conversation read the reply through it, so a turn that failed before its own reply existed hands them nothing rather than the previous reply (#637) |
| `net/ModelBlip` | The retry around the sandbox's `model_use` call: a network error, a transient error or a 5xx is tried again after one and two seconds, as the chat and iOS's bridge do; anything else is thrown at once. Also names a gateway's `HTTP 0` (its upstream gave nothing) as transient (#640) |
| `hands/` | The accessibility service as the hand, the stage and the capsule, the screen reader; `Hands.screenModel` picks the screen's model (chosen → the chat provider's own default when it sees → the model Cloud recommends for `gui` → the own-key fallback → a chat model that sees → the Vision Group) |
| `ui/coding/` | The coding agents of your computers |
| `backup/` | What nanoMuse adds to the upstream backup (*Settings → Backup and restore*, `minis://settings/backup`): under *Chats*, *Files in the chats* (on by default) can be turned off so the chats travel as messages only, each session's files listed in the package as tombstones and the other categories unchanged, which keeps a 1.5 GB package down to a few MB for a server that refuses large uploads ([#561](https://github.com/nano-muse/nanoMuse/issues/561)); a `413` from a destination names the server's upload limit (`BackupHints`); and `nanomuse-backup run` in the sandbox makes one backup with the page's saved choices and every enabled destination, recorded in the page's history (`BackupRun`; `status`, `history`, `choices` read it), so a scheduled task can keep the phone backed up. It refuses when encryption is on, since the passphrase is typed on the page and never reaches the shell, and when no destination is enabled ([#560](https://github.com/nano-muse/nanoMuse/issues/560)) |
| `connectors/`, `ui/connectors/` | The connectors catalogue (`ConnectorsCatalogue` reads the asset), MCP authorization discovery + registration (`McpAuthDiscovery`), connecting and token refresh (`Connectors`), what this phone connected as published to the profile and what the other devices did (`SharedConnectors`), the Settings → Connectors page |
| `ui/cloud/` | Sign-in, the Account screen, the Devices section |
| `res/values*/nm_strings.xml` | Every nanoMuse string in the seventeen languages the app has (English, 简体中文, 繁體中文, German, Spanish, Filipino, French, Indonesian, Japanese, Korean, Malay, Polish, Brazilian Portuguese, Romanian, Russian, Thai, Turkish); every file carries the same keys, apart from the two the English file marks `translatable="false"` (the relay address example and the product name `nanoMuse Cloud`), and a missing one falls back to English |

## Clean up chat files {#chat-files}

Open **Settings → Storage**. The shell, database and chat files are measured separately. The session list appears while sizes are loading and sorts largest first when the scan ends. An unknown size means the scan failed or timed out.

To remove just a render's frames, open the chat in Storage, tap **Browse Files**, open `workspace` and use the trash button beside `frames`. You can also open **Browse Chat Files** from the chat menu, including right after the first reply. An unsent draft has no files. **Select** lets you choose several files or folders in the same directory. Check the selection before confirming. Deleting a folder removes everything in it.

To clear files from several chats, use **Select** on the Storage page. Open a protected chat separately and unlock it first. Clearing chat files keeps messages, including pasted text. It also keeps media used by other chats, including copies, and media whose ownership could not be verified. Deleted attachments may no longer open.

Android's `minis-sessions-cli` reads chat history and usage. It cannot send a cleanup task to another chat.

## Resume interrupted backups {#export-resume}

Backup and restore offers Resume and Discard for an interrupted export. Resume requires the original category, file-limit, chat-file and credential options, preserves its identifier and cut-off, and reuses verified completed categories. An encrypted run requires the password again and cannot resume as plaintext. The password is never written to the journal. Encryption and packaging use a disposable copy, so allow temporary disk space for that copy. Failed runs retain private staging until resumed or discarded. Scheduled runs report the pending recovery choice instead of replacing it. Finished packages keep the existing interoperable .minisbak format.

Resuming verifies the committed file index as well as staged data and blobs, so changed destination paths or metadata are refused even when the index length is unchanged.

## Interrupted restore recovery {#restore-recovery}

Android keeps a recovery snapshot before changing shared files, skills, memory, MCP configuration, providers or environment variables during a restore. A failed category is rolled back, and an interrupted category is reconciled before repositories open at the next launch. Recovery failures retain the snapshot and block normal startup for another attempt. Chats keep their existing merge behavior; this is not a full rollback of chat history. Recovery metadata stays outside exported data.

Recovered environment-variable metadata also refreshes the running app when the original metadata file was absent.

## Direct tasks to another device

**Online** means the device is connected to the relay now. Signing in and syncing chat
history do not require a permanent connection. Old installations may still appear in the list.
On startup, nanoMuse waits for the saved account before connecting and running the first
foreground sync. If a phone is offline, open nanoMuse on it and check **Devices →
Reachable from your devices**. Only an explicit switch-off shows **Off**. After a
network interruption, nanoMuse retries automatically and offers a retry button.
Returning to the app retries a dropped connection and can restart the background service.
A refused sign-in needs attention. Neither reconnecting nor syncing enables remote control.

New chat lets you choose this phone or another device of the same account. Choosing another
device creates an independent conversation bound to its device ID; the destination picker and
the device-chat section in the drawer scroll when their lists are long. Offline destinations
keep the conversation and its draft, but sending waits for a compatible online device. Drafts
are saved per conversation, including text edited while an earlier request is still running.

Start a message with `@Device name` to send its text directly to that device over the Hub. The local model does not spend a turn deciding how to delegate. The remote device uses its own model, tools and configuration. This is one task, not a persistent execution destination for subsequent messages.

The chat shows the device name, tool steps and response text while they arrive. Partial text replaces the current segment instead of adding duplicate messages. Destinations that do not stream still return their final answer. Approvals use the same local cards and scoped grants as model-delegated tasks; Stop cancels this call on the destination and withdraws its pending cards.

An offline or ambiguous destination keeps the message in the composer. Device tasks accept text only: remove attachments and pasted-file content before sending. Wait for an active turn to finish before sending another device task; ordinary local messages retain the existing queue. A failed call can have completed earlier steps, so a failure or missing answer is shown explicitly. The final text and device attribution are saved once; live remote tool capsules are not reconstructed after reopening the chat.

Android device tasks wait up to fifteen minutes, matching the relay task deadline. A caller timeout or cancellation sends a best-effort stop for that exact call, with at most fifteen seconds for cleanup. An expired call identifier cannot stop a later task in the same conversation.

Remote tasks use the same foreground-service tracking as local replies. A successful reply completed away from its conversation is marked unread; cancellation, failures and unsaved replies are not.

## Unread replies {#unread-replies}

A successful reply completed while its chat is not visible is marked unread in the Muse drawer and classic session list. Collapsed classic groups retain the unread signal. Opening the conversation clears it. Failed, cancelled and duplicate completions do not create unread indicators. This state is local, kept only for the current process, and independent of running and paused badges.

Visibility follows the resumed chat in both layouts, including a draft after its first message. Switching to another tab, covering the chat with another page, or putting the app in the background makes subsequent replies unread.

In the Muse drawer, a progress ring marks a main or side chat that is working. When available, a line under the title shows the current step or the synced device doing the work. An approval request, even one still in the queue, replaces the ring with an alert. Side chats waiting for approval move to the top of the list. These indicators clear when the work ends or the other device's status expires.

For protected chats and goals created from them, the drawer shows only the activity status. It hides step details and device names even while the chat is temporarily unlocked.

## Deleting side chats

Open the Muse drawer and clear the search field. **Delete all** appears next to
**Side chats** when at least two side chats can be deleted. Check the count in the
confirmation dialog. The main chat and chats linked to tracked goals are kept.

## Picking a device with @

At the beginning of a message, type `@` to see online devices that accept tasks above the usual file matches. Filter by name, then tap a row or use the existing arrow keys and Return. Each device row shows its name, phone or computer icon, operating system, online state and device ID.

Selection inserts the full name. Devices with identical names use `@Name [device-id]` to identify the selected device; an ambiguous unqualified name or prefix is not resolved to the first match. The delegation instruction uses the stable ID. Mentions later in a message continue to offer files only.

## Avatar size

**Settings → Appearance → Avatar size** changes the face at the top of the chat.
The default is **Extra large**. The preview on the profile page has its own size.

## Emoji avatars from another device

An account avatar chosen on desktop or web does not replace Mera on Android. Renaming Mera does not reset the account avatar on those other clients.

## App lock

Open **Settings → App and chat locks** and turn on **App lock** to require the device screen lock when opening nanoMuse. Once enabled, you can choose how long nanoMuse can stay in the background before you need to unlock it again. Confirm changes with your device screen lock.

Unlocks last only in this process. Both layouts, incoming shares and safe-mode diagnostics use the same gate. Native diagnostic windows close if the app re-locks, and returning from the export file picker requires access again before any diagnostic data is written. This protects access in the app, not encryption of stored data. Background tasks continue.

A pending diagnostic export requires its activity to be resumed and the app to be unlocked at the same time. Unlocking another window while the export window is paused does not release that export.

Native provider-import and permission-repair dialogs also close when app access expires; pending permission choices are cancelled.

## Protected conversations {#session-lock}

Choose **Protect conversation** in a chat's menu to protect just that chat. This works even when App lock is off. Under **Settings → App and chat locks**, choose how long protected chats stay unlocked. For example, five minutes means five minutes from the time you unlocked that chat. You can also have it lock as soon as you leave. Switching to another Muse tab counts as leaving.

Authentication is required to protect a chat, remove protection, export or duplicate a locked chat, or regenerate its title from message content. A duplicate inherits protection and must be unlocked separately. Protecting a new conversation saves it first; cancelling authentication leaves the draft unchanged. Both layouts, notifications and deep links use the gate. Protected previews and body-search matches are hidden.

Interactive backups ask for confirmation when they include locked conversations. This approval applies only to the backup and does not unlock every chat. Scheduled backups, sync and background work keep their existing behavior. Protection metadata survives restarts locally, while unlocks do not; neither is shared through conversation sync or backups. This does not encrypt chat storage.

## Connector OAuth sign-in {#connector-oauth}

**Asana** uses MCP v2. In **Settings → Connectors → Asana**, sign in again if you used the old connector. Create an [Asana MCP app](https://developers.asana.com/docs/integrating-with-asanas-mcp-server), allow your workspace and register the exact callback address shown on this phone. Enter both its client ID and secret. Custom server addresses stay as entered.

Token exchange and refresh request JSON responses. An OAuth error is treated as a failed sign-in even when the server returns HTTP 200. Failure messages show a fixed error code, without the provider response body or credentials. Invalid refresh responses leave the saved tokens unchanged.

For `incorrect_client_credentials` or `invalid_client`, check the OAuth app client ID and, if the provider requires one, its client secret. For `redirect_uri_mismatch`, compare the provider registration with the callback address shown in the app. For `bad_verification_code` or `invalid_grant`, start sign-in again. A client secret is not required for every connector. GitHub documents its [JSON response negotiation](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps) and [token error codes](https://docs.github.com/en/apps/oauth-apps/maintaining-oauth-apps/troubleshooting-oauth-app-access-token-request-errors).

## Background screen {#hands-background-screen}

In **Settings → Hands**, turn on **Let the agent use the screen** and select **Background screen**. This optional mode runs one compatible app on a separate Android display while you use another app on the phone. It requires Android 14 or later, support for apps on secondary displays, the accessibility service, permission to display the floating controls and a vision model. Keep the phone awake and unlocked. Before opening the app, nanoMuse checks that Android gave the display its own input focus, kept ordinary keyboard input on the main screen and disabled the background keyboard. If the phone cannot provide these settings, the run ends.

A connected helper and a visible background app do not prove that Android permits input. Background taps, swipes and Back events are bound to the selected display and app UID, and each event must be accepted by Android. Rejected input ends the attempt and offers manual takeover instead of reporting a successful click or repeating it. The app log records `REJECTED`, `PERMISSION`, `UNSUPPORTED` or `TARGET_CHANGED` without screen content. Some phones have a separate debugging input permission, such as **USB debugging (Security settings)**; check the device settings if that option exists, or use foreground screen operation. An accepted event still does not prove that the page changed.

To connect the built-in helper without installing Shizuku, follow the six-step wireless setup in **Settings → Hands → Background screen setup**: turn on Developer options, USB debugging, the accessibility service (optional for pairing, required for screen tasks) and Wireless debugging over Wi-Fi. When you reach the pairing step and open **Pair device with pairing code** in Android Settings, nanoMuse watches for the pairing dialog in the background for ten minutes. With the accessibility service on, nanoMuse reads the six-digit code and port directly from the system pairing dialog and finishes pairing and connecting automatically without leaving Settings, without logging the code. If accessibility is off or blocked on the settings screen, a high-priority notification with an inline reply lets you type the six digits over the dialog; manual entry in the setup page remains available as a collapsed fallback. After pairing, nanoMuse connects automatically by trying the cached port, the `service.adb.tls.port` property, local mDNS results and a loopback port scan before asking for a manual connection port. The code is temporary and the private key stays in Android Keystore.

After an app restart, a new task in the named app reconnects using your saved pairing across the same local port sources. If Android cannot find the port, reopen Wireless debugging and enter its connection port in **Background screen setup**. If you removed nanoMuse from Android's paired devices, select **Pair again** in **Background screen setup**. **Pair again** and **Forget this pairing** stay available while nanoMuse is connecting, and a timeout or network error never deletes the saved pairing. To revoke access, forget nanoMuse in Android's Wireless debugging settings and clear the pairing in Hands. A stopped task needs a new request. See [Android's wireless debugging guide](https://developer.android.com/tools/adb#wireless).

If several screen commands fail before an app opens, ask nanoMuse to run `nanomuse-hands status` and expand its tool result in the chat. A JSON response means the shell reached the screen operator and can report which permissions are ready. On startup, an existing Alpine sandbox can restore missing files for its bundled shell from the APK while preserving installed packages and workspace files.

`android-a11y-cli status` and `android-a11y-cli service status` check the same
service as `service ping`. If `running` is true but `draw_over_apps` is false,
check **Settings → Hands → Display over other apps**. You do not need to restart
the accessibility service.

Choose the target by its exact package name or unique installed label with `nanomuse-hands run --app "<app>" --task "<task>"`. Use `nanomuse-hands apps` to list the choices. nanoMuse declines to open a target already visible on another display, including the main screen. Apps that require a shared task or decline to open on the separate display cannot run in this mode. The installed app shares its account and data with normal use, so changes you approve can appear on your phone.

The operator stays in the named app. Home and switching to another app are unavailable. Background mode does not show the foreground mode's top capsule or tap animation. Under **Settings → Hands → Background window**, you can choose how the run appears over other apps: **Compact pill** (a small draggable pill with **Expand** and **Stop**), **Live preview** (starting expanded with the secure, read-only view of the separate screen), or **Chat only** (the default on a new install, with no floating window while working; progress and **Stop** stay in chat, and the overlay pops up only when approval or manual handover is needed). Drag the pill or its preview picture to move it; release to snap it to the nearest corner. When expanded, the window keeps **Stop**, **Pause** and **Take over on phone** within reach, while taps in its picture do not control the app. Notifications, audio and links that open other apps still follow the target app's and Android's settings. If the task reaches a protected screen or a password, the assistant stops taking steps. When Android can identify the original app task, **Take over on phone** remains available for one minute. Tapping it brings the same open page to your phone and ends the run. Stop or let the offer expire to keep your current app in front.

When an app replaces its startup window, the assistant takes a fresh screenshot. For dialogs with a system shadow, the assistant checks where the window image fits on its private display. If several positions match or there is too little detail, it asks you to take over.

The floating screen refreshes about once a second. While a new screenshot is still loading, it keeps the previous safe frame instead of replacing it with a waiting message. The virtual screen takes its aspect ratio and density from the phone within a bounded image size. A password, code, protected window, locked phone or revoked permission still clears the current frame instead of leaving an old picture visible. **Pause** lets an action already underway finish. **Resume** takes a new observation before deciding what to do. Approval and handover prompts temporarily replace the picture, while **Stop** remains available throughout.

The originating chat also shows the live background run as a tool pill, even when **Show the agent's steps** is off. It reports only the phase, step number, action kind and app name. Model reasoning, screen words, target labels and typed values are not published there. Stopping from that chat stops only the screen run owned by the same conversation, so it cannot end a later run from another chat. After the run, the normal **View screen replay** entry remains and the temporary progress line is not saved.

Use **View screen replay** in the original chat to open that run, or choose one in **Settings → Hands → Screen history** to play its steps, move between them or see where a tap or swipe occurred. History uses the screenshots already retained with that conversation. Older runs may have only their last picture. The viewer shows the recorded actions for those steps.

## Screen progress checks {#hands-progress}

Android Hands reports when the next sampled screenshot looks unchanged or resembles an earlier navigation screen. A successful gesture dispatch alone does not prove that the page moved. The trace still records whether Android accepted or rejected the gesture separately.

After two matching actions on an unchanged screen, a third matching proposal is blocked before input. The model receives the observation and can choose another route or element, ask you, or report that it cannot finish. Repeated proposals reach a hard stop at six attempts. The same check covers repeated sequences of two to four navigation steps and sampled screens after two full cycles, including swipes whose length changes but whose direction and lane stay the same. A different route or a changed screen allows progress; brief waiting does not erase a blocked gesture.

A single backtrack, forward scrolling through changed pages and menu visits separated by clicks or typing do not count as these navigation cycles. The checks compare sampled pixels, not app semantics, so they cannot prove that a task succeeded or fix a model's mistaken reading of an icon. Screenshots and the trace remain necessary to diagnose device-specific failures.

## Continuing screen tasks {#hands-continuity}

When another explicit Hands task names the same resolved app in the same conversation, Android supplies a short note from the preceding run: its task, outcome, result and last eight steps. Notes are kept in memory for at most 30 minutes, with at most 32 conversation/app pairs. They are historical observations, not permission to repeat actions or resume a stopped task; the current task and fresh screenshot take precedence. Runs without a conversation or a resolved app do not reuse notes, and a run that explicitly switches to another app does not save a shared note. Clearing, editing or deleting the conversation, syncing a replacement history, signing out or restarting discards the corresponding notes.

The screen model can add `"distance":"large"` to a `scroll` action for a vertical sweep of about 65% of the screen. Omitting it preserves the existing approximately 45% vertical gesture; horizontal gestures are unchanged. The main agent is told to preserve the complete `nanomuse-hands run` JSON, including its outcome and final answer, rather than cut it with `head` or `tail`.

# Mera native QA

Independent, rerunnable acceptance tooling for the Android Mera simulation and
renderer. Nothing in this directory is linked into the product. The harnesses
use the checked-in C++ simulation/camera/renderer sources and the original web
lab as their references; they never edit product files, APKs, or the web lab.

Paths below are relative to the repository root unless stated otherwise.

## Files

| File | Role |
| --- | --- |
| `native-core-qa.cpp` | Host-only simulation/camera checks, queue/timing regressions, long-frame and rebound checks, and an optional CPU microbenchmark. No browser or EGL context. |
| `native-egl-qa.cpp` | Real EGL pbuffer + OpenGL ES 3 offscreen renderer. Uploads the production textures, runs the six interaction scenarios, and writes state + PNG captures. |
| `web-reference.cjs` | Drives the unmodified web page (or the explicitly selected diagnostic copy) with the same event/capture log and records matching state, readback, and PNGs. |
| `compare-qa.cjs` | Compares same-named captures. Strict simulation-state gates, visual gates, and camera checks are reported separately. |
| `run-native-qa.py` | Builds the C++ harnesses and runs the stages with host library discovery. The runner defaults to the diagnostic `normalized` reference; `fixed` and `legacy` are explicit reports. |
| `check-apk.py` | Existing APK inspection helper. |

## Host requirements

- Linux (the library discovery supports Ubuntu `x86_64-linux-gnu` and
  `aarch64-linux-gnu` multiarch directories), Python 3, g++ with C++20.
- Core stage: only g++ + the repository's `simulation.cpp` and `camera.cpp`.
  No EGL, GLES, or web dependencies.
- EGL stage: EGL, GLES 3, libwebp, and zlib headers/libraries, plus the WebP
  textures under `android/src/android/app/src/main/assets`.
  `libegl-dev`, `libgles-dev`, `libwebp-dev`, and `zlib1g-dev` are the Ubuntu
  packages. `--deps` may point at an unpacked root (`usr/include`,
  `usr/lib/<multiarch>`, ...), `/tmp/mera-native-deps` in this workspace, or
  `/` for system packages.
- Web/compare stages: Node.js, Playwright with a Chromium browser, the built web
  lab, and a launcher module exporting `launchChromium()`. The runner defaults
  to a sibling `mpet` checkout (override with `--mpet`, `--bundle`,
  `--launcher`, or `MERA_MPET_ROOT`). The bundle directory must contain the
  adjacent `gpu-atlas-prebuilt.js`. The local web lab is expected to expose its
  debug object at `window.__mera` (the existing `debug=1` page does).
  `compare-qa.cjs` needs a PNG codec (Playwright's
  `playwright-core/lib/utilsBundle.js` is found automatically); set
  `MERA_QA_PNG_MODULE` if it is not resolvable.

EGL runs in this workspace use Mesa **softpipe**. llvmpipe 25.2.8 crashes inside
`glGenerateMipmap` on this aarch64 host, so the runner sets
`GALLIUM_DRIVER=softpipe` and `LIBGL_ALWAYS_SOFTWARE=1`. To reproduce the
checked-in results explicitly:

```bash
GALLIUM_DRIVER=softpipe EGL_PLATFORM=surfaceless \
  python3 scripts/mera/run-native-qa.py all --deps /tmp/mera-native-deps
```

## Running

Minimal core-only CI invocation (no EGL/browser; no benchmark):

```bash
python3 scripts/mera/run-native-qa.py core --no-bench --deps / \
  --out /tmp/mera-native-qa
```

Full pipeline, default diagnostic normalized reference (includes the CPU
benchmark unless `--no-bench` is passed):

```bash
GALLIUM_DRIVER=softpipe EGL_PLATFORM=surfaceless \
  python3 scripts/mera/run-native-qa.py all --deps /tmp/mera-native-deps
```

Stages may be run separately and reused:

```bash
python3 scripts/mera/run-native-qa.py core --no-bench --deps /
python3 scripts/mera/run-native-qa.py egl  --deps /tmp/mera-native-deps
python3 scripts/mera/run-native-qa.py web  --reference fixed
python3 scripts/mera/run-native-qa.py compare --reference fixed
```

Useful options: `--out DIR` (default `/tmp/mera-native-qa`), `--deps ROOT`,
`--mpet DIR`, `--bundle FILE`, `--launcher FILE`, `--no-bench`, and
`--reference normalized|fixed|legacy`. Direct invocations of
`web-reference.cjs` / `compare-qa.cjs` also default to `normalized`; always pass
the same `--reference` to both.

The tools only overwrite known script/log/capture names. They do not delete or
batch-remove image directories.

## Reference modes

All modes use the same 60 Hz scenario log from `native-egl.json` and the same
event coordinates. A source frame `F` is at `F/60` seconds. Native physics and
control run in fixed 120 Hz ticks. The original web page exposes
`window.__mera.P` at `debug=1`; the harness sets `P.substeps` through that debug
object, so no product copy is needed for the parameter.

| Mode | Web page | Physics | Event placement | Report role |
| --- | --- | --- | --- | --- |
| `normalized` (runner default) | Temporary copy with only `Reactions.update` patched | 120 Hz, `P.substeps=1` | After ticks `2F-1` and `2F`, before tick `2F+1` | **Diagnostic gate.** Isolates port errors; not the original page. |
| `fixed` | Unmodified original | 120 Hz, `P.substeps=1` | Same as normalized | Gating status report of the original at the final native clock. |
| `legacy` | Unmodified original | 60 Hz, `P.substeps=2` | At the start of the source frame | Historical report only; never gates. |

Why both `fixed` and `normalized`: native `Reactions::update` normalizes the
secondary sway (tail/ears/ahoge/hair) by `frameScale = dt * 60`. The unmodified
web `Reactions.update` at `P.substeps=1` applies full sway on every 120 Hz call.
With otherwise-identical input, the unmodified fixed reference therefore matches
primary cloth, pose, affine, and images but still differs on those secondary
meshes. This is reported as a real strict-state difference, never excused by
changing a threshold and never described as strict parity of the original page.

`normalized` is only a locator for genuine port defects. It is built in a
temporary directory from the supplied bundle; only the embedded
`mera-lab/reactions.js` module is changed, and only inside `Reactions.update`:

- define `frameScale = dt * 60`;
- use the same `factor`/`1 - Math.pow(1 - factor, frameScale)` smoothing for
  `energy` as the native port;
- scale every secondary-sway emission term (tail, ears, ahoge, hair) by
  `emit = frameScale`.

The original web formula, layout, textures, and all other code are unchanged.
`normalized` uses the same 120 Hz / one-substep clock and event placement as
`fixed`. The original bundle is never written. Evidence is recorded in
`web-egl.json` and in the reference output directory:
`normalized-patch.json`, `normalized-reactions.original.js`, and
`normalized-reactions.js` (hashes for source/loaded bundles and both module
versions). A `normalized` result must not be quoted as parity of the unmodified
original page; use the separate `fixed` report for that.

### Input timing and deterministic page clock

Native touch events are queued FIFO and take effect on the first fixed tick whose
endpoint is **strictly later** than the event timestamp. An event exactly at
`F/60` therefore starts on tick `2F+1`, not tick `2F`; past/current events apply
immediately and are used by the next tick. For `fixed` and `normalized`, each
source frame runs ticks `2F-1` and `2F`, then dispatches frame `F` events (after
the endpoint, before `2F+1`). `legacy` keeps the old 60 Hz head-of-frame
dispatch through two substeps, which is the historical "half-frame early"
behavior. The queue, cancel, long-frame, idle-wake, and reset expectations are
covered in the core harness.

The original page estimates pointer speed from `performance.now()` and event
timestamps, and real wall-clock waits/captures perturb it. The web driver freezes
the page (`freeze=1`), loads it with real time, then installs Playwright's fake
clock and pauses it. Source frame `F` advances the paused clock to
`base + round(F * 1000 / 60)` ms before driving the simulation, so no real
sleep or screenshot duration can enter the speed estimate. The clock type,
resolution, base, and timing rule are recorded in `web-egl.json` (`clock`), and
captured states include their game time. Both original and normalized/legacy
references use this clock; only the physics/event semantics differ.

## Scenarios and checks

- Core: camera fit and inverse projection, first-advance clock contract, head
  press/drag/release, ear side specificity, paw hit/pull/cancel/competing touch,
  tail dodge, fast-rub eyes, paw-pet blush/shy marks/eyes, paw over-pull
  anger/pout/blush and relaxation, 60/120/150 Hz clock alignment on an identical
  event timeline, 500 ms/55 ms/200 ms/2 s long-frame catch-up cap without debt,
  head/paw rebound stability, continuous 120 Hz paw tracking, and the verified
  input-FIFO regressions (boundary deferral, FIFO up/cancel ordering, later
  gesture retention, long-frame no-backfill, idle sleep/wake, reset).
- Native EGL: `idle` (initial/breath), `head`
  (pressed/dragged/released/settled), `fast` (rub/after/settled), `paw_pet`
  (shy/settled), `paw_pull` (pull/angry/rebound/settled), and `tail`
  (dodge/hold/released). Frames are 768x1278 (384x639 CSS at effective DPR 2,
  matching the web canvas after its DPR cap). GL errors, empty frames, and
  non-finite states fail the stage.
- Web reference: fresh page/context per scenario, the same event/capture log
  and camera fit, raw framebuffer stats, PNG capture, pose/debug/mesh state, and
  per-frame game-time assertions. Page errors fail the scenario.
- Compare: state gates are max mesh delta <= 0.25 world, pose <= 0.02, affine
  <= 0.01; visual gates are mask IoU >= 0.995, coverage ratio within 2%, mean
  absolute premultiplied error <= 4.0; camera deltas are <= 1e-4 (scale), 1e-2
  (tx/ty). Thresholds are identical in all modes. Each image records both
  `stateOk` and `visualOk`; the summary keeps `stateFailedImages` and
  `visualFailedImages` separate. The CSS world mapping is the same in both
  renderers; host GPU implementations differ (Mesa softpipe vs Chromium ANGLE
  SwiftShader), so expected raster differences remain visible.
- Benchmark (`--bench`, on by default in `all`): host CPU microbenchmark for
  idle/drag at multiple clocks, with mean/p50/p95/p99/max microseconds. It is a
  host CPU measurement, not an Android/Adreno performance claim.

## Outputs

With `--out /tmp/mera-native-qa`:

- `core-qa.json` — every core check with pass/fail + detail, metrics, and
  `benchmark` (`null` unless `--bench`).
- `egl/native-egl.json`, `egl/*.png` — native captures from all scenarios.
- `egl/web/`, `egl/compare.json` — unmodified `fixed` reference and report.
- `egl/web-normalized/`, `egl/compare-normalized.json` — diagnostic
  normalized reference and report, including the patch evidence files listed
  above.
- `egl/web-legacy/`, `egl/compare-legacy.json` — historical 60 Hz report.

Exit behavior: core and EGL return non-zero on failures. Fixed and normalized
comparisons exit non-zero if any strict-state, visual, or camera gate fails
(`compare-normalized.json` must be fully green before this suite is considered
passing). Legacy always exits 0 after writing its historical report, while its
raw failures remain recorded. A normalized pass is not a pass of the original
web page; cite `compare.json` for the original fixed difference and
`compare-legacy.json` for the historical 60 Hz difference.

The host EGL backend, renderer string, camera, clock metadata, driver mode,
bundle hashes, and normalized patch record are always kept in the JSON reports.

## Following nanoMuse

Run `bash scripts/mera/check-upstream.sh` from a clean, current Mera checkout with Git 2.43 or later. The script compares the official `nano-muse/nanoMuse` main branch with `nanomuse-revision`, the last integrated upstream commit. A new revision prints the incoming changes and a three-way merge preview. The original Mera import is a separate root, so the preview uses the recorded revision as its explicit base. It leaves the checkout and index alone. A missing ancestor or a conflict needs review.

Review the complete upstream delta, including build scripts, submodules and workflows. Integrate in an isolated worktree. For a single upstream commit use `git cherry-pick -x -s`. For a range, compare the result with the preview tree and preserve upstream authorship and commit references. Keep Mera's package, URI scheme, icons, character assets, native engine, signing and release workflow. Do not run the upstream rebrand script. Check that the tree contains all intended updates and run the affected tests before advancing `scripts/mera/nanomuse-revision` in the integration. If a change is deferred, keep the marker at the last fully integrated revision.

## Android care acceptance

This is the manual acceptance checklist for quick interaction, the Android
care loop, drink requests and working-drink sip. It is not a record of a
completed run. A checked item needs an observation on a real phone with the
build recorded below; a host, emulator or compiled test result does not check
an item off by itself. Emulator results
also cannot cover the phone's EGL and WebView rendering, touch delivery, system
Toasts, navigation gestures, clock broadcasts or storage durability.

Use a spare phone or a separate Android user that has no earlier care state.
There is no care-only reset; start each clean walkthrough on a test device or
test user without earlier care data.

Record for each run:

- build from **Settings > Version**
- phone model and Android version
- locale, screen size, font scale and display size
- status/navigation mode and orientation
- time zone and the local dates used
- a screenshot for each failure, and one at the end of each day below

Set up in this order:

1. Install the candidate over the previous signed build on a test device that
   already has a chat, a custom assistant name, settings, sign-in and saved
   care state. On the same local date, check that they all survive, including
   coins, stock, today's drink, mood and the petting task. Confirm that the
   old daily purchase and serving restrictions no longer apply. A served
   drink still rests across the lower-right rim of the avatar circle, clear
   of the face and title controls.
2. For the controlled walkthrough, use a separate test device or Android user
   with no earlier care state. Complete onboarding there and use an account
   allowed to make model requests. Record that this setup differs from the
   update check.
3. Turn off automatic date and time. Set the local clock to noon on the first
   day. For each later day, force-stop the app, move the clock to noon on the
   next date and launch again unless an item says to keep the page open.
   Changing the clock affects other apps. Restore automatic time afterward.
4. Care actions need no network. The working-drink sip checks need an agent
   run, so restore network for those and turn it off again afterward.
5. Use English first so the quoted lines below match. Repeat A1, A2, B1, B2,
   A8, C2, C3, C5, E3 and F1 in Simplified Chinese and in one long-label locale.

### A. Entry, return and header

- [ ] **A1 Chat header.** Tap Mera's round avatar in an ordinary chat. She
  moves from the avatar to the center with the conversation still visible
  behind a light scrim. Pet her there, then press Back and check that she
  shrinks into the avatar without changing the conversation or scroll position.
  Reopen, tap *Open full pet page* in the upper right and check that the
  existing pet page opens with its care controls. Its *Back to main screen*
  returns to the same conversation without reopening quick interaction. At
  rest, tapping Mera's name still opens the full pet page directly.
- [ ] **A2 Main tab header.** From Ideas, Goals or Library, tap the avatar and
  the name in the shared top bar. Both open the same pet page. Return and
  check that the selected tab and its scroll position are preserved.
- [ ] **A3 Wide split chat.** On a tablet or unfolded phone that shows the
  two-pane chat, open a conversation and tap the avatar in the detail pane's
  header. Check that quick interaction starts at that avatar, centers over
  the chat, and blocks input to both panes. Tap outside to return, then reopen
  and use the upper-right icon. Leaving the full pet page restores the split view
  and conversation, with no second home or pet page.
- [ ] **A4 System Back.** With no care panel open, press Back once: the pet
  page closes and the previous page is visible. Open a care panel, press Back
  once: only the panel closes. A second Back leaves the page. The page's own
  Back button still works while no panel is open.
- [ ] **A5 Re-entry.** Open and close quick interaction ten times using the
  chat avatar and Back. Try closing during entry and reopening immediately
  after a return. One interaction layer opens per tap; no duplicate character,
  stuck scrim or blocked chat remains. Repeat the open and close check on the
  full pet page. Opening and closing without petting changes no coins, stock,
  petting task or mood.
- [ ] **A6 Header tap behavior.** While the agent works, the round chat avatar
   still opens quick interaction. After successful work, the name and status become
   “Got it” (“收到！” in Simplified Chinese). Open and close quick interaction and check
   that the receipt stays available for the rest of the original 60-second window.
   Double-tap the receipt and confirm that only the original shy reaction and one
   particle burst play, without navigation. Check that the original name and status
   return, other tabs share the confirmation, and a hidden avatar preserves name-only
   navigation. Working, failed and cancelled runs do not show a receipt. See the
   [Android guide](../../docs/android.md). The resting cup and laptop outside the
   circle and transparent space around them are not new click targets. The part of
   the cup that overlaps the circle does not block the avatar.
- [ ] **A7 Today's drink in both headers.** A served drink rests across the
  lower-right rim of the avatar circle in the Chat header and in the shared
  header on Ideas and Goals. They are separate header implementations; one
  showing the drink does not prove the other. With no drink served for the
  current local day, neither header shows one, including after a purchase that
  only added a cup to
  *Backpack* > *Food*. During work, the sequence in F1 must appear in both
  headers, not only the Chat header.
- [ ] **A8 Quick interaction controls.** Open quick interaction with a draft
  and a drink request or another chat action underneath. No chat control
  responds while the layer is open. Tapping the empty area closes the layer
  without acting on the conversation. With TalkBack, check the avatar's
  *Open Mera’s quick interaction* action, the pane announcement, the labeled
  *Open full pet page* icon and the *Close Mera’s quick interaction* action.
  The scrim is not a separate focus stop and focus cannot move to the chat
  behind it while the layer is open.
- [ ] **A9 Quick interaction lifecycle.** Close the layer after touching the
  character, rotate the device, and try backgrounding and returning while it
  is open. Check for a stuck scrim, stale touch response or an extra running
  pet layer after leaving. On a fresh local date, pet her head in quick
  interaction and open the full pet page: the usual first-pet reward and task
  completion are shared, and petting again does not add coins. A shown drink
  is read-only and does not use stock.

### B. Layering, touch and panels

- [ ] **B1 Petting outside controls.** With the care layer visible, start a
  head, ear or tail gesture on the character in an area not covered by a care
  control. It reaches the stage with the same response and hit test as before.
  This is the check that a full-size care root does not eat the stage.
- [ ] **B2 Controls consume their own touches.** Tap and drag on the *Shop*,
  *Backpack* and *Today’s drink* docks, the task list and an open panel. Those
  touches must not start a head pet, even when the control lies over the
  character. A control that does nothing visible must still not fall through
  to petting.
- [ ] **B3 Scrim dismissal.** Open each of Daily tasks, Shop, Backpack and
  Today’s drink. Tap a dim area outside the panel. The panel closes, no pet is
  triggered, no purchase or serve happens, and the page does not navigate.
  With a panel open, tap the location of the underlying *Back to main screen*
  and *Character settings* buttons; the panel closes, and the underlying
  button does not activate. Pressing Back is covered by A4.
- [ ] **B4 No click-through.** With a panel open, tap directly over a purchase
  or stock action while it is disabled or hidden by the scrim. No transaction
  or feedback appears. Tapping the read-only Mood or Coins area outside a
  panel opens nothing and changes no value. If the tap reaches the stage and
  lands on the head hit area, it counts only as petting, with the daily reward
  rules in C2.
- [ ] **B5 Diagnostics stays on top.** With the native renderer, long-press
  *Character settings* to open the timing panel. It remains above the care
  layer; the top-left Mood and Coins may be covered and that is expected. Taps
  on care controls below the panel do not buy, serve or pet. Close the timing
  panel and the care controls work again. If a care panel is open, the timing
  panel and the dim area must not both accept the same touch.
- [ ] **B6 WebView fallback.** If this device ever shows the WebView stage
  (at launch or after a renderer failure), repeat B1 through B5 on it. The
  care layer must mount above the WebView. If the fallback never appears,
  leave this item open and say the fallback path was not seen on the device;
  do not mark it passed from a native run.
- [ ] **B7 System insets.** With the device's normal navigation mode, the
  bottom dock, its buttons and the panel's *Close* button stay clear of the
  gesture bar and cutout. Rotate with the care layer visible: controls remain
  reachable and none sit under the status or navigation bars. If rotation is
  disabled for this app on the device, record that instead.

### C. Controlled state walkthrough

Start after setup steps 1 to 3 in the separate test device or Android user,
with no earlier care state, the local date at noon and the app freshly
launched. The expected values are cumulative; a wrong
earlier value invalidates the later coin counts, so record the first
mismatch and stop the sequence.

- [ ] **C1 Clean state and empty panels.** Open the pet page. Coins are 0, mood
  is *Normal*, the petting task shows 0/1, Today’s drink and the header show
  no drink, and Food is empty. Open Shop and visit its two tabs. *Drinks* lists
  all four drinks with the prices 6, 8, 8 and 10; *Clothes* is reserved and
  shows *No clothes in the shop yet.* with no button. With 0 coins, neither
  buying into stock nor buying to drink is available. Go to *Backpack* and
  visit its three tabs: *Food* shows no stock and offers *Go to shop*;
  *Items* and *Decor* are empty and offer no purchase controls. There are no
  Drinks or Clothes stock tabs in the backpack. Visiting those
  tabs changes no coins, stock, mood or today's drink. Open Today’s drink: it
  explains that it is empty and offers *Go to shop*. That button opens the
  Shop, and changing panels changes no state.
- [ ] **C2 First pet.** Close all panels. Pet her head once. Coins become 10,
  the pet task becomes 1/1 and is marked done. The line *Head pat done, coins
  +10* appears once, and there is no Claim button or claim step anywhere.
  Pet again, then pet an ear, rub a paw and pull the tail: coins stay 10, the
  line does not appear again, and the task stays done. The mood is still
  *Normal*.
- [ ] **C3 Buy into the backpack.** Buy an orange juice for 6 using the
  storage action. Coins become 4, *Backpack* > *Food* shows one orange juice,
  and today's drink and mood stay empty and Normal. Both purchase actions
  are unavailable with 4 coins, but a stored cup can still be used. Return
  to the main screen: neither header shows a drink that is only in stock.
- [ ] **C4 Restart after buying.** Force-stop immediately after C3 and
  relaunch. Coins are 4, Food has one orange juice, today's drink is empty
  and the task stays done. No purchase is duplicated. Petting again adds
  nothing.
- [ ] **C5 Use a cup from Food.** Serve the orange juice from Backpack > Food.
  Coins stay 4, that cup leaves stock, today's drink becomes orange juice,
  and the mood becomes Happy. Food is empty. Both headers show the orange
  juice at rest across the lower-right rim of the avatar circle.
- [ ] **C6 Restart after serving.** Force-stop and relaunch on the same date.
  Check 4 coins, orange juice as today's drink, Happy mood, task done and
  no stock. Record any brief 0 or empty display while loading; a persistent
  wrong value is a failure. Opening a panel does not use another cup.
- [ ] **C7 Carry coins across days.** Move to the next day as in setup. Coins
  remain 4, today's drink clears, the mood is Normal, the task is 0/1 and
  neither header has a drink. Collect the daily 10 coins on this day and
  each of the next three local dates. Spend nothing. At the end, coins are
  44 and stock is empty.
- [ ] **C8 Buy multiple cups on the same date.** On the last date from C7,
  buy two orange juices and one matcha latte into stock. After each separate
  purchase, coins are 38, 32 and 22 respectively, and the chosen count grows
  by one. Today's drink stays empty and the mood remains Normal. Check the
  counts after relaunch. During an ordinary working run with only stock,
  neither header should show or raise a cup.
- [ ] **C9 Use a cup, then work.** On the same date, serve the matcha latte
  from Food. Coins stay 22, both orange juices remain, the matcha leaves
  stock and becomes today's drink, and the mood is Happy. In each header
  observe one working sip as in F1, then let the run finish. The animation
  and bubble stop, the cup returns to rest, and none of the care values
  changes. The first sip may take more than one run to appear.
- [ ] **C10 Buy and replace directly.** Without changing the date, buy
  strawberry milk to drink now, then buy bubble tea to drink now. Coins
  become 14 and then 6. After each action the bought drink replaces the
  previous cup, the mood stays Happy and stock remains two orange juices.
  Both headers show the new cup. The old drink never appears in Food.
- [ ] **C11 Switch from stock.** Use the *Today’s drink* shortcut to replace
  bubble tea with an orange juice. Then use Food to replace it with the
  second orange juice. Coins stay 6, stock drops to one and then zero,
  today's drink is orange juice and the mood stays Happy. Neither action
  restores the old cup to stock. When no cup remains, the stock action is
  unavailable. Buy an orange juice into storage with the last 6 coins.
  That purchase leaves today's drink unchanged. Force-stop and relaunch:
  coins are 0, stock is one orange juice, and the current cup and mood stay.
- [ ] **C12 Roll over with remaining stock.** Force-stop and start on the
  next local date. Coins stay 0 and Food still has one orange juice. Today's
  drink clears, mood is Normal, task is 0/1 and neither header shows a cup.
  Give her the stocked orange juice with zero coins; only stock decreases,
  and the current drink, mood and both headers update.

### D. Rollover, concurrency and interrupted writes

- [ ] **D1 Offline care.** After onboarding, turn on airplane mode. With
  enough coins and stock, try storing a purchase, using a stored cup and
  replacing it directly from the shop. The deltas match C3, C5 and C10, and
  no action waits for a network error. Restore network for the working sip
  and chat request checks.
- [ ] **D2 Live midnight.** With the task done, a served drink, Happy mood
  and a leftover cup, leave the pet page open and set the clock to 23:58 on
  that date. Do not touch the app across midnight. Within one minute of the
  local date change, coins and stock stay unchanged, today's drink clears,
  mood returns to Normal and the task is 0/1. Then leave the page and check
  that the header has dropped the drink. If the date is changed while the
  app is open instead, check the same refresh within 60 seconds without
  closing and reopening the page.
- [ ] **D3 Date and time zone moves.** With the app stopped, move the local
  date forward, backward and across a time zone that changes the local date;
  launch after each. Each change resets the reward, task and today's drink,
  while coins and stock survive. No crash, zeroing, negative stock or
  duplicated cup occurs. Record that changing the date can grant another
  day's petting reward; the app uses the local date, not server time.
- [ ] **D4 Rapid and simultaneous actions.** With exactly 10 coins, try two
  rapid 6-coin storage purchases, then repeat with two fingers on separate
  purchase actions after restoring that balance. There must be at most one
  successful action because the second cannot be afforded. Match the balance,
  stock and current cup to the action that actually succeeded. With one cup
  in stock, rapidly try to serve it twice: exactly one cup can be consumed,
  with no charge and no negative count. With enough resources, separate
  successful actions on the same date each have one matching state change.
- [ ] **D5 Interrupted write.** For each of the three actions, tap once and
  immediately press Home, press Back or force-stop. Relaunch and compare
  coins, stock, current cup and mood. The transaction is either fully present
  or fully absent. A storage purchase adds one cup and charges its price; a
  direct purchase changes the current drink and mood and charges its price
  without adding stock; serving from stock uses one cup and no coins. Use
  different current and target drinks so a replaced cup is observable. If
  the timing cannot be captured reliably, mark this unverified rather than
  pass. A process kill is not a power-loss test.
- [ ] **D6 Activity interruption and rotation during an action.** While buy or
  serve is settling, press Home, open the recents screen, rotate (if enabled)
  and return. The final state is exactly one complete transaction or none,
  with no duplicated feedback, missing cup or stuck disabled buttons. Opening
  the same panel again or pressing Back does not repeat the action.

### E. Layout, language and accessibility

- [ ] **E1 Large text and display.** Set font scale and display size to their
  largest supported values. All task, price, stock, mood, today's drink and
  feedback text is readable, does not overlap and does not clip its last
  line. Panels scroll to their last control and *Close* or Back still works.
  Each purchase, use-from-stock, dock and tab target can be hit without
  its neighbor winning the touch. The chat request's drink, price or stock
  action, and both decisions remain readable with large text.
- [ ] **E2 Light and dark appearance.** In both light and dark system themes,
  the overlay, cup art, disabled states, active states and feedback are
  distinguishable. Normal/Happy, done/not done and enabled versus disabled
  are not conveyed by color alone.
- [ ] **E3 Locales and placeholders.** In English, Simplified Chinese and at
  least one long-word locale (for example German or Polish), open every dock
  and panel. Check empty stock, low balance, replacing a current drink and
  both kinds of chat request. No `nm_care_*` key, raw `%1$d`/`%1$s`, stale
  daily-limit label or untranslated fallback appears. The four drink names,
  prices, and balance and progress numbers render in the selected locale.
  Check a few other shipped locales for clipped labels; full resource
  coverage still belongs to host validation.
- [ ] **E4 Long name in the header.** Give the assistant a long custom name.
  Today's drink still rests across the lower-right rim of the avatar circle
  without covering the face, the name, the work/completion line or the
  capsule's tap area. Truncating the name is fine if the drink is still legible
  and the header behaves as in A6.
- [ ] **E5 Screen reader and focus.** With TalkBack on, the care controls have
  readable labels, roles and disabled/selected states; focus reaches the dock,
  panel controls and *Close*; closing a panel returns focus to its opening
  control. While a panel is open, TalkBack cannot activate a care control
  behind it or the page's Back button. Record whether petting the head is
  possible with TalkBack; a touch-only head gesture limits the pet task for
  screen-reader users even if the buttons are labeled.
- [ ] **E6 Existing stage actions under the overlay.** Scroll the page if it
  scrolls, tap *Character settings* and use its profile/navigation controls
  while the care layer is visible. Each still receives the intended touch.
  The overlay does not cover the page's own buttons or change the native
  timing panel's rotation, pause or resume behavior.

### F. Working-drink sip

These checks need a served drink, a visible header and an active agent run.
The cup is decorative: none of these steps may change coins, stock, today's
drink, mood or the petting task.

- [ ] **F1 Original paws, full sequence.** With today's drink served and no
  sip running, start a working run in the Chat header and watch at normal
  speed. Within about 5 to 12 seconds (or on a later run if this one ends
  first) she stops typing and the same two front paws push the laptop visibly
  aside, leaving it on screen. She reaches for the matching cup resting across
  the lower-right rim of the avatar circle, brings it inside the circle, raises
  it to her mouth, drinks while the short line *A little break~* is shown,
  lowers and sets the cup back across the lower-right rim, returns both paws to
  the laptop, pulls the laptop back and resumes typing. Check the whole
  sequence frame by frame or in a recording, not from a still or the idle page:
  only the original two front paws ever appear. A second pair, an extra hand,
  the old grip-paw overlay or resting front paws while she works all fail.
  Repeat on a later working run in the
  shared header used by Ideas and Goals (A7).
- [ ] **F2 Interruptions stop the sip cleanly.** On separate runs with a served
  drink, interrupt at different points: while she pushes the laptop, reaches
  for or holds the cup, drinks, and pulls the laptop back. End the run normally,
  stop or cancel it, send the app to the background and resume it, and hide the
  header by switching to another tab or page and then return. In every case the
  sequence stops, the avatar shows the normal pose for the state it is in, and
  no partial push, detached paw, held cup or stray laptop stays on screen. The
  cup returns to rest across the lower-right rim while today's drink is still
  served. Returning to work shows normal typing and a later run can sip again.
  If a particular moment cannot be hit, record that instead of marking it
  passed.
- [ ] **F3 No drink, no lift, and the intervals.** With no today's drink,
  including when cups are only in stock in Backpack > Food, start several working
  runs and watch them: only ordinary typing appears, with no laptop push, cup
  raise, extra paw or *A little break~* bubble. If the local date changes while
  the app is open and work continues, today's drink clears, the cup disappears
  and any running sip stops. In a working run long enough for more than one
  sip, later sips come about 40 to 90 seconds after the previous one; if the
  run cannot stay active that long, record the interval as not observed.
- [ ] **F4 Narrow headers and neighbouring controls.** On a compact phone and,
  if available, the wide two-pane chat of A3, serve a drink and check both the
  resting cup and a complete sip. The face, name, work or completion line,
  *Character settings* and the title or tab buttons stay clear and keep their
  normal taps. The cup rests across the lower-right rim and is not clipped by
  the circle; the laptop, paws and cup stay inside the header edges. Tapping
  the parts of the cup or laptop outside the circle, or the transparent space
  around it, behaves as in A6; taps within the circle keep the original avatar
  or completion behavior. Repeat E4 with a long custom name.

### G. Drink requests in ordinary chat

Use a local chat open on the test phone and a model that supports tool calls.
Record the starting balance, stock and current cup before each request. If the
model does not invoke the tool, record the case as unobserved, not passed.

- [ ] **G1 Paid request.** With enough coins but no stock of the requested
  drink, prompt Mera to ask for that drink. The card identifies it with a name
  and icon and quotes its shop price in game coins. Check that the card itself
  changes no care state. Approve once: coins fall by the quoted price, stock
  stays put and the requested drink becomes current with a Happy mood. A
  repeated tap on the same request must not be able to buy another cup.
- [ ] **G2 Stock request.** Stock the requested drink and repeat. The card
  offers to use one stored cup without charging coins. After approval stock
  falls by one, coins remain unchanged and the requested cup becomes current.
  Repeat at a zero balance to check that stock use does not require coins.
- [ ] **G3 No approval.** Decline a request, then on a separate run stop the
  chat while a card awaits an answer. Neither action spends coins, consumes
  stock or changes today's drink or mood. Returning to the chat does not
  execute the old request.
- [ ] **G4 Resources change before confirmation.** With a controlled test
  fixture, empty the quoted stock before confirming a stock request, or reduce
  the balance below the quoted price before confirming a paid request. That
  action must not succeed or change to a different source. If stock instead
  arrives while a paid request is pending, approval must not silently switch
  to taking it. When the required setup cannot be reached through the device
  UI, leave the device case unverified and use the isolated tests for coverage.
- [ ] **G5 Current state.** In ordinary chat, ask which drink is current, how
  Mera feels and how many game coins are left. Change the care state on the
  pet page, return and ask again. Compare the model's answers with the pet
  screen and record any mismatch; this is not a measurement of provider
  cache hits.

### Host and instrumented coverage

Run the care state tests from `android/src/android`:

```sh
./gradlew :app:testDebugUnitTest --tests 'io.github.nanomuse.care.*' \
  --console=plain --no-daemon
```

They cover the engine's day rollover, serialized transactions, codec round
trips, failed writes, corrupt-file handling and same-day purchases and serves.
The Compose care tests under `androidTest` drive only the pure `CareContent` layer with
`CareState` values held in the test. They do not call `MeraCare`, an engine or
storage, and never read or write the real care file. CI compiles the
instrumented tests, but compilation is not a test pass. Run them on an
emulator or device separately; each test rebuilds its own in-memory state.

The avatar checks run without a phone:

```sh
node --test scripts/mera/avatar-frame-gate.test.mjs scripts/mera/avatar-sip.test.mjs
```

They cover the avatar frame gate and the sip scene with a fake frame clock.
The host JVM tests cover the sip's working and cancel conditions. These checks
do not show the scene on Android WebView or prove that taps and frames reach
the phone's screen, so F1 to F4 still need the device run.

Neither the JVM nor Compose tests replace the items above. In particular, they
cannot prove native/WebView compositing, real tap delivery through the scrim,
system navigation and insets, Toast delivery, the phone's actual midnight and
time-zone broadcasts, force-stop or power-loss behavior, upgrade installs, or
the final screen rendering.

### Independent review notes

These are static review notes from the `.4` pet page, the `.5` care
interfaces and the `.6` working sip, not device findings.

- Pet entry has three production call sites: the Chat tab in
  `NanoMuseHome.kt`, the shared tab header in the same file, and the wide
  two-pane chat in `ChatSplitScaffold.kt`. All call the same pet route, but a
  phone run covers only the first two layouts. A1, A2 and A3 are separate on
  purpose.
- `ChatScreen`'s `nmOpenPet` callback is nullable and falls back to the
  ordinary agent profile when omitted. Both current production callers set
  it; a new chat surface that forgets it would silently turn the face into a
  profile entry. A1 to A3 cover the current call sites only.
- The main screen has two different header implementations for the Chat tab
  and the other tabs. A change that shows today's drink or the working sip in
  one is not evidence for the other. A7, C9, C11 and F1 check both, and the
  working sip needs a separate lifecycle check because it is driven by agent
  state, not by the care purchase.
- The `.6` sip reuses Mera's original SVG typing paws in the working scene; it
  must not draw a grip-paw or second paw layer. A still with the cup at her
  mouth can look right while a duplicate hand appears for one frame, so F1
  asks for the whole sequence. The header leaves transparent space around the
  round avatar for the cup and sip; only the circle is a tap target, and the
  cup, laptop and extra width must not block neighbouring title buttons. That
  is A6 and F4.
- The care root is expected to draw over the stage without taking pointer
  input outside its controls. A full-size clickable or pointer modifier on an
  ancestor would pass visual checks and fail B1/B2. The scrim is the deliberate
  exception and must both consume the touch and dismiss only the panel; the
  timing panel is above both.
- The petting reward and task, current drink and mood follow the phone's
  local date. Coins and stock carry over. Changing the date backward can
  grant another day's petting reward; the daily reset is not an anti-abuse
  feature and is not a purchase or serving limit.
- Process death, force-stop and sudden power loss are different. Atomic
  rename with an fsync'd temporary file protects against some partial writes,
  but only a host fault-injection test and a real device interruption can
  characterize the rest; D5 deliberately requires the user to distinguish
  "not executed" from "could not observe". Do not close a release with a
  partial coin/stock state.
- `MeraCare.state()` currently returns a zero-coin default while the background
  load has not produced its first value. The HUD is expected to replace it as
  soon as the store loads. A brief 0/empty flash is not data loss, but C6 asks
  the runner to record it; a persistent reset is a failure.
- Storage failures must not make the UI show a deduction that the next launch
  loses. The transaction order, failed-write state and corrupt-file backup are
  covered by the JVM tests, but C4, C6, C9 and D5 are the visible checks that
  the loaded state, header and controls agree after a real restart.

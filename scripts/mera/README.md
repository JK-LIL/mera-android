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

This is the manual acceptance checklist for the `.6` Android care loop and
working-drink sip. It is not a record of a completed run. A checked item needs
an observation on a real phone with the build recorded below; a host, emulator
or compiled test result does not check an item off by itself. Emulator results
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

1. Install the `.6` build over `.5` on a test device that already has a chat,
   a custom assistant name, settings, sign-in and saved care state. Check that
   they all survive, including coins, stock, today's drink, mood, the petting
   task and today's shop limit, and that Settings > Version shows
   1.0.11-mera.6 (64). A served drink still rests across the lower-right rim
   of the avatar circle, clear of the face and title controls.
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
   C2, C3, C5, E3 and F1 in Simplified Chinese and in one long-label locale.

### A. Entry, return and header

- [ ] **A1 Chat header.** From the Chat tab at rest, tap Mera's face, then
  return and tap her name. Both open the full pet page with the care layer
  visible. The page's *Back to main screen* returns to the same Chat tab and
  the same conversation state.
- [ ] **A2 Main tab header.** From Ideas, Goals or Library, tap the avatar and
  the name in the shared top bar. Both open the same pet page. Return and
  check that the selected tab and its scroll position are preserved.
- [ ] **A3 Wide split chat.** On a tablet, unfolded phone or wide emulator
  window that shows the two-pane chat, open a conversation and tap the avatar
  in the detail pane's header. The pet page opens from there too. *Back to
  main screen* returns to the same split view, not a second home or pet page.
  This is a separate call site from A1 and A2 and needs a wide window.
- [ ] **A4 System Back.** With no care panel open, press Back once: the pet
  page closes and the previous page is visible. Open a care panel, press Back
  once: only the panel closes. A second Back leaves the page. The page's own
  Back button still works while no panel is open.
- [ ] **A5 Re-entry.** Open and close the pet page ten times in a row, using
  the header entry and system Back. There is one care layer, not a stack of
  them. One tap still opens the page, one Back still returns, and opening or
  closing the page does not change coins, stock, the petting task or mood.
- [ ] **A6 Header tap behavior.** While the agent works, tapping the header
  capsule still does not open the pet page. After the run finishes, the
  existing completion tap still behaves as described in
  [docs/android.md](../../docs/android.md). The room the header now leaves for
  the resting cup and the sip adds no new click target: tapping the parts of
  the cup or laptop outside the circle, or the transparent space around it,
  neither opens the pet page nor blocks the title buttons. Taps within the
  circle keep the original avatar or completion behavior described above,
  including where the resting cup overlaps it. The cup and care controls do
  not add another click target over the avatar.
- [ ] **A7 Today's drink in both headers.** A served drink rests across the
  lower-right rim of the avatar circle in the Chat header and in the shared
  header on Ideas and Goals. They are separate header implementations; one
  showing the drink does not prove the other. With no drink served for the
  current local day, neither header shows one, including after a purchase that
  only added a cup to
  *Items* > *Food*. During work, the sequence in F1 must appear in both
  headers, not only the Chat header.

### B. Layering, touch and panels

- [ ] **B1 Petting outside controls.** With the care layer visible, start a
  head, ear or tail gesture on the character in an area not covered by a care
  control. It reaches the stage with the same response and hit test as before.
  This is the check that a full-size care root does not eat the stage.
- [ ] **B2 Controls consume their own touches.** Tap and drag on the *Shop*,
  *Items* and *Today’s drink* docks, the task list and an open panel. Those
  touches must not start a head pet, even when the control lies over the
  character. A control that does nothing visible must still not fall through
  to petting.
- [ ] **B3 Scrim dismissal.** Open each of Daily tasks, Shop, Items and
  Today’s drink. Tap a dim area outside the panel. The panel closes, no pet is
  triggered, no purchase or serve happens, and the page does not navigate.
  With a panel open, tap the location of the underlying *Back to main screen*
  and *Character settings* buttons; the panel closes, and the underlying
  button does not activate. Pressing Back is covered by A4.
- [ ] **B4 No click-through.** With a panel open, tap directly over Buy or
  Give her a drink while it is disabled or hidden by the scrim. No transaction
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
  shows *No clothes in the shop yet.* with no button. On *Drinks*, tap Buy for
  the orange juice while coins are 0. The answer is *Not enough coins.*; coins
  stay 0, stock stays empty and the shop is still available. Open Items and
  visit its three tabs: *Food* shows *No drinks yet. Have a look in the shop.*
  with *Go to shop*; *Items* and *Decor* each show *No items yet.* with no
  button. There are no Drinks or Clothes stock tabs in Items. Visiting those
  tabs changes no coins, stock, mood or today's drink. Open Today’s drink: it
  explains that it is empty and offers *Go to shop*. That button opens the
  Shop, and changing panels changes no state.
- [ ] **C2 First pet.** Close all panels. Pet her head once. Coins become 10,
  the pet task becomes 1/1 and is marked done. The line *Head pat done, coins
  +10* appears once, and there is no Claim button or claim step anywhere.
  Pet again, then pet an ear, rub a paw and pull the tail: coins stay 10, the
  line does not appear again, and the task stays done. The mood is still
  *Normal*.
- [ ] **C3 Buy only.** On *Shop* > *Drinks*, buy *Freshly squeezed orange
  juice* for 6. Coins become 4, *Items* > *Food* shows one orange juice, and
  Today’s drink and mood stay empty and Normal. Try to buy another drink and
  retry orange: the Buy buttons are disabled, no more coins are spent, stock
  stays at one and Shop shows *You already bought a drink today.* Return to
  the main screen: the header still shows no today's drink. A purchase has not
  chosen the day's drink.
- [ ] **C4 Restart after buying.** Force-stop the app immediately after C3,
  launch it and open the pet page. Coins are 4, Food has one orange juice,
  Today’s drink is empty and the shop still reports today's purchase used.
  No purchase is duplicated and the pet task stays done. Petting again adds
  nothing.
- [ ] **C5 Serve from Food.** Open Items > Food and tap *Give her a drink* for
  the orange juice. Coins stay 4, that cup leaves Food, Today’s drink becomes
  *Freshly squeezed orange juice* and the mood
  becomes *Happy*. The line *She loves it. Today’s mood is Happy.* appears.
  Food shows *You already picked today’s drink.* and no enabled Give her a
  drink button. When the last cup is gone, Food says *No drinks yet. Have a
  look in the shop.* The Today’s drink shortcut shows the orange juice as
  served, with *She loves it. Today’s mood is Happy.* and *A little break~*,
  and offers no serve button. Return to the main screen: both the Chat header
  and a tab header show the orange juice at rest across the lower-right rim of
  the avatar circle.
- [ ] **C6 Restart after serving.** Force-stop and relaunch on the same local
  day. The page shows 4 coins, the orange juice as today's drink, Happy, the
  petting task done and no stock. The header still shows the orange juice. The
  saved values replace the initial display after loading; a persistent 0-coin
  or empty-drink state is a failure. Record whether a brief 0 or empty value
  flashes before the saved state appears. Pressing Serve or opening the panels
  cannot serve the day a second time.
- [ ] **C7 Next day, purchase without serving.** Force-stop, set the local
  date to the next day at noon and launch. Coins remain 4, Today’s drink is
  empty, mood is Normal, the petting task is 0/1,
  the shop is available and the header has no drink. Pet the head once
  (coins 14), then buy *Matcha latte* for 10 (coins 4). Food has one matcha
  latte. Open Today’s drink while no drink is picked: it lists that cup as an
  available serve action; close it without serving. Start a working run with
  this unserved cup in stock. The header still shows no today's drink and must
  not raise a cup, because nothing has been served. After the run, Food still
  has one matcha latte and coins are still 4.
- [ ] **C8 Carry stock into the next day.** Force-stop, set the next local
  date at noon and launch. Coins are 4, the matcha latte remains in Food,
  today's drink is empty, mood is Normal, the petting task is 0/1 and the shop
  is available. Pet (coins 14) and buy a second *Matcha latte* for 10 (coins 4).
  Food now has two matcha lattes, Today’s drink is still empty and Shop
  reports today's purchase used.
- [ ] **C9 Serve once with stock remaining, then work.** Force-stop, set the
  next local date at noon and launch. Coins are 4, two matcha lattes remain,
  today's drink is empty and the petting task is 0/1. Pet (coins 14), then serve one
  matcha latte from Food. One matcha latte remains, Today’s drink shows the
  matcha latte, mood is Happy and coins are 14. The
  header shows the matcha latte. Start a working run and watch at normal speed
  for one complete sip as detailed in F1: the original paws push the laptop
  aside, take the matching cup to her mouth, drink with the short line
  *A little break~*, set it down and pull the laptop back before typing again.
  The first sip can take more than one run to appear. Observe the header while
  the run is active, then let it finish. Food still has one
  matcha latte, Today’s drink is still the matcha latte and coins are still
  14. The care mood is still Happy until midnight. At rest the sip animation
  and bubble do not remain; the cup returns to rest across the lower-right rim
  and today's drink is still served. Neither the cup nor the bubble may consume
  the remaining stock or add coins.
- [ ] **C10 Enough for a second drink type.** Force-stop, set the next local
  date at noon and launch. Coins are 14, one matcha latte remains, Today’s
  drink is empty, mood is Normal and the petting task is 0/1. Pet (coins 24) and buy
  *Strawberry milk* for 8 (coins 16). Food now has one matcha latte and one
  strawberry milk. Do not serve either one. The header still has no drink and
  Shop reports today's purchase used.
- [ ] **C11 Serve through Today’s drink.** Force-stop, set the next local date
  at noon and launch. Coins are 16, the matcha latte and strawberry milk
  remain, today's drink is empty and the petting task is 0/1. Pet (coins 26) and buy
  *Bubble tea* for 8 (coins 18). The shop is now used for the day; three cups
  are in Food. Open Today’s drink while no drink is picked. Its list offers
  the stock cups; use it to serve the bubble tea. One bubble tea leaves stock,
  the matcha latte and strawberry milk remain, Today’s drink is the bubble
  tea, mood is Happy and coins stay 18. The Today’s drink panel now shows the
  bubble tea as served, with *She loves it. Today’s mood is Happy.* and the
  short *A little break~* line, and offers no serve button. Food shows
  *You already picked today’s drink.* and keeps the remaining stock rows, with
  every Give her a drink button disabled. Tap the disabled serve buttons for
  the matcha latte or strawberry milk: no cup is taken, coins and today's
  drink do not change and there is no negative stock. The header shows the
  bubble tea. Force-stop,
  relaunch and confirm the same values and that a second serve is still
  refused.
- [ ] **C12 Last day of the walkthrough.** Force-stop, set the next local date
  at noon and launch. Coins are 18; the unserved matcha latte and strawberry
  milk remain; Today’s drink is empty; mood is Normal; the petting task is 0/1;
  the shop is available again; both headers have no drink. The stock and coins
  from the previous days survived, and having stock did not carry yesterday's
  drink or mood into the new day.

### D. Rollover, concurrency and interrupted writes

- [ ] **D1 Offline care.** After onboarding, turn on airplane mode. On a day
  when today's drink has not been picked and at least one cup is available,
  buy a drink and serve it. Both complete, coins and stock change exactly as
  in C3 and C5, the header updates, and no action waits for a network error.
  Restore network for the working-drink sip checks.
- [ ] **D2 Live midnight.** From a day with a completed pet task, a used shop
  purchase, a served drink, Happy mood and at least one leftover cup, leave
  the pet page open and set the phone clock to 23:58 on that same date. Do not
  touch the app across midnight. Within one minute after the local date
  changes, coins and stock must be unchanged, today's drink must clear, mood
  must return to Normal, the petting task must be 0/1 and the shop must be available
  again. Then leave the page and check that the header has dropped the drink.
  If the date is changed while the app is open instead, the same refresh must
  happen within 60 seconds without closing and reopening the page.
- [ ] **D3 Date and time zone moves.** With the app stopped, move the local
  date forward, backward and across a time zone that changes the local date;
  launch after each. Each change is a new local day: reward, task, shop limit
  and today's drink reset, while coins and stock survive. No crash, zeroing,
  negative stock or duplicated cup occurs. Record that changing the phone's
  date can intentionally grant another day's reward; the game keys its limits
  to the current local date and has no server-side time check.
- [ ] **D4 Rapid and simultaneous actions.** Use a fresh day with 10 or more
  coins and no purchase yet. Double-tap Buy for one drink as fast as possible
  and repeat with two fingers on two different Buy buttons. At most one
  purchase completes: coins fall by exactly that drink's price, stock rises by
  exactly one and Shop reports the purchase used. On a new day with at least
  two stock cups and no today's drink, double-tap one *Give her a drink* and
  then use two fingers on two different enabled drink buttons in Food or
  Today’s drink. At most one serve completes; stock falls by one, today's
  drink has one value and mood is Happy. No negative count, error toast after
  a success or second cup taken.
- [ ] **D5 Interrupted write.** Repeat this several times on fresh days: tap
  Buy (or Give her a drink) and immediately press Home, press Back or
  force-stop the app within the same moment. Relaunch and compare coins and
  stock. The transaction is either fully present or fully absent: coins are
  never lower without the cup in Food, and a cup is never gone without the
  day's drink and Happy mood. If the timing cannot be captured reliably, mark
  this unverified rather than pass. A process kill is not a power-loss test.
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
  Every Buy, Give her a drink, dock and group tab target can be hit without
  its neighbor winning the touch.
- [ ] **E2 Light and dark appearance.** In both light and dark system themes,
  the overlay, cup art, disabled states, active states and feedback are
  distinguishable. Normal/Happy, bought/sold out, done/not done and enabled
  versus disabled are not conveyed by color alone.
- [ ] **E3 Locales and placeholders.** In English, Simplified Chinese and at
  least one long-word locale (for example German or Polish), open every dock
  and panel and force each active, disabled, empty, sold-out, insufficient,
  already-served and error state. No `nm_care_*` key, raw `%1$d`/`%1$s`, old
  label or untranslated fallback appears. The four names and prices and the
  coin and progress numbers render in the selected locale. Check a few other
  shipped locales for clipped labels; the full 17-locale resource check still
  belongs to the host validation.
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
  including when cups are only in stock in Food or Items, start several working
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

### Host and instrumented coverage

Run the care state tests from the repository root:

```sh
./gradlew :app:testDebugUnitTest --tests 'io.github.nanomuse.care.*' \
  --console=plain --no-daemon
```

They cover the engine's day rollover, serialized transactions, codec round
trips, failed writes, corrupt-file handling and same-day limits. The Compose
care tests under `androidTest` drive only the pure `CareContent` layer with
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
- Coins, stock, limits and the petting task are tied to the phone's local calendar date,
  which the user can change. Backward date changes can therefore grant another
  local day's reward or limit. That follows the product's local-date rule, not
  a duplicate transaction inside one day, but it means the data is not
  tamper-proof and the daily reset is not an anti-abuse feature.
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

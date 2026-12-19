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

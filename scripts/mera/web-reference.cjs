#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// Original web (WebGL2 / ANGLE SwiftShader) reference capture for the native
// Mera port. The native-egl-qa log is the single source of scenario timing and
// touch coordinates. Every scenario runs in a fresh page and the page is frozen
// (`freeze=1`) so rAF cannot mutate state while the deterministic driver steps
// simulate(dt) itself. The context hook only stores the existing
// WebGL2RenderingContext for a readback; it does not wrap GL calls.
//
// --reference fixed: the unmodified original page; the native simulation runs control on every
// 120 Hz tick. A source log frame F is 1/60 s; its events take effect only in
// the first fixed tick whose endpoint is strictly greater than F/60. The driver
// therefore runs ticks 2F-1 and 2F, dispatches frame F's events, and the page
// uses P.substeps=1 with two simulate(1/120) calls. This matches native FIFO
// semantics (a): an event exactly on a tick boundary starts on the next tick.
// --reference legacy: the original 60 Hz / P.substeps=2 historical capture with
// events at the start of the frame (the old "half a frame early" semantics).
// --reference normalized (default): diagnostic reference, NOT the unmodified original.
// A temporary copy of the bundle patches only Reactions.update in the embedded
// mera-lab/reactions.js module so its secondary sway is normalized by
// frameScale = dt * 60 (the native Reactions::update rule); P.substeps=1 and
// every other formula/layout stay identical to fixed. Patch content, module
// hashes and loaded-bundle hash are recorded. Original source files are never
// written.

'use strict';
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const crypto = require('node:crypto');
const {pathToFileURL} = require('node:url');
const assert = require('node:assert/strict');

const args = process.argv.slice(2);
function option(name, fallback = null) {
  const i = args.indexOf(name);
  if (i < 0) return fallback;
  if (i + 1 >= args.length) throw new Error(`Missing value after ${name}`);
  return args[i + 1];
}

const logPath = option('--log');
if (!logPath) {
  console.error('Usage: node scripts/mera/web-reference.cjs --log <native-egl.json> --out <DIR> [--reference fixed|legacy] [--bundle <mera-lab.html>] [--launcher <check-headless-gl.cjs>]');
  process.exit(2);
}
const referenceMode = option('--reference', 'normalized');
if (referenceMode !== 'fixed' && referenceMode !== 'legacy' && referenceMode !== 'normalized') {
  throw new Error(`--reference must be fixed, legacy or normalized, got ${referenceMode}`);
}
const timing = referenceMode === 'legacy'
  ? {mode: 'legacy', sourceHz: 60, driverHz: 60, substeps: 2, ticksPerSourceFrame: 1, dtSeconds: 1 / 60}
  : {mode: referenceMode, sourceHz: 60, driverHz: 120, substeps: 1, ticksPerSourceFrame: 2, dtSeconds: 1 / 120};
const sourceIsPatched = referenceMode === 'normalized';
const outDir = path.resolve(option('--out', '/tmp/mera-native-qa/egl/web'));
const repoRoot = path.resolve(__dirname, '../..');
const mpetRoot = path.resolve(process.env.MERA_MPET_ROOT || path.join(repoRoot, '..', 'mpet'));
const bundlePath = path.resolve(option('--bundle', path.join(mpetRoot, 'dist/mera-lab.html')));
const prebuiltPath = option('--prebuilt', path.join(path.dirname(bundlePath), 'gpu-atlas-prebuilt.js'));
const launcherPath = path.resolve(option('--launcher', path.join(mpetRoot, 'tools/check-headless-gl.cjs')));
const native = JSON.parse(fs.readFileSync(logPath, 'utf8'));
assert.equal(native.viewport.cssWidth, 384, 'Scenario screen mapping assumes 384 CSS px');
assert.equal(native.viewport.cssHeight, 639, 'Scenario screen mapping assumes 639 CSS px');
assert(Number.isInteger(native.viewport.width) && native.viewport.height > 0, 'Missing native viewport');
assert(Array.isArray(native.scenarios), 'Missing scenarios in native log');
const {launchChromium} = require(launcherPath);

const sha256Buffer = buffer => crypto.createHash('sha256').update(buffer).digest('hex');
const sha256 = file => sha256Buffer(fs.readFileSync(file));

// Diagnostic normalized reference: produce a temporary bundle copy where only
// the embedded Reactions.update is changed, exactly as native Reactions::update
// normalizes its secondary sway by frameScale = dt * 60. No product file is
// edited and the original bundle hash is retained beside the loaded-copy hash.
function normalizeReactionsModule(source) {
  const start = source.indexOf('  update({items');
  const end = source.indexOf('\n  reset() {', start);
  if (start < 0 || end < 0 || end <= start) throw new Error('Cannot locate Reactions.update in the embedded module');
  let body = source.slice(start, end);
  const changes = [];
  const replaceOnce = (needle, replacement, what) => {
    const at = body.indexOf(needle);
    if (at < 0) throw new Error(`Normalized reference patch could not find: ${what}`);
    if (body.indexOf(needle, at + needle.length) >= 0) throw new Error(`Normalized reference patch matched more than once: ${what}`);
    body = body.slice(0, at) + replacement + body.slice(at + needle.length);
    changes.push({what, before: needle, after: replacement});
  };
  replaceOnce(
    '    const idle = this.idleAmp;\n\n    this.energy += (target - this.energy) * (target > this.energy ? 0.12 : 0.025);',
    '    const idle = this.idleAmp;\n    const frameScale = dt * 60;\n\n' +
      '    const factor = target > this.energy ? 0.12 : 0.025;\n' +
      '    this.energy += (target - this.energy) * (1 - Math.pow(1 - factor, frameScale));',
    'frameScale = dt * 60 and native-equivalent energy smoothing');
  replaceOnce('    const e = this.energy;', '    const e = this.energy;\n    const emit = frameScale;', 'emit = frameScale');
  const emissionLines = [
    ['            p.x += Math.sin(this.slow + t * 2.1) * idle * 0.9 * t * (1 - tailMode);',
      '            p.x += Math.sin(this.slow + t * 2.1) * idle * 0.9 * t * (1 - tailMode) * emit;', 'tail slow sway x'],
    ['            p.y += Math.cos(this.slow * 0.7 + t * 2.1) * idle * 0.35 * t * (1 - tailMode);',
      '            p.y += Math.cos(this.slow * 0.7 + t * 2.1) * idle * 0.35 * t * (1 - tailMode) * emit;', 'tail slow sway y'],
    ['            p.y += Math.sin(this.slow * 1.2 + t * 1.4) * idle * 0.35 * t;',
      '            p.y += Math.sin(this.slow * 1.2 + t * 1.4) * idle * 0.35 * t * emit;', 'ears slow sway y'],
    ['            p.y += Math.sin(this.phase * 1.3 + t * 1.7) * e * 0.55 * t;',
      '            p.y += Math.sin(this.phase * 1.3 + t * 1.7) * e * 0.55 * t * emit;', 'ears fast sway y'],
    ['            p.x += Math.sin(this.slow * 1.6 + 0.4) * idle * 1.1 * t;',
      '            p.x += Math.sin(this.slow * 1.6 + 0.4) * idle * 1.1 * t * emit;', 'ahoge slow sway x'],
    ['            p.y += Math.cos(this.slow * 1.9) * idle * 0.4 * t;',
      '            p.y += Math.cos(this.slow * 1.9) * idle * 0.4 * t * emit;', 'ahoge slow sway y'],
    ['            p.x += Math.sin(this.phase * 1.7 + 0.6) * e * 1.5 * t;',
      '            p.x += Math.sin(this.phase * 1.7 + 0.6) * e * 1.5 * t * emit;', 'ahoge fast sway x'],
    ['            p.y += Math.cos(this.phase * 1.9) * e * 0.5 * t;',
      '            p.y += Math.cos(this.phase * 1.9) * e * 0.5 * t * emit;', 'ahoge fast sway y'],
    ['            p.x += Math.sin(this.phase * 0.95 + ph + t * 2.8) * amp * t;',
      '            p.x += Math.sin(this.phase * 0.95 + ph + t * 2.8) * amp * t * emit;', 'hair sway x'],
    ['            p.y += Math.cos(this.phase * 0.72 + ph * 0.8 + t * 2) * amp * 0.35 * t;',
      '            p.y += Math.cos(this.phase * 0.72 + ph * 0.8 + t * 2) * amp * 0.35 * t * emit;', 'hair sway y'],
  ];
  for (const [needle, replacement, what] of emissionLines) replaceOnce(needle, replacement, what);
  return {source: source.slice(0, start) + body + source.slice(end), changes};
}

function buildNormalizedBundle(bundleFile) {
  const html = fs.readFileSync(bundleFile, 'utf8');
  const pattern = /("mera-lab\/reactions\.js"\s*:\s*"data:text\/javascript;base64,)([A-Za-z0-9+/=]+)(")/g;
  const matches = [...html.matchAll(pattern)];
  if (matches.length !== 1) throw new Error(`Expected one embedded mera-lab/reactions.js module, found ${matches.length}`);
  const match = matches[0];
  const originalModule = Buffer.from(match[2], 'base64').toString('utf8');
  const normalized = normalizeReactionsModule(originalModule);
  const patchedModule = normalized.source;
  const patchedHtml = html.slice(0, match.index) + match[1] +
    Buffer.from(patchedModule, 'utf8').toString('base64') + match[3] +
    html.slice(match.index + match[0].length);
  const originalBundleSha256 = sha256Buffer(Buffer.from(html, 'utf8'));
  const patchedBundleSha256 = sha256Buffer(Buffer.from(patchedHtml, 'utf8'));
  return {
    bytes: Buffer.from(patchedHtml, 'utf8'),
    originalModule,
    patchedModule,
    patch: {
      description: 'Temporary diagnostic copy: only Reactions.update is normalized by frameScale = dt * 60. ' +
        'The original page and bundle are untouched; valid behavior comes from the unmodified formulas and layout.',
      module: 'mera-lab/reactions.js',
      onlyChange: 'Reactions.update secondary sway energy smoothing and displacement emit scaling',
      frameScale: 'dt * 60',
      originalBundle: bundleFile,
      originalBundleSha256,
      patchedBundleSha256,
      originalModuleSha256: sha256Buffer(Buffer.from(originalModule, 'utf8')),
      patchedModuleSha256: sha256Buffer(Buffer.from(patchedModule, 'utf8')),
      changes: normalized.changes,
    },
  };
}
// Deterministic game clock. The page is frozen, so after loading we replace
// real time with paused Playwright Clock time and advance only to the rounded
// millisecond for each 60 Hz source frame. Real capture time can no longer
// perturb pointer speed (performance.now) or event timestamps.
const clockEpochMs = Date.UTC(2024, 0, 1, 0, 0, 0);
const clockEpoch = new Date(clockEpochMs);
const sourceFrameMs = frame => Math.round(frame * 1000 / 60);

function collectState() {
  const round = value => Number(Number(value).toFixed(5));
  const m = window.__mera;
  const P = m.P;
  const body = m.scene.body.part.bounds;
  const pivotX = body.x + body.w * 0.5;
  const pivotY = body.y + body.h * 0.62;
  const breathScale = 1 + Math.sin(m.state.t * Math.PI * 2 * P.breathSpeed) * P.breathAmp;
  const face = m.scene.items.find(item => item.id === 'face').mesh;
  const sample = (x, y) => {
    const fx = (x - face.bx) / face.dx, fy = (y - face.by) / face.dy;
    const col = Math.max(0, Math.min(face.cols - 1, Math.floor(fx)));
    const row = Math.max(0, Math.min(face.rows - 1, Math.floor(fy)));
    const tx = Math.max(0, Math.min(1, fx - col)), ty = Math.max(0, Math.min(1, fy - row));
    const stride = face.cols + 1, i = row * stride + col;
    const ids = [i, i + 1, i + stride, i + stride + 1];
    const ws = [(1 - tx) * (1 - ty), tx * (1 - ty), (1 - tx) * ty, tx * ty];
    let dx = 0, dy = 0;
    for (let k = 0; k < 4; k++) {
      const p = face.parts[ids[k]];
      dx += (p.x - p.ox) * ws[k];
      dy += (p.y - p.oy) * ws[k];
    }
    return {x: dx, y: dy};
  };
  const pivot = sample(364, 500), right = sample(386, 500), down = sample(364, 522);
  const a = (right.x - pivot.x) / 22, b = (right.y - pivot.y) / 22;
  const c = (down.x - pivot.x) / 22, d = (down.y - pivot.y) / 22;
  const expression = m.paw.expression;
  const pose = {
    breathScale, pivotX, pivotY,
    affine: [1 + a, b, c, 1 + d, pivot.x - a * 364 - c * 500, pivot.y - b * 364 - d * 500],
    poutFace: expression.poutFace, eyes: expression.eyes, poutBlink: expression.poutBlink,
    pawBlush: expression.pawBlush, pawShyMarks: expression.pawShyMarks,
  };
  const paw = m.paw;
  const tail = m.tailDodge.current;
  const sideValue = side => side === 'left' ? -1 : side === 'right' ? 1 : 0;
  const debug = {
    pointerActive: m.pointer.active, pointerDragging: m.pointer.dragging,
    pointerX: m.pointer.x, pointerY: m.pointer.y, pointerPress: m.pointer.press,
    pointerSpeed: m.pointer.speed, pointerCssSpeed: m.pointer.cssSpeed,
    pawSide: sideValue(paw.capturedSide), pawContact: paw.inContact, pawActive: paw.active,
    pawEnjoy: paw.enjoy, pawShy: paw.shy, pawAnger: paw.anger, pawGrab: paw.grab, pawPull: paw.pull,
    headX: m.headPose.x, headY: m.headPose.y, headRot: m.headPose.rot,
    earL: m.mood.earL, earR: m.mood.earR,
    tailAngle: tail.angle, tailDown: tail.down, tailRoot: tail.root, tailAmount: m.tailDodge.amount,
    fast: m.mood.fast, fastAmt: m.mood.fastAmt, tail: m.mood.tail, tailAmt: m.mood.tailAmt,
    pout: m.mood.pout, poutEyes: Boolean(m.mood.poutEyes),
  };
  const meshes = {};
  for (const id of ['tail', 'haunches', 'ears', 'body', 'chest-ruff', 'limbs', 'face', 'ahoge', 'hair-wings', 'hair-locks']) {
    const item = m.scene.items.find(candidate => candidate.id === id);
    if (!item?.mesh?.parts?.length) continue;
    meshes[id] = item.mesh.parts.flatMap(p => [round(p.x), round(p.y)]);
  }
  const roundedPose = {};
  for (const [key, value] of Object.entries(pose)) {
    roundedPose[key] = Array.isArray(value) ? value.map(round) : (typeof value === 'number' ? round(value) : value);
  }
  const roundedDebug = Object.fromEntries(Object.entries(debug).map(([key, value]) =>
    [key, typeof value === 'number' ? Number(value.toFixed(6)) : value]));
  return {time: m.state.t, pose: roundedPose, debug: roundedDebug, meshes};
}

function workspaceScript() {
  return () => {
    // Injected helpers only; no product function is replaced.
    window.__qaNativeRef = {
      dispatch(event) {
        const type = {down: 'pointerdown', up: 'pointerup', move: 'pointermove', cancel: 'pointercancel'}[event.action];
        if (!type) throw new Error(`Unknown action ${event.action}`);
        const end = event.action === 'up' || event.action === 'cancel';
        const target = end ? window : document.querySelector('.wrap');
        if (!target) throw new Error('Missing workspace');
        target.dispatchEvent(new PointerEvent(type, {
          bubbles: true, cancelable: true, composed: true, pointerId: 41, pointerType: 'touch', isPrimary: true,
          button: event.action === 'down' ? 0 : event.action === 'move' ? -1 : 0,
          buttons: event.action === 'down' || event.action === 'move' ? 1 : 0,
          clientX: event.x, clientY: event.y,
        }));
      },
      step(dt) {
        if (!(dt > 0)) return;
        const m = window.__mera;
        m.state.t += dt;
        m.updateBreath();
        m.simulate(dt);
      },
      capture(name, frame, nativeWidth, nativeHeight) {
        const m = window.__mera, gl = window.__qaWebGL;
        if (!gl) throw new Error('The WebGL2 context was not captured by the readback hook');
        m.render();
        m.gpuRenderer.finish();
        const w = gl.drawingBufferWidth, h = gl.drawingBufferHeight;
        if (w !== nativeWidth || h !== nativeHeight) throw new Error(`Backing size ${w}x${h}, native ${nativeWidth}x${nativeHeight}`);
        const pixels = new Uint8Array(w * h * 4);
        gl.readPixels(0, 0, w, h, gl.RGBA, gl.UNSIGNED_BYTE, pixels);
        let visible = 0, maxAlpha = 0, left = w, top = h, right = -1, bottom = -1;
        for (let y = 0; y < h; y++) {
          const source = (h - 1 - y) * w * 4;
          for (let x = 0; x < w; x++) {
            const alpha = pixels[source + x * 4 + 3];
            if (alpha > maxAlpha) maxAlpha = alpha;
            if (alpha > 0) {
              visible++;
              if (x < left) left = x;
              if (x > right) right = x;
              if (y < top) top = y;
              if (y > bottom) bottom = y;
            }
          }
        }
        const canvas = document.getElementById('gpuStage');
        const png = canvas.toDataURL('image/png');
        if (!png.startsWith('data:image/png;base64,')) throw new Error('Canvas did not produce a PNG');
        return {png, frame, name, stats: {visiblePixels: visible, maxAlpha, bbox: [left, top, right, bottom]}};
      },
    };
  };
}

async function openScenario(browser, nativeInfo, pageDir) {
  const context = await browser.newContext({
    viewport: {width: nativeInfo.viewport.cssWidth, height: nativeInfo.viewport.cssHeight},
    deviceScaleFactor: nativeInfo.viewport.deviceScaleFactor,
    isMobile: true, hasTouch: true, locale: 'zh-CN',
  });
  await context.addInitScript(() => {
    window.__qaWebGLHooked = false;
    const original = HTMLCanvasElement.prototype.getContext;
    HTMLCanvasElement.prototype.getContext = function(type, ...rest) {
      const context = original.call(this, type, ...rest);
      if (/^webgl2?$/.test(type) && context) window.__qaWebGL = context;
      return context;
    };
  });
  const page = await context.newPage();
  const errors = [];
  page.on('pageerror', error => errors.push(`pageerror: ${error.message}`));
  page.on('console', message => { if (message.type() === 'error') errors.push(`console: ${message.text()}`); });
  const url = new URL(pathToFileURL(path.join(pageDir, 'mera-lab.html')).href);
  for (const [key, value] of Object.entries({
    debug: 1, freeze: 1, embed: 'pet', theme: 'light', renderer: 'gpu', gpuAtlas: 'prebuilt',
  })) url.searchParams.set(key, String(value));
  await page.goto(url.href, {waitUntil: 'load', timeout: 45_000});
  await page.waitForFunction(() => {
    const m = window.__mera;
    return m?.activeRenderer === 'gpu' && m.gpuRenderer?.diagnostics?.ready &&
      document.documentElement.dataset.meraRenderer === 'gpu' && !m.assetLoading;
  }, null, {timeout: 120_000, polling: 100});
  await page.evaluate(workspaceScript());
  return {context, page, errors, url};
}

async function main() {
  for (const file of [bundlePath, prebuiltPath, launcherPath]) {
    if (!fs.existsSync(file)) throw new Error(`Missing reference dependency: ${file}`);
  }
  /** @type {string} */
  let pageDir = fs.mkdtempSync(path.join(os.tmpdir(), 'mera-web-reference-'));
  fs.mkdirSync(outDir, {recursive: true});
  const sourceBundleSha256 = sha256(bundlePath);
  let normalizedBundle = null;
  if (sourceIsPatched) {
    normalizedBundle = buildNormalizedBundle(bundlePath);
    fs.writeFileSync(path.join(pageDir, 'mera-lab.html'), normalizedBundle.bytes);
    // Evidence for audit only; the source checkout and loaded page copy are
    // otherwise left untouched. These known names may be overwritten on rerun.
    fs.writeFileSync(path.join(outDir, 'normalized-reactions.original.js'), normalizedBundle.originalModule);
    fs.writeFileSync(path.join(outDir, 'normalized-reactions.js'), normalizedBundle.patchedModule);
    fs.writeFileSync(path.join(outDir, 'normalized-patch.json'), JSON.stringify(normalizedBundle.patch, null, 2) + '\n');
  } else {
    fs.copyFileSync(bundlePath, path.join(pageDir, 'mera-lab.html'));
  }
  fs.copyFileSync(prebuiltPath, path.join(pageDir, 'gpu-atlas-prebuilt.js'));
  const browser = await launchChromium();
  const reference = {
    schema: 1,
    generator: 'web-reference.cjs',
    tools: {
      bundle: bundlePath,
      bundleSha256: sourceBundleSha256,
      loadedBundleSha256: normalizedBundle ? normalizedBundle.patch.patchedBundleSha256 : sourceBundleSha256,
      prebuilt: prebuiltPath, prebuiltSha256: sha256(prebuiltPath),
      normalizedPatch: normalizedBundle ? normalizedBundle.patch : null,
    },
    viewport: native.viewport,
    clock: {
      implementation: 'Playwright page.clock.install + pauseAt (fake Date/performance/timers/rAF)',
      installEpochUtc: clockEpoch.toISOString(),
      resolutionMs: 1,
      sourceFrameTime: 'pauseAt(pausedBase + round(sourceFrame * 1000 / 60)); called only with a future time',
      note: 'pauseAt is called once on a future instant to stop the clock; the observed base is read back per scenario',
      why: 'real waits and capture time change performance.now/event.timestamp and pointer speed',
    },
    driver: {
      mode: timing.mode,
      sourceHz: timing.sourceHz,
      physicsHz: timing.driverHz,
      substeps: timing.substeps,
      simulateDtSeconds: timing.dtSeconds,
      ticksPerSourceFrame: timing.ticksPerSourceFrame,
      eventPlacement: timing.mode !== 'legacy'
        ? 'after fixed tick 2F and before fixed tick 2F+1 (strictly after endpoint F/60)'
        : 'before the single 60 Hz simulate at source frame F',
      capturePlacement: timing.mode !== 'legacy'
        ? 'after fixed tick 2F and after dispatching frame F events'
        : 'after the single 60 Hz simulate at source frame F',
      originalWebPage: !sourceIsPatched,
      normalizedPatchApplied: sourceIsPatched,
      patchTarget: sourceIsPatched ? 'mera-lab/reactions.js Reactions.update only' : null,
    },
    scenarios: [],
  };
  try {
    for (const scenario of native.scenarios) {
      process.stderr.write(`scenario ${scenario.name}: `);
      const {context, page, errors, url} = await openScenario(browser, native, pageDir);
      try {
        await page.clock.install({time: clockEpoch});
        // pauseAt only moves forward. Pause well ahead of the freshly installed
        // fake date: page commands can be delayed by real render load, and the
        // running fake clock may already be past a small margin. The paused
        // base is read back afterwards; only relative source-frame offsets
        // matter, so the size of this jump does not affect the test timeline.
        const installedNow = await page.evaluate(() => Date.now());
        await page.clock.pauseAt(new Date(installedNow + 60_000));
        const clockBase = await page.evaluate(() => ({dateMs: Date.now(), perfMs: performance.now()}));
        const initial = await page.evaluate(() => {
          const m = window.__mera;
          return {
            frozen: m.state.frozen, t: m.state.t, pointerActive: m.pointer.active,
            dpr: m.cam.dpr, cw: m.cam.cw, ch: m.cam.ch,
            cam: {scale: m.cam.s, tx: m.cam.tx, ty: m.cam.ty, width: m.cam.cw, height: m.cam.ch},
            diagnostics: m.gpuRenderer.diagnostics,
            dataset: {...document.documentElement.dataset},
            inner: [innerWidth, innerHeight], dprDevice: devicePixelRatio,
            perfNow: performance.now(),
          };
        });
        assert.equal(initial.frozen, true, `${scenario.name}: page is not frozen`);
        assert(Math.abs(initial.t) < 1e-9, `${scenario.name}: state advanced before the deterministic driver`);
        assert.equal(initial.pointerActive, false, `${scenario.name}: pointer active at start`);
        assert(Math.abs(initial.perfNow - clockBase.perfMs) < 1e-6,
          `${scenario.name}: fake clock moved while paused (${initial.perfNow} vs ${clockBase.perfMs})`);
        if (!reference.clock.observedPausedBase) {
          reference.clock.observedPausedBase = {perfMs: clockBase.perfMs, dateUtc: new Date(clockBase.dateMs).toISOString()};
        }
        assert.deepEqual([initial.cw, initial.ch], [native.camera.width, native.camera.height],
          `${scenario.name}: web and native backing sizes differ`);
        assert(Math.abs(initial.cam.scale - native.camera.scale) < 1e-4 &&
               Math.abs(initial.cam.tx - native.camera.tx) < 1e-2 &&
               Math.abs(initial.cam.ty - native.camera.ty) < 1e-2,
          `${scenario.name}: web camera differs from native: ${JSON.stringify(initial.cam)} vs ${JSON.stringify(native.camera)}`);
        assert.equal(initial.dataset.meraGpuAtlas, 'prebuilt', `${scenario.name}: prebuilt atlas not active`);
        reference.backend ??= initial.diagnostics;
        reference.camera ??= initial.cam;
        reference.page ??= {inner: initial.inner, dprDevice: initial.dprDevice, url: url.href};
        // P is exposed by the unmodified debug page; no test-only page copy is
        // needed. The fixed reference uses P.substeps=1 (one 1/120 step per
        // simulate call), while legacy keeps P.substeps=2 (one 1/60 call).
        const appliedSubsteps = await page.evaluate(substeps => {
          const P = window.__mera?.P;
          if (!P || typeof P.substeps !== 'number') throw new Error('P.substeps is not exposed');
          P.substeps = substeps;
          return P.substeps;
        }, timing.substeps);
        assert.equal(appliedSubsteps, timing.substeps, `${scenario.name}: P.substeps was not applied`);
        if (reference.appliedP == null) reference.appliedP = appliedSubsteps;
        else assert.equal(reference.appliedP, appliedSubsteps, `${scenario.name}: page substeps differ between scenarios`);

        const eventsByFrame = new Map();
        for (const event of scenario.events) {
          if (!eventsByFrame.has(event.frame)) eventsByFrame.set(event.frame, []);
          eventsByFrame.get(event.frame).push(event);
        }
        const capturesByFrame = new Map();
        for (const capture of scenario.captures) {
          if (!capturesByFrame.has(capture.frame)) capturesByFrame.set(capture.frame, []);
          capturesByFrame.get(capture.frame).push(capture);
        }
        const states = [];
        for (let frame = 0; frame <= scenario.frames; frame++) {
          if (frame > 0) {
            // Jump the paused clock to this source frame's deterministic time.
            // No real sleep and no capture-time drift can reach the page.
            await page.clock.pauseAt(new Date(clockBase.dateMs + sourceFrameMs(frame)));
          }
          const events = eventsByFrame.get(frame) || [];
          await page.evaluate(({events, frame, timing}) => {
            const ref = window.__qaNativeRef;
            if (timing.mode !== 'legacy') {
              // Native FIFO: an event at F/60 is strictly later than the
              // endpoint of tick 2F-1 and equal to tick 2F's endpoint, so it
              // is not used by either tick of source frame F. It starts with
              // tick 2F+1. Run both ticks first, then dispatch. Frame 0 has no
              // tick; native advance(0) only establishes the clock.
              if (frame > 0) {
                ref.step(timing.dtSeconds); // fixed tick 2F-1
                ref.step(timing.dtSeconds); // fixed tick 2F
              }
              for (const event of events) ref.dispatch(event);
            } else {
              // Historical 60 Hz / two-substep semantics: events at the head of
              // the 1/60 simulate, both substeps see them.
              for (const event of events) ref.dispatch(event);
              if (frame > 0) ref.step(timing.dtSeconds);
            }
          }, {events, frame, timing});
          const captures = capturesByFrame.get(frame) || [];
          for (const capture of captures) {
            const result = await page.evaluate(({name, frame, width, height}) =>
              window.__qaNativeRef.capture(name, frame, width, height),
            {name: capture.name, frame, width: native.viewport.width, height: native.viewport.height});
            const state = await page.evaluate(collectState);
            assert(Math.abs(state.time - frame / 60) < 2e-6,
              `${capture.name}: game clock ${state.time}s does not match frame ${frame}/60`);
            const base64 = result.png.slice('data:image/png;base64,'.length);
            fs.writeFileSync(path.join(outDir, `${capture.name}.png`), Buffer.from(base64, 'base64'));
            assert(result.stats.visiblePixels > 0, `${capture.name}: empty readback`);
            states.push({
              name: capture.name, frame,
              driverFrame: frame * timing.ticksPerSourceFrame,
              time: state.time,
              drawCalls: null,
              visiblePixels: result.stats.visiblePixels, bbox: result.stats.bbox,
              pose: state.pose, debug: state.debug, meshes: state.meshes,
            });
            process.stderr.write(`.${capture.name}`);
          }
          // compact progress for the many no-capture frames.
          if (frame % 30 === 0) process.stderr.write('.');
        }
        if (errors.length) throw new Error(`${scenario.name}: page errors: ${errors.join(' | ')}`);
        reference.scenarios.push({
          name: scenario.name, frames: scenario.frames, events: scenario.events,
          captures: scenario.captures, states,
        });
        process.stderr.write(` ok (${errors.length} errors)\n`);
      } finally {
        await context.close();
      }
    }
  } finally {
    await browser.close();
    fs.rmSync(pageDir, {recursive: true, force: true});
  }
  const target = path.join(outDir, 'web-egl.json');
  fs.writeFileSync(target, JSON.stringify(reference, null, 2) + '\n');
  const origin = sourceIsPatched ? 'normalized diagnostic, test-only Reactions.update patch; NOT the original page' : 'unmodified original page';
  console.log(`Wrote web reference (${timing.mode}: ${timing.driverHz} Hz / ${timing.substeps} substep(s); ${origin}): ` +
    `${target}, ${reference.scenarios.length} scenarios, ` +
    `${reference.scenarios.reduce((n, s) => n + s.states.length, 0)} captures (ANGLE/SwiftShader renderer: ` +
    `${reference.backend?.unmaskedRenderer ?? reference.backend?.renderer})`);
}

main().catch(error => {
  console.error(error?.stack || error);
  process.exit(1);
});

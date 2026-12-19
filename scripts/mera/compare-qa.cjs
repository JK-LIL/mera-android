#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// Compare native-egl-qa output with the original page captured by
// web-reference.cjs at 768x1278. Strict simulation-state gates and visual
// equivalence gates are reported separately and neither is relaxed for a
// reference mode. --reference normalized (default) is a diagnostic temporary
// copy whose only change is Reactions.update frameScale = dt * 60; it is gating
// but must never be described as the original page. --reference fixed is the
// unmodified original page at 120 Hz / one substep and is gating (original
// strict full-mesh state is expected to expose the secondary-sway mismatch).
// --reference legacy is the original 60 Hz / two-step reference and is a
// historical report only (facts still shown, exit 0).

'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const assert = require('node:assert/strict');
const sha256File = file => crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');

function loadPngCodec() {
  const candidates = [];
  if (process.env.MERA_QA_PNG_MODULE) candidates.push(process.env.MERA_QA_PNG_MODULE);
  for (const name of ['playwright-core/lib/utilsBundle.js', 'playwright/lib/utilsBundle.js',
    '@playwright/test/lib/utilsBundle.js']) {
    try { candidates.push(require.resolve(name, {paths: [process.cwd(), __dirname]})); } catch {}
  }
  // Existing this-box fallback; CI can set MERA_QA_PNG_MODULE or provide
  // playwright-core in node resolution paths.
  candidates.push('/opt/dsha-headless-153-pw163/node_modules/playwright-core/lib/utilsBundle.js');
  for (const candidate of candidates) {
    try { return require(candidate).PNG; } catch {}
  }
  throw new Error('Cannot load a PNG codec; set MERA_QA_PNG_MODULE to playwright-core/lib/utilsBundle.js');
}

const args = process.argv.slice(2);
function option(name, fallback = null) {
  const i = args.indexOf(name);
  if (i < 0) return fallback;
  if (i + 1 >= args.length) throw new Error(`Missing value after ${name}`);
  return args[i + 1];
}
const referenceMode = option('--reference', 'normalized');
if (referenceMode !== 'fixed' && referenceMode !== 'legacy' && referenceMode !== 'normalized') {
  throw new Error(`--reference must be fixed, legacy or normalized, got ${referenceMode}`);
}
const fixedClock = referenceMode !== 'legacy';
const nativeDir = path.resolve(option('--native', '/tmp/mera-native-qa/egl'));
const webDir = path.resolve(option('--web', path.join(nativeDir, 'web')));
const output = path.resolve(option('--out', path.join(nativeDir, 'compare.json')));
const PNG = loadPngCodec();
const native = JSON.parse(fs.readFileSync(path.join(nativeDir, 'native-egl.json'), 'utf8'));
const web = JSON.parse(fs.readFileSync(path.join(webDir, 'web-egl.json'), 'utf8'));
const driver = web.driver || web.reference || (referenceMode === 'legacy'
  ? {mode: 'legacy', physicsHz: 60, substeps: 2, sourceHz: 60, ticksPerSourceFrame: 1}
  : null);
assert(driver, 'Web reference has no driver metadata; cannot verify this reference');
assert.equal(driver.mode, referenceMode, 'Web reference mode differs from --reference');
assert.equal(driver.sourceHz, 60, 'Source scenario frames must remain on the 60 Hz timeline');
assert.equal(driver.physicsHz, fixedClock ? 120 : 60, 'Unexpected web physics clock');
assert.equal(driver.substeps, fixedClock ? 1 : 2, 'Unexpected web substeps');
assert.equal(driver.ticksPerSourceFrame, fixedClock ? 2 : 1, 'Unexpected web driver frame scale');
const originalWebPage = driver.originalWebPage ?? (referenceMode !== 'normalized');
assert.equal(originalWebPage, referenceMode !== 'normalized',
  'A normalized diagnostic must never be reported as the original web page');
assert.equal(Boolean(driver.normalizedPatchApplied), referenceMode === 'normalized',
  'Normalized patch marker does not match --reference');
const normalizedPatch = web.tools?.normalizedPatch ?? null;
if (referenceMode === 'normalized') {
  assert(normalizedPatch, 'Normalized reference lacks its patch record');
  assert.equal(normalizedPatch.module, 'mera-lab/reactions.js');
  assert.equal(normalizedPatch.frameScale, 'dt * 60');
  assert.equal(normalizedPatch.originalBundleSha256, web.tools.bundleSha256,
    'Patch original bundle hash does not match the loaded source record');
  assert.equal(normalizedPatch.patchedBundleSha256, web.tools.loadedBundleSha256,
    'Patch patched bundle hash does not match the page copy that was loaded');
  assert(Array.isArray(normalizedPatch.changes) && normalizedPatch.changes.length > 0,
    'Normalized patch has no recorded changes');
  for (const [file, expected] of [
    ['normalized-reactions.original.js', normalizedPatch.originalModuleSha256],
    ['normalized-reactions.js', normalizedPatch.patchedModuleSha256],
  ]) {
    const evidence = path.join(webDir, file);
    if (fs.existsSync(evidence)) assert.equal(sha256File(evidence), expected, `${file}: saved evidence hash changed`);
  }
  if (fs.existsSync(normalizedPatch.originalBundle || '')) {
    assert.equal(sha256File(normalizedPatch.originalBundle), normalizedPatch.originalBundleSha256,
      'The original source bundle changed after the normalized reference was captured');
  }
} else {
  assert.equal(normalizedPatch, null, 'An unmodified reference must not carry a normalized patch');
}

function statFor(values, predicate) {
  let max = 0, min = Infinity, sum = 0, count = 0, finite = true;
  for (const value of values) {
    if (!predicate(value)) continue;
    if (!Number.isFinite(value)) { finite = false; continue; }
    max = Math.max(max, value);
    min = Math.min(min, value);
    sum += value;
    count++;
  }
  return {count, finite, max, min: count ? min : null, mean: count ? sum / count : null};
}

function compareMeshes(a, b) {
  const out = {parts: [], max: 0, totalPoints: 0, mismatchedParts: []};
  const keys = new Set([...Object.keys(a || {}), ...Object.keys(b || {})]);
  for (const key of [...keys].sort()) {
    const av = a?.[key], bv = b?.[key];
    if (!Array.isArray(av) || !Array.isArray(bv) || av.length !== bv.length) {
      out.mismatchedParts.push({part: key, native: av?.length ?? null, web: bv?.length ?? null});
      continue;
    }
    let max = 0, sum = 0;
    for (let i = 0; i < av.length; i++) {
      const d = Math.abs(av[i] - bv[i]);
      max = Math.max(max, d);
      sum += d * d;
      out.totalPoints++;
    }
    out.parts.push({part: key, points: av.length / 2, maxAbs: Number(max.toFixed(6)),
      rms: Number(Math.sqrt(sum / av.length).toFixed(6))});
    out.max = Math.max(out.max, max);
  }
  return out;
}

function comparePose(a, b) {
  const out = {scalars: {}, affine: null, maxAbs: 0};
  const scalarKeys = ['breathScale', 'pivotX', 'pivotY', 'poutFace', 'eyes', 'poutBlink', 'pawBlush', 'pawShyMarks'];
  for (const key of scalarKeys) {
    const d = Math.abs((a?.[key] ?? 0) - (b?.[key] ?? 0));
    out.scalars[key] = Number(d.toFixed(6));
    out.maxAbs = Math.max(out.maxAbs, d);
  }
  if (Array.isArray(a?.affine) && Array.isArray(b?.affine) && a.affine.length === b.affine.length) {
    const diffs = a.affine.map((v, i) => Math.abs(v - b.affine[i]));
    out.affine = {values: diffs.map(v => Number(v.toFixed(6))), maxAbs: Number(Math.max(...diffs).toFixed(6))};
    out.maxAbs = Math.max(out.maxAbs, Math.max(...diffs));
  } else {
    throw new Error('Affine arrays are missing from captured states');
  }
  return out;
}

function compareDebug(a, b) {
  const keys = new Set([...Object.keys(a || {}), ...Object.keys(b || {})]);
  const out = {}, maxima = [];
  for (const key of [...keys].sort()) {
    const av = a?.[key], bv = b?.[key];
    if (typeof av === 'number' && typeof bv === 'number') {
      const d = Math.abs(av - bv);
      out[key] = {native: av, web: bv, abs: Number(d.toFixed(6))};
      maxima.push([key, d]);
    } else {
      out[key] = {native: av, web: bv, equal: av === bv};
    }
  }
  maxima.sort((x, y) => y[1] - x[1]);
  return {fields: out, top: maxima.slice(0, 8).map(([key, value]) => ({key, abs: Number(value.toFixed(6))}))};
}

function imageStats(a, b) {
  if (a.width !== b.width || a.height !== b.height) throw new Error(`PNG size mismatch ${a.width}x${a.height} vs ${b.width}x${b.height}`);
  const {width: w, height: h, data: pa} = a;
  const pb = b.data;
  let visibleA = 0, visibleB = 0, maskIntersection = 0, maskUnion = 0;
  let exact = 0, close2 = 0, over8 = 0, over24 = 0;
  let sumPremul = 0, maxPremul = 0, sumStraight = 0;
  let leftA = w, topA = h, rightA = -1, bottomA = -1;
  let leftB = w, topB = h, rightB = -1, bottomB = -1;
  const channels = [0, 0, 0, 0];
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const i = (y * w + x) * 4;
      const aa = pa[i + 3], ab = pb[i + 3];
      const ma = aa > 8, mb = ab > 8;
      if (ma) maskIntersection++;
      if (ma || mb) maskUnion++;
      if (aa > 0) {
        visibleA++;
        leftA = Math.min(leftA, x); topA = Math.min(topA, y);
        rightA = Math.max(rightA, x); bottomA = Math.max(bottomA, y);
      }
      if (ab > 0) {
        visibleB++;
        leftB = Math.min(leftB, x); topB = Math.min(topB, y);
        rightB = Math.max(rightB, x); bottomB = Math.max(bottomB, y);
      }
      let worst = 0, worstPremul = 0;
      for (let c = 0; c < 4; c++) {
        const va = pa[i + c], vb = pb[i + c];
        const straight = c === 3 ? 0 : 1; // straight RGB comparison is noisy at alpha 0
        const d = Math.abs(va - vb);
        if (d) worst = Math.max(worst, d);
        if (straight && Math.min(aa, ab) < 8) {
          // ignore RGB below 8 alpha; the alpha channel is still compared
        } else {
          sumStraight += d;
        }
        const pva = c === 3 ? aa : Math.round(va * aa / 255);
        const pvb = c === 3 ? ab : Math.round(vb * ab / 255);
        const pd = Math.abs(pva - pvb);
        worstPremul = Math.max(worstPremul, pd);
        sumPremul += pd;
        channels[c] += pd;
        maxPremul = Math.max(maxPremul, pd);
      }
      if (worst === 0) exact++;
      if (worst <= 2) close2++;
      if (worst > 8) over8++;
      if (worst > 24) over24++;
    }
  }
  const pixels = w * h;
  const bbox = p => p.right < 0 ? null : [p.left, p.top, p.right, p.bottom];
  return {
    dimensions: [w, h],
    visibleA, visibleB,
    coverageRatioBoverA: visibleA ? visibleB / visibleA : null,
    maskIoU: maskUnion ? maskIntersection / maskUnion : 1,
    bboxA: bbox({left: leftA, top: topA, right: rightA, bottom: bottomA}),
    bboxB: bbox({left: leftB, top: topB, right: rightB, bottom: bottomB}),
    pixelCount: pixels,
    exactPixels: exact,
    within2Pixels: close2,
    over8Pixels: over8,
    over24Pixels: over24,
    meanAbsPremul: sumPremul / (pixels * 4),
    maxAbsPremul: maxPremul,
    channelMeanAbsPremul: channels.map(value => value / pixels),
    meanAbsStraight: sumStraight / (pixels * 4),
  };
}

function imageQuality(stats) {
  const psnr = stats.meanAbsPremul === 0 ? Infinity : 20 * Math.log10(255 / Math.max(1e-9, Math.sqrt(
    stats.channelMeanAbsPremul.reduce((sum, value) => sum + value * value, 0) / 4)));
  return {...stats, psnrPremul: Number.isFinite(psnr) ? Number(psnr.toFixed(2)) : null};
}

const report = {
  schema: 1,
  reference: {
    mode: referenceMode,
    enforced: referenceMode !== 'legacy',
    historical: referenceMode === 'legacy',
    originalWebPage: referenceMode !== 'normalized',
    normalizedPatchApplied: referenceMode === 'normalized',
    sourceHz: driver.sourceHz,
    physicsHz: driver.physicsHz,
    substeps: driver.substeps,
    ticksPerSourceFrame: driver.ticksPerSourceFrame,
    eventPlacement: driver.eventPlacement,
    capturePlacement: driver.capturePlacement,
  },
  native: {
    backend: native.backend,
    camera: native.camera,
    source: path.join(nativeDir, 'native-egl.json'),
  },
  web: {
    backend: web.backend && {
      renderer: web.backend.renderer, unmaskedRenderer: web.backend.unmaskedRenderer,
      softwareHint: web.backend.softwareHint, version: web.backend.version,
    },
    camera: web.camera,
    bundle: web.tools?.bundle, bundleSha256: web.tools?.bundleSha256,
    prebuiltSha256: web.tools?.prebuiltSha256,
    loadedBundleSha256: web.tools?.loadedBundleSha256,
    normalizedPatch,
    driver,
  },
  cameraDelta: {
    scale: Math.abs(native.camera.scale - web.camera.scale),
    tx: Math.abs(native.camera.tx - web.camera.tx),
    ty: Math.abs(native.camera.ty - web.camera.ty),
  },
  scenarios: [],
  gates: {
    // Set only after the port is expected to be semantically identical. These
    // are deliberately much tighter than a visual-regression screenshot gate:
    // the same state/input should produce the same cloth, not merely a similar
    // picture. Thresholds are unchanged between fixed and legacy modes.
    meshMaxAbsWorld: 0.25,
    poseMaxAbs: 0.02,
    affineMaxAbs: 0.01,
    maskIoU: 0.995,
    coverageRelative: 0.02,
    meanAbsPremul: 4.0,
  },
  gateGroups: {
    strictState: ['mesh', 'pose', 'affine'],
    visual: ['maskIoU', 'coverage', 'meanAbsPremul'],
  },
};

const nativeScenarios = new Map(native.scenarios.map(scenario => [scenario.name, scenario]));
for (const webScenario of web.scenarios) {
  const nativeScenario = nativeScenarios.get(webScenario.name);
  assert(nativeScenario, `Native log lacks scenario ${webScenario.name}`);
  assert.equal(webScenario.frames, nativeScenario.frames, `${webScenario.name}: frame count differs`);
  assert.deepEqual(webScenario.events, nativeScenario.events, `${webScenario.name}: events differ`);
  assert.deepEqual(webScenario.captures, nativeScenario.captures, `${webScenario.name}: captures differ`);
  const nativeStates = new Map(nativeScenario.states.map(state => [state.name, state]));
  const scenario = {
    name: webScenario.name, reference: referenceMode,
    images: [], worstMesh: 0, worstPose: 0, worstAffine: 0,
  };
  for (const webState of webScenario.states) {
    const nativeState = nativeStates.get(webState.name);
    assert(nativeState, `${webScenario.name}: native lacks capture ${webState.name}`);
    assert.equal(nativeState.frame, webState.frame, `${webState.name}: capture frame differs`);
    if (webState.driverFrame !== undefined) {
      assert.equal(webState.driverFrame, webState.frame * driver.ticksPerSourceFrame,
        `${webState.name}: driver frame does not match the source frame`);
    }
    const mesh = compareMeshes(nativeState.meshes, webState.meshes);
    const pose = comparePose(nativeState.pose, webState.pose);
    const debug = compareDebug(nativeState.debug, webState.debug);
    const nativePng = PNG.sync.read(fs.readFileSync(path.join(nativeDir, `${webState.name}.png`)));
    const webPng = PNG.sync.read(fs.readFileSync(path.join(webDir, `${webState.name}.png`)));
    const image = imageQuality(imageStats(nativePng, webPng));
    const gates = {
      mesh: mesh.max <= report.gates.meshMaxAbsWorld,
      pose: pose.maxAbs <= report.gates.poseMaxAbs,
      affine: (pose.affine?.maxAbs ?? Infinity) <= report.gates.affineMaxAbs,
      maskIoU: image.maskIoU >= report.gates.maskIoU,
      coverage: image.coverageRatioBoverA !== null &&
        Math.abs(image.coverageRatioBoverA - 1) <= report.gates.coverageRelative,
      meanAbsPremul: image.meanAbsPremul <= report.gates.meanAbsPremul,
    };
    const stateOk = gates.mesh && gates.pose && gates.affine;
    const visualOk = gates.maskIoU && gates.coverage && gates.meanAbsPremul;
    scenario.images.push({
      name: webState.name, frame: webState.frame, driverFrame: webState.driverFrame, mesh, pose, debug, image, gates,
      stateOk, visualOk, ok: stateOk && visualOk,
    });
    scenario.worstMesh = Math.max(scenario.worstMesh, mesh.max);
    scenario.worstPose = Math.max(scenario.worstPose, pose.maxAbs);
    scenario.worstAffine = Math.max(scenario.worstAffine, pose.affine?.maxAbs ?? 0);
  }
  for (const extra of nativeScenario.states) {
    assert(webScenario.states.some(state => state.name === extra.name), `${webScenario.name}: web lacks ${extra.name}`);
  }
  report.scenarios.push(scenario);
}

const allImages = report.scenarios.flatMap(scenario => scenario.images.map(image => ({scenario: scenario.name, ...image})));
const cameraOk = report.cameraDelta.scale < 1e-4 &&
  report.cameraDelta.tx < 1e-2 && report.cameraDelta.ty < 1e-2;
report.summary = {
  scenarios: report.scenarios.length,
  images: allImages.length,
  failedImages: allImages.filter(image => !image.ok).map(image => image.name),
  stateFailedImages: allImages.filter(image => !image.stateOk).map(image => image.name),
  visualFailedImages: allImages.filter(image => !image.visualOk).map(image => image.name),
  stateOk: allImages.every(image => image.stateOk),
  visualOk: allImages.every(image => image.visualOk),
  cameraOk,
  worstMeshAbs: Math.max(...allImages.map(image => image.mesh.max)),
  worstPoseAbs: Math.max(...allImages.map(image => image.pose.maxAbs)),
  worstAffineAbs: Math.max(...allImages.map(image => image.pose.affine?.maxAbs ?? 0)),
  minMaskIoU: Math.min(...allImages.map(image => image.image.maskIoU)),
  maxMeanAbsPremul: Math.max(...allImages.map(image => image.image.meanAbsPremul)),
  maxCoverageDeltaRelative: Math.max(...allImages.map(image =>
    image.image.coverageRatioBoverA === null ? Infinity : Math.abs(image.image.coverageRatioBoverA - 1))),
};
report.ok = allImages.every(image => image.ok) && cameraOk;
report.historical = referenceMode === 'legacy';
report.enforcedOk = referenceMode === 'legacy' ? true : report.ok;

fs.mkdirSync(path.dirname(output), {recursive: true});
fs.writeFileSync(output, JSON.stringify(report, null, 2) + '\n');
console.log(JSON.stringify({
  reference: {
    mode: referenceMode, enforced: report.reference.enforced, historical: report.historical,
    originalWebPage: referenceMode !== 'normalized', normalizedPatchApplied: referenceMode === 'normalized',
  },
  ok: report.ok,
  stateOk: report.summary.stateOk,
  visualOk: report.summary.visualOk,
  cameraOk,
  exitOk: report.enforcedOk,
  images: report.summary.images,
  failedImages: report.summary.failedImages,
  stateFailedImages: report.summary.stateFailedImages,
  visualFailedImages: report.summary.visualFailedImages,
  mesh: {worstAbs: report.summary.worstMeshAbs, gate: report.gates.meshMaxAbsWorld},
  pose: {worstAbs: report.summary.worstPoseAbs, gate: report.gates.poseMaxAbs},
  affine: {worstAbs: report.summary.worstAffineAbs, gate: report.gates.affineMaxAbs},
  image: {
    minMaskIoU: report.summary.minMaskIoU, gate: report.gates.maskIoU,
    maxMeanAbsPremul: report.summary.maxMeanAbsPremul, gate: report.gates.meanAbsPremul,
    maxCoverageDeltaRelative: report.summary.maxCoverageDeltaRelative,
  },
  cameraDelta: report.cameraDelta,
  native: native.backend.glRenderer,
  web: web.backend?.unmaskedRenderer,
}, null, 2));
if (referenceMode === 'legacy') {
  console.error('Legacy 60 Hz / two-substep reference: historical report only; failures above do not gate.');
} else if (referenceMode === 'normalized') {
  console.error('Normalized diagnostic reference uses a temporary copy with only Reactions.update patched; ' +
    'this is NOT the unmodified original page and its result must not be reported as original parity.');
  if (!report.ok) process.exitCode = 1;
} else if (!report.ok) {
  process.exitCode = 1;
}

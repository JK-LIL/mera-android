// Reuse the SVG scene's trajectories for the Android 16 Canvas header. No browser needed.
// Run `node scripts/mera/export-care-motion.mjs` after changing the sip geometry.
import assert from 'node:assert/strict';
import {mkdirSync, readFileSync, writeFileSync} from 'node:fs';
import vm from 'node:vm';

const assets = new URL('../../android/src/android/app/src/main/assets/', import.meta.url);
const window = {__meraCareSipTest: true};
vm.runInNewContext(readFileSync(new URL('mera-avatar-sip.js', assets), 'utf8'), {window});
const {computeLayout, frameAt, DURATION, MOUTH} = window.__meraCareSipModels;
// The Lab camera fits the character at 93% of the square diameter, captured at 512 px.
const camera = {s: 0.5477300613496933, tx: 3.313865030674833, ty: -0.3376687116564554};
const height = 256;
const samples = [];
for (const ratio of [1, 1.18, 1.5]) {
  const layout = computeLayout(ratio * height, height, 2, camera);
  const normalized = point => {
    const css = layout.toCss(point);
    return [(css.x - layout.workLeft) / height, css.y / height, point.rot];
  };
  for (let i = 0; i <= DURATION * 30 / 1000; ++i) {
    const {laptop, cup, paws} = frameAt(i * 1000 / 30, layout);
    const delta = camera.s / (2 * height);
    samples.push(laptop.dx * delta, laptop.dy * delta, laptop.rot,
      ...normalized(cup), ...normalized(paws.left), ...normalized(paws.right));
    if (i === 75) {
      const angle = cup.rot * Math.PI / 180;
      const straw = layout.cupSize * (0.5 - 24 / 256);
      assert.ok(Math.abs(cup.x + straw * Math.sin(angle) - MOUTH.x) < 1e-5);
      assert.ok(Math.abs(cup.y - straw * Math.cos(angle) - MOUTH.y) < 1e-5);
    }
  }
}
assert.equal(samples.length, 3 * 139 * 12);
assert.ok(samples.every(Number.isFinite));
const bytes = Buffer.alloc(samples.length * 4);
samples.forEach((v, i) => bytes.writeFloatBE(v, i * 4));
const output = new URL('mera-work/sip.bin', assets);
if (process.argv.includes('--check')) {
  assert.deepEqual(readFileSync(output), bytes, 'Regenerate the bundled sip motion');
} else {
  mkdirSync(new URL('.', output), {recursive: true});
  writeFileSync(output, bytes);
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Run with: node --test scripts/mera/avatar-frame-gate.test.mjs
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';

const hostFile = new URL(
  '../../android/src/android/app/src/main/java/io/github/nanomuse/ui/avatar/MeraAvatar.kt',
  import.meta.url,
);
const script = readFileSync(hostFile, 'utf8').match(/MERA_FRAME_GATE_SCRIPT = """\n([\s\S]+?)\n"""/)[1];

function frameClock() {
  let nextId = 1;
  let now = 0;
  const queued = new Map();
  const window = {
    requestAnimationFrame(callback) {
      const id = nextId++;
      queued.set(id, callback);
      return id;
    },
    cancelAnimationFrame(id) {
      queued.delete(id);
    },
  };
  runInNewContext(script, { window });
  return {
    window,
    get pending() { return queued.size; },
    tick(ms) {
      now += ms;
      for (const id of [...queued.keys()]) {
        const callback = queued.get(id);
        queued.delete(id);
        callback?.(now);
      }
    },
  };
}

test('passes through live frames and parks a paused avatar after the queued frame', () => {
  const clock = frameClock();
  const win = clock.window;
  const frames = [];
  function loop(now) {
    frames.push(now);
    win.requestAnimationFrame(loop);
  }
  win.requestAnimationFrame(loop);
  clock.tick(16);
  clock.tick(16);
  win.__meraSetFramePaused(true, false);
  clock.tick(16);
  assert.equal(clock.pending, 0);
  clock.tick(900);
  assert.deepEqual(frames, [16, 32, 48]);
  win.__meraSetFramePaused(false, false);
  win.__meraSetFramePaused(false, false);
  assert.equal(clock.pending, 1);
  clock.tick(16);
  assert.deepEqual(frames, [16, 32, 48, 964]);
  assert.equal(clock.pending, 1);
});

test('holds a working to idle transition open for a full render interval before parking', () => {
  const clock = frameClock();
  const win = clock.window;
  let lastDraw = -Infinity;
  let pose = 'working';
  let drawn = null;
  function loop(now) {
    if (now - lastDraw >= 1000 / 30) {
      lastDraw = now;
      drawn = pose;
    }
    win.requestAnimationFrame(loop);
  }
  win.requestAnimationFrame(loop);
  clock.tick(10);
  assert.equal(drawn, 'working');
  pose = 'idle';
  win.__meraSetFramePaused(true, true);
  for (let i = 0; i < 7; i++) clock.tick(10);
  assert.equal(drawn, 'idle');
  assert.equal(clock.pending, 0);
});

test('a work update overrides an in-flight idle settle and a rapid pause cannot duplicate callbacks', () => {
  const clock = frameClock();
  const win = clock.window;
  let calls = 0;
  function loop() {
    calls++;
    win.requestAnimationFrame(loop);
  }
  win.__meraSetFramePaused(true, false);
  win.requestAnimationFrame(loop);
  win.__meraSetFramePaused(true, true);
  win.__meraSetFramePaused(true, false);
  win.__meraSetFramePaused(false, false);
  assert.equal(clock.pending, 1);
  clock.tick(16);
  assert.equal(calls, 1);
  assert.equal(clock.pending, 1);
  win.__meraSetFramePaused(true, true);
  clock.tick(16);
  win.__meraSetFramePaused(false, false);
  for (let i = 0; i < 5; i++) clock.tick(16);
  assert.equal(calls, 7);
  assert.equal(clock.pending, 1);
});

test('a cancelled parked callback stays cancelled after resuming', () => {
  const clock = frameClock();
  const win = clock.window;
  win.__meraSetFramePaused(true, false);
  const id = win.requestAnimationFrame(() => assert.fail('cancelled callback ran'));
  win.__meraSetFramePaused(false, false);
  win.cancelAnimationFrame(id);
  clock.tick(16);
  assert.equal(clock.pending, 0);
});

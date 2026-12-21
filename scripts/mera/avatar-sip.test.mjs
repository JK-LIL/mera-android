// SPDX-License-Identifier: GPL-3.0-or-later
// Run with: node --test scripts/mera/avatar-sip.test.mjs
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const sourceUrl = new URL(
  '../../android/src/android/app/src/main/assets/mera-avatar-sip.js',
  import.meta.url,
);
const SOURCE = readFileSync(sourceUrl, 'utf8');
const FOREPAWS = readFileSync(new URL('../../android/src/android/app/src/main/assets/mera-avatar-forepaws.js', import.meta.url), 'utf8');
const SVG_NS = 'http://www.w3.org/2000/svg';
const PNG = 'data:image/png;base64,' + Buffer.from('mera cup png fixture').toString('base64');
const CAMERA_152 = {
  // fitCamera on a 152x152 square at DPR 2 (the value the packaged page writes at 152x152).
  s: 0.32521472392638034,
  tx: 1.9676073619632053,
  ty: -0.2004907975459922,
};

function model() {
  const window = {__meraCareSipTest: true};
  vm.runInNewContext(SOURCE, {window, performance: {now: () => 0}});
  return window.__meraCareSipModels;
}

function plain(value) {
  return JSON.parse(JSON.stringify(value));
}

function close(actual, expected, epsilon = 1e-6, message = '') {
  assert.ok(Math.abs(actual - expected) <= epsilon, `${message} (${actual} != ${expected})`);
}

function applyMatrix(m, point) {
  return {
    x: m[0] * point.x + m[2] * point.y + m[4],
    y: m[1] * point.x + m[3] * point.y + m[5],
  };
}

function cupTip(m, cup, size) {
  // The cup's straw tip is (128, 24) in the 256px PNG.
  return m.cupPoint(cup, size, 128 / 256, 24 / 256);
}

function pawRoot(paw, pose) {
  const r = pose.rot * Math.PI / 180;
  const dx = paw.pivotX - paw.contactX;
  const dy = paw.pivotY - paw.contactY;
  return {
    x: pose.x + Math.cos(r) * dx - Math.sin(r) * dy,
    y: pose.y + Math.sin(r) * dx + Math.cos(r) * dy,
  };
}

test('the single 4600 ms clock covers the agreed phases and bubble boundaries', () => {
  const m = model();
  assert.equal(m.DURATION, 4600);
  assert.equal(m.T.total, 4600);
  const cases = [
    [0, 'settle'], [159, 'settle'],
    [160, 'push'], [759, 'push'],
    [760, 'reach'], [1079, 'reach'],
    [1080, 'slide'], [1429, 'slide'],
    [1430, 'raise'], [2049, 'raise'],
    [2050, 'drink'], [3149, 'drink'],
    [3150, 'lower'], [3399, 'lower'],
    [3400, 'replace'], [3509, 'replace'],
    [3510, 'replace'], [3719, 'replace'], [3720, 'replace'],
    [3760, 'return'], [4019, 'return'],
    [4020, 'pull'], [4499, 'pull'],
    [4500, 'settle-back'], [4599, 'settle-back'],
    [4600, 'rest'],
  ];
  for (const [time, phase] of cases) assert.equal(m.phaseAt(time), phase, `${time} ms`);
  // The host shows the bubble at 1970 ms and hides it at 3230 ms.
  assert.equal(m.phaseAt(1970), 'raise');
  assert.equal(m.phaseAt(3230), 'lower');
});

test('the resting cup sits on the lower-right rim and fits both title widths', () => {
  const m = model();
  for (const width of [176, 228]) {
    const layout = m.computeLayout(width, 152, 2, CAMERA_152);
    const D = 152;
    const css = layout.restCss;
    const visibleLeft = css.x + (m.CUP_VISIBLE.left - 0.5) * layout.cupCss;
    const visibleRight = css.x + (m.CUP_VISIBLE.right - 0.5) * layout.cupCss;
    const visibleTop = css.y + (m.CUP_VISIBLE.top - 0.5) * layout.cupCss;
    const visibleBottom = css.y + (m.CUP_VISIBLE.bottom - 0.5) * layout.cupCss;
    assert.equal(layout.rest.rot, 0);
    // Width and height are in CSS pixels. The cup still has its normal sample ratio at DPR 2.
    assert.ok(layout.cupCss > 30 && layout.cupCss < 80);
    close(layout.restCss.x, width / 2 + 0.38 * D, 0.001, `cup x at ${width}`);
    assert.ok(layout.restCss.y <= D / 2 + 0.34 * D + 0.001);
    assert.ok(visibleLeft >= 0, `left ${visibleLeft} outside ${width}`);
    assert.ok(visibleRight <= width, `right ${visibleRight} outside ${width}`);
    assert.ok(visibleTop >= 0, `top ${visibleTop} outside ${D}`);
    assert.ok(visibleBottom <= D, `bottom ${visibleBottom} outside ${D}`);
    // The cup centre is outside the round avatar, not tucked into it.
    const dx = layout.restCss.x - width / 2;
    const dy = layout.restCss.y - D / 2;
    assert.ok(Math.hypot(dx, dy) > D / 2, `cup centre inside the circle at ${width}`);
    assert.ok(dy > 0.25 * D, 'cup is not on the lower-right');
    close(layout.toCss(layout.rest).x, layout.restCss.x, 1e-6);
    close(layout.toCss(layout.rest).y, layout.restCss.y, 1e-6);
  }
  const wide = m.computeLayout(228, 152, 2, CAMERA_152);
  const narrow = m.computeLayout(176, 152, 2, CAMERA_152);
  assert.ok(narrow.cupCss < wide.cupCss, 'narrow slots must use a smaller cup');
  close(m.cupScaleFor(228, 152), 0.82 + 0.18 * ((0.25 - 0.09) / 0.21), 1e-9);
  close(m.cupScaleFor(176, 152), 0.82, 1e-9);
});

test('one clock drives the laptop, cup and both original paws through the full action', () => {
  const m = model();
  const layout = m.computeLayout(228, 152, 2, CAMERA_152);
  const size = layout.cupSize;
  const start = m.frameAt(0, layout);
  assert.equal(start.phase, 'settle');
  assert.deepEqual(plain(start.cup), plain(layout.rest));
  assert.equal(start.laptop.dx, 0);
  assert.deepEqual(plain(start.paws.left), {x: 357, y: 751, rot: 0});
  assert.deepEqual(plain(start.paws.right), {x: 442, y: 759, rot: 0});

  // Push the laptop visibly left and leave it there until the paws pull it back.
  assert.ok(m.laptopAt(400).dx < -30, 'push must already be visible at 400 ms');
  assert.ok(m.laptopAt(760).dx <= -100, 'push must leave the laptop visibly left');
  assert.equal(m.laptopAt(1080).dx, -105);
  assert.equal(m.laptopAt(2600).dx, -105);
  assert.equal(m.laptopAt(4020).dx, -105);
  close(m.laptopAt(4500).dx, 0, 1e-9);
  assert.equal(m.laptopAt(4600).dx, 0);

  // Cup rests until the right paw arrives, slides in, is drunk from at the real mouth,
  // is set down and is pushed back to its resting place before the return phase.
  const restLeftGrip = m.cupGrip(layout.rest, size, 'left');
  const nearCup = m.cupAt(m.T.slideEnd, layout);
  const nearLeftGrip = m.cupGrip(nearCup, size, 'left');
  const nearRightGrip = m.cupGrip(nearCup, size, 'right');
  const atArrival = m.frameAt(m.T.slideStart, layout);
  assert.ok(Math.hypot(atArrival.paws.right.x - restLeftGrip.x, atArrival.paws.right.y - restLeftGrip.y) < 1e-6);
  const broughtIn = m.frameAt(m.T.reachEnd, layout);
  assert.ok(Math.hypot(broughtIn.paws.left.x - nearLeftGrip.x, broughtIn.paws.left.y - nearLeftGrip.y) < 1e-6);
  assert.ok(Math.hypot(broughtIn.paws.right.x - nearRightGrip.x, broughtIn.paws.right.y - nearRightGrip.y) < 1e-6);
  for (const time of [2050, 2400, 2600, 2900, 3150]) {
    const frame = m.frameAt(time, layout);
    const tip = cupTip(m, frame.cup, size);
    close(tip.x, m.MOUTH.x, 1e-6, `straw x at ${time}`);
    close(tip.y, m.MOUTH.y, 1e-6, `straw y at ${time}`);
    const leftHold = m.cupGrip(frame.cup, size, 'left');
    const rightHold = m.cupGrip(frame.cup, size, 'right');
    assert.ok(Math.hypot(frame.paws.left.x - leftHold.x, frame.paws.left.y - leftHold.y) < 1e-6);
    assert.ok(Math.hypot(frame.paws.right.x - rightHold.x, frame.paws.right.y - rightHold.y) < 1e-6);
  }
  assert.ok(Math.abs(m.cupAt(2600, layout).rot - m.cupAt(2050, layout).rot) > 0.1, 'drink hold rocks the cup');
  const lowered = m.frameAt(m.T.lowerEnd, layout);
  assert.ok(Math.hypot(lowered.cup.x - layout.near.x, lowered.cup.y - layout.near.y) < 1e-6);
  const replaced = m.frameAt(m.T.replaceEnd, layout);
  assert.ok(Math.hypot(replaced.cup.x - layout.rest.x, replaced.cup.y - layout.rest.y) < 1e-6);
  assert.ok(Math.hypot(replaced.paws.right.x - restLeftGrip.x, replaced.paws.right.y - restLeftGrip.y) < 1e-6);
  // The cup is at rest before both paws leave it, and stays there through the laptop pull.
  for (const time of [3760, 3900, 4020, 4500, 4600]) {
    const frame = m.frameAt(time, layout);
    assert.ok(Math.hypot(frame.cup.x - layout.rest.x, frame.cup.y - layout.rest.y) < 1e-6, `cup at ${time}`);
  }
  const finished = m.frameAt(m.T.total, layout);
  assert.equal(finished.phase, 'rest');
  assert.deepEqual(plain(finished.paws.left), {x: 357, y: 751, rot: 0});
  assert.deepEqual(plain(finished.paws.right), {x: 442, y: 759, rot: 0});
});

test('the two original paws never overlap and their wrist roots stay on the body', () => {
  const m = model();
  for (const width of [176, 228]) {
    const layout = m.computeLayout(width, 152, 2, CAMERA_152);
    let minSeparation = Infinity;
    let minSeparationAt = 0;
    for (let time = 0; time <= m.DURATION; time += 5) {
      const frame = m.frameAt(time, layout);
      for (const [side, pose] of [['left', frame.paws.left], ['right', frame.paws.right]]) {
        for (const value of [pose.x, pose.y, pose.rot]) assert.ok(Number.isFinite(value));
        const root = pawRoot(m.PAWS[side], pose);
        assert.ok(root.x >= 200 && root.x <= 700, `${width}px ${side} root x ${root.x} at ${time}`);
        assert.ok(root.y >= 560 && root.y <= 820, `${width}px ${side} root y ${root.y} at ${time}`);
      }
      const separation = Math.hypot(frame.paws.left.x - frame.paws.right.x, frame.paws.left.y - frame.paws.right.y);
      if (separation < minSeparation) {
        minSeparation = separation;
        minSeparationAt = time;
      }
      // At the two grip points both paws are on the cup, which is narrower than the body.
      if (time >= 1430 && time <= 3150) {
        const left = m.cupGrip(frame.cup, layout.cupSize, 'left');
        const right = m.cupGrip(frame.cup, layout.cupSize, 'right');
        assert.ok(Math.hypot(frame.paws.left.x - left.x, frame.paws.left.y - left.y) < 1e-6, `${time} left grip`);
        assert.ok(Math.hypot(frame.paws.right.x - right.x, frame.paws.right.y - right.y) < 1e-6, `${time} right grip`);
      }
    }
    assert.ok(minSeparation >= 70, `${width}px paws overlap at ${minSeparationAt} ms (${minSeparation})`);
  }
  // Only the avatar's two original paws are modelled; no third hand is drawn.
  assert.deepEqual(Array.from(Object.keys(m.PAWS)), ['left', 'right']);
  const frame = m.frameAt(2000, m.computeLayout(228, 152, 2, CAMERA_152));
  assert.deepEqual(Array.from(Object.keys(frame.paws)), ['left', 'right']);
});

test('pose matrices and the page transform parser preserve contact, root and pivot', () => {
  const m = model();
  const left = m.PAWS.left;
  const pose = {x: 500, y: 700, rot: 34};
  const matrix = m.poseMatrix('left', pose);
  const contact = applyMatrix(matrix, {x: left.contactX, y: left.contactY});
  close(contact.x, pose.x, 1e-6);
  close(contact.y, pose.y, 1e-6);
  const root = applyMatrix(matrix, {x: left.pivotX, y: left.pivotY});
  assert.ok(root.y < pose.y, 'the wrist stays above the paw contact');
  assert.ok(root.x > pose.x, 'the left wrist sits closer to the body than its cup grip');

  const typing = m.parseSvgTransform('translate(352 663) rotate(-2) scale(1 0.96) translate(-352 -663)');
  const pivot = applyMatrix(typing, {x: 352, y: 663});
  close(pivot.x, 352, 1e-9);
  close(pivot.y, 663, 1e-9);
  const plain = m.parseSvgTransform('translate(10 20) scale(2)');
  assert.deepEqual(Array.from(plain), [2, 0, 0, 2, 10, 20]);
  assert.match(m.matrixText([1, 0, 0, 1, 2, 3]), /^matrix\(1 0 0 1 2 3\)$/);
});

/* ------------------------------------------------------------------ */
/* A small DOM + fake animation clock for the real page integration.  */
/* ------------------------------------------------------------------ */

class FakeStyle {
  constructor() {
    this.props = new Map();
  }
  setProperty(name, value) {
    this.props.set(name, String(value));
    this[name] = String(value);
  }
  removeProperty(name) {
    this.props.delete(name);
    delete this[name];
  }
}

class FakeClassList {
  constructor() {
    this.names = new Set();
  }
  add(...names) {
    names.forEach(name => this.names.add(name));
  }
  remove(...names) {
    names.forEach(name => this.names.delete(name));
  }
  contains(name) {
    return this.names.has(name);
  }
}

function selectorMatches(element, selector) {
  const s = selector.trim();
  if (s.startsWith('#')) return element.getAttribute('id') === s.slice(1);
  const match = /^\[([^=\]]+)(?:=(?:"([^"]*)"|'([^']*)'))?\]$/.exec(s);
  if (!match) throw new Error(`unsupported selector in test: ${selector}`);
  const value = element.getAttribute(match[1]);
  if (value === null) return false;
  const expected = match[2] !== undefined ? match[2] : match[3];
  return expected === undefined || value === expected;
}

class FakeElement {
  constructor(localName, namespaceURI = null) {
    this.localName = localName;
    this.namespaceURI = namespaceURI;
    this.children = [];
    this.parentNode = null;
    this.attributes = new Map();
    this.style = new FakeStyle();
    this.classList = new FakeClassList();
    this.textContent = '';
  }
  appendChild(child) {
    if (child.parentNode) child.parentNode.removeChild(child);
    this.children.push(child);
    child.parentNode = this;
    return child;
  }
  removeChild(child) {
    const index = this.children.indexOf(child);
    if (index >= 0) this.children.splice(index, 1);
    child.parentNode = null;
    return child;
  }
  insertBefore(child, reference) {
    if (child.parentNode) child.parentNode.removeChild(child);
    const index = reference ? this.children.indexOf(reference) : -1;
    if (index < 0) this.children.push(child);
    else this.children.splice(index, 0, child);
    child.parentNode = this;
    return child;
  }
  setAttribute(name, value) {
    this.attributes.set(name, String(value));
  }
  getAttribute(name) {
    return this.attributes.has(name) ? this.attributes.get(name) : null;
  }
  removeAttribute(name) {
    this.attributes.delete(name);
  }
  get id() {
    return this.getAttribute('id') || '';
  }
  set id(value) {
    this.setAttribute('id', value);
  }
  get nextSibling() {
    if (!this.parentNode) return null;
    const siblings = this.parentNode.children;
    return siblings[siblings.indexOf(this) + 1] || null;
  }
  get innerHTML() {
    return this._innerHTML || '';
  }
  set innerHTML(markup) {
    this._innerHTML = String(markup);
    this.innerHTMLWrites = (this.innerHTMLWrites || 0) + 1;
  }
  querySelector(selector) {
    for (const child of this.children) {
      if (selectorMatches(child, selector)) return child;
      const nested = child.querySelector(selector);
      if (nested) return nested;
    }
    return null;
  }
}

class FakeEvent {
  constructor(type) {
    this.type = type;
  }
}

function walk(element, visit) {
  visit(element);
  for (const child of element.children) walk(child, visit);
}

function count(element, attribute) {
  let result = 0;
  walk(element, node => {
    if (node.getAttribute(attribute) !== null) result++;
  });
  return result;
}

function makePage({width = 228, height = 152, dpr = 2, simpleClip = false} = {}) {
  const document = new FakeElement('document');
  document.documentElement = new FakeElement('html');
  document.head = new FakeElement('head');
  document.body = new FakeElement('body');
  document.documentElement.appendChild(document.head);
  document.documentElement.appendChild(document.body);
  document.documentElement.classList.add('embed-avatar');
  document.createElement = tag => new FakeElement(tag);
  document.createElementNS = (namespace, tag) => new FakeElement(tag, namespace);
  document.getElementById = id => {
    let found = null;
    walk(document.documentElement, node => {
      if (!found && node.getAttribute('id') === id) found = node;
    });
    return found;
  };

  const wrap = document.createElement('div');
  wrap.classList.add('wrap');
  document.body.appendChild(wrap);
  const stage = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  stage.setAttribute('id', 'stage');
  wrap.appendChild(stage);
  const camera = document.createElementNS('http://www.w3.org/2000/svg', 'g');
  camera.setAttribute('data-mera-camera', '');
  stage.appendChild(camera);
  const laptop = document.createElementNS('http://www.w3.org/2000/svg', 'g');
  laptop.setAttribute('data-avatar-prop', 'laptop');
  stage.appendChild(laptop);
  const limbs = document.createElementNS('http://www.w3.org/2000/svg', 'g');
  limbs.setAttribute('data-part', 'limbs');
  limbs.setAttribute('display', 'none');
  stage.appendChild(limbs);
  const typingGroup = document.createElementNS('http://www.w3.org/2000/svg', 'g');
  typingGroup.setAttribute('data-avatar-prop', 'typing-paws');
  stage.appendChild(typingGroup);
  const paws = {};
  const motions = {};
  for (const side of ['left', 'right']) {
    const paw = document.createElementNS('http://www.w3.org/2000/svg', 'g');
    paw.setAttribute('data-typing-paw', side);
    paw.setAttribute('id', `typing-${side}`);
    typingGroup.appendChild(paw);
    const shadow = document.createElementNS('http://www.w3.org/2000/svg', 'ellipse');
    shadow.setAttribute('data-typing-shadow', '');
    paw.appendChild(shadow);
    const motion = document.createElementNS('http://www.w3.org/2000/svg', 'g');
    motion.setAttribute('data-typing-motion', '');
    motion.setAttribute('transform', side === 'left'
      ? 'translate(352 663) rotate(-1) scale(1 0.99) translate(-352 -663)'
      : 'translate(457 662) rotate(1) scale(1 0.98) translate(-457 -662)');
    paw.appendChild(motion);
    paws[side] = paw;
    motions[side] = motion;
  }
  // Only the selectors used by the forepaw script need descendant support.
  document.querySelector = selector => {
    assert.equal(selector, 'html.embed-avatar #stage [data-avatar-prop="typing-paws"]');
    return document.documentElement.classList.contains('embed-avatar')
      ? stage.querySelector('[data-avatar-prop="typing-paws"]') : null;
  };
  const queryTyping = typingGroup.querySelector.bind(typingGroup);
  typingGroup.querySelector = selector => {
    const match = /^\[data-typing-paw="(left|right)"\] \[data-typing-motion\]$/.exec(selector);
    if (!match) return queryTyping(selector);
    const paw = queryTyping(`[data-typing-paw="${match[1]}"]`);
    return paw && paw.querySelector('[data-typing-motion]');
  };

  const now = {time: 0};
  const performance = {now: () => now.time};
  const listeners = new Map();
  let nextRaf = 1;
  const rafQueue = new Map();
  const window = {
    innerWidth: width,
    innerHeight: height,
    devicePixelRatio: dpr,
    addEventListener(type, callback) {
      if (!listeners.has(type)) listeners.set(type, []);
      listeners.get(type).push(callback);
    },
    removeEventListener(type, callback) {
      const list = listeners.get(type);
      if (!list) return;
      const index = list.indexOf(callback);
      if (index >= 0) list.splice(index, 1);
    },
    dispatchEvent(event) {
      for (const callback of [...(listeners.get(event.type) || [])]) callback(event);
      return true;
    },
    requestAnimationFrame(callback) {
      const id = nextRaf++;
      rafQueue.set(id, callback);
      return id;
    },
    cancelAnimationFrame(id) {
      rafQueue.delete(id);
    },
  };

  // The page's own resize listener (registered at boot) fits the camera. The injected scene's
  // listener is registered later. The square is CSS 100vh once the scene is ready.
  function pageResize() {
    const square = document.documentElement.classList.contains('mera-care-sip-ready');
    const diameter = window.innerHeight;
    const fit = square ? diameter : Math.min(window.innerWidth, diameter);
    camera.setAttribute('transform', `translate(${square ? 4 : 8} ${square ? 2 : 5}) scale(${fit / 1000})`);
  }
  window.addEventListener('resize', pageResize);
  pageResize();

  function tick(time) {
    now.time = time;
    const queued = [...rafQueue.entries()];
    rafQueue.clear();
    for (const [, callback] of queued) callback(time);
  }

  function resize(nextWidth, nextHeight, nextDpr = dpr) {
    window.innerWidth = nextWidth;
    window.innerHeight = nextHeight;
    window.devicePixelRatio = nextDpr;
    window.dispatchEvent(new FakeEvent('resize'));
  }

  if (simpleClip) window.__meraCareSimpleClip = true;
  const context = vm.createContext({window, document, performance, Event: FakeEvent, console});
  vm.runInContext(SOURCE, context);
  return {window, document, page: context, now, rafQueue, tick, resize, paws, motions, camera, typingGroup, stage, wrap, laptop, limbs};
}

function installForepaws(env) {
  vm.runInContext(FOREPAWS, env.page);
}

function motionCount(document) {
  return count(document.documentElement, 'data-typing-motion');
}

function motionParents(document) {
  const parents = [];
  walk(document.documentElement, node => {
    if (node.getAttribute('data-typing-motion') !== null) parents.push(node.parentNode.getAttribute('id'));
  });
  return parents.sort();
}

test('software scene keeps the cup outside the rounded workspace and accepts paws after setup', () => {
  const env = makePage({simpleClip: true, dpr: 3});
  assert.equal(env.window.__meraCareSetCup(PNG), true);
  const style = env.document.getElementById('mera-care-sip-style').textContent;
  assert.match(style, /border-radius: 50%/);
  assert.match(style, /left: calc\(50% - 50vh\)/);
  assert.doesNotMatch(style, /clip-path|translateX/);
  assert.equal(env.document.getElementById('mera-care-sip-layer').parentNode, env.document.body);
  installForepaws(env);
  assert.equal(env.window.__meraCareSip(true), true);
  env.tick(2100);
  assert.equal(motionParents(env.document).join(','), 'mera-care-sip-paw-left,mera-care-sip-paw-right');
  env.tick(4600);
  assert.equal(motionParents(env.document).join(','), 'typing-left,typing-right');
  assert.equal(env.rafQueue.size, 0);
  const standard = makePage();
  assert.equal(standard.window.__meraCareSetCup(PNG), true);
  assert.match(standard.document.getElementById('mera-care-sip-style').textContent, /clip-path: circle/);
});

test('SetCup is synchronous, idempotent and installs only a static cup with no frame loop', () => {
  const env = makePage();
  assert.equal(env.rafQueue.size, 0);
  assert.equal(env.window.__meraCareSip(true), false, 'no cup yet');
  assert.equal(env.window.__meraCareSetCup('data:text/html;base64,AAAA'), false);
  assert.equal(env.window.__meraCareSetCup(PNG), true);
  assert.equal(env.rafQueue.size, 0, 'static cup must not schedule frames');
  const overlay = env.document.getElementById('mera-care-sip-layer');
  assert.ok(overlay);
  assert.equal(overlay.getAttribute('data-mera-sip-playing'), 'false');
  assert.equal(env.document.getElementById('mera-care-sip-cup-image').getAttribute('href'), PNG);
  assert.ok(env.document.documentElement.classList.contains('mera-care-sip-ready'));
  assert.equal(motionCount(env.document), 2, 'the original two paw motion groups remain');
  assert.equal(motionParents(env.document).join(','), 'typing-left,typing-right');
  assert.equal(env.paws.left.children.length, 2, 'shadow and motion stay on the original paw');
  assert.equal(env.limbs.getAttribute('display'), 'none', 'the resting front paws stay hidden');

  assert.equal(env.window.__meraCareSetCup(PNG), true, 'same URL is a no-op');
  assert.equal(env.rafQueue.size, 0);
  assert.equal(env.window.__meraCareSetCup(null), true);
  assert.equal(env.document.getElementById('mera-care-sip-layer'), null);
  assert.equal(env.document.getElementById('mera-care-sip-style'), null);
  assert.equal(env.window.__meraCareSip(true), false);
  assert.equal(env.window.__meraCareSetCup(null), true, 'clearing twice is safe');
});

test('Sip uses one fake rAF, ends at 4600 ms and restores the original typing props', () => {
  const env = makePage();
  env.window.__meraCareSetCup(PNG);
  const cupRest = env.document.getElementById('mera-care-sip-cup').getAttribute('transform');
  const started = env.window.__meraCareSip(true);
  assert.equal(started, true);
  assert.equal(env.rafQueue.size, 1);
  assert.equal(env.window.__meraCareSip(true), false, 'a running sip is not restarted');
  assert.equal(env.rafQueue.size, 1);
  assert.equal(env.window.__meraCareSipState().playing, true);
  assert.equal(env.window.__meraCareSipState().phase, 'settle');
  assert.equal(motionCount(env.document), 2);
  assert.equal(motionParents(env.document).join(','), 'mera-care-sip-paw-left,mera-care-sip-paw-right');
  assert.ok(env.typingGroup.classList.contains('mera-care-sip-away'), 'key shadows fade out');
  assert.equal(env.limbs.getAttribute('display'), 'none');
  assert.ok(env.motions.left.style.transform === 'none');
  assert.ok(env.motions.right.style.transform === 'none');

  env.tick(400);
  assert.equal(env.window.__meraCareSipState().phase, 'push');
  assert.ok(env.laptop.getAttribute('transform').includes('-'), 'laptop has moved left');
  env.tick(1100);
  assert.equal(env.window.__meraCareSipState().phase, 'slide');
  assert.notEqual(env.document.getElementById('mera-care-sip-cup').getAttribute('transform'), cupRest);
  assert.equal(env.rafQueue.size, 1);
  env.tick(2050);
  assert.equal(env.window.__meraCareSipState().phase, 'drink');
  assert.equal(env.window.__meraCareSipState().playing, true);
  assert.equal(motionCount(env.document), 2, 'no extra paw is ever created');

  env.tick(4600);
  assert.equal(env.window.__meraCareSipState().playing, false);
  assert.equal(env.window.__meraCareSipState().phase, 'rest');
  assert.equal(env.rafQueue.size, 0, 'the frame loop stops at the end');
  assert.equal(motionParents(env.document).join(','), 'typing-left,typing-right');
  assert.ok(!env.typingGroup.classList.contains('mera-care-sip-away'));
  assert.equal(env.motions.left.style.transform, undefined);
  assert.equal(env.laptop.getAttribute('transform'), null);
  assert.equal(env.document.getElementById('mera-care-sip-cup').getAttribute('transform'), cupRest);
  assert.equal(env.document.getElementById('mera-care-sip-cup-image').getAttribute('href'), PNG);
  assert.equal(env.window.__meraCareSip(false), true);
});

test('cancel restores synchronously, and repeated SetCup during a sip does not restart it', () => {
  const env = makePage();
  env.window.__meraCareSetCup(PNG);
  const cupRest = env.document.getElementById('mera-care-sip-cup').getAttribute('transform');
  env.window.__meraCareSip(true);
  env.tick(500);
  assert.equal(env.window.__meraCareSipState().phase, 'push');

  // The host re-sends the same URL on recomposition while the sip is running.
  assert.equal(env.window.__meraCareSetCup(PNG), true);
  assert.equal(env.window.__meraCareSipState().playing, true);
  assert.equal(env.rafQueue.size, 1, 'same-URL SetCup kept the running frame');
  assert.equal(env.window.__meraCareSipState().phase, 'push');
  env.tick(1200);
  assert.equal(env.window.__meraCareSipState().phase, 'slide');

  // The host cancels before changing state. Nothing may wait for the parked frame.
  env.window.__meraCareSip(false);
  assert.equal(env.window.__meraCareSipState().playing, false);
  assert.equal(env.window.__meraCareSipState().phase, 'rest');
  assert.equal(env.rafQueue.size, 0);
  assert.equal(motionParents(env.document).join(','), 'typing-left,typing-right');
  assert.equal(env.motions.left.style.transform, undefined);
  assert.equal(env.laptop.getAttribute('transform'), null);
  assert.equal(env.document.getElementById('mera-care-sip-cup').getAttribute('transform'), cupRest);
  assert.equal(env.limbs.getAttribute('display'), 'none');
  // A new sip can start after the cancel.
  assert.equal(env.window.__meraCareSip(true), true);
  assert.equal(env.rafQueue.size, 1);
  env.window.__meraCareSip(false);
});

test('a paused frame gate is respected and SetCup(null) tears the scene down while running', () => {
  const env = makePage();
  env.window.__meraCareSetCup(PNG);
  const realRequest = env.window.requestAnimationFrame;
  let requested = 0;
  env.window.requestAnimationFrame = callback => {
    requested++;
    return realRequest(callback);
  };
  assert.equal(env.window.__meraCareSip(true), true);
  assert.equal(requested, 1, 'uses the current window.requestAnimationFrame, not a captured one');
  let cancelled = 0;
  const realCancel = env.window.cancelAnimationFrame;
  env.window.cancelAnimationFrame = id => {
    cancelled++;
    realCancel(id);
  };
  env.window.__meraCareSip(false);
  assert.equal(cancelled, 1);
  assert.equal(env.rafQueue.size, 0);

  // The host's frame gate parks new callbacks instead of running them. Once a queued frame
  // hands over to the gate, advancing the host clock must not advance the sip; a synchronous
  // cancel still removes the parked frame and restores the props.
  env.window.requestAnimationFrame = realRequest;
  env.window.cancelAnimationFrame = realCancel;
  env.window.__meraCareSip(true);
  env.tick(16);
  const parked = new Map();
  let gateId = 100;
  env.window.requestAnimationFrame = callback => {
    const id = gateId++;
    parked.set(id, callback);
    return id;
  };
  env.window.cancelAnimationFrame = id => parked.delete(id);
  env.tick(32);
  assert.equal(parked.size, 1, 'the next frame was parked by the gate');
  const parkedPhase = env.window.__meraCareSipState().phase;
  env.tick(900);
  assert.equal(env.window.__meraCareSipState().phase, parkedPhase, 'a parked frame does not run');
  assert.equal(env.window.__meraCareSipState().playing, true);
  env.window.__meraCareSip(false);
  assert.equal(parked.size, 0, 'synchronous cancel removes the parked callback');
  assert.equal(env.window.__meraCareSipState().playing, false);
  assert.equal(motionParents(env.document).join(','), 'typing-left,typing-right');
  assert.equal(env.rafQueue.size, 0);

  env.window.requestAnimationFrame = realRequest;
  env.window.cancelAnimationFrame = realCancel;
  env.window.__meraCareSip(true);
  env.tick(950);
  assert.equal(env.window.__meraCareSipState().playing, true);
  assert.equal(env.window.__meraCareSetCup(null), true);
  assert.equal(env.window.__meraCareSipState().playing, false);
  assert.equal(motionParents(env.document).join(','), 'typing-left,typing-right');
  assert.equal(env.laptop.getAttribute('transform'), null);
  assert.equal(env.document.getElementById('mera-care-sip-layer'), null);
  assert.equal(motionCount(env.document), 2);
  assert.equal(env.rafQueue.size, 0);
});

test('viewport resizes update the overlay, the static cup and a running sip without extra frames', () => {
  const env = makePage({width: 228, height: 152});
  env.window.__meraCareSetCup(PNG);
  const cup = env.document.getElementById('mera-care-sip-cup');
  const image = env.document.getElementById('mera-care-sip-cup-image');
  const layer = env.document.getElementById('mera-care-sip-layer');
  assert.equal(layer.getAttribute('viewBox'), '0 0 456 304');
  const wideCup = Number(image.getAttribute('width'));
  const wideTransform = cup.getAttribute('transform');

  env.resize(176, 152);
  assert.equal(layer.getAttribute('viewBox'), '0 0 352 304');
  const narrowCup = Number(image.getAttribute('width'));
  assert.ok(narrowCup < wideCup, 'the cup shrinks for the narrow slot');
  assert.notEqual(cup.getAttribute('transform'), wideTransform);
  assert.equal(env.rafQueue.size, 0, 'resizing the static cup adds no frame loop');

  env.window.__meraCareSip(true);
  env.tick(1100);
  assert.equal(env.window.__meraCareSipState().phase, 'slide');
  assert.equal(env.rafQueue.size, 1);
  env.resize(264, 176);
  assert.equal(layer.getAttribute('viewBox'), '0 0 528 352');
  assert.equal(env.window.__meraCareSipState().playing, true);
  assert.equal(env.window.__meraCareSipState().phase, 'slide');
  assert.equal(env.rafQueue.size, 1, 'resize must not schedule a second own frame');
  env.window.__meraCareSip(false);
  assert.equal(env.rafQueue.size, 0);
  assert.equal(motionParents(env.document).join(','), 'typing-left,typing-right');
});

test('Installing the scene on a page that is not the avatar embed fails without side effects', () => {
  const env = makePage();
  env.document.documentElement.classList.remove('embed-avatar');
  assert.equal(env.window.__meraCareSetCup(PNG), false);
  assert.equal(env.document.getElementById('mera-care-sip-layer'), null);
  assert.equal(env.document.documentElement.classList.contains('mera-care-sip-ready'), false);
});

test('forepaws replace only the working typing art and preserve the original motion nodes', () => {
  const env = makePage();
  const before = {};
  for (const side of ['left', 'right']) {
    const motion = env.motions[side];
    motion.innerHTML = `<path data-original-paw="${side}"/>`;
    before[side] = {markup: motion.innerHTML, writes: motion.innerHTMLWrites, transform: motion.getAttribute('transform')};
  }
  // The original typing-paws markup outside #stage must stay untouched.
  const outside = env.document.createElementNS(SVG_NS, 'g');
  outside.setAttribute('data-avatar-prop', 'typing-paws');
  const outsidePaw = env.document.createElementNS(SVG_NS, 'g');
  outsidePaw.setAttribute('data-typing-paw', 'left');
  const outsideMotion = env.document.createElementNS(SVG_NS, 'g');
  outsideMotion.setAttribute('data-typing-motion', '');
  outsideMotion.innerHTML = 'original outside art';
  outsidePaw.appendChild(outsideMotion);
  outside.appendChild(outsidePaw);
  env.wrap.appendChild(outside);

  installForepaws(env);

  assert.equal(count(env.document.documentElement, 'data-mera-forepaw'), 2);
  for (const side of ['left', 'right']) {
    const motion = env.motions[side];
    assert.equal(motion.getAttribute('data-mera-forepaw'), side);
    assert.equal(motion.getAttribute('transform'), before[side].transform);
    assert.equal(motion.parentNode, env.paws[side]);
    assert.equal(motion.innerHTMLWrites, before[side].writes + 1);
    assert.notEqual(motion.innerHTML, before[side].markup);
    assert.equal(env.paws[side].children.length, 2);
  }
  assert.equal(outsideMotion.getAttribute('data-mera-forepaw'), null);
  assert.equal(outsideMotion.innerHTML, 'original outside art');
  assert.equal(outsideMotion.innerHTMLWrites, 1);
  assert.equal(count(env.typingGroup, 'data-typing-motion'), 2);
});

test('forepaw install is idempotent and adds no frame loop', () => {
  const env = makePage();
  let frames = 0;
  const request = env.window.requestAnimationFrame;
  env.window.requestAnimationFrame = callback => { frames += 1; return request(callback); };
  installForepaws(env);
  const before = ['left', 'right'].map(side => [env.motions[side].innerHTML, env.motions[side].innerHTMLWrites]);
  assert.deepEqual(before.map(([, writes]) => writes), [1, 1]);
  assert.equal(frames, 0);
  assert.equal(env.rafQueue.size, 0);

  installForepaws(env);
  assert.deepEqual(['left', 'right'].map(side => [env.motions[side].innerHTML, env.motions[side].innerHTMLWrites]), before);
  assert.equal(frames, 0);
  assert.equal(env.rafQueue.size, 0);
  assert.equal(count(env.document.documentElement, 'data-mera-forepaw'), 2);
  assert.equal(motionCount(env.document), 2);
});

test('forepaw injection refuses wrong scope or missing nodes without side effects', () => {
  const run = mutate => {
    const env = makePage();
    env.motions.left.innerHTML = 'original left art';
    env.motions.right.innerHTML = 'original right art';
    mutate(env);
    installForepaws(env);
    assert.equal(count(env.document.documentElement, 'data-mera-forepaw'), 0);
    assert.equal(env.motions.left.innerHTML, 'original left art');
    assert.equal(env.motions.right.innerHTML, 'original right art');
    assert.equal(env.motions.left.innerHTMLWrites, 1);
    assert.equal(env.motions.right.innerHTMLWrites, 1);
    assert.equal(env.rafQueue.size, 0);
  };
  run(env => env.document.documentElement.classList.remove('embed-avatar'));
  run(env => env.typingGroup.removeAttribute('data-avatar-prop'));
  run(env => env.paws.right.removeChild(env.motions.right));
  run(env => { env.motions.right.namespaceURI = 'http://www.w3.org/1999/xhtml'; });
});

test('sip moves and restores the same two forepaw-marked motion nodes on finish and cancel', () => {
  const env = makePage();
  installForepaws(env);
  const before = {};
  for (const side of ['left', 'right']) {
    const motion = env.motions[side];
    before[side] = {motion, markup: motion.innerHTML, writes: motion.innerHTMLWrites, transform: motion.getAttribute('transform')};
  }
  assert.equal(env.window.__meraCareSetCup(PNG), true);
  assert.equal(env.window.__meraCareSip(true), true);
  assert.equal(env.rafQueue.size, 1);
  assert.equal(motionCount(env.document), 2);
  assert.equal(motionParents(env.document).join(','), 'mera-care-sip-paw-left,mera-care-sip-paw-right');
  assert.equal(count(env.document.documentElement, 'data-mera-forepaw'), 2);
  for (const [time, phase] of [[400, 'push'], [1100, 'slide'], [2050, 'drink']]) {
    env.tick(time);
    assert.equal(env.window.__meraCareSipState().phase, phase);
  }
  env.tick(4600);
  assert.equal(env.window.__meraCareSipState().playing, false);
  assert.equal(env.rafQueue.size, 0);

  const restored = () => {
    assert.equal(motionParents(env.document).join(','), 'typing-left,typing-right');
    for (const side of ['left', 'right']) {
      const motion = env.motions[side];
      const original = before[side];
      assert.equal(motion, original.motion);
      assert.equal(motion.parentNode, env.paws[side]);
      assert.equal(motion.getAttribute('data-mera-forepaw'), side);
      assert.equal(motion.getAttribute('transform'), original.transform);
      assert.equal(motion.style.transform, undefined);
      assert.equal(motion.innerHTML, original.markup);
      assert.equal(motion.innerHTMLWrites, original.writes);
    }
  };
  restored();

  assert.equal(env.window.__meraCareSip(true), true);
  env.tick(5000);
  assert.equal(env.window.__meraCareSipState().phase, 'push');
  assert.equal(env.window.__meraCareSip(false), true);
  assert.equal(env.rafQueue.size, 0);
  restored();
});

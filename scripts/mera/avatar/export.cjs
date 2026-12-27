// Requires Playwright with Chromium installed and sharp. Run from the repository root:
// node scripts/mera/avatar/export.cjs [preview-directory]
const assert = require('node:assert/strict');
const {mkdirSync, readFileSync, writeFileSync} = require('node:fs');
const {resolve} = require('node:path');
const {pathToFileURL} = require('node:url');
const {chromium} = require('playwright');
const sharp = require('sharp');

const android = resolve(__dirname, '../../../android/src/android/app/src/main');
const output = resolve(android, 'res/drawable-nodpi');
const preview = process.argv[2] && resolve(process.argv[2]);
const size = 256;
const states = ['idle', 'idle_blink', 'working', 'happy', 'shy'];
const url = pathToFileURL(resolve(android, 'assets/mera/mera.html'));
url.search = 'embed=avatar&renderer=svg&debug=1';
const paws = readFileSync(resolve(android, 'assets/mera-avatar-forepaws.js'), 'utf8');

const rgba = bytes => sharp(bytes).ensureAlpha().raw().toBuffer({resolveWithObject: true});

async function capture(browser, theme, cssSize, dpr) {
  const page = await browser.newPage({
    viewport: {width: cssSize, height: cssSize}, deviceScaleFactor: dpr,
    isMobile: true, colorScheme: theme,
  });
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  try {
    await page.goto(`${url}&theme=${theme}`);
    await page.waitForFunction(() => window.__mera && document.documentElement.dataset.meraAvatarReady === 'true');
    await page.evaluate(paws);
    await page.evaluate(() => { window.requestAnimationFrame = () => 0; });
    const images = new Map();
    let camera;
    for (const state of states) {
      const frame = await page.evaluate(state => {
        const lab = window.__mera;
        lab.DEBUG.static = true;
        lab.state.frozen = true;
        lab.state.t = 0;
        // Full closure shares the happy artwork; sample the end of the blink transition.
        lab.mood.poutBlink = state === 'idle_blink' ? 0.79 : 0;
        const random = Math.random;
        try {
          // Index 3 selects the native working painter's first face, serious.
          Math.random = () => 0.65;
          window.meraAvatarSetState(state === 'idle_blink' ? 'idle' : state);
        } finally {
          Math.random = random;
        }
        lab.updateBreath();
        // The laptop glow and key shadows are functions of this clock.
        lab.render(0);
        if (state === 'working') {
          // The same neutral typing-paw pose used by export-care-layers.cjs.
          for (const node of document.querySelectorAll('[data-typing-motion], [data-typing-paw]')) {
            node.removeAttribute('transform');
          }
        }
        return {
          active: lab.avatar.active, expression: lab.avatar.expression, renderer: lab.activeRenderer,
          closed: lab.eyeRenderState().alpha['eyes-closed'],
          camera: [lab.cam.s / lab.cam.ch, lab.cam.tx / lab.cam.ch, lab.cam.ty / lab.cam.ch],
          dimensions: [lab.cam.cw, lab.cam.ch],
        };
      }, state);
      assert.equal(frame.active, state === 'idle_blink' ? 'idle' : state);
      assert.equal(frame.expression, state === 'working' ? 'serious' : null);
      assert.equal(frame.renderer, 'svg');
      assert.equal(frame.closed, state === 'idle_blink' || state === 'happy' ? 1 : 0);
      assert.deepEqual(frame.dimensions, [cssSize * dpr, cssSize * dpr]);
      camera ??= frame.camera;
      assert.deepEqual(frame.camera, camera);
      images.set(state, await page.screenshot({omitBackground: true}));
    }
    assert.deepEqual(errors, []);
    return {images, camera};
  } finally {
    await page.close();
  }
}

function assertTransparency(data, state) {
  let opaque = 0;
  let partial = 0;
  for (let alpha = 3; alpha < data.length; alpha += 4) {
    if (data[alpha] === 255) opaque++;
    else if (data[alpha] !== 0) partial++;
  }
  assert.ok(opaque > size ** 2 / 4 && opaque < size ** 2 * 0.8 && partial > 100, `${state}: unexpected alpha coverage`);
  for (const pixel of [0, size - 1, size * (size - 1), size ** 2 - 1]) {
    assert.equal(data[pixel * 4 + 3], 0, `${state}: opaque corner`);
  }
}

async function writePreview(browser, light, dark, assets) {
  const page = await browser.newPage({viewport: {width: 822, height: 520}});
  const labels = ['Idle', 'Blink', 'Working', 'Happy', 'Shy'];
  const row = (label, theme, format, images) => `<div>${label}</div>${states.map(state =>
    `<img class="${theme}" alt="${state}" src="data:image/${format};base64,${images.get(state).toString('base64')}">`).join('')}`;
  try {
    await page.setContent(`<!doctype html><meta charset="utf-8"><style>
      *{box-sizing:border-box} body{margin:28px;color:#242129;background:#faf9fc;font:14px system-ui,sans-serif}
      h1{font-size:25px;margin:0 0 6px} p{margin:0 0 22px;color:#635d6b}
      main{display:grid;grid-template-columns:132px repeat(5,108px);gap:12px 16px;align-items:center}
      .state{text-align:center;font-weight:650}
      img{display:block;width:76px;height:76px;clip-path:circle(50%);margin:auto}
      .light{background:#f1eafb}.dark{background:#393247}
      footer{margin-top:18px;color:#635d6b}
    </style><h1>Mera header avatar</h1><p>Bundled SVG and native bitmap art at the same 76 px display size</p><main>
    <span></span>${labels.map(label => `<div class="state">${label}</div>`).join('')}
    ${row('Original SVG / light', 'light', 'png', light)}
    ${row('New WebP / light', 'light', 'webp', assets)}
    ${row('Original SVG / dark', 'dark', 'png', dark)}
    ${row('New WebP / dark', 'dark', 'webp', assets)}
    </main><footer>Working shows the matching serious face and typing pose. Drink layers are separate.</footer>`);
    await page.evaluate(() => Promise.all([...document.images].map(img => img.decode())));
    await page.screenshot({path: resolve(preview, 'avatar-comparison.png')});
  } finally {
    await page.close();
  }
}

async function main() {
  const browser = await chromium.launch({channel: 'chromium', args: ['--disable-gpu']});
  try {
    const light = await capture(browser, 'light', size / 2, 2);
    const dark = await capture(browser, 'dark', size / 2, 2);
    assert.deepEqual(light.camera, dark.camera);
    const assets = new Map();
    for (const [state, png] of light.images) {
      const {data, info} = await rgba(png);
      assert.deepEqual([info.width, info.height, info.channels], [size, size, 4]);
      assert.ok(data.equals((await rgba(dark.images.get(state))).data), `${state}: needs theme variants`);
      assertTransparency(data, state);
      const webp = await sharp(png).webp({lossless: true, effort: 6}).toBuffer();
      const decoded = (await rgba(webp)).data;
      for (let offset = 0; offset < data.length; offset += 4) {
        assert.equal(decoded[offset + 3], data[offset + 3], `${state}: altered alpha`);
        if (data[offset + 3] > 0) {
          assert.ok(data.subarray(offset, offset + 3).equals(decoded.subarray(offset, offset + 3)), `${state}: altered visible color`);
        }
      }
      assert.ok([...assets.values()].every(other => !other.equals(webp)), `${state}: duplicate frame`);
      assets.set(state, webp);
    }
    if (preview) {
      mkdirSync(preview, {recursive: true});
      const light76 = await capture(browser, 'light', 76, 1);
      const dark76 = await capture(browser, 'dark', 76, 1);
      await writePreview(browser, light76.images, dark76.images, assets);
      for (const [state, png] of light.images) writeFileSync(resolve(preview, `original-${state}.png`), png);
    }
    for (const [state, webp] of assets) {
      const name = `mera_header_${state}.webp`;
      writeFileSync(resolve(output, name), webp);
      console.log(`${name}: ${webp.length} bytes`);
    }
    console.log(`Total: ${[...assets.values()].reduce((sum, webp) => sum + webp.length, 0)} bytes`);
  } finally {
    await browser.close();
  }
}

main().catch(error => { console.error(error); process.exitCode = 1; });

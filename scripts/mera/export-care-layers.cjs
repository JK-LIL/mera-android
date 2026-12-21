// Run with Playwright and its Chromium installed. The header artwork comes only from
// the local avatar page and the same pearl forepaws installed by the Android host.
const {chromium} = require('playwright');
const {readFileSync, mkdirSync, writeFileSync} = require('node:fs');
const {resolve} = require('node:path');
const {pathToFileURL} = require('node:url');
const assert = require('node:assert/strict');
const root = resolve(__dirname, '../../android/src/android/app/src/main/assets');
const output = resolve(root, 'mera-work');
const faces = ['effort', 'happy', 'angry', 'serious', 'expect'];

(async () => {
  const browser = await chromium.launch({channel: 'chromium'});
  try {
    const page = await browser.newPage({viewport: {width: 256, height: 256}, deviceScaleFactor: 2, isMobile: true});
    await page.goto(`${pathToFileURL(resolve(root, 'mera/mera.html'))}?embed=avatar&renderer=svg&debug=1`);
    await page.waitForFunction(() => window.__mera && document.documentElement.dataset.meraAvatarReady === 'true');
    await page.evaluate(readFileSync(resolve(root, 'mera-avatar-forepaws.js'), 'utf8'));
    await page.evaluate(() => { window.requestAnimationFrame = () => 0; });
    const style = await page.addStyleTag({content: '/* export */'});
    const result = new Map();
    async function capture(name, css) {
      await style.evaluate((el, text) => {
        el.textContent = text;
        for (const node of document.querySelectorAll('[data-typing-motion], [data-typing-paw], [data-mera-breath]')) {
          node.removeAttribute('transform');
        }
      }, css);
      const shot = await page.screenshot({omitBackground: true});
      const image = await page.evaluate(async png => {
        const img = new Image();
        img.src = 'data:image/png;base64,' + png;
        await img.decode();
        const canvas = document.createElement('canvas');
        canvas.width = canvas.height = 512;
        const context = canvas.getContext('2d');
        context.drawImage(img, 0, 0);
        const data = context.getImageData(0, 0, 512, 512).data;
        let pixels = 0, sum = 0;
        for (let p = 0; p < data.length / 4; ++p) {
          if (data[p * 4 + 3] < 32) continue;
          pixels++;
          sum += p % 512;
        }
        return {pixels, centerX: sum / pixels, webp: canvas.toDataURL('image/webp', 0.98).split(',')[1]};
      }, shot.toString('base64'));
      assert.ok(image.pixels > 1000 && image.pixels < 180000, `Unexpected coverage for ${name}`);
      if (name === 'left' || name === 'right') {
        assert.ok(image.pixels < 4000 && Math.abs(image.centerX - (name === 'left' ? 198 : 246)) < 6);
      }
      result.set(name, Buffer.from(image.webp, 'base64'));
    }
    for (const [index, face] of faces.entries()) {
      const actual = await page.evaluate(index => {
        const lab = window.__mera;
        lab.DEBUG.static = true;
        lab.state.frozen = true;
        lab.state.t = 0;
        const random = Math.random;
        try {
          Math.random = () => (index + 0.25) / 5;
          window.meraAvatarSetState('working');
        } finally { Math.random = random; }
        lab.updateBreath();
        lab.render(0);
        return lab.avatar.expression;
      }, index);
      assert.equal(actual, face);
      await capture(face, '[data-avatar-prop="laptop"], [data-avatar-prop="typing-paws"] { display:none!important }');
    }
    const isolate = prop => `[data-mera-breath] > :not([data-avatar-prop="${prop}"]) { display:none!important }`;
    await capture('laptop', isolate('laptop'));
    for (const side of ['left', 'right']) {
      await capture(side, isolate('typing-paws') + `
        [data-typing-paw]:not([data-typing-paw="${side}"]), [data-typing-shadow] { display:none!important }`);
    }
    mkdirSync(output, {recursive: true});
    for (const [name, bytes] of result) writeFileSync(resolve(output, `${name}.webp`), bytes);
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });

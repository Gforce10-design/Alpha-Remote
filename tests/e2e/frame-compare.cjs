// Run against a clean export of upstream web/ and the modified web/.
// No screen capture, API calls to a real host or saved keyboard events.
const { chromium } = require('playwright');
const { resolve, join } = require('node:path');
const assert = require('node:assert/strict');
const stock = process.argv[2];
if (!stock) throw new Error('Pass the upstream web directory as the first argument.');

async function measure(browser, variant) {
  const web = resolve(variant === 'stock' ? stock : (process.argv[3] || join(__dirname, '../../web')));
  const page = await browser.newPage({
    locale: 'ko-KR', viewport: {width:1920,height:1080},
    userAgent: 'Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36',
  });
  try {
    await page.route('**/*', route => {
      const url = new URL(route.request().url());
      const path = url.pathname;
      if (url.origin !== 'https://viewer.test' ||
          !(path === '/' || /^\/(i18n\/)?[\w.-]+\.(js|css|png|svg|webmanifest|json)$/.test(path))) return route.abort();
      return route.fulfill({path:join(web, path === '/' ? 'index.html' : path)});
    });
    await page.addInitScript({path:join(__dirname, 'mobile-peer.js')});
    await page.goto('https://viewer.test/');
    await page.waitForFunction(() => testPeer.opened && document.getElementById('screen').currentTime >= 1);
    const result = await page.evaluate(async () => {
      const video = document.getElementById('screen');
      async function stats() {
        const reports = await testPeer.receiver.getStats();
        const track = [...reports.values()].find(s => s.type === 'inbound-rtp' && s.kind === 'video');
        const {framesDecoded, framesDropped} = track;
        return { t:performance.now(), framesDecoded, framesDropped, mime:reports.get(track.codecId).mimeType };
      }
      const a = await stats();
      const shown = await new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('no video progress')), 10000);
        let first;
        video.requestVideoFrameCallback(function tick(now, meta) {
          first ??= meta.presentedFrames;
          if (now - a.t > 5000) {
            clearTimeout(timer);
            resolve(meta.presentedFrames - first);
          } else video.requestVideoFrameCallback(tick);
        });
      });
      const b = await stats();
      return { ms:Math.round(b.t - a.t), fps:Number((1000 * shown / (b.t - a.t)).toFixed(2)),
        decoded:b.framesDecoded - a.framesDecoded, dropped:b.framesDropped - a.framesDropped,
        codec:b.mime, offers:testPeer.offers };
    });
    assert.equal(result.offers, 1);
    console.log(JSON.stringify({variant, ...result}));
  } finally { await page.close(); }
}

(async () => {
  const browser = await chromium.launch();
  try {
    for (const variant of ['stock','fork','fork','stock','stock','fork']) await measure(browser, variant);
  } finally { await browser.close(); }
})();

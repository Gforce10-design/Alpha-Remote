// Invoked only by TestMobileViewer. The local test origin uses Go's transient
// httptest TLS server, verified by its own test certificate on every request.
import { createRequire } from 'node:module';
import { readFileSync } from 'node:fs';
import { request } from 'node:https';
import assert from 'node:assert/strict';

const { chromium } = createRequire(import.meta.url)('playwright');
const { url, ca, mode } = JSON.parse(readFileSync(0, 'utf8'));
const origin = new URL(url);
assert.equal(origin.protocol, 'https:');
assert.equal(origin.hostname, '127.0.0.1');
const control = mode === 'android-control';
let stage = 'open';
const browser = await chromium.launch();
const errors = [];
const codes = [];
let recordLogout;
const loggedOut = new Promise(resolve => {recordLogout = resolve;});
try {
  const page = await browser.newPage({
    viewport: { width: 1194, height: 834 }, locale: 'ko-KR', isMobile: true, hasTouch: true,
  });
  page.setDefaultTimeout(9500);
  page.on('pageerror', e => errors.push(e.name));
  await page.route('**/*', async route => {
    const input = route.request();
    const dest = new URL(input.url());
    if (dest.origin !== origin.origin) return route.abort();
    try {
      const result = await new Promise((resolve, reject) => {
        const req = request(dest, { method: input.method(), headers: input.headers(), ca }, res => {
          const chunks = [];
          res.on('data', chunk => chunks.push(chunk));
          res.on('end', () => resolve({
            status: res.statusCode,
            contentType: res.headers['content-type'] || 'application/octet-stream',
            body: Buffer.concat(chunks),
          }));
        });
        req.on('error', reject);
        req.end(input.postDataBuffer() ?? undefined);
      });
      if (['/api/auth/password','/api/status','/api/offer','/api/auth/logout'].includes(dest.pathname)) {
        codes.push([dest.pathname.split('/').pop(),result.status]);
      }
      // Logout is a keepalive fetch followed by a navigation. The old page
      // may be gone by the time Chromium can dispatch the response event.
      if (dest.pathname === '/api/auth/logout') recordLogout(result.status);
      await route.fulfill(result);
    } catch { await route.abort().catch(() => {}); }
  });
  await page.goto(url);
  stage = 'login';
  await page.locator('#authForm:not([hidden])').waitFor();
  await page.selectOption('#loginSeconds', '900');
  await page.locator('#authToken').fill('a fixture value');
  await page.locator('#authSubmit').click();
  stage = 'video';
  await page.waitForFunction(() => {
    const v = document.getElementById('screen');
    return v.videoWidth === 640 && v.videoHeight === 360 && v.currentTime > 0.7 &&
      v.getVideoPlaybackQuality().totalVideoFrames >= 12 && document.getElementById('connection').hidden;
  });
  const frames = await page.evaluate(() => document.getElementById('screen').getVideoPlaybackQuality().totalVideoFrames);
  stage = 'interaction';
  assert.equal(await page.locator('body.read-only').count(), control ? 0 : 1);
  await page.touchscreen.tap(591, 407);
  if (control) {
    await page.locator('#remoteKeysButton').click();
    await page.locator('[data-alias="H"]').click();
  } else {
    assert.equal(await page.locator('#remoteKeysButton').isVisible(), false);
  }
  await page.waitForFunction(f => document.getElementById('screen').getVideoPlaybackQuality().totalVideoFrames > f + 16, frames);
  stage = 'logout';
  await page.evaluate(() => document.getElementById('logout').click());
  await page.locator('#authForm:not([hidden])').waitFor();
  const timeout = new Promise(resolve => setTimeout(() => resolve(0), 4500).unref());
  assert.equal(await Promise.race([loggedOut,timeout]),200);
  assert.equal(codes.filter(([route,status]) => route === 'status' && status === 401).length,2);
  assert.equal(await page.locator('#authToken').inputValue(), '');
  assert.deepEqual(errors, []);
  console.log('PASS', mode, 'decoded H.264 640x360, mode, and logout', JSON.stringify(codes));
} catch (e) {
  console.log('FAIL', mode, stage, e.name, JSON.stringify(codes), JSON.stringify(errors));
  process.exitCode = 1;
} finally { await browser.close(); }

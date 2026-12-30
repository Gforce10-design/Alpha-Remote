// Invoked only by TestMobileViewer. The local test origin uses Go's transient
// httptest TLS server, verified by its own test certificate on every request.
import { createRequire } from 'node:module';
import { readFileSync } from 'node:fs';
import { request } from 'node:https';
import assert from 'node:assert/strict';

const require = createRequire(import.meta.url);
const { chromium, webkit } = process.env.WEBKIT_BIN && process.env.ALPHA_WEBKIT === '1'
  ? require('playwright-core') : require('playwright');
const apple = process.env.ALPHA_WEBKIT === '1';
const desktop = process.env.ALPHA_DESKTOP === '1';
const androidVideo = Boolean(process.env.ALPHA_ANDROID_TEST_STREAM);
const { url, ca, mode, dimensions } = JSON.parse(readFileSync(0, 'utf8'));
const [width, height] = dimensions.split('x').map(Number);
const nativeMonitor = !!(apple && desktop);
const origin = new URL(url);
assert.equal(origin.protocol, 'https:');
assert.equal(origin.hostname, '127.0.0.1');
const control = mode === 'android-control';
let stage = 'open';
const browser = apple ? await webkit.launch({executablePath:process.env.WEBKIT_BIN}) : await chromium.launch();
const errors = [];
const codes = [];
let recordLogout;
const loggedOut = new Promise(resolve => {recordLogout = resolve;});
try {
  const page = await browser.newPage({
    viewport: { width: 1194, height: 834 }, locale: 'ko-KR', isMobile: !desktop, hasTouch: !desktop,
  });
  page.setDefaultTimeout(9500);
  page.on('pageerror', e => errors.push(e.name));
  if (nativeMonitor) {
    const script = readFileSync(new URL('../../macos/Sources/AlphaViewer/StreamMonitor.swift',import.meta.url),'utf8')
      .split('#"""')[1].split('"""#')[0];
    // Test the same offer transformation as the Mac viewer, without logging
    // any SDP, secret or user content. Only aggregate counters cross the bridge.
    await page.addInitScript({content:`
      window.monitorEvents={offer:0,connected:0,video:0};
      Object.defineProperty(window,'webkit',{configurable:true,value:{messageHandlers:{trvStats:{
        postMessage({line}){
          if(line.includes('offer kind=initial')) window.monitorEvents.offer++;
          if(line.includes('state=connected')) window.monitorEvents.connected++;
          if(line.includes('decoded=')) window.monitorEvents.video++;
        }
      }}}});
      ${script}
    `});
  }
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
  await page.waitForFunction(([width, height]) => {
    const v = document.getElementById('screen');
    return v.videoWidth === width && v.videoHeight === height && v.currentTime > 0.7 &&
      v.getVideoPlaybackQuality().totalVideoFrames >= 12 && document.getElementById('connection').hidden;
  }, [width,height]);
  if (nativeMonitor) {
    stage='mac-monitor';
    await page.waitForFunction(()=>window.monitorEvents?.offer>0 && window.monitorEvents.connected>0 && window.monitorEvents.video>0);
  }
  if (androidVideo) {
    // Only runs against an in-process test host. Check the yellow rectangle
    // moves on the blue field, not merely that a video clock advanced.
    stage = 'decoded motion';
    await page.waitForFunction(() => {
      const canvas = document.createElement('canvas');
      canvas.width = 96;
      canvas.height = 1;
      const ctx = canvas.getContext('2d');
      const video = document.getElementById('screen');
      ctx.drawImage(video, 0, 594, 1920, 12, 0, 0, 96, 1);
      const pixels = ctx.getImageData(0, 0, 96, 1).data;
      const positions = window.testMotion ??= new Set();
      if (pixels[0] > 90 || pixels[2] < 50) return false;
      for (let i=0; i<96; i++) {
        if (pixels[4*i] > 170 && pixels[4*i+1] > 120 && pixels[4*i+2] < 145) {
          positions.add(i);
          break;
        }
      }
      return positions.size >= 6;
    });
  }
  stage = 'interaction';
  assert.equal(await page.locator('body.read-only').count(), control ? 0 : 1);
  if (desktop) await page.mouse.click(591,407);
  else await page.touchscreen.tap(591, 407);
  assert.equal(await page.locator('#aimToggle').isVisible(), control && !desktop);
  assert.equal(await page.locator('#popupToggle').isVisible(), control && !desktop);
  if (control && !desktop) {
    stage = 'restricted input notice';
    await page.locator('#touchHome').tap();
    await page.locator('#touchNotice').waitFor({ state: 'hidden' });
    const touch = (type, x, y) => page.evaluate(([type, x, y]) => {
      const ev = new Event(type, { bubbles:true, cancelable:true });
      const pt = [{ clientX:x, clientY:y }];
      Object.defineProperties(ev, {
        targetTouches:{ value:type==='touchend' ? [] : pt }, changedTouches:{ value:pt },
      });
      document.querySelector('#stage').dispatchEvent(ev);
    }, [type,x,y]);
    const aim = async () => {
      await page.locator('#aimToggle').tap();
      await page.touchscreen.tap(305,231);
      await page.locator('#aimClick').waitFor();
      assert.equal(await page.locator('#aimLens').isVisible(),true);
    };
    stage = 'precision tap';
    await aim();
    await page.locator('#aimClick').tap();
    for (let i=0; i<2; i++) {
      stage = i ? 'continuous drag' : 'interrupted drag';
      await aim();
      await touch('touchstart',630,510);
      await touch('touchmove',678,538);
      if (!i) {
        // This arrives via the authenticated input channel before release.
        await page.locator('#touchNotice').waitFor();
        await page.locator('#touchNoticeClose').tap();
      } else {
        await touch('touchmove',719,550);
      }
      await touch('touchend',719,550);
      await page.locator('#aimLens').waitFor({ state:'hidden' });
    }
    stage = 'popup adjustment';
    for(const resize of [false,true]){
      await page.locator('#popupToggle').tap();
      if(resize)await page.locator('#popupSize').tap();
      assert.equal(await page.locator(resize?'#popupSize':'#popupMove').getAttribute('aria-pressed'),'true');
      await touch('touchstart',503,301);
      await touch('touchmove',592,402);
      assert.equal(await page.locator('#popupArrow').isVisible(),true);
      await touch('touchend',606,410);
      await page.waitForFunction(()=>/조절 완료|Window adjusted/.test(document.getElementById('pressNotice').textContent));
      assert.equal(await page.locator('#popupArrow').isVisible(),false);
    }
  }
  stage = 'home shortcut';
  if (control) {
    if (desktop) {
      await page.locator('#revealBar.visible').click();
      await page.locator('#toolbar:not(.collapsed)').waitFor();
    }
    await page.locator('#remoteKeysButton').click();
    await page.locator('[data-alias="H"]').click();
  } else {
    assert.equal(await page.locator('#remoteKeysButton').isVisible(), false);
  }
  // The desktop toolbar can take several frames to animate. Count from
  // dispatch so logout cannot close the channel before the last input arrives.
  const frames = await page.evaluate(() => document.getElementById('screen').getVideoPlaybackQuality().totalVideoFrames);
  await page.waitForFunction(f => document.getElementById('screen').getVideoPlaybackQuality().totalVideoFrames > f + 16, frames);
  stage = 'logout';
  await page.evaluate(() => document.getElementById('logout').click());
  await page.locator('#authForm:not([hidden])').waitFor();
  const timeout = new Promise(resolve => setTimeout(() => resolve(0), 4500).unref());
  assert.equal(await Promise.race([loggedOut,timeout]),200);
  assert.equal(codes.filter(([route,status]) => route === 'status' && status === 401).length,2);
  assert.equal(await page.locator('#authToken').inputValue(), '');
  assert.deepEqual(errors, []);
  console.log('PASS', mode, apple ? 'WebKit' : 'Chromium', desktop ? 'desktop' : 'touch', 'decoded H.264', dimensions, androidVideo ? 'MediaCodec motion' : '', nativeMonitor ? 'Mac monitor' : '', 'mode and logout', JSON.stringify(codes));
} catch (e) {
  console.log('FAIL', mode, stage, e.name, JSON.stringify(codes), JSON.stringify(errors));
  process.exitCode = 1;
} finally { await browser.close(); }

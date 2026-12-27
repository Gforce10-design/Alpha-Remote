import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { join, resolve } from 'node:path';
import { mkdir } from 'node:fs/promises';
import assert from 'node:assert/strict';
const { chromium, webkit } = createRequire(import.meta.url)('playwright');
const dir = fileURLToPath(new URL('.', import.meta.url));
const web = resolve(process.env.VIEWER_DIR || join(dir, '../../web'));
const out = process.env.MOBILE_RESULTS;
if (out) await mkdir(out, { recursive: true });
const apple = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_2 like Mac OS X) AppleWebKit/605.1.15 Version/18.2 Mobile/15E148 Safari/604.1';
const android = 'Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36';
const useWebKit = process.env.TEST_WEBKIT === '1';
const browser = useWebKit ? await webkit.launch({executablePath:process.env.WEBKIT_BIN}) : await chromium.launch();
async function scenario(name, width, height, mobile, ua) {
  const errors = [];
  const context = await browser.newContext({ locale:'ko-KR', isMobile:mobile, hasTouch:mobile,
    userAgent:ua, viewport:{width,height}, deviceScaleFactor:1, serviceWorkers:'block' });
  const page = await context.newPage();
  page.setDefaultTimeout(9000);
  page.on('pageerror', e => errors.push(e.name + ' ' + e.message.split('\n')[0].slice(0,90)));
  await page.route('**/*', route => {
    const url = new URL(route.request().url());
    if (url.origin !== 'http://127.0.0.1:48721') return route.abort();
    if (url.pathname === '/') return route.fulfill({path:join(web,'index.html')});
    if (!/^\/(i18n\/)?[\w.-]+\.(js|css|png|svg|webmanifest|json)$/.test(url.pathname)) return route.abort();
    return route.fulfill({path:join(web,url.pathname)});
  });
  await page.addInitScript({ path: join(dir,'mobile-peer.js') });
  const shot = async suffix => { if (out) await page.screenshot({path:join(out,name+'-'+suffix+'.png')}); };
  const peer = expr => page.evaluate(expr);
  const keys = async n => {
    await page.waitForFunction(n => testPeer.keys.length >= n, n);
    return peer(() => testPeer.keys.splice(0));
  };
  const open = async () => {
    await page.keyboard.press('F8');
    await page.locator('#remoteKeys[open]').waitFor();
  };
  const capture = key => [[5,8,'MetaLeft'],[5,9,'ShiftLeft'],[5,9,'Digit'+key],
    [6,9,'Digit'+key],[6,8,'ShiftLeft'],[6,0,'MetaLeft']];
  try {
    await page.goto('http://127.0.0.1:48721/?login');
    await page.waitForSelector('#authForm:not([hidden])');
    await page.focus('#authToken');
    await page.keyboard.press('F8');
    assert.equal(await page.locator('#remoteKeysButton').isVisible(), false);
    assert.equal(await page.locator('#remoteKeys').isVisible(), false);
    assert.equal(await peer(() => testPeer.offers),0);
    await shot('login');
    await page.goto('http://127.0.0.1:48721/');
    await page.waitForFunction(() => testPeer.opened && testPeer.videoReady &&
      ['connected', 'completed'].includes(testPeer.receiver.iceConnectionState) && document.querySelector('#connection').hidden &&
      !document.querySelector('#screen').paused && document.querySelector('#screen').currentTime > 0);
    await page.locator('#stage').focus();
    if (name !== 'desktop') {
      // Reproduce the initial interval with a frame visible before input is ready.
      await peer(() => Object.defineProperty(testPeer.receiver, 'iceConnectionState',
        { value: 'checking', configurable: true }));
      await page.keyboard.press('F8');
      assert.equal(await page.locator('#remoteKeys').isVisible(), false);
      await peer(() => { delete testPeer.receiver.iceConnectionState; });
      await page.waitForFunction(() => ['connected','completed'].includes(testPeer.receiver.iceConnectionState));
    }
    await shot('stream');
    const start = await peer(() => document.querySelector('#screen').currentTime);
    if (name === 'desktop') {
      await page.keyboard.press('F8');
      assert.deepEqual(await keys(2), [[5,0,'F8'],[6,0,'F8']]);
      await page.locator('#remoteKeysButton').click();
      await page.locator('#remotePrefix').selectOption('F8');
      await page.locator('.rkClose').click();
    }
    await open();
    await shot('menu');
    assert.equal(await peer(() => document.querySelector('#remoteKeys').scrollWidth <=
      document.querySelector('#remoteKeys').clientWidth),true);
    await page.keyboard.down('4');
    await page.keyboard.down('4');
    await page.keyboard.up('4');
    assert.deepEqual(await keys(6), capture(4));
    await open();
    await page.keyboard.press('F8');
    assert.deepEqual(await keys(2), [[5,0,'F8'],[6,0,'F8']]);
    const activate = mobile ? 'tap' : 'click';
    if (name === 'desktop') await page.locator('#stage').focus();
    await page.locator('#remoteKeysButton')[activate]();
    await page.locator('[data-alias="3"]')[activate]();
    assert.deepEqual(await keys(6), capture(3));
    await open();
    await page.locator('#remoteKeys summary').click();
    await page.locator('.rkMods button').last().click();
    await page.locator('#remoteKeys details select').selectOption('KeyZ');
    await page.locator('#remoteKeys details .rkRow button').click();
    assert.deepEqual(await keys(4), [[5,8,'MetaLeft'],[5,8,'KeyZ'],[6,8,'KeyZ'],[6,0,'MetaLeft']]);
    await open();
    await page.locator('#remotePrefix').selectOption('F9');
    await page.locator('.rkClose').click();
    await page.keyboard.press('F8');
    assert.deepEqual(await keys(2), [[5,0,'F8'],[6,0,'F8']]);
    await page.keyboard.press('F9');
    await page.keyboard.press('5');
    assert.deepEqual(await keys(6), capture(5));
    await page.keyboard.press('F9');
    await peer(() => window.dispatchEvent(new Event('blur')));
    assert.equal(await page.locator('#remoteKeys').isVisible(), false);
    if (mobile) {
      await page.touchscreen.tap(Math.round(width/2),Math.round(height/2));
      await page.waitForFunction(() => testPeer.pointer.includes(2) && testPeer.pointer.includes(3));
      assert.ok(await peer(() => {
        const wheel = document.getElementById('mouseWheel');
        const left = document.querySelector('#mouseDock .mouseLeft');
        const pointer = (el, type, pointerId, clientY) => el.dispatchEvent(
          new PointerEvent(type, { pointerId, clientY, pointerType:'touch', cancelable:true }));
        pointer(wheel, 'pointerdown', 10, 10);
        pointer(wheel, 'pointermove', 10, 60);
        pointer(left, 'pointerdown', 11, 10);
        pointer(left, 'pointermove', 11, 60);
        const held = document.querySelectorAll('#mouseDock .held, #mouseDock .scrolling').length;
        window.dispatchEvent(new Event('blur'));
        return held === 2 && !document.querySelector('#mouseDock.dragging, #mouseDock .held, #mouseDock .scrolling');
      }));
      await page.locator('#dockKeyboard').tap();
      assert.equal(await page.locator('#keyBar').isVisible(), true);
      await page.locator('.keyBarHide').tap();
      await page.setViewportSize({width:height,height:width});
      await page.waitForFunction(() => document.querySelector('#screen').clientWidth > 0);
      await shot('rotate');
    }
    await page.setViewportSize({ width: 1600, height: 900 });
    await page.mouse.move(796,435);
    await page.mouse.click(796,435,{button:'right'});
    if (useWebKit) {
      // Playwright cannot drive a native wheel on mobile WebKit.
      await page.dispatchEvent('#stage','wheel',{clientX:796,clientY:435,deltaY:80});
    } else await page.mouse.wheel(0,80);
    await page.waitForFunction(() => testPeer.pointer.includes(4));
    await page.keyboard.press('F9');
    await page.keyboard.press('4');
    assert.deepEqual(await keys(6), capture(4));
    // A selection capture is only useful if the host also receives the drag.
    await peer(() => { testPeer.pointer.length = 0; });
    await page.mouse.move(445,280);
    await page.mouse.down();
    await page.mouse.move(655,402,{steps:6});
    await page.mouse.up();
    await page.waitForFunction(() => {
      const down = testPeer.pointer.indexOf(2);
      const up = testPeer.pointer.indexOf(3);
      return down >= 0 && up > down && testPeer.pointer.slice(down+1, up).includes(1);
    });
    await page.keyboard.down('Shift');
    await peer(() => window.dispatchEvent(new Event('blur')));
    await page.keyboard.up('Shift');
    assert.deepEqual(await keys(2), [[5,1,'ShiftLeft'],[6,0,'ShiftLeft']]);
    await page.waitForFunction(t => document.querySelector('#screen').currentTime > t + 0.4,start);
    const report = await peer(async () => {
      const stats = await testPeer.pc.getStats();
      const stream = [...stats.values()].find(r => r.type === 'outbound-rtp' && r.kind === 'video');
      return { offers:testPeer.offers, requestedFps:testPeer.fps, frames:stream?.framesEncoded,
        video:document.querySelector('#screen').currentTime > 0, codec:stats.get(stream?.codecId)?.mimeType };
    });
    assert.equal(report.offers, 1);
    assert.equal(report.video, true);
    assert.deepEqual(errors, []);
    await shot('wide');
    console.log(name, JSON.stringify(report));
  } catch (error) {
    await shot('failure');
    console.error(name, errors, await peer(() => ({
      videoReady:testPeer?.videoReady, paused:document.getElementById('screen')?.paused,
      elapsed:document.getElementById('screen')?.currentTime, hidden:document.getElementById('connection')?.hidden,
      rtc:typeof RTCPeerConnection, canvas:typeof HTMLCanvasElement.prototype.captureStream,
      state:window.testPeer?.pc?.connectionState,
      gathering:[testPeer.pc, testPeer.receiver].map(pc => [pc?.connectionState,pc?.signalingState,pc?.iceGatheringState,pc?.iceConnectionState,pc?.localDescription?.sdp.match(/^a=candidate:/gm)?.length || 0]), opened:window.testPeer?.opened,
      error:window.testPeer?.error, title:document.querySelector('#connectionTitle')?.textContent,
      active:document.activeElement?.id, keys:window.testPeer?.keys?.length,
    })));
    throw error;
  } finally { await context.close(); }
}
try {
  if (useWebKit) {
    await scenario('iphone', 390, 844, true, apple);
    await scenario('ipad', 1024, 768, true, apple.replace('iPhone;', 'iPad;'));
  } else {
    await scenario('phone', 360, 800, true, android);
    await scenario('tablet', 1024, 768, true, android);
    await scenario('dex', 1920, 1080, false, android);
    await scenario('desktop', 1440, 900, false, undefined);
  }
} finally { await browser.close(); }

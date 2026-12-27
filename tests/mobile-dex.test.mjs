import assert from 'node:assert/strict';
import test from 'node:test';
import { createInputHarness } from './input-harness.mjs';
import { hostOfferSDP } from '../web/codec.js';
import { actionsFor, aliasFor, isMobileViewer, menuCode, shortcuts } from '../web/remote-keys.js';
import { inputSender } from '../web/input-sender.js';
import { shortcutChannelReady } from '../web/session.js';

test('WebKit aggregate state may lag live ICE and channel state, but closed transports stay blocked', () => {
  const pc = { connectionState: 'connecting', iceConnectionState: 'connected' };
  const open = { readyState: 'open' };
  assert.ok(shortcutChannelReady(pc, open));
  assert.ok(shortcutChannelReady({ ...pc, iceConnectionState:'completed' }, open));
  for (const state of ['closed', 'disconnected', 'failed']) {
    assert.equal(shortcutChannelReady({ ...pc, connectionState:state }, open), false);
    assert.equal(shortcutChannelReady({ ...pc, iceConnectionState:state }, open), false);
  }
  assert.equal(shortcutChannelReady(pc, {readyState:'closing'}), false);
  assert.equal(shortcutChannelReady(pc, {readyState:'connecting'}), false);
});

const desktop = { platform: 'MacIntel', userAgent: 'Safari AppleWebKit/605', maxTouchPoints: 0 };
const ipad = { ...desktop, maxTouchPoints: 5 };
const android = { platform: 'Linux', userAgent: 'Android AppleWebKit/537.36', maxTouchPoints: 10 };
test('desktop-UA iPad, phone and DeX with fine primary pointer keep their mobile shortcuts', () => {
  assert.ok(isMobileViewer(ipad));
  assert.ok(isMobileViewer(android));
  assert.ok(isMobileViewer({ ...android, maxTouchPoints: 0 }));
  assert.ok(!isMobileViewer(desktop));
});

test('only mobile Apple video offers drop playout-delay, leaving audio, codec and desktop SDP alone', () => {
  const ext = 'a=extmap:12/sendrecv http://www.webrtc.org/experiments/rtp-hdrext/playout-delay\r\n';
  const head = 'v=0\r\nm=audio 9 RTP/AVP 8\r\n' + ext + 'm=video 9 RTP/AVP 98\r\n';
  const codec = 'a=rtpmap:98 H264/90000\r\n';
  const sdp = head + ext + codec;
  assert.equal(hostOfferSDP(sdp, ipad), head + codec);
  assert.equal(hostOfferSDP(sdp, {userAgent: 'iPhone AppleWebKit/605'}), head + codec);
  assert.equal(hostOfferSDP(sdp, android), sdp);
  assert.equal(hostOfferSDP(sdp, desktop), sdp);
  assert.equal(hostOfferSDP(head + codec, ipad), head + codec);
});

test('only bare, non-composing physical codes are aliases', () => {
  assert.equal(aliasFor({ code: 'Numpad4' })[0], '4');
  assert.equal(aliasFor({ code: 'KeyK', key: 'ㅏ' })[0], 'K');
  for (const flag of ['metaKey', 'altKey', 'ctrlKey', 'shiftKey', 'isComposing']) {
    assert.equal(aliasFor({ code: 'Digit3', [flag]: true }), null);
  }
  assert.equal(aliasFor({ code: 'KeyZ' }), null);
  assert.equal(aliasFor({ code: 'F3' }), null);
});

test('Android virtual keyboard without physical scan codes still selects menu shortcuts', () => {
  assert.equal(menuCode({ code: '', key: 'F8' }), 'F8');
  assert.equal(menuCode({ code: 'Unidentified', keyCode: 119 }), 'F8');
  assert.equal(aliasFor({ code: '', key: '4' })[0], '4');
  assert.equal(aliasFor({ code: 'Unidentified', keyCode: 53 })[0], '5');
  assert.equal(aliasFor({ code: 'KeyB', key: '3' }), null);
  assert.equal(aliasFor({ code: '', key: '3', isComposing: true }), null);
});

for (const digit of '345') test('remote screenshot ' + digit + ' uses ordered input frames with exact modifier bits', () => {
  const frames = [];
  const channel = {
    readyState: 'open', addEventListener() {}, bufferedAmount: 0,
    send: bytes => frames.push([bytes[0], bytes[1], bytes[2], new TextDecoder().decode(bytes.slice(4))]),
  };
  const { input } = createInputHarness({ send: inputSender(channel) });
  assert.ok(input.shortcut(aliasFor({ code: 'Digit' + digit })[4]));
  input.releaseAll();
  assert.deepEqual(frames, [
    [5,8,0,'MetaLeft'], [5,9,0,'ShiftLeft'], [5,9,0,'Digit' + digit],
    [6,9,0,'Digit' + digit], [6,8,0,'ShiftLeft'], [6,0,0,'MetaLeft'],
  ]);
});
test('all menu actions release every key once in reverse order', () => {
  for (const [, , , , codes] of shortcuts) {
    const { input, sent } = createInputHarness();
    assert.ok(input.shortcut(codes));
    input.releaseAll();
    assert.deepEqual(sent.map(e => e.code), [...codes, ...codes.slice().reverse()]);
    assert.equal(sent.at(-1).modifiers, 0);
  }
});
test('held keys, held mouse, sticky modifiers and closed channels suppress rather than replay', () => {
  const { input, dispatchStageKey, dispatchStage, sent } = createInputHarness();
  const codes = shortcuts[0][4];
  dispatchStageKey('keydown', {code:'AltRight', altKey:true});
  assert.equal(input.shortcut(codes), false);
  input.releaseAll();
  dispatchStage('mousedown', {button:0, buttons:1});
  assert.equal(input.shortcut(codes), false);
  input.releaseAll();
  input.toggleModifier('MetaLeft');
  assert.equal(input.shortcut(codes), false);
  input.releaseAll();
  assert.equal(sent.some(e => e.code === 'Digit3'), false);
  assert.equal(createInputHarness({ send: () => false }).input.shortcut(codes), false);
});
test('a send exception still releases both modifiers and leaves the next action clean', () => {
  const events = [];
  const { input } = createInputHarness({ send(event) {
    if (event.code === 'Digit3') throw new Error('closed');
    events.push(event.code);
  }});
  assert.equal(input.shortcut(shortcuts[0][4]), false);
  assert.ok(input.shortcut(['Escape']));
  assert.deepEqual(events, ['MetaLeft','ShiftLeft','ShiftLeft','MetaLeft','Escape','Escape']);
});

test('Alpha Remote chooses capture and tab keys on the connected OS', () => {
  assert.deepEqual(aliasFor({code:'Digit4'},'windows')[4], ['MetaLeft','ShiftLeft','KeyS']);
  assert.deepEqual(aliasFor({code:'Digit4'},'linux')[4], ['ShiftLeft','PrintScreen']);
  assert.deepEqual(aliasFor({code:'Digit4'},'macos')[4], ['MetaLeft','ShiftLeft','Digit4']);
  for (const platform of ['macos','windows','linux']) {
    const {input,sent} = createInputHarness();
    assert.equal(new Set(actionsFor(platform).map(a=>a[0])).size,9);
    for (const [alias, , , , codes] of actionsFor(platform)) {
      assert.ok(input.shortcut(codes));
      assert.equal(sent.at(-1).modifiers,0);
      if (alias === 'T') assert.equal(codes[0],platform==='macos'?'MetaLeft':'ControlLeft');
    }
    const count = sent.length;
    input.releaseAll();
    assert.equal(sent.length,count);
  }
});

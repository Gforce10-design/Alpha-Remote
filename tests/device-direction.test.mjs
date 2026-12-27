import test from 'node:test';
import assert from 'node:assert/strict';
import { displayLabel, viewerRole } from '../web/overlay.js';

test('viewer labels identify the client even on iPad desktop mode', () => {
  assert.equal(viewerRole({platform:'MacIntel',maxTouchPoints:5,userAgent:'Macintosh'}, true),'이 iPad');
  assert.equal(viewerRole({platform:'MacIntel',maxTouchPoints:0,userAgent:'Macintosh'}, true),'이 Mac');
  assert.equal(viewerRole({userAgent:'Android Linux'}, true),'이 Android');
  assert.equal(viewerRole({userAgent:'iPhone OS'}, false),'This iPhone');
  assert.equal(viewerRole({userAgent:'Windows NT'}, true),'이 PC');
  assert.equal(viewerRole({userAgent:'Linux'}, true),'이 PC');
  assert.equal(viewerRole({},true),'이 기기');
});
test('display labels are single-line, bounded text', () => {
  assert.equal(displayLabel('  거실\u202E  태블릿\t'), '거실 태블릿');
  assert.equal(displayLabel({}), '');
  assert.equal(displayLabel(null), '');
  assert.equal(displayLabel('🙋'.repeat(60)), '🙋'.repeat(48));
});

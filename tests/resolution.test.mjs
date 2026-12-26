import test from 'node:test';
import assert from 'node:assert/strict';
import { rankedModes, recommendedSize, viewerArea, sizeMismatch } from '../web/resolution.js';

test('DeX recommends the active window, including multi-window sizes', () => {
  const view = viewerArea({innerWidth:2800,innerHeight:1752,devicePixelRatio:1},
    {getBoundingClientRect:()=>({width:1600,height:900})});
  assert.deepEqual(recommendedSize(view,'windows'),{width:1600,height:900,hiDPI:false});
  assert.deepEqual(recommendedSize(view,'macos',true),{width:1280,height:720,hiDPI:false});
  const tablet = {width:1400,height:876,density:2};
  assert.ok(sizeMismatch(tablet,{width:3440,height:1440}));
  assert.deepEqual(recommendedSize(tablet,'macos'),{width:1400,height:876,hiDPI:true});
  assert.deepEqual(recommendedSize(tablet,'windows'),{width:2800,height:1752,hiDPI:false});
  assert.equal(sizeMismatch(tablet,{width:1600,height:1000}),false);
});
test('only host-provided resolutions are ranked for physical monitors',()=>{
  const modes=[[3440,1440,1],[1920,1080,1],[1440,900,2],[1440,900,2],[0,720,1]];
  const ranked=rankedModes(modes,{width:1400,height:875,density:2},'macos');
  assert.equal(ranked.length,3);
  assert.deepEqual([ranked[0].width,ranked[0].height,ranked[0].hiDPI],[1440,900,true]);
  assert.equal(rankedModes([],{width:1000,height:800,density:1},'windows').length,0);
});
test('virtual portrait desktops have even dimensions and remain within host limits',()=>{
  const mode=recommendedSize({width:393,height:852,density:3},'macos');
  assert.ok(mode.width>=640 && mode.height>=600 && mode.height<=4096);
  assert.equal((mode.width | mode.height) % 2,0);
  assert.ok(Math.abs(mode.width/mode.height-393/852)<.01);
});

import assert from 'node:assert/strict';
import test from 'node:test';
import { createWindowAim } from '../web/window-aim.js';

function setup() {
  const events=[];
  const frame={left:20,top:10,width:400,height:200};
  const tool=createWindowAim({
    frame:()=>frame,send:(kind,p)=>events.push([kind,p.x,p.y]),
    update(){},available:()=>true
  });
  return {events,tool,frame};
}
const one=(clientX,clientY)=>[{clientX,clientY}];
test('place the crosshair without activating the app, then drag from any free area',()=>{
  const {tool,events}=setup();
  tool.toggle();tool.start(one(120,60));tool.end([]);
  assert.equal(tool.phase(),'armed');
  assert.deepEqual(events,[]);
  tool.start(one(280,165));tool.move(one(300,175));
  assert.deepEqual(events,[['down',.25,.25],['move',.3,.3]]);
  tool.move(one(320,185));tool.end([]);
  assert.deepEqual(events.slice(-2),[['move',.35,.35],['up',.35,.35]]);
  assert.equal(tool.phase(),'off');
});
test('long press on the second contact grabs the selected spot before any movement',t=>{
  t.mock.timers.enable({apis:['setTimeout']});
  const {tool,events}=setup();
  tool.toggle();tool.start(one(120,60));
  t.mock.timers.tick(950);tool.end([]);
  assert.deepEqual(events,[]);
  tool.start(one(300,165));t.mock.timers.tick(800);
  assert.deepEqual(events,[['down',.25,.25]]);
  tool.move(one(320,175));tool.end([]);
  assert.deepEqual(events,[['down',.25,.25],['move',.3,.3],['up',.3,.3]]);
});
test('a cancelled aim cannot send a delayed hold',t=>{
  t.mock.timers.enable({apis:['setTimeout']});
  const {tool,events}=setup();
  tool.toggle();tool.start(one(120,60));tool.end([]);
  tool.start(one(300,165));t.mock.timers.tick(115);tool.cancel();
  t.mock.timers.tick(800);assert.deepEqual(events,[]);
});
test('magnified aiming and precise click respect the original video rectangle',()=>{
  const {tool,events}=setup();
  tool.toggle();tool.start(one(220,110));tool.move(one(260,130));tool.end([]);
  tool.tap();
  assert.deepEqual(events,[['down',.525,.525],['up',.525,.525]]);
  assert.equal(tool.phase(),'off');
});
test('release uses the last reported position and ignores a stale third contact',()=>{
  const {tool,events}=setup();
  tool.toggle();tool.start(one(120,60));tool.end([]);
  tool.start(one(280,165));tool.move(one(300,175));tool.end([], one(320,185));
  assert.deepEqual(events.at(-1),['up',.35,.35]);
  assert.equal(events.filter(e=>e[0]==='up').length,1);
  assert.equal(tool.end([],one(350,201)),false);
  assert.equal(events.filter(e=>e[0]==='up').length,1);
});
test('cancel, focus loss and extra fingers cannot leave a drag stuck',()=>{
  const {tool,events}=setup();
  tool.toggle();tool.start(one(220,110));tool.end([]);
  tool.start(one(200,100));tool.move(one(180,100));
  tool.start([...one(210,155),...one(221,112)]);tool.end([]);tool.cancel();
  assert.deepEqual(events.map(e=>e[0]),['down','move','up']);
  assert.equal(tool.phase(),'off');
  tool.toggle();tool.start(one(220,110));tool.cancel();tool.tap();
  assert.equal(events.length,3);
});
test('ignore letterbox, reject a changed viewport and clamp edges',()=>{
  const {tool,events,frame}=setup();
  tool.toggle();tool.start(one(5,3));tool.end([]);tool.tap();
  assert.equal(events.length,0);
  tool.start(one(380,190));tool.end([]);
  tool.start(one(80,60));tool.move(one(400,220));tool.end([]);
  assert.deepEqual(events.at(-1),['up',1,1]);
  tool.toggle();tool.start(one(230,110));tool.end([]);
  frame.width=320;
  tool.start(one(233,90));tool.move(one(178,110));tool.end([]);
  assert.equal(events.length,3);
});

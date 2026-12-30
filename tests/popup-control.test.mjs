import assert from 'node:assert/strict';
import test from 'node:test';
import {createPopupGesture} from '../web/popup-control.js';

const at=(clientX,clientY)=>[{clientX,clientY}];
function fixture() {
  const sent=[],frame={width:500,height:300,left:15,top:20};
  const gesture=createPopupGesture({frame:()=>frame,available:()=>true,emit:m=>sent.push(m),redraw(){}});
  return {sent,frame,gesture};
}
test('popup swipe starts with a target check and commits only a relative distance once',()=>{
  const {sent,gesture:g}=fixture();
  g.choose('move');g.start(at(300,180));g.move(at(350,225));
  assert.deepEqual(sent,[{type:'window-begin'}]);
  g.end([],at(400,240));g.end([],at(415,270));
  assert.deepEqual(sent,[{type:'window-begin'},{type:'window-move',dx:0.2,dy:0.2}]);
  assert.equal(g.mode(),null);
});
test('size has a bounded change and latches one axis on tiny jitter',()=>{
  const {sent,gesture:g}=fixture();
  g.choose('resize');g.start(at(100,250));g.move(at(490,248));g.end([]);
  assert.deepEqual(sent.at(-1),{type:'window-resize',dx:.75,dy:0});
});
test('a tap, rotation, blur or second finger cannot commit a window action',()=>{
  for (const reason of ['tap','rotation','blur','pair']){
    const {sent,frame,gesture:g}=fixture();
    g.choose('move');g.start(at(229,120));
    if(reason!=='tap')g.move(at(320,202));
    if(reason==='rotation')frame.width=380;
    if(reason==='blur')g.reset();
    if(reason==='pair')g.start([...at(320,202),...at(210,113)]);
    g.end([]);
    assert.ok(!sent.some(m=>m.type==='window-move'||m.type==='window-resize'));
  }
});

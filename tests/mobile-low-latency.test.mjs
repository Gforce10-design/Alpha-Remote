import assert from 'node:assert/strict';
import test from 'node:test';
import { createJitterBufferController } from '../web/codec.js';

test('touch control of a mobile host starts with a short receiver queue',()=>{
  const pc={connectionState:'new'};
  const viewer=createJitterBufferController(pc,()=>true,true);
  const receiver={jitterBufferTarget:null,playoutDelayHint:null};
  viewer.setReceiver(receiver);
  assert.equal(receiver.jitterBufferTarget,0);
  assert.equal(receiver.playoutDelayHint,0);
  viewer.stop();
});
test('receiver tuning stays optional and desktop settings are unchanged',()=>{
  const pc={connectionState:'new'};
  const desktop=createJitterBufferController(pc,()=>true);
  const receiver={jitterBufferTarget:37};
  desktop.setReceiver(receiver);
  assert.equal(receiver.jitterBufferTarget,37);
  const phone=createJitterBufferController(pc,()=>true,true);
  const partial={jitterBufferTarget:40,set playoutDelayHint(value){throw Error('not supported')}};
  phone.setReceiver(partial);
  assert.equal(partial.jitterBufferTarget,0);
  assert.doesNotThrow(()=>phone.setReceiver({}));
  phone.stop();
});
test('mobile receiver keeps buffering for variable or slow links', async()=>{
  for(const [rtt,jitter,loss,expected] of [[12,1,0,0],[45,3,0,12],[100,15,0,30],[32,60,0,50],[20,0,5,50]]) {
    const pc={connectionState:'connected',async getStats(){return new Map([
      [1,{type:'candidate-pair',nominated:true,state:'succeeded',currentRoundTripTime:rtt/1000}],
      [2,{type:'inbound-rtp',kind:'video',jitter:jitter/1000,packetsReceived:150,packetsLost:loss}]
    ])}};
    const controller=createJitterBufferController(pc,()=>true,true);
    const rx={jitterBufferTarget:null};
    controller.setReceiver(rx);
    controller.start();
    try {await new Promise(r=>setTimeout(r,245));assert.equal(rx.jitterBufferTarget,expected);}
    finally {controller.stop();}
  }
});

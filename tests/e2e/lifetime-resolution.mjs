import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { join,resolve } from 'node:path';
import assert from 'node:assert/strict';
import { mkdir } from 'node:fs/promises';
const {chromium}=createRequire(import.meta.url)('playwright');
const dir=fileURLToPath(new URL('.',import.meta.url));
const root=resolve(process.env.VIEWER_DIR || join(dir,'../../web'));
const out=process.env.MOBILE_RESULTS;
if(out)await mkdir(out,{recursive:true});
const b=await chromium.launch();
try {
  const p=await b.newPage({viewport:{width:1400,height:876},locale:'ko-KR',isMobile:true,hasTouch:true,deviceScaleFactor:2});
  p.setDefaultTimeout(10000);
  const errors=[];
  p.on('pageerror',e=>errors.push(e.name));
  await p.route('**/*', route=>{
    const u=new URL(route.request().url());
    if (u.origin!=='https://desktop.example.ts.net:7443')return route.abort();
    if (u.pathname==='/' || u.pathname==='/display/main')return route.fulfill({path:join(root,'index.html')});
    if (/^\/(i18n\/)?[\w.-]+\.(js|css|png|svg|webmanifest|json)$/.test(u.pathname))return route.fulfill({path:join(root,u.pathname)});
    return route.abort();
  });
  await p.addInitScript({path:join(dir,'mobile-peer.js')});
  await p.addInitScript(()=>{
    const initial=Date.now.bind(Date);
    let offset=0;
    window.advanceClock=ms=>{offset+=ms;};
    Date.now=()=>initial()+offset;
    let connected=false;
    let update;
    const wire=window.fetch.bind(window);
    const json=(obj,status=200)=>new Response(JSON.stringify(obj),{status});
    window.fetch=async(path,opts)=>{
      if(path==='/api/auth/password'){
        window.selectedSeconds=Number(opts.headers['X-AlphaRemote-Login-Seconds']);
        connected=true;
        return json({session:'f'.repeat(64),loginSeconds:window.selectedSeconds});
      }
      if(path==='/api/status'){
        if (!connected)return json({code:'password-required',authRequired:true},401);
        const status=await (await wire(path,opts)).json();
        status.displays=[{...status.displays[0],width:3440,height:1440,pixelWidth:3440,pixelHeight:1440,
          modes:[[3440,1440,1],[1920,1080,1],[1280,720,1]],...update}];
        status.virtualDisplays=true;
        return json(status);
      }
      if(path==='/api/displays/main/mode'){
        const choice=JSON.parse(opts.body);
        window.lastMode=choice;
        update=choice.restore ? null : {width:choice.width,height:choice.height,pixelWidth:choice.width,pixelHeight:choice.height,canRestore:true};
        return json((await (await window.fetch('/api/status')).json()).displays[0]);
      }
      return wire(path,opts);
    };
  });
  await p.goto('https://desktop.example.ts.net:7443/');
  const login=async()=>{
    await p.locator('#authForm:not([hidden])').waitFor();
    assert.equal(await p.locator('#loginSeconds option').count(),5);
    if(out)await p.screenshot({path:join(out,'login.png'),animations:'disabled'});
    await p.selectOption('#loginSeconds','900');
    await p.locator('#authToken').fill('test-only fixture');
    await p.locator('#authSubmit').click();
    await p.waitForFunction(()=>testPeer.opened && document.querySelector('#connection').hidden);
    assert.equal(await p.evaluate(()=>window.selectedSeconds),900);
  };
  await login();
  await p.evaluate(()=>{window.advanceClock(121000); window.dispatchEvent(new Event('alpha-resumed'))});
  assert.equal(await p.locator('#authForm').isVisible(),false);
  await p.locator('#displayButton').click();
  const picker=p.locator('.alphaResolution select');
  await picker.waitFor();
  assert.match(await picker.locator('option').first().textContent(),/1400 × 876/);
  if(out)await p.screenshot({path:join(out,'recommendation.png'),animations:'disabled'});
  await picker.selectOption({ label: '1920 × 1080 · 모니터' });
  await p.locator('.alphaResolution button').click();
  await p.waitForFunction(()=>window.lastMode?.width===1920);
  await p.locator('button[data-restore]').click();
  await p.waitForFunction(()=>window.lastMode?.restore);
  await p.reload();
  await p.locator('#authForm:not([hidden])').waitFor();
  assert.equal(await p.locator('#authToken').inputValue(),'');
  await login();
  await p.evaluate(()=>{window.advanceClock(901000);window.dispatchEvent(new Event('alpha-resumed'))});
  await p.locator('#authForm:not([hidden])').waitFor();
  assert.deepEqual(errors,[]);
  console.log('PASS duration picker, background return, expiry, fresh sign-in after close, virtual recommendation, physical change and restore');
}finally{await b.close()}

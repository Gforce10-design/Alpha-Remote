#!/usr/bin/env python3
"""Exercise the app's SwiftUI connection and WKWebView on disposable simulators.

Uses the same origin policy and in-memory data store as the app. Only the
initial URL load is substituted with an in-memory, self-contained fixture.
No device registration, real sign-in, contacts, screenshots or screen capture.
"""
import argparse
import json
import os
from pathlib import Path
import plistlib
import re
import subprocess
import tempfile
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
IDENTIFIER = 'kr.local.alpharemote.windowtest'

BOOT = r'''
import SwiftUI
import Foundation
import WebKit
import Network

@main
struct Fixture: App {
    var body: some Scene {
        WindowGroup {
            Connection(device: Computer(origin: URL(string:"https://viewer.example.ts.net:7443/?login")!,
                name:"Local fixture",platform:"macos",seen:Date()))
        }
    }
}
final class Metrics: NSObject, WKScriptMessageHandler {
    func userContentController(_ userContentController: WKUserContentController, didReceive event: WKScriptMessage) {
        guard let s = event.body as? String, s.count < 144, s.range(of:"^[a-z0-9 .-]+$",options:.regularExpression) != nil else { return }
        let target = FileManager.default.urls(for:.documentDirectory,in:.userDomainMask).first!
           .appendingPathComponent("result.txt")
        try? s.write(to:target, atomically:true, encoding:.utf8)
    }
}
'''

PROBE = r'''
const signal = s => window.webkit.messageHandlers.alphaTest.postMessage(s);
signal('boot');
const byId = id => document.getElementById(id);
let step=0,videoAt=0,paused=false,returnAt=0;
let after=0;
const handle=setInterval(()=>{
  try{
    if(!window.testPeer) return;
    const p=testPeer, v=byId('screen');
    if(step===0 && byId('authForm') && !byId('authForm').hidden) {
      if (byId('authToken').value!=='' || byId('loginSeconds').options.length!==5) {
        signal('invalid-login-form');clearInterval(handle);return;
      }
      step=1;signal('fresh-login');
      byId('loginSeconds').value='900';
      byId('authToken').value='test-fixture-only';
      byId('authSubmit').click();
    } else if(step===1 && p.opened && v.videoWidth>0 && v.currentTime>.5 && !v.paused && byId('connection').hidden) {
      if (p.logins!==1 || p.seconds!==900 || !p.signedIn) {signal('login-state');return;}
      step=2;signal('video');
      byId('remoteKeysButton').click();
    } else if(step===2 && byId('remoteKeys').open) {
      step=3;document.querySelector('[data-alias="4"]').click();
    } else if(step===3 && p.keys.length>=6){
      if(p.keys.join('|')!=='5,8,MetaLeft|5,9,ShiftLeft|5,9,Digit4|6,9,Digit4|6,8,ShiftLeft|6,0,MetaLeft'){
         signal('wrong-chord');clearInterval(handle);return;
      }
      step=4;byId('displayButton').click();
    } else if(step===4 && document.querySelector('[data-view=fill]')){
      if(document.querySelector('.alphaHostModes')?.open){signal('monitor-controls-open');return;}
      document.querySelector('[data-view=fill]').click();
      document.querySelector('.alphaViewDone').click();videoAt=v.currentTime;step=5;
    } else if(step===5 && v.currentTime>videoAt+.35) {
      signal('active '+v.videoWidth+' '+v.videoHeight+' '+p.keys.length+' '+p.logins);
      step=6;
    } else if(step===6 && paused && !document.hidden && !v.paused && v.videoWidth>0 && byId('connection').hidden){
      if(p.logins!==1||!p.signedIn){signal('lost-auth');clearInterval(handle);return;}
      if(!after) {returnAt=v.currentTime;after=1;}
      if(v.currentTime>returnAt+.3) {
         signal('resumed '+v.videoWidth+' '+v.videoHeight+' '+p.keys.length+' '+p.logins);
         clearInterval(handle);
      }
    }
    if(p.error){signal('peer-error');clearInterval(handle);}
  }catch(e){signal('exception '+step);clearInterval(handle);}
},85);
document.addEventListener('visibilitychange',()=>{
 if(document.hidden && step===6){paused=true;signal('background');}
});
'''

def execute(args, timeout=65, **kwargs):
    return subprocess.run(args, check=True, timeout=timeout, stdout=subprocess.PIPE, **kwargs).stdout

def build(path):
    app = path/'AlphaFixture.app'
    app.mkdir()
    # Source assertions ensure the test cannot silently stop exercising the actual viewer.
    main = (ROOT/'ios/App/AlphaApp.swift').read_text()
    discovery = (ROOT/'ios/App/Discovery.swift').read_text()
    native = BOOT + discovery[discovery.index('struct Computer:'):discovery.index('private class PrivateResponses')] + main[main.index('struct Connection:'):]
    assert 'config.websiteDataStore = .nonPersistent()' in native and 'url.host==origin.host' in native
    start = 'view.load(URLRequest(url:device.origin,cachePolicy:.reloadIgnoringLocalCacheData))'
    assert native.count(start) == 1
    native = native.replace('let config=WKWebViewConfiguration()', 'let config=WKWebViewConfiguration()\n        config.userContentController.add(Metrics(), name:"alphaTest")')
    native = native.replace(start, 'let html = try! String(contentsOf: Bundle.main.url(forResource:"fixture",withExtension:"html")!, encoding:.utf8)\n        view.loadHTMLString(html,baseURL:device.origin)')
    swift = path/'WindowTest.swift'
    swift.write_text(native)
    template = (ROOT/'web/index.html').read_text()
    template = re.sub('<link [^>]*>', '', template)
    template = template.replace('src="/icon.svg"','')
    peer = (HERE/'mobile-peer.js').read_text()
    bundle = execute([os.environ.get('ESBUILD','esbuild'),str(ROOT/'web/app.js'),'--bundle','--format=iife',
                      '--log-level=error','--platform=browser','--target=safari17']).decode()
    content = """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; connect-src 'none'; media-src blob:; style-src 'unsafe-inline'; script-src 'unsafe-inline'">
    <style>"""+(ROOT/'web/style.css').read_text()+'</style><script>'+peer+'</script>'
    template = template.replace('<head>','<head>'+content)
    template = template.replace('<script type="module" src="/app.js"></script>', '')
    template = template.replace('</body>', '<script>'+bundle+'</script><script>'+PROBE+'</script></body>')
    (app/'fixture.html').write_text(template)
    meta = dict(CFBundleExecutable='AlphaFixture',CFBundleIdentifier=IDENTIFIER,CFBundleName='AlphaFixture',
                CFBundlePackageType='APPL',CFBundleShortVersionString='1.0',CFBundleVersion='1',
                MinimumOSVersion='17.0',UIDeviceFamily=[1,2],UILaunchScreen={},
                UIApplicationSceneManifest={'UIApplicationSupportsMultipleScenes':False})
    (app/'Info.plist').write_bytes(plistlib.dumps(meta))
    sdk=execute(['xcrun','--sdk','iphonesimulator','--show-sdk-path']).decode().strip()
    execute(['xcrun','--sdk','iphonesimulator','swiftc','-sdk',sdk,'-target','arm64-apple-ios17.0-simulator',
             '-parse-as-library',str(swift),'-o',str(app/'AlphaFixture')], timeout=120)
    execute(['codesign','--force','--sign','-','--timestamp=none',str(app)])
    return app

def run(device, app):
    def sim(cmd,*args):
        return execute(['xcrun','simctl',cmd,device,*args],timeout=40)
    sim('install',str(app))
    location=Path(sim('get_app_container',IDENTIFIER,'data').decode().strip())/'Documents/result.txt'
    def state():
        return location.read_text().strip() if location.is_file() else 'starting'
    def expect(prefix, seconds=30):
        end=time.monotonic()+seconds
        while time.monotonic()<end:
            phase=state()
            if phase.startswith(prefix):return phase
            if phase.startswith(('exception','invalid-','lost-','wrong-','peer-error')):break
            time.sleep(.2)
        raise RuntimeError('expected '+prefix+', last phase '+state())
    sim('launch',IDENTIFIER)
    try:
        first=expect('active ')
        sim('launch','com.apple.Preferences')
        expect('background')
        time.sleep(1.4)
        sim('launch',IDENTIFIER)
        resume=expect('resumed ')
        sim('terminate',IDENTIFIER)
        location.unlink(missing_ok=True)
        sim('launch',IDENTIFIER)
        again=expect('active ')
        for report in (first,resume,again):assert report.endswith(' 6 1')
        print(json.dumps(dict(start=first,returned=resume,relaunched=again)),flush=True)
    finally:
        sim('uninstall',IDENTIFIER)

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('simulators',nargs='+',help='IDs of booted, disposable iOS simulators')
    args=parser.parse_args()
    with tempfile.TemporaryDirectory() as root:
        application=build(Path(root))
        for device in args.simulators:run(device,application)

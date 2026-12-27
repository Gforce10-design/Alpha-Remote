// Test executable only. Use the macOS system WKWebView, a temporary HTTPS
// server on IPv4 loopback, a generated image, and no physical input or screen.
import AppKit
import Security
import WebKit

@main @MainActor final class MacViewerCheck: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
    private struct Input: Decodable {
        let url: URL
        let ca: String
        let mode: String
        let dimensions: String
    }

    private var page: WKWebView!
    private var window: NSWindow!
    private var address: URL!
    private var anchor: SecCertificate!
    private var sawOffer = false, connected = false, decoded = false, checkedTLS = false
    private var progress = "initial"
    private var state = "new"

    static func main() {
        guard let data = try? JSONDecoder().decode(Input.self, from: FileHandle.standardInput.readDataToEndOfFile()),
              data.url.scheme == "https", data.url.host == "127.0.0.1", data.url.port != nil,
              data.url.user == nil, data.url.password == nil, data.url.path.isEmpty,
              ["android-control", "android-view", "ios-view"].contains(data.mode),
              data.dimensions == "1920x1200",
              ProcessInfo.processInfo.environment["ALPHA_ANDROID_TEST_STREAM"] != nil
        else { exit(2) }
        let app = NSApplication.shared
        app.setActivationPolicy(.accessory)
        let test = MacViewerCheck()
        test.start(data)
        withExtendedLifetime(test) { app.run() }
    }

    private func start(_ input: Input) {
        let encoded = input.ca.split(separator: "\n").filter { !$0.hasPrefix("-----") }.joined()
        guard let raw = Data(base64Encoded: encoded), let cert = SecCertificateCreateWithData(nil, raw as CFData)
        else { exit(2) }
        anchor = cert
        address = input.url
        let cfg = WKWebViewConfiguration()
        cfg.mediaTypesRequiringUserActionForPlayback = []
        cfg.preferences.isElementFullscreenEnabled = true
        cfg.preferences.javaScriptCanOpenWindowsAutomatically = false
        cfg.websiteDataStore = .nonPersistent()
        cfg.userContentController.add(self, name: "trvStats")
        cfg.userContentController.add(self, name: "check")
        cfg.userContentController.addUserScript(WKUserScript(source: StreamMonitor.script,
            injectionTime: .atDocumentStart, forMainFrameOnly: true))
        let control = input.mode == "android-control"
        let actions = Self.script.replacingOccurrences(of: "TEST_CONTROL", with: control ? "true" : "false")
        cfg.userContentController.addUserScript(WKUserScript(source: actions,
            injectionTime: .atDocumentEnd, forMainFrameOnly: true))
        let frame = NSRect(x: 75, y: 60, width: 928, height: 580)
        page = WKWebView(frame: frame, configuration: cfg)
        page.navigationDelegate = self
        window = NSWindow(contentRect: frame, styleMask: [.titled], backing: .buffered, defer: false)
        window.title = "Alpha Remote · 로컬 합성 영상 시험"
        window.contentView = page
        window.orderFrontRegardless()
        page.load(URLRequest(url: address))
        DispatchQueue.main.asyncAfter(deadline: .now() + 24) { self.finish(false) }
    }

    private func finish(_ ok: Bool) -> Never {
        let pass = ok && sawOffer && connected && decoded && checkedTLS
        print("\(pass ? "PASS" : "FAIL") macOS WKWebView stage=\(progress) tls=\(checkedTLS) offer=\(sawOffer) state=\(state) decoded=\(decoded)")
        fflush(stdout)
        exit(pass ? 0 : 1)
    }

    func webView(_ view: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        let dest = action.request.url
        decisionHandler(dest?.scheme == "https" && dest?.host == "127.0.0.1" && dest?.port == address.port ? .allow : .cancel)
    }

    // Explicit, per-test trust anchor. Require the exact test leaf, valid chain
    // and IP SAN. Never install an anchor into a persistent trust store.
    func webView(_ view: WKWebView, didReceive challenge: URLAuthenticationChallenge,
                 completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        let peer = challenge.protectionSpace
        guard peer.authenticationMethod == NSURLAuthenticationMethodServerTrust,
              peer.host == "127.0.0.1", peer.port == address.port,
              let trust = peer.serverTrust,
              let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate],
              let leaf = chain.first, SecCertificateCopyData(leaf) as Data == SecCertificateCopyData(anchor) as Data,
              SecTrustSetPolicies(trust, SecPolicyCreateSSL(true, "127.0.0.1" as CFString)) == errSecSuccess,
              SecTrustSetAnchorCertificates(trust, [anchor!] as CFArray) == errSecSuccess,
              SecTrustSetAnchorCertificatesOnly(trust, true) == errSecSuccess,
              SecTrustEvaluateWithError(trust, nil)
        else {
            progress = "TLS"
            completionHandler(.cancelAuthenticationChallenge, nil)
            return
        }
        checkedTLS = true
        completionHandler(.useCredential, URLCredential(trust: trust))
    }

    func webView(_ view: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        finish(false)
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        guard message.frameInfo.isMainFrame, message.frameInfo.securityOrigin.host == "127.0.0.1",
              message.frameInfo.securityOrigin.port == address.port else { return }
        if message.name == "trvStats", let line = (message.body as? [String:String])?["line"] {
            if line.contains("offer kind=initial") { sawOffer = true }
            for phase in ["connecting", "connected", "disconnected", "failed", "closed"] {
                if line.contains("state=" + phase + " ice=") { state = phase }
            }
            if state == "connected" { connected = true }
            if line.contains("size=1920x1200"), line.contains("input=open"),
               line.range(of: #"decoded=[1-9]\d*"#, options: .regularExpression) != nil {
                decoded = true
                page.evaluateJavaScript("window.testDecoded = true", completionHandler: nil)
            }
        } else if message.name == "check", let phase = message.body as? String {
            guard ["login", "video", "motion", "input", "logout", "done", "offer-ok", "offer-error", "error"].contains(phase)
            else { return }
            if phase == "error" { finish(false) }
            progress = phase
            if phase == "done" { finish(true) }
        }
    }

    private static let script = #"""
    (() => {
        if (location.hostname !== '127.0.0.1' || location.protocol !== 'https:') return;
        const signal = stage => window.webkit.messageHandlers.check.postMessage(stage);
        const byId = id => document.getElementById(id);
        const wait = ms => new Promise(resolve => setTimeout(resolve,ms));
        const until = async fn => {while (!fn()) await wait(50);};
        const fetch = window.fetch;
        window.fetch = async function(url, options) {
            const response = await fetch.call(this,url,options);
            if (url === '/api/offer') signal(response.ok ? 'offer-ok' : 'offer-error');
            return response;
        };
        (async () => {
            signal('login');
            await until(() => byId('authForm') && !byId('authForm').hidden);
            if (sessionStorage.getItem('finished')) {
                if (byId('authToken').value !== '') throw Error();
                signal('done');
                return;
            }
            byId('loginSeconds').value = '900';
            byId('authToken').value = 'a fixture value';
            byId('authSubmit').click();
            signal('video');
            const v = byId('screen');
            await until(() => window.testDecoded && v.videoWidth === 1920 && v.videoHeight === 1200 &&
                v.currentTime > 0.7 && byId('connection').hidden && !v.paused);
            signal('motion');
            const canvas = document.createElement('canvas');
            canvas.width = 96;
            canvas.height = 1;
            const ctx = canvas.getContext('2d'), positions = new Set();
            await until(() => {
                ctx.drawImage(v,0,594,1920,12,0,0,96,1);
                const pixels = ctx.getImageData(0,0,96,1).data;
                if (pixels[0]>90 || pixels[2]<50) return false;
                for (let i=0;i<96;i++) {
                    if (pixels[4*i]>170 && pixels[4*i+1]>120 && pixels[4*i+2]<145) {
                        positions.add(i);
                        break;
                    }
                }
                return positions.size>=6;
            });
            signal('input');
            if (document.body.classList.contains('read-only') === TEST_CONTROL) throw Error();
            const bounds = v.getBoundingClientRect();
            for (const type of ['mousedown','mouseup']) {
                byId('stage').dispatchEvent(new MouseEvent(type, {bubbles:true, cancelable:true,
                    clientX:bounds.left + bounds.width/2, clientY:bounds.top + bounds.height/2,
                    buttons:type==='mousedown'?1:0, button:0, detail:1}));
            }
            if (TEST_CONTROL) {
                byId('remoteKeysButton').click();
                document.querySelector('[data-alias="H"]').click();
            }
            await wait(650);
            signal('logout');
            sessionStorage.setItem('finished','1');
            byId('logout').click();
        })().catch(() => signal('error'));
    })();
    """#
}

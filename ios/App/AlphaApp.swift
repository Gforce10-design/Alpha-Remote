import SwiftUI
import WebKit

@main
struct AlphaApp: App {
    var body: some Scene {
        WindowGroup { Home().preferredColorScheme(.dark) }
    }
}
struct Home: View {
    @StateObject private var search=Discovery()
    @State private var destination: Computer?
    @State private var manual=""
    @State private var invalid=false
    @State private var sharing=false
    @AppStorage("alpha.localName") private var displayName=""
    @State private var nameEntry=""
    @State private var editingName=false
    @Environment(\.scenePhase) private var phase
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment:.leading,spacing:20) {
                    HStack(spacing:14) {
                        Image(systemName:"display.and.arrow.down").font(.system(size:26,weight:.medium))
                            .frame(width:54,height:54).foregroundStyle(.mint).background(Color(red:0.08,green:0.19,blue:0.36),in:RoundedRectangle(cornerRadius:14))
                        Text("Alpha Remote").font(.title2.bold())
                    }.padding(.top,32)
                    HStack {
                        VStack(alignment:.leading,spacing:5) {
                            Text("조작하는 기기  ·  \(Computer.sourceKind)").font(.subheadline).foregroundStyle(.cyan)
                            Text(displayName.isEmpty ? Computer.localName : displayName).font(.title3.bold())
                        }
                        Spacer()
                        Button("이름 변경") {nameEntry=displayName; editingName=true}.font(.subheadline)
                    }.padding().background(Color(red:0.07,green:0.15,blue:0.25),in:RoundedRectangle(cornerRadius:16))
                    .alert("이 기기의 표시 이름",isPresented:$editingName) {
                        TextField("기본 이름",text:$nameEntry)
                        Button("저장") {displayName=Computer.label(nameEntry)}
                        Button("기본 이름") {displayName=""}
                        Button("취소",role:.cancel) {}
                    } message: {Text("화면을 공유할 때 같은 계정의 기기에 표시됩니다. Tailscale 주소는 그대로 유지됩니다.")}
                    HStack {
                        Text("연결 가능한 기기 \(search.computers.count)대").font(.headline)
                        Spacer()
                        Button("새로고침") {search.start()}
                    }
                    if search.computers.isEmpty {
                        Text("공유 중인 기기를 찾고 있습니다. 보이지 않으면 주소로 직접 연결하세요.")
                            .font(.subheadline).foregroundStyle(.secondary)
                    }
                    ForEach(search.computers) { device in
                        Button {destination=device} label: {
                            HStack {
                                Image(systemName:device.symbol).foregroundStyle(.cyan).frame(width:32)
                                VStack(alignment:.leading,spacing:5) {
                                    Text(device.name).font(.headline)
                                    Text("\(Computer.sourceKind) → \(device.kind)").font(.subheadline).foregroundStyle(.secondary)
                                    if search.computers.filter({$0.name == device.name}).count > 1 {
                                        Text(String(device.origin.host?.split(separator:".").first ?? ""))
                                            .font(.caption).foregroundStyle(.secondary)
                                    }
                                }
                                Spacer()
                                Text(device.readOnly ? "보기 전용" : "제어하기").font(.caption.bold())
                                    .foregroundStyle(device.readOnly ? Color.orange : Color.mint)
                                Image(systemName:"chevron.right")
                            }.padding().background(.thinMaterial,in:RoundedRectangle(cornerRadius:14))
                        }.buttonStyle(.plain)
                    }
                    DisclosureGroup("주소로 직접 연결") {
                        TextField("desktop.example.ts.net:7443",text:$manual)
                            .keyboardType(.URL).textContentType(.URL).autocorrectionDisabled().textInputAutocapitalization(.never)
                            .textFieldStyle(.roundedBorder).padding(.vertical,10)
                        if invalid { Text("Tailscale의 HTTPS 기기 주소를 확인하세요.").foregroundStyle(.orange) }
                        Button {
                            guard let address=Computer.address(manual) else {invalid=true;return}
                            invalid=false
                            destination=Computer(origin:address,name:address.host ?? "Alpha Remote",platform:"",seen:Date())
                        } label: {Text("연결하기").frame(maxWidth:.infinity)}
                        .buttonStyle(.borderedProminent).controlSize(.large)
                    }.padding().background(.thinMaterial,in:RoundedRectangle(cornerRadius:15))
                    Button {sharing=true} label: {
                        Label("\(Computer.sourceKind) 화면 공유 · 보기 전용",systemImage:"rectangle.on.rectangle")
                            .frame(maxWidth:.infinity)
                    }.buttonStyle(.bordered).controlSize(.large)
                    Label("원격 화면에서 단축키 버튼을 누르면 기기에 맞는 키 조합을 보낼 수 있습니다.",systemImage:"keyboard")
                        .font(.footnote).foregroundStyle(.secondary)
                    if let url=Bundle.main.url(forResource:"source",withExtension:"zip"){
                        ShareLink(item:url) {Text("소스 코드 · AGPL-3.0").font(.footnote)}
                    }
                }.frame(maxWidth:510).padding(26).frame(maxWidth:.infinity)
            }.background(Color(red:0.04,green:0.065,blue:0.104).ignoresSafeArea())
            .onAppear {if destination==nil && !sharing {search.start()}}
            .onChange(of:phase){_,new in
                if new == .active && destination==nil && !sharing {search.start()} else {search.stop()}
            }
            .fullScreenCover(item:$destination,onDismiss:{search.start()}) { device in
                Connection(device:device).onAppear{search.stop()}
            }
            .sheet(isPresented:$sharing,onDismiss:{search.start()}) {
                ShareScreen().onAppear{search.stop()}.interactiveDismissDisabled()
            }
        }
    }
}

struct Connection: View {
    let device:Computer
    @Environment(\.dismiss) private var dismiss
    @State private var confirm=false
    @Environment(\.scenePhase) private var phase
    var body:some View {
        VStack(spacing:0){
            HStack {
                VStack(alignment:.leading,spacing:2) {
                    Text("\(Computer.sourceKind) → \(device.name)").font(.subheadline.bold()).lineLimit(1)
                    Text(device.readOnly ? "보기 전용" : device.origin.host ?? "Alpha Remote")
                        .lineLimit(1).font(.caption2).foregroundStyle(.secondary)
                }
                Spacer()
                Button("연결 종료"){confirm=true}.tint(.orange)
            }.padding(.horizontal,16).frame(height:44)
            WebDesktop(device:device)
        }.overlay{ if phase != .active { Color.black.ignoresSafeArea() } }
        .confirmationDialog("연결을 종료할까요?",isPresented:$confirm,titleVisibility:.visible){
            Button("연결 종료",role:.destructive){dismiss()}
            Button("취소",role:.cancel){}
        }
    }
}

struct WebDesktop:UIViewRepresentable {
    let device:Computer
    func makeCoordinator()->Coordinator{Coordinator(device.origin)}
    func makeUIView(context:Context)->WKWebView{
        let config=WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.allowsInlineMediaPlayback=true
        config.mediaTypesRequiringUserActionForPlayback=[]
        let view=WKWebView(frame:.zero,configuration:config)
        view.navigationDelegate=context.coordinator
        view.isOpaque=false
        view.backgroundColor = .black
        view.scrollView.bounces=false
        view.load(URLRequest(url:device.origin,cachePolicy:.reloadIgnoringLocalCacheData))
        return view
    }
    func updateUIView(_ view:WKWebView,context:Context){}
    static func dismantleUIView(_ view:WKWebView,coordinator:Coordinator){
        view.evaluateJavaScript("window.dispatchEvent(new Event('pagehide'))",completionHandler:nil)
        view.stopLoading()
        view.navigationDelegate=nil
    }
    final class Coordinator:NSObject,WKNavigationDelegate {
        let origin:URL
        init(_ origin:URL){self.origin=origin}
        func webView(_ webView:WKWebView,decidePolicyFor action:WKNavigationAction,
                     decisionHandler:@escaping (WKNavigationActionPolicy)->Void) {
            guard let url=action.request.url,url.scheme=="https",url.host==origin.host,
                  (url.port ?? 443)==(origin.port ?? 443),url.user==nil,url.password==nil else{
                decisionHandler(.cancel);return
            }
            decisionHandler(.allow)
        }
        func webView(_ webView:WKWebView,didFailProvisionalNavigation navigation:WKNavigation!,withError error:Error) {
            guard (error as NSError).code != NSURLErrorCancelled else{return}
            let hint=UILabel()
            hint.text="연결하지 못했습니다. Tailscale과 호스트 상태를 확인하세요."
            hint.numberOfLines=0;hint.textAlignment = .center;hint.textColor = .white
            hint.frame=webView.bounds.insetBy(dx:20,dy:20)
            hint.autoresizingMask=[.flexibleWidth,.flexibleHeight]
            webView.addSubview(hint)
        }
    }
}

import SwiftUI
import WebKit

@main
struct AlphaApp: App {
    var body: some Scene {
        WindowGroup { Home().preferredColorScheme(.dark) }
    }
}
private struct DirectoryButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.opacity(configuration.isPressed ? 0.75 : 1)
    }
}

struct Home: View {
    @StateObject private var search=Discovery()
    @State private var destination: Computer?
    @State private var manual=""
    @State private var invalid=false
    @State private var sharing=false
    @State private var linkDevices=false
    @State private var order=DeviceOrder()
    @AppStorage("alpha.localName") private var displayName=""
    @State private var nameEntry=""
    @State private var editingName=false
    @Environment(\.scenePhase) private var phase
    @ViewBuilder
    private var deviceDirectory: some View {
        let linked=search.source=="linked"
        let control=search.computers.filter{$0.available && !$0.readOnly}.count
        let watch=search.computers.filter{$0.available && $0.readOnly}.count
        let checking=search.computers.filter{$0.issue == .checking}.count
        let unavailable=search.computers.count-control-watch-checking
        VStack(alignment:.leading,spacing:10) {
            HStack {
                Text(linked ? "다른 기기 \(search.computers.count)대" : "연결 가능한 기기 \(search.computers.count)대").font(.headline)
                Spacer()
                Button("새로고침"){search.start()}
            }
            if linked {
                Text("제어 가능 \(control)  ·  보기 전용 \(watch)  ·  연결 불가 \(unavailable)" +
                    (checking>0 ? "  ·  확인 중 \(checking)" : "")).font(.subheadline)
                if !search.registeredAs.isEmpty {
                    Text("이 기기의 Tailscale 이름 · \(search.registeredAs)").font(.footnote).foregroundStyle(.secondary)
                }
                if search.computers.isEmpty {Text("같은 계정에서 확인된 다른 기기가 없습니다.").font(.subheadline)}
            } else if search.source=="link" || search.source=="login" {
                Text("현재는 공유 신호를 보낸 기기만 표시됩니다.").font(.subheadline).foregroundStyle(.secondary)
                Button("내 기기 모두 불러오기"){linkDevices=true}
                    .buttonStyle(.bordered).disabled(search.signingIn)
                    .alert("내 Tailscale 기기",isPresented:$linkDevices) {
                        Button("Tailscale 로그인"){search.readDirectory(interactive:true)}
                        Button("취소",role:.cancel){}
                    } message:{
                        Text("처음 한 번만 같은 Tailscale 계정에 Alpha Remote를 등록합니다. 기존 공유용 등록은 그대로 사용합니다. 목록을 불러와도 화면 공유는 시작하지 않습니다.")
                    }
            } else {
                Text(search.source=="vpn" ? "Tailscale을 켜면 기기 목록을 확인합니다." :
                    search.source=="account" ? "Tailscale과 Alpha Remote의 계정 또는 접근 범위를 확인하세요." :
                    search.source=="error" ? "목록을 읽지 못했습니다. Tailscale 연결을 확인한 뒤 새로고침하세요." :
                    "내 Tailscale 기기를 확인하고 있습니다…").font(.subheadline).foregroundStyle(.secondary)
            }
        }
        ForEach(order.sorted(search.computers,key:{ $0.id },rank:{ $0.rank })) { device in
            HStack(spacing:0) {
                deviceButton(device,linked:linked)
                if let id=device.nodeID {
                    let pinned=order.contains(id)
                    Button {order.toggle(id)} label:{
                        Image(systemName:pinned ? "star.fill":"star")
                            .frame(width:44,height:52)
                            .foregroundStyle(pinned ? Color.yellow:Color.secondary)
                    }.accessibilityLabel(pinned ? "즐겨찾기 해제":"즐겨찾기 추가")
                }
            }.background(.thinMaterial,in:RoundedRectangle(cornerRadius:14))
        }
    }

    private func deviceButton(_ device:Computer,linked:Bool)->some View {
        let host=String(device.origin?.host?.split(separator:".").first ?? "")
        let showAddress = linked || search.computers.filter({$0.name == device.name}).count>1
        return Button {
            guard let current=search.computers.first(where:{$0.id==device.id}),current.available else{return}
            if let id=current.nodeID {order.opened(id)}
            destination=current
        } label: {
            HStack(spacing:12) {
                Image(systemName:device.symbol).foregroundStyle(device.available ? Color.cyan:Color.secondary).frame(width:28)
                VStack(alignment:.leading,spacing:5) {
                    Text(device.name).font(.headline)
                    Text("\(Computer.sourceKind) → \(device.kind)").font(.subheadline).foregroundStyle(.secondary)
                    if showAddress && !host.isEmpty && host.lowercased() != device.name.lowercased() {
                        Text(host).font(.caption).foregroundStyle(.secondary)
                    }
                    if let issue=device.issue {
                        Text(issue.label(korean:true)).font(.footnote).foregroundStyle(.orange)
                    } else if device.readOnly {
                        Text(device.platform=="ios" ? "iOS 기기는 화면 보기만 지원합니다." : "원격 터치가 허용되지 않았습니다.").font(.footnote).foregroundStyle(.orange)
                    }
                }.multilineTextAlignment(.leading)
                Spacer(minLength:0)
                Text(device.issue == .checking ? "확인 중" : !device.available ? "연결 불가" :
                     device.readOnly ? "보기 전용" : "제어하기")
                    .font(.caption.bold()).foregroundStyle(!device.available ? Color.secondary : device.readOnly ? Color.orange : Color.mint)
                    .fixedSize(horizontal:true,vertical:false)
                if device.available { Image(systemName:"chevron.right") }
            }.padding(.vertical,14).padding(.leading,12).padding(.trailing,device.nodeID==nil ? 12:0).contentShape(Rectangle())
        }.buttonStyle(DirectoryButtonStyle()).disabled(!device.available)
    }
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
                    deviceDirectory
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
                    Text(device.readOnly ? "보기 전용" : device.origin?.host ?? "Alpha Remote")
                        .lineLimit(1).font(.caption2).foregroundStyle(.secondary)
                }
                Spacer()
                Button("연결 종료"){confirm=true}.tint(.orange)
            }.padding(.horizontal,16).frame(height:44)
            if let url=device.origin,device.available {WebDesktop(origin:url)}
        }.overlay{ if phase != .active { Color.black.ignoresSafeArea() } }
        .confirmationDialog("연결을 종료할까요?",isPresented:$confirm,titleVisibility:.visible){
            Button("연결 종료",role:.destructive){dismiss()}
            Button("취소",role:.cancel){}
        }
    }
}

struct WebDesktop:UIViewRepresentable {
    let origin:URL
    func makeCoordinator()->Coordinator{Coordinator(origin)}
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
        view.load(URLRequest(url:origin,cachePolicy:.reloadIgnoringLocalCacheData))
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

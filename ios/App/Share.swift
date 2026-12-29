import Foundation
import SwiftUI
import ReplayKit
#if canImport(ScreenCaptureKit)
import ScreenCaptureKit
#endif

private func nativeString(_ p:UnsafeMutablePointer<CChar>?)->String{
    guard let p else{return ""}
    defer{free(p)}
    return String(cString:p)
}

#if canImport(ScreenCaptureKit)
@available(iOS 27.0,*)
final class SystemShare: NSObject, SCContentSharingPickerObserver, SCStreamOutput, SCStreamDelegate {
    private var stream:SCStream?
    private let sender=VideoSender()
    private let queue=DispatchQueue(label:"kr.local.alpha.system-capture",qos:.userInteractive)
    private var finished=false
    var ready:(()->Void)?
    var stopped:(()->Void)?
    func choose(){
        let picker=SCContentSharingPicker.shared
        guard picker.isAvailable else {stopped?();return}
        picker.add(self)
        picker.isActive=true
        picker.present()
    }
    func end(){
        guard !finished else{return}
        finished=true
        SCContentSharingPicker.shared.remove(self)
        SCContentSharingPicker.shared.isActive=false
        stream?.stopCapture(completionHandler:nil)
        stream=nil
        sender.stop()
    }
    func contentSharingPicker(_ picker:SCContentSharingPicker,didCancelFor stream:SCStream?) {
        DispatchQueue.main.async { self.stopped?() }
    }
    func contentSharingPickerStartDidFailWithError(_ error:Error) {
        DispatchQueue.main.async { self.stopped?() }
    }
    func contentSharingPicker(_ picker:SCContentSharingPicker,didUpdateWith filter:SCContentFilter,for stream:SCStream?) {
        DispatchQueue.main.async {
            guard !self.finished else{return}
            guard self.stream == nil else {return}
            let config=SCStreamConfiguration()
            let session=SCStream(filter:filter,configuration:config,delegate:self)
            self.stream=session
            do {try session.addStreamOutput(self,type:.screen,sampleHandlerQueue:self.queue)}
            catch{ self.stopped?();return }
            session.startCapture {error in
                DispatchQueue.main.async {
                    guard !self.finished else{return}
                    if error != nil {self.stopped?()} else {self.ready?()}
                }
            }
        }
    }
    func stream(_ stream:SCStream,didStopWithError error:Error){
        DispatchQueue.main.async{self.stopped?()}
    }
    func stream(_ stream:SCStream,didOutputSampleBuffer sampleBuffer:CMSampleBuffer,of type:SCStreamOutputType){
        if type == .screen { sender.consume(sampleBuffer) }
    }
}

#endif

@MainActor
final class Sharing:ObservableObject {
    @Published var phase="off"
    @Published var address=""
    @Published var info=""
    @Published private(set) var saved=HostPassword.configured()
    @Published private(set) var busy=false
    private var picker:AnyObject?
    private let legacy=VideoSender()
    private var timer:Timer?
    private var pending=false
    private var active=false
    private var secret=Data()
    private let work=DispatchQueue(label:"kr.local.alpha.host")
    func prepare(){
        guard phase=="off" else{return}
        phase="starting"
        active=true
        info=""
        let directory=FileManager.default.urls(for:.applicationSupportDirectory,in:.userDomainMask)[0]
            .appendingPathComponent("AlphaNode", isDirectory:true)
        try? FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true,
            attributes:[.protectionKey:FileProtectionType.complete])
        var path=directory
        var values=URLResourceValues();values.isExcludedFromBackup=true
        try? path.setResourceValues(values)
        let folder=directory.path
        let tablet:Int32 = UIDevice.current.userInterfaceIdiom == .pad ? 1 : 0
        let title=Computer.localName
        work.async {
            AlphaPrepare(folder,"ios")
            var bytes=Data(title.utf8)
            let count=Int32(bytes.count)
            bytes.withUnsafeMutableBytes {AlphaIdentity($0.baseAddress,count,tablet)}
        }
        timer=Timer.scheduledTimer(withTimeInterval:1,repeats:true){[weak self] _ in
            Task{@MainActor in self?.update()}
        }
    }
    func update(){
        guard active, !pending else{return}
        let next=nativeString(AlphaPhase())
        if next != "off" {phase=next}
        if next=="sharing" || next=="connected" {address=nativeString(AlphaLink())}
    }
    func signIn(){
        guard phase=="login",let url=URL(string:nativeString(AlphaLink())),
              url.scheme=="https", url.host=="login.tailscale.com" else{return}
        UIApplication.shared.open(url)
    }
    func configure(_ first:String,_ second:String) {
        guard phase=="ready",!busy,!pending else{return}
        guard first.count>=8,first.utf8.count<=1024,first.utf8.elementsEqual(second.utf8) else{
            info="8자 이상으로 같은 비밀번호를 두 번 입력하세요."
            return
        }
        info=""
        busy=true
        let value=Data(first.utf8)
        work.async {
            var bytes=value
            let ok=HostPassword.save(&bytes)
            DispatchQueue.main.async {
                self.busy=false
                self.saved=HostPassword.configured()
                self.info=ok ? "" : "원격 비밀번호를 저장하지 못했습니다."
            }
        }
    }
    func forget() {
        guard phase=="ready",!busy,!pending else{return}
        if HostPassword.forget() { saved=false; info="" }
        else {info="비밀번호를 삭제하지 못했습니다."}
    }
    func begin(_ raw:String?) {
        guard phase=="ready",!pending,!busy else{return}
        if let raw, raw.count<8 || raw.utf8.count>1024 {
            info="비밀번호는 8자 이상이어야 합니다."
            return
        }
        info=""
        pending=true
        busy=true
        let entry=raw.map { Data($0.utf8) }
        work.async {
            let credential:Data?
            if var bytes=entry {credential=HostPassword.makeRecord(&bytes)}
            else {credential=HostPassword.load()}
            DispatchQueue.main.async {
                self.busy=false
                guard self.active,self.pending,self.phase=="ready" else{return}
                guard let credential else {
                    self.pending=false
                    self.info="원격 비밀번호를 불러오지 못했습니다. 이 기기에서 다시 설정하세요."
                    return
                }
                self.secret=credential
                self.requestCapture()
            }
        }
    }
    private func requestCapture() {
        phase="confirm"
        #if canImport(ScreenCaptureKit)
        if #available(iOS 27.0,*) {
            let capture=SystemShare()
            picker=capture
            capture.ready={ [weak self] in self?.publish() }
            capture.stopped={ [weak self] in self?.stop() }
            capture.choose()
            return
        }
        #endif
        do {
            let recorder=RPScreenRecorder.shared()
            recorder.isMicrophoneEnabled=false
            recorder.startCapture(handler:{[legacy] buffer,kind,err in
                if err==nil && kind == .video {legacy.consume(buffer)}
            },completionHandler:{[weak self] error in
                DispatchQueue.main.async {
                    if error==nil {self?.publish()} else {self?.stop()}
                }
            })
        }
    }
    private func publish(){
        guard active,pending else{return}
        let view=UIApplication.shared.connectedScenes.compactMap{$0 as? UIWindowScene}.first
        let bounds=view?.screen.nativeBounds.size ?? CGSize(width:1280,height:720)
        let w=Int32(bounds.width),h=Int32(bounds.height)
        var data=secret
        secret.removeAll()
        work.async {
            AlphaPairVPN(Discovery.vpnAddress())
            let ok=data.withUnsafeMutableBytes {AlphaShareRecord($0.baseAddress,Int32($0.count),w,h,0)}
            data.resetBytes(in:0..<data.count)
            DispatchQueue.main.async {
                self.pending=false
                if ok==0 {self.stop(); self.info="공유를 시작할 수 없습니다. Tailscale 설정과 네트워크를 확인하세요."}
                else {self.update()}
            }
        }
    }
    func stop(){
        guard active else{return}
        active=false
        timer?.invalidate();timer=nil
        secret.resetBytes(in:0..<secret.count);secret.removeAll()
        #if canImport(ScreenCaptureKit)
        if #available(iOS 27.0,*) {(picker as? SystemShare)?.end(); picker=nil}
        #endif
        if RPScreenRecorder.shared().isRecording {
            RPScreenRecorder.shared().stopCapture(handler:nil)
            legacy.stop()
        }
        pending=false
        phase="off";address=""
        work.async{AlphaStop()}
    }
}

struct ShareScreen:View {
    @Environment(\.dismiss) var dismiss
    @StateObject private var host=Sharing()
    @State private var password=""
    @State private var confirmation=""
    @State private var temporary=false
    @State private var editing=false
    @State private var deleting=false
    private func clearFields() {
        password=""
        confirmation=""
    }
    @ViewBuilder private var credentials:some View {
        if host.busy {ProgressView("비밀번호 확인 중")}
        else {
            if !temporary && host.saved && !editing {
                Text("원격 비밀번호 설정됨 · 접속하는 기기에서만 입력하세요.").font(.footnote)
                Button("원격 비밀번호 변경"){clearFields();editing=true}
                Button("원격 비밀번호 삭제",role:.destructive){deleting=true}
                    .confirmationDialog("이 기기의 원격 비밀번호를 삭제할까요?",isPresented:$deleting) {
                        Button("삭제",role:.destructive) {host.forget();clearFields()}
                    }
            } else {
                SecureField(temporary ? "이번 공유 비밀번호 (8자 이상)" : "새 원격 비밀번호 (8자 이상)",text:$password)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                if !temporary {
                    SecureField("한 번 더 입력",text:$confirmation)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    Button("원격 비밀번호 저장"){
                        host.configure(password,confirmation)
                        if host.busy {clearFields();editing=false}
                    }
                    if editing {Button("변경 취소"){clearFields();editing=false}}
                }
            }
            Toggle("이번에만 임시 비밀번호 사용",isOn:$temporary)
                .onChange(of:temporary){_,_ in clearFields();editing=false}
            if temporary || (host.saved && !editing) {
                Button("화면 공유 승인 요청"){host.begin(temporary ? password : nil);clearFields();temporary=false}
            }
        }
    }
    private var setupMessage:String {
        switch host.phase {
        case "cert-limit": return "인증서 발급 횟수 제한에 도달했습니다. 반복해서 요청하지 말고 잠시 후 다시 준비하세요."
        case "cert-clock": return "인증서 날짜가 맞지 않습니다. 기기의 날짜와 시간을 확인하세요."
        case "cert-storage": return "앱 전용 인증서 폴더에 접근할 수 없습니다. 기기 여유 공간을 확인하세요."
        case "cert-network","cert-timeout": return "인증서 서버에 연결하지 못했습니다. 인터넷과 DNS 설정을 확인해 주세요."
        case "cert-name","cert-challenge": return "공유 기기 이름과 인증서 주소를 확인하지 못했습니다. Tailscale 설정을 확인하세요."
        case "cert-trust","cert-format": return "인증서를 검증할 수 없어 화면 공유를 시작하지 않았습니다."
        case "cert-account","cert-order","cert-provider","cert-denied","cert-unavailable": return "Tailscale 인증서 발급에 실패했습니다. 현재 화면 공유는 꺼져 있습니다."
        default: return "Tailscale 로그인과 HTTPS 인증서 설정을 확인하세요."
        }
    }
    var body:some View {
        NavigationStack {
            Form {
                Section("이 기기 화면 공유") {
                    Text("다른 기기 → \(Computer.localName)").font(.headline)
                    Text("다른 기기에서 iPhone 또는 iPad 화면을 볼 수 있습니다. 터치 제어는 지원하지 않습니다.")
                    if #available(iOS 27.0,*) {
                        Text("시스템 화면 공유 선택기에서 공유 범위를 직접 선택하세요.").font(.footnote)
                    } else {
                        Text("이 OS 버전에서는 앱 내부 화면만 공유합니다.").font(.footnote)
                    }
                    switch host.phase {
                    case "off":
                        Text("준비 단계에서 HTTPS 인증서를 확인합니다. 새로 발급하면 기기의 DNS 이름이 공개 인증서 기록에 남을 수 있습니다.").font(.footnote)
                        Button("공유용 Tailscale 기기 등록 준비"){host.prepare()}
                    case "starting":ProgressView("Tailscale 연결 준비 중")
                    case "login":Button("Tailscale 로그인"){host.signIn()}
                    case "certifying":ProgressView("HTTPS 인증서 확인 중")
                    case "ready":
                        Text("HTTPS 인증서 확인 완료").font(.footnote)
                        credentials
                    case "confirm":ProgressView("공유 승인 대기 중")
                    case "sharing","connected":
                        Text(host.phase=="connected" ? "화면을 보고 있는 기기가 있습니다." : "연결 대기 중")
                        Text(host.address).textSelection(.enabled)
                    default:Text(setupMessage)
                    }
                    if !host.info.isEmpty {Text(host.info).foregroundStyle(.orange)}
                }
                if host.phase != "off" {
                    Button("공유 중지",role:.destructive){clearFields();temporary=false;editing=false;host.stop()}
                }
            }.navigationTitle("Alpha Remote").navigationBarTitleDisplayMode(.inline)
            .toolbar{ToolbarItem(placement:.cancellationAction){Button("닫기"){clearFields();temporary=false;editing=false;host.stop();dismiss()}}}
            .onDisappear{clearFields();temporary=false;editing=false;host.stop()}
        }
    }
}

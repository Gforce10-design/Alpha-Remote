import Foundation
import Network
import UIKit

struct Computer: Identifiable, Hashable, DirectoryItem {
    var registrationHost:String { origin?.host ?? name }
    var directoryPlatform:String { platform }
    var priority:Int { rank }
    let origin: URL?
    let name: String
    let platform: String
    let seen: Date
    var deviceType: String = ""
    var viewOnly = false
    var issue: PeerIssue?
    var nodeID: String?
    var vpnNodeID: String?
    var id: String { nodeID ?? origin?.absoluteString ?? name }
    var available: Bool { origin != nil && issue == nil }
    var rank: Int { available ? (readOnly ? 1 : 0) : (issue?.remoteOffline == true ? 3 : 2) }
    var readOnly: Bool { platform == "ios" || viewOnly }
    var kind: String {
        switch platform {
        case "macos": return "Mac"
        case "windows": return "Windows PC"
        case "linux": return "Linux PC"
        case "android": return deviceType=="tablet" ? "Android 태블릿" : deviceType=="phone" ? "Android 폰" : "Android 기기"
        case "ios": return deviceType=="tablet" ? "iPad" : deviceType=="phone" ? "iPhone" : "iPhone·iPad"
        default: return "기기"
        }
    }
    var symbol: String {
        switch deviceType {
        case "tablet": return "ipad.landscape"
        case "phone", "mobile": return "iphone"
        case "laptop": return "laptopcomputer"
        default: return "desktopcomputer"
        }
    }
    static func label(_ s:String)->String {
        let raw = s.replacingOccurrences(of: #"[\p{Cc}\p{Cf}\s]+"#,with:" ",options:.regularExpression)
        return String(raw.trimmingCharacters(in:.whitespacesAndNewlines).prefix(48))
    }
    @MainActor static var sourceKind:String {
        UIDevice.current.userInterfaceIdiom == .pad ? "이 iPad" : "이 iPhone"
    }
    @MainActor static var localName:String {
        let chosen = label(UserDefaults.standard.string(forKey:"alpha.localName") ?? "")
        if !chosen.isEmpty { return chosen }
        return UIDevice.current.userInterfaceIdiom == .pad ? "iPad" : "iPhone"
    }
    static func address(_ source: String) -> URL? {
        let input = source.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard let components = URLComponents(string: input.hasPrefix("https://") ? input : "https://" + input),
              let host = components.host, components.scheme == "https", components.user == nil, components.password == nil,
              components.query == nil, components.fragment == nil, ["","/"].contains(components.path),
              host.range(of: #"^[a-z0-9][a-z0-9-]{0,62}\.[a-z0-9][a-z0-9-]{0,62}\.ts\.net$"#, options:.regularExpression) != nil,
              (1...65535).contains(components.port ?? 7443) else {return nil}
        return URL(string:"https://\(host):\(components.port ?? 7443)/")
    }
}

private class PrivateResponses: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

final class Discovery: ObservableObject {
    @Published var computers: [Computer] = []
    @Published private(set) var source = "connecting"
    @Published private(set) var registeredAs = ""
    private var generation = UUID()
    private var reading = false
    @Published private(set) var signingIn = false
    private var rows: [String: Entry] = [:]
    private var inFlight: [String: UUID] = [:]
    private var lastRead: Date = .distantPast
    private let addressChecks:OperationQueue = {
        let checks=OperationQueue()
        checks.maxConcurrentOperationCount=5
        checks.qualityOfService = .utility
        return checks
    }()
    private let directoryQueue = DispatchQueue(label:"kr.local.alpharemote.directory")
    private let queue = DispatchQueue(label:"kr.local.alpharemote.discovery")
    private var listener: NWListener?
    private var timer: Timer?
    private var recent: [String:Date] = [:]
    private let http: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 4
        config.timeoutIntervalForResource = 5
        config.httpShouldSetCookies = false
        return URLSession(configuration:config, delegate:PrivateResponses(), delegateQueue:nil)
    }()
    private struct Host: Decodable {
        let service, platform, name: String
        let ready: Bool
        let deviceType: String?
        let viewOnly: Bool?
        let reason: String?
        let vpnNodeID:String?
    }
    private struct Snapshot: Decodable {
        let state,local: String
        let devices: [Entry]?
    }
    private struct Entry: Decodable, Equatable {
        let id,name,dns,ip,platform,reason:String
        var url:URL? { Computer.address(dns) }
        func unresolved(_ issue:PeerIssue)->Computer {
            Computer(origin:url,name:Computer.label(name),platform:platform,seen:Date(),issue:issue,nodeID:id)
        }
    }

    nonisolated static func vpnAddress()->String {
        var first: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&first)==0,let first else {return ""}
        defer { freeifaddrs(first) }
        var current:UnsafeMutablePointer<ifaddrs>?=first
        while let it=current {
            defer { current=it.pointee.ifa_next }
            guard let addr=it.pointee.ifa_addr,addr.pointee.sa_family==AF_INET,
                  String(cString:it.pointee.ifa_name).hasPrefix("utun") else {continue}
            var raw=UnsafeRawPointer(addr).assumingMemoryBound(to:sockaddr_in.self).pointee.sin_addr
            let bytes=Data(bytes:&raw,count:4)
            if bytes[0]==100 && bytes[1]&0xc0==64 {
                return bytes.map { String($0) }.joined(separator:".")
            }
        }
        return ""
    }

    // Registration and directory lookups never prepare a certificate or request recording.
    private static func snapshot(_ interactive:Bool)->(Snapshot,String) {
        let ip=vpnAddress()
        let fallback=Snapshot(state:ip.isEmpty ? "vpn":"error",local:"",devices:nil)
        guard !ip.isEmpty else {return(fallback,"")}
        var directory=FileManager.default.urls(for:.applicationSupportDirectory,in:.userDomainMask)[0]
            .appendingPathComponent("AlphaNode", isDirectory:true)
        if interactive {
            try? FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true,
                attributes:[.protectionKey:FileProtectionType.complete])
            var values=URLResourceValues();values.isExcludedFromBackup=true
            try? directory.setResourceValues(values)
        }
        guard let raw=AlphaDirectory(directory.path,"ios",ip,interactive ? 1:0) else{return(fallback,"")}
        defer{free(raw)}
        guard let snapshot=try? JSONDecoder().decode(Snapshot.self,from:Data(bytes:raw,count:strlen(raw))) else {return (fallback,"")}
        if interactive,["login","connecting"].contains(snapshot.state),let link=AlphaDirectoryLogin(){
            defer{free(link)}
            return(snapshot,String(cString:link))
        }
        return(snapshot,"")
    }

    func readDirectory(interactive:Bool=false) {
        guard !signingIn && (interactive || !reading) else {return}
        reading=true
        signingIn=interactive
        lastRead=Date()
        let id=generation
        directoryQueue.async { [weak self] in
            let (snapshot,link)=Self.snapshot(interactive)
            DispatchQueue.main.async {
                guard let self, self.generation==id else{return}
                self.reading=false
                self.signingIn=false
                self.merge(snapshot)
                if interactive,!link.isEmpty,let url=URL(string:link),url.scheme=="https",
                   url.host=="login.tailscale.com",url.user==nil,url.password==nil {
                    UIApplication.shared.open(url)
                }
            }
        }
    }

    private func merge(_ snapshot:Snapshot) {
        let previouslyLinked=source=="linked"
        source=snapshot.state
        registeredAs=Computer.label(snapshot.local)
        guard source=="linked" else {
            rows.removeAll()
            inFlight.removeAll()
            if previouslyLinked || source=="account" || source=="vpn" { computers.removeAll() }
            return
        }
        let entries=snapshot.devices ?? []
        let previous=Dictionary(computers.map{($0.id,$0)},uniquingKeysWith:{old,_ in old})
        let fresh=Dictionary(entries.map{($0.id,$0)},uniquingKeysWith:{old,_ in old})
        inFlight=inFlight.filter{ fresh[$0.key] != nil && fresh[$0.key]==rows[$0.key] }
        computers=fresh.values.map { e in
            if !e.reason.isEmpty { return e.unresolved(PeerIssue(rawValue:e.reason) ?? .unknown) }
            if e.url==nil || IPv4Address(e.ip)==nil {return e.unresolved(.missingAddress)}
            if e==rows[e.id],let item=previous[e.id] {return item}
            return e.unresolved(.checking)
        }
        rows=fresh
        sortRows()
        for e in rows.values where e.reason.isEmpty && inFlight[e.id]==nil {
            guard let url=e.url,let ip=IPv4Address(e.ip) else{continue}
            let ticket=UUID()
            inFlight[e.id]=ticket
            addressChecks.addOperation { [weak self] in
                self?.verify(url,ip:ip) { [weak self] target,problem in
                    guard let self,self.inFlight[e.id]==ticket,self.rows[e.id]==e else{return}
                    self.inFlight.removeValue(forKey:e.id)
                    guard let index=self.computers.firstIndex(where:{$0.id==e.id}) else{return}
                    var item=target ?? e.unresolved(problem ?? .unreachable)
                    item.nodeID=e.id
                    if item.platform != e.platform {item.vpnNodeID=nil}
                    self.computers[index]=item
                    self.sortRows()
                }
            }
        }
    }
    private func sortRows(){
        computers.sort { ($0.rank,$0.name,$0.id)<($1.rank,$1.name,$1.id) }
    }
    private func verify(_ address:URL, ip:IPv4Address, completion:@escaping (Computer?,PeerIssue?)->Void) {
        guard let host=address.host,resolves(host,to:ip) else{
            DispatchQueue.main.async { completion(nil,.lookup) }
            return
        }
        http.dataTask(with:address.appendingPathComponent("api/device")) { data,response,error in
            let status=(response as? HTTPURLResponse)?.statusCode
            guard error==nil, let data, data.count<=32768, status==200,
                  let device=try? JSONDecoder().decode(Host.self,from:data),device.service=="alpharemote",
                  ["macos","windows","linux","ios","android"].contains(device.platform) else{
                DispatchQueue.main.async {completion(nil,.response(status:status,error:error))}
                return
            }
            let label=Computer.label(device.name)
            let item=Computer(origin:address,name:label.isEmpty ? host : label,
                platform:device.platform,seen:Date(),deviceType:device.deviceType ?? "",
                viewOnly:device.viewOnly ?? (device.platform=="android"),
                issue:device.ready ? nil : .reason(device.reason),vpnNodeID:device.vpnNodeID)
            DispatchQueue.main.async {completion(item,nil)}
        }.resume()
    }

    func start() {
        stop()
        #if DEBUG && targetEnvironment(simulator)
        if ProcessInfo.processInfo.arguments.contains("--directory-preview") {
            source="linked"; registeredAs="living-room"
            func demo(_ id:String,_ name:String,_ platform:String,_ type:String,_ issue:PeerIssue?=nil)->Computer {
                Computer(origin: Computer.address("\(id).demo.ts.net"),name:name,platform:platform,seen:Date(),
                         deviceType:type,issue:issue,nodeID:id)
            }
            computers=[demo("studio","Mac Studio","macos","desktop"),demo("galaxy","Galaxy Tab S10+","android","tablet"),
                       demo("mobile","iPhone","ios","phone"),demo("office","작업실 PC","windows","desktop",.unreachable),
                       demo("notebook","Linux 노트북","linux","laptop",.offline),demo("mini","Mac mini","macos","desktop",.screen),
                       demo("droidpod","DroidPod","android","",.offline),
                       demo("nvsync-office","NVIDIA Sync","macos","",.offline),
                       demo("phone","Galaxy S25 Ultra","android","phone",.unreachable)]
            var share=demo("alpha-android-1","Galaxy S25 Ultra","android","phone")
            share.vpnNodeID="phone"
            computers.append(share)
            return
        }
        #endif
        readDirectory()
        timer=Timer.scheduledTimer(withTimeInterval:2,repeats:true) { [weak self] _ in
            guard let self else{return}
            if Date().timeIntervalSince(self.lastRead)>=8 {self.readDirectory()}
            if self.source != "linked" {self.computers.removeAll {Date().timeIntervalSince($0.seen)>23}}
        }
        guard let service = try? NWListener(using:.udp,on:52483) else { return }
        listener = service
        service.newConnectionHandler = { [weak self,weak service] connection in
            guard let self, let service, case let .hostPort(.ipv4(ip),_) = connection.endpoint,
                  ip.rawValue.first == 100, ip.rawValue[1] & 0xc0 == 64 else {connection.cancel();return}
            connection.start(queue:self.queue)
            connection.receiveMessage { [weak self,weak service] data,_,_,_ in
                defer { connection.cancel() }
                guard let self, let service, let data, data.count <= 160, let line = String(data:data,encoding:.ascii),
                      line.hasPrefix("AlphaRemote/1 "), let address=Computer.address(String(line.dropFirst(14))),
                      [443,7443].contains(address.port ?? 0),let name=address.host else{return}
                let now=Date()
                self.recent=self.recent.filter {now.timeIntervalSince($0.value)<20}
                if self.recent.count>=64 || now.timeIntervalSince(self.recent[name] ?? .distantPast)<4{return}
                self.recent[name]=now
                self.verify(address,ip:ip) { [weak self,weak service] item,_ in
                    guard let self, let service, self.listener === service, self.source != "linked",
                          self.source != "account",let item, item.available else{return}
                    self.computers.removeAll {$0.origin==address}
                    self.computers.append(item)
                    self.sortRows()
                }
            }
        }
        service.start(queue:queue)
    }
    func stop() {
        generation=UUID()
        source="connecting";reading=false;signingIn=false;registeredAs=""
        addressChecks.cancelAllOperations()
        inFlight.removeAll();rows.removeAll()
        listener?.cancel(); listener=nil; timer?.invalidate();timer=nil
        computers.removeAll()
        queue.async { [weak self] in self?.recent.removeAll() }
    }
    private func resolves(_ host:String,to ip:IPv4Address)->Bool {
        var hints=addrinfo()
        hints.ai_family=AF_INET
        var first: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(host,nil,&hints,&first)==0,let first else{return false}
        defer{freeaddrinfo(first)}
        var cursor: UnsafeMutablePointer<addrinfo>? = first
        while let current=cursor {
            if let addr=current.pointee.ai_addr, current.pointee.ai_family==AF_INET {
                var raw=UnsafeRawPointer(addr).assumingMemoryBound(to:sockaddr_in.self).pointee.sin_addr
                if Data(bytes:&raw,count:4)==ip.rawValue{return true}
            }
            cursor=current.pointee.ai_next
        }
        return false
    }
}

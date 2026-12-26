import Foundation
import Network

struct Computer: Identifiable, Hashable {
    let origin: URL
    let name: String
    let platform: String
    let seen: Date
    var id: String { origin.absoluteString }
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
    private let queue = DispatchQueue(label:"kr.local.alpharemote.discovery")
    private var listener: NWListener?
    private var timer: Timer?
    private var recent: [String:Date] = [:]
    private lazy var http: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 4
        config.httpShouldSetCookies = false
        return URLSession(configuration:config, delegate:PrivateResponses(), delegateQueue:nil)
    }()
    private struct Host: Decodable { let service, platform, name:String; let ready: Bool }

    func start() {
        stop()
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
                guard self.resolves(name,to:ip) else{return}
                self.http.dataTask(with:address.appendingPathComponent("api/device")) { [weak self,weak service] data,response,_ in
                    guard let data, data.count<=32768, (response as? HTTPURLResponse)?.statusCode==200,
                          let host=try? JSONDecoder().decode(Host.self,from:data),host.service=="alpharemote",
                          host.ready,["macos","windows","linux","ios","android"].contains(host.platform) else{return}
                    DispatchQueue.main.async {
                        guard let self, let service, self.listener === service else{return}
                        self.computers.removeAll {$0.origin==address}
                        self.computers.append(Computer(origin:address,name:String(host.name.prefix(80)),platform:host.platform,seen:Date()))
                        self.computers.sort {$0.name<$1.name}
                    }
                }.resume()
            }
        }
        service.start(queue:queue)
        timer=Timer.scheduledTimer(withTimeInterval:4,repeats:true) { [weak self] _ in
            self?.computers.removeAll {Date().timeIntervalSince($0.seen)>23}
        }
    }
    func stop() {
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

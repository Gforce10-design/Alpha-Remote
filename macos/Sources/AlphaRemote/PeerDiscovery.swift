import Foundation

struct DesktopPeer: Sendable, Equatable, DirectoryItem {
    let registrationHost: String
    let vpnNodeID: String?
    var directoryPlatform: String { platform ?? "" }
    let id: String
    let name: String
    let available: Bool
    let issue: PeerIssue?
    let latencyMs: Int?
    let networkPath: String?
    let viewing: Bool
    let deviceType: String?
    let platform: String?
    let viewOnly: Bool
    let url: URL?
    let lan: [LANInterface]
    let lastSeen: Date?

    var symbol: String {
        switch deviceType {
        case "phone", "mobile": return "iphone"
        case "tablet": return "ipad.landscape"
        case "desktop": return "desktopcomputer"
        case "laptop": return "laptopcomputer"
        default: return platform=="android" || platform=="ios" ? "iphone" : "desktopcomputer"
        }
    }

    func direction(incoming: Bool, korean: Bool) -> String {
        let source = korean ? "이 Mac" : "This Mac"
        let target: String
        switch platform {
        case "ios": target = deviceType == "tablet" ? "iPad" : deviceType == "phone" ? "iPhone" : "iOS"
        case "android": target = deviceType == "tablet" ? (korean ? "태블릿" : "Tablet") :
            deviceType == "phone" ? (korean ? "폰" : "Phone") : "Android"
        case "macos": target = "Mac"
        case "windows": target = "Windows"
        case "linux": target = "Linux"
        default: target = korean ? "다른 기기" : "Device"
        }
        if incoming { return "\(target) → \(source)" }
        return "\(source) → \(target)" + (viewOnly ? (korean ? " · 보기 전용" : " · View only") : "")
    }

    var priority: Int { available ? (viewOnly ? 1 : 0) : (issue?.remoteOffline == true ? 3 : 2) }
    var primaryLAN: LANInterface? { lan.first }
    var canWake: Bool { issue == .offline && !lan.isEmpty }

    init(
        id: String,
        name: String,
        available: Bool,
        latencyMs: Int? = nil,
        networkPath: String? = nil,
        viewing: Bool = false,
        deviceType: String? = nil,
        platform: String? = nil,
        viewOnly: Bool = false,
        url: URL? = nil,
        lan: [LANInterface] = [],
        lastSeen: Date? = nil,
        issue: PeerIssue? = nil,
        registrationHost: String? = nil,
        vpnNodeID: String? = nil
    ) {
        self.registrationHost = registrationHost ?? url?.host ?? name
        self.vpnNodeID = vpnNodeID
        self.id = id
        self.name = name
        self.available = available
        self.issue = available ? nil : issue ?? .offline
        self.latencyMs = latencyMs
        self.networkPath = networkPath
        self.viewing = viewing
        self.deviceType = deviceType
        self.platform = platform?.lowercased()
        self.viewOnly = viewOnly || platform?.lowercased() == "ios"
        self.url = available ? url : nil
        self.lan = lan
        self.lastSeen = lastSeen
    }
}

struct ReverseControlActive: Error {}

enum PeerDiscovery {
    static func probeViewing(url: URL, completion: @escaping @Sendable (Bool?) -> Void) {
        let request = URLRequest(url: url.appendingPathComponent("api/device"),
                                 cachePolicy: .reloadIgnoringLocalCacheData,
                                 timeoutInterval: 1.5)
        PeerHTTP.shared.send(request, deadline: 3) { data, response, _ in
            guard let data,
                  (response as? HTTPURLResponse)?.statusCode == 200,
                  let dict = try? JSONObject.decode(data),
                  dict["service"] as? String == "alpharemote" else {
                completion(nil)
                return
            }
            completion(JSONObject.bool(dict, "viewing") ?? false)
        }
    }

    static func checkControlDirection(
        _ viewer: TSAccess.Node,
        switchDirection: Bool,
        completion: @escaping @Sendable (Error?) -> Void
    ) {
        guard ["macOS", "windows", "linux"].contains(viewer.OS), let url = viewer.url else {
            completion(nil)
            return
        }
        var request = URLRequest(url: url.appendingPathComponent("api/control-state"),
                                 cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 3)
        if switchDirection {
            request.httpMethod = "POST"
            request.setValue(url.absoluteString, forHTTPHeaderField: "Origin")
        }
        PeerHTTP.shared.send(request, deadline: 5) { data, response, _ in
            guard let data,
                  (response as? HTTPURLResponse)?.statusCode == 200,
                  let dict = try? JSONObject.decode(data),
                  let viewing = JSONObject.bool(dict, "viewing") else {
                completion(nil)
                return
            }
            completion((viewing && !switchDirection) ? ReverseControlActive() : nil)
        }
    }

    private static func sortedPeers(_ peers: [DesktopPeer]) -> [DesktopPeer] {
        peers.insertionSorted {
            if $0.priority != $1.priority { return $0.priority < $1.priority }
            let order = $0.name.localizedStandardCompare($1.name)
            return order == .orderedSame ? $0.id < $1.id : order == .orderedAscending
        }
    }

    static func cleanName(_ value: String) -> String {
        String(value.replacingOccurrences(of: #"[\p{Cc}\p{Cf}\s]+"#, with:" ", options:.regularExpression)
            .trimmingCharacters(in:.whitespacesAndNewlines).prefix(96))
    }

    static func unavailable(node: TSAccess.Node, issue: PeerIssue, cached: CachedPeerWOL?,
                            recent: [String:String]) -> DesktopPeer {
        let known = cleanName(recent[node.ID] ?? cached?.name ?? "")
        return DesktopPeer(id:node.ID, name:known.isEmpty ? cleanName(node.deviceName) : known,
            available:false, deviceType:cached?.deviceType, platform:node.OS,
            lan:issue == .offline ? cached?.lan ?? [] : [], lastSeen:parseRFC3339(node.LastSeen), issue:issue, registrationHost:node.DNSName)
    }

    static func interpret(node: TSAccess.Node, cached: CachedPeerWOL?, recent: [String:String],
                          data: Data?, response: URLResponse?, error: Error?, latency: Int) -> DesktopPeer {
        func unavailable(_ reason: PeerIssue) -> DesktopPeer {
            Self.unavailable(node:node, issue:reason, cached:cached, recent:recent)
        }
        if let issue = node.inventoryIssue { return unavailable(issue) }
        let status = (response as? HTTPURLResponse)?.statusCode
        guard let url = node.url, error == nil, status == 200, let data,
              let dict = try? JSONObject.decode(data),
              dict["service"] as? String == "alpharemote" else {
            return unavailable(error is PeerHTTP.DeadlineExceeded ? .timedOut : .response(status:status,error:error))
        }
        let platform = (dict["platform"] as? String ?? node.OS).lowercased()
        guard ["macos","windows","linux","ios","android"].contains(platform) else {
            return unavailable(.unsupported)
        }
        let name = cleanName(dict["name"] as? String ?? "")
        let deviceType = dict["deviceType"] as? String
        let ready = JSONObject.bool(dict, "ready") == true
        let lan = ((dict["lan"] as? [[String: Any]]) ?? []).compactMap(LANInterface.init(dictionary:))
        return DesktopPeer(id: node.ID, name: name.isEmpty ? cleanName(node.deviceName) : name, available: ready,
                           latencyMs: ready ? latency : nil, networkPath: node.activeNetworkPath,
                           viewing: ready && JSONObject.bool(dict, "viewing") == true,
                           deviceType: deviceType, platform: platform,
                           viewOnly: JSONObject.bool(dict, "viewOnly") ?? (platform == "android" || platform == "ios"),
                           url: url, lan: ready ? (lan.isEmpty ? cached?.lan ?? [] : lan) : [],
                           issue: ready ? nil : .reason(dict["reason"] as? String), registrationHost:node.DNSName,
                           vpnNodeID: platform==node.OS.lowercased() ? dict["vpnNodeID"] as? String : nil)
    }

    static func parseRFC3339(_ raw: String?) -> Date? {
        guard let raw, !raw.isEmpty else { return nil }
        let b = Array(raw.utf8)
        guard b.count >= 20, b[4] == 45, b[7] == 45, (b[10] == 84 || b[10] == 116 || b[10] == 32),
              b[13] == 58, b[16] == 58 else { return nil }
        func num(_ i: Int, _ len: Int) -> Int? {
            guard i + len <= b.count else { return nil }
            var v = 0
            for k in i..<(i + len) {
                let d = Int(b[k]) - 48
                guard d >= 0 && d <= 9 else { return nil }
                v = v * 10 + d
            }
            return v
        }
        guard let year = num(0, 4), year >= 2000,
              let mon = num(5, 2), (1...12).contains(mon),
              let day = num(8, 2), (1...31).contains(day),
              let hour = num(11, 2), (0...23).contains(hour),
              let min = num(14, 2), (0...59).contains(min),
              let sec = num(17, 2), (0...60).contains(sec) else { return nil }
        var idx = 19
        if idx < b.count && b[idx] == 46 {
            idx += 1
            while idx < b.count && b[idx] >= 48 && b[idx] <= 57 { idx += 1 }
        }
        var tzOffset = 0
        guard idx < b.count else { return nil }
        if b[idx] == 90 || b[idx] == 122 {
            idx += 1
        } else if b[idx] == 43 || b[idx] == 45 {
            let sign = b[idx] == 43 ? 1 : -1
            guard idx + 6 <= b.count, b[idx + 3] == 58,
                  let tzh = num(idx + 1, 2), let tzm = num(idx + 4, 2) else { return nil }
            tzOffset = sign * (tzh * 3600 + tzm * 60)
            idx += 6
        } else {
            return nil
        }
        guard idx == b.count else { return nil }
        var t = tm()
        t.tm_year = Int32(year - 1900)
        t.tm_mon = Int32(mon - 1)
        t.tm_mday = Int32(day)
        t.tm_hour = Int32(hour)
        t.tm_min = Int32(min)
        t.tm_sec = Int32(sec)
        let epoch = timegm(&t)
        guard epoch > 0 else { return nil }
        return Date(timeIntervalSince1970: TimeInterval(epoch - tzOffset))
    }

    @inline(never)
    static func finalizeDiscoveredPeers(
        probed: [DesktopPeer], latestNodes: [TSAccess.Node], wolCacheURL: URL
    ) -> [DesktopPeer] {
        // Results are asynchronous. A removed peer or a previous account must
        // never be kept alive by a late HTTP reply.
        let previous = Dictionary(probed.map { ($0.id,$0) }, uniquingKeysWith:{ _,last in last })
        var seen = Set<String>()
        let finalPeers = sortedPeers(latestNodes.compactMap { node -> DesktopPeer? in
            guard node.sameOwner, seen.insert(node.ID).inserted else {return nil}
            guard let peer = previous[node.ID] else {
                return unavailable(node:node,issue:node.inventoryIssue ?? .checking,cached:nil,recent:[:])
            }
            if let issue=node.inventoryIssue {
                if peer.issue == issue {return peer}
                return DesktopPeer(id:node.ID,name:peer.name,available:false,
                    deviceType:peer.deviceType,platform:node.OS,lan:issue == .offline ? peer.lan : [],
                    lastSeen:parseRFC3339(node.LastSeen),issue:issue, registrationHost:node.DNSName)
            }
            if peer.issue?.remoteOffline==true || (peer.available && peer.url != node.url) {
                return unavailable(node:node,issue:.checking,cached:nil,recent:[:])
            }
            guard peer.available else{return peer}
            return DesktopPeer(id:peer.id,name:peer.name,available:true,latencyMs:peer.latencyMs,
                networkPath:node.activeNetworkPath ?? peer.networkPath, viewing:peer.viewing,
                deviceType:peer.deviceType,platform:peer.platform,viewOnly:peer.viewOnly,url:peer.url,lan:peer.lan,
                registrationHost:node.DNSName,vpnNodeID:peer.vpnNodeID)
        })
        WakeOnLAN.cacheOnlinePeers(finalPeers, to: wolCacheURL)
        return finalPeers
    }

    static func discoverSync(
        recent: [String: String],
        nodes prefetchedNodes: [TSAccess.Node]? = nil,
        wolCacheURL: URL = SettingsStore.defaultURL
    ) throws -> [DesktopPeer] {
        final class Box: @unchecked Sendable {
            var result: Result<[DesktopPeer], Error>?
        }
        let box = Box()
        let sem = DispatchSemaphore(value: 0)
        discover(recent: recent, nodes: prefetchedNodes, wolCacheURL: wolCacheURL) { res in
            box.result = res
            sem.signal()
        }
        sem.wait()
        return try box.result!.get()
    }

    static func discover(
        recent: [String: String],
        nodes prefetchedNodes: [TSAccess.Node]? = nil,
        wolCacheURL: URL = SettingsStore.defaultURL,
        onPartial: (@Sendable ([DesktopPeer]) -> Void)? = nil,
        completion: @escaping @Sendable (Result<[DesktopPeer], Error>) -> Void
    ) {
        DispatchQueue.global(qos: .utility).async {
            let nodes: [TSAccess.Node]
            if let prefetchedNodes {
                nodes = prefetchedNodes
            } else {
                do {
                    nodes = try TSAccess.peersSync()
                } catch {
                    completion(.failure(error))
                    return
                }
            }
            var seen = Set<String>()
            let desktopNodes = nodes.filter { $0.sameOwner && seen.insert($0.ID).inserted }
            let cachedWOL = WakeOnLAN.loadCachedPeers(from: wolCacheURL)
            final class Collector: @unchecked Sendable {
                let lock = NSLock()
                var peers: [DesktopPeer] = []
            }
            let collector = Collector()
            let group = DispatchGroup()

            let record: @Sendable (DesktopPeer) -> Void = { peer in
                let partialSnapshot: [DesktopPeer]? = collector.lock.withLock {
                    collector.peers.append(peer)
                    return (peer.available && onPartial != nil) ? sortedPeers(collector.peers) : nil
                }
                if let partialSnapshot {
                    onPartial?(partialSnapshot)
                }
            }

            for node in desktopNodes {
                let cached = cachedWOL[node.ID]
                if node.inventoryIssue == nil, let url = node.url {
                    group.enter()
                    let request = URLRequest(url: url.appendingPathComponent("api/device"),
                                             cachePolicy: .reloadIgnoringLocalCacheData,
                                             timeoutInterval: 2)
                    let started = CFAbsoluteTimeGetCurrent()
                    PeerHTTP.shared.send(request, deadline: 4) { data, response, error in
                        let ms = max(1, Int(((CFAbsoluteTimeGetCurrent() - started) * 1000).rounded()))
                        let peer = interpret(node:node,cached:cached,recent:recent,data:data,
                                             response:response,error:error,latency:ms)
                        if peer.available, ms > 100, onPartial == nil {
                            let warmStart = CFAbsoluteTimeGetCurrent()
                            PeerHTTP.shared.send(request, deadline: 4) { data, response, error in
                                let warmMs = max(1, Int(((CFAbsoluteTimeGetCurrent() - warmStart) * 1000).rounded()))
                                record(interpret(node:node,cached:cached,recent:recent,data:data,
                                                 response:response,error:error,latency:warmMs))
                                group.leave()
                            }
                        } else {
                            record(peer)
                            group.leave()
                        }
                    }
                } else {
                    record(unavailable(node:node,issue:node.inventoryIssue ?? .missingAddress,cached:cached,recent:recent))
                }
            }
            group.notify(queue: DispatchQueue.global(qos: .utility)) {
                let probed = collector.lock.withLock { collector.peers }
                let latestNodes: [TSAccess.Node]
                if probed.contains(where: \.available), let latest = try? TSAccess.peersSync() {
                    latestNodes = latest
                } else {
                    latestNodes = nodes
                }
                completion(.success(finalizeDiscoveredPeers(probed: probed, latestNodes: latestNodes, wolCacheURL: wolCacheURL)))
            }
        }
    }
}

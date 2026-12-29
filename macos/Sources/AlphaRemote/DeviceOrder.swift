import Foundation

/// UI preferences contain only the stable node IDs returned by this account.
/// A saved ID is never used as a source of devices or a reason to allow control.
struct DeviceOrder {
    private let storage: UserDefaults
    private(set) var favorites: Set<String>
    private var recent: [String]
    private var places: [String:String]
    private static let placeKey="alpha.directory.places"
    private static let pinnedKey = "alpha.directory.favorites"
    private static let recentKey = "alpha.directory.recent"
    init(storage: UserDefaults = .standard) {
        self.storage = storage
        places=storage.dictionary(forKey:Self.placeKey) as? [String:String] ?? [:]
        favorites = Set(storage.stringArray(forKey:Self.pinnedKey) ?? [])
        recent = storage.stringArray(forKey:Self.recentKey) ?? []
    }
    func contains(_ id:String)->Bool { favorites.contains(id) }
    mutating func toggle(_ id:String) {
        guard !id.isEmpty else { return }
        if !favorites.insert(id).inserted {favorites.remove(id)}
        storage.set(favorites.sorted(),forKey:Self.pinnedKey)
    }
    mutating func opened(_ id:String) {
        guard !id.isEmpty else {return}
        recent.removeAll {$0==id}
        recent.insert(id,at:0)
        recent=Array(recent.prefix(16))
        storage.set(recent,forKey:Self.recentKey)
    }
    func sorted<T>(_ items:[T],key:(T)->String,rank:(T)->Int)->[T] {
        func priority(_ item:T)->(Int,Int,Int) {
            let id = key(item)
            return (rank(item),favorites.contains(id) ? 0 : 1,recent.firstIndex(of:id) ?? Int.max)
        }
        return items.sorted {priority($0)<priority($1)}
    }
}

enum DevicePlace: String, CaseIterable, Sendable {
    case automatic, main, apps, hidden
    func label(_ ko:Bool)->String {
        switch self {
        case .automatic: return ko ? "자동 분류" : "Automatic"
        case .main: return ko ? "내 기기" : "My devices"
        case .apps: return ko ? "앱 및 서비스" : "Apps and services"
        case .hidden: return ko ? "숨긴 기기" : "Hidden devices"
        }
    }
}

protocol DirectoryItem {
    var id:String {get}
    var available:Bool {get}
    var priority:Int {get}
    var directoryPlatform:String {get}
    var registrationHost:String {get}
    var vpnNodeID:String? {get}
}

struct DeviceGroup<T:DirectoryItem>:Identifiable {
    let id:String
    let route:T
    let place:DevicePlace
    var paired:Bool { route.id != id }
}

extension DeviceOrder {
    func placement(_ id:String)->DevicePlace {
        DevicePlace(rawValue:places[id] ?? "") ?? .automatic
    }
    mutating func move(_ id:String,to place:DevicePlace) {
        guard !id.isEmpty else {return}
        places[id] = place == .automatic ? nil : place.rawValue
        storage.set(places,forKey:Self.placeKey)
    }

    // Names only suggest where an unavailable item belongs. They never identify a target.
    static func service<T:DirectoryItem>(_ item:T)->Bool {
        guard !item.available, let label=item.registrationHost.lowercased().split(separator:".").first else {return false}
        let pattern:String
        switch item.directoryPlatform {
        case "android": pattern = "^(alpha-android|droidpod|minis-android)(-[0-9]+)?$"
        case "ios": pattern = "^(alpha-ios|minis-ios)(-[0-9]+)?$"
        case "macos","linux","windows": pattern = "^nvsync-[a-z0-9][a-z0-9-]*$"
        default: return false
        }
        return String(label).range(of:pattern,options:.regularExpression) != nil
    }

    // Retain the physical node's preferences and the verified endpoint's actual
    // origin. No paired/offline identity can cause a connection by itself.
    func grouped<T:DirectoryItem>(_ items:[T])->[DeviceGroup<T>] {
        let index = Dictionary(grouping:items,by:{$0.id})
        var links=[String:[T]]()
        for item in items {
            guard item.available, let id=item.vpnNodeID, !id.isEmpty, id.count<=128,
                  id != item.id, let peers=index[id], peers.count==1, let parent=peers.first,
                  index[item.id]?.count==1, !parent.available, parent.vpnNodeID?.isEmpty != false,
                  item.directoryPlatform=="android" || item.directoryPlatform=="ios",
                  parent.directoryPlatform==item.directoryPlatform, !Self.service(parent),
                  placement(item.id) == .automatic, placement(id) != .apps else {continue}
            links[id,default:[]].append(item)
        }
        let pairs=links.compactMapValues { $0.count==1 ? $0.first : nil }
        let combined=Set(pairs.values.map(\.id))
        let rows = items.compactMap { item -> DeviceGroup<T>? in
            if combined.contains(item.id) {return nil}
            var place=placement(item.id)
            if place == .automatic { place=Self.service(item) ? .apps : .main }
            return DeviceGroup(id:item.id,route:pairs[item.id] ?? item,place:place)
        }
        return sorted(rows,key:{$0.id},rank:{$0.route.priority})
    }
}

import Foundation

/// UI preferences contain only the stable node IDs returned by this account.
/// A saved ID is never used as a source of devices or a reason to allow control.
struct DeviceOrder {
    private let storage: UserDefaults
    private(set) var favorites: Set<String>
    private var recent: [String]
    private static let pinnedKey = "alpha.directory.favorites"
    private static let recentKey = "alpha.directory.recent"
    init(storage: UserDefaults = .standard) {
        self.storage = storage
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

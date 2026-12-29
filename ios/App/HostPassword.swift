import Foundation
import Security

/// Only the salted host verifier goes in the local Keychain. Login sessions
/// and passwords entered in the viewer are never saved here.
enum HostPassword {
    private static let query:[String:Any] = [
        kSecClass as String:kSecClassGenericPassword,
        kSecAttrService as String:"kr.local.alpharemote.host.v1",
        kSecAttrAccount as String:"local-sharing",
        kSecAttrSynchronizable as String:false
    ]

    static func configured() -> Bool {
        SecItemCopyMatching(query as CFDictionary,nil)==errSecSuccess
    }

    static func makeRecord(_ raw:inout Data) -> Data? {
        defer { raw.resetBytes(in:0..<raw.count) }
        guard (8...1024).contains(raw.count) else{return nil}
        var output=Data(count:128)
        defer {output.resetBytes(in:0..<output.count)}
        let n=raw.withUnsafeMutableBytes { bytes in
            output.withUnsafeMutableBytes { dest in
                AlphaPasswordRecord(bytes.baseAddress,Int32(bytes.count),dest.baseAddress,Int32(dest.count))
            }
        }
        guard (32..<128).contains(Int(n)) else{return nil}
        return output.subdata(in:0..<Int(n))
    }

    static func save(_ value:inout Data) -> Bool {
        guard var record=makeRecord(&value) else{return false}
        defer {record.resetBytes(in:0..<record.count)}
        let fields:[String:Any] = [
            kSecValueData as String:record,
            kSecAttrAccessible as String:kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        ]
        let status=SecItemUpdate(query as CFDictionary,fields as CFDictionary)
        if status == errSecSuccess {return true}
        guard status == errSecItemNotFound else{return false}
        return SecItemAdd(query.merging(fields){_,v in v} as CFDictionary,nil)==errSecSuccess
    }
    static func load() -> Data? {
        var options=query
        options[kSecReturnData as String]=true
        options[kSecMatchLimit as String]=kSecMatchLimitOne
        var data:CFTypeRef?
        guard SecItemCopyMatching(options as CFDictionary,&data)==errSecSuccess,
              let result=data as? Data, (32..<128).contains(result.count) else {return nil}
        return result
    }
    static func forget() -> Bool {
        let result=SecItemDelete(query as CFDictionary)
        return result==errSecSuccess || result==errSecItemNotFound
    }
}

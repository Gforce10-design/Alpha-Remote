import XCTest
import AppKit
@testable import AlphaRemote

final class DeviceInventoryTests: XCTestCase {
    private func node(_ overrides: [String: Any] = [:]) throws -> TSAccess.Node {
        var fields: [String: Any] = [
            "ID":"n1", "HostName":"studio", "DNSName":"studio.example.ts.net.",
            "Online":true,"OS":"macOS","UserID":7
        ]
        fields.merge(overrides) { _, new in new }
        return try XCTUnwrap(TSAccess.Node(dictionary:fields))
    }

    func testOwnershipAndMissingFields() throws {
        let state: [String: Any] = [
            "BackendState":"Running","CertDomains":["me.example.ts.net"],
            "Self":["ID":"self","UserID":7,"TailscaleIPs":["100.64.0.1"],"Online":true,"OS":"macOS","DNSName":"me.example.ts.net."],
            "Peer":[
                "one":["ID":"off","UserID":7,"HostName":"Off","Online":false,"OS":"android"],
                "two":["ID":"unknown","UserID":7,"HostName":"Family"],
                "three":["ID":"self","UserID":7,"Online":true,"OS":"macOS","DNSName":"me.example.ts.net."],
                "other":["ID":"someone","UserID":9,"HostName":"Other","Online":true,"OS":"linux","DNSName":"other.example.ts.net."],
                "shared":["ID":"foreign","UserID":7,"ShareeNode":true,"Online":true,"OS":"ios","DNSName":"shared.example.ts.net."],
                "tag":["ID":"tag","UserID":7,"Tags":["tag:server"],"Online":false,"OS":"linux","DNSName":"tag.example.ts.net."]
            ]
        ]
        let data = try JSONSerialization.data(withJSONObject:state)
        let access = try TSAccess.validateStatus(data:data)
        let mine = access.peers.filter(\.sameOwner)
        XCTAssertEqual(Set(mine.map(\.ID)),["off","unknown"])
        XCTAssertEqual(mine.first { $0.ID=="off" }?.deviceName,"Off")
        XCTAssertEqual(mine.first { $0.ID=="unknown" }?.inventoryIssue,.unknown)
        XCTAssertEqual(mine.first { $0.ID=="off" }?.inventoryIssue,.offline)
    }
    func testOfflineWithoutHistoryAndUnreachableOnlineNeverConnect() throws {
        var cold = try node(["Online":false])
        cold.sameOwner = true
        let p = PeerDiscovery.unavailable(node:cold,issue:.offline,cached:nil,recent:[:])
        XCTAssertFalse(p.available)
        XCTAssertEqual(p.name,"studio")
        XCTAssertEqual(p.platform,"macos")
        XCTAssertNil(p.url)
        XCTAssertFalse(p.canWake)
        for issue: PeerIssue in [.unreachable,.timedOut,.password,.screen,.control,.noDisplay,.expired,.lookup,.certificate,.unsupported] {
            let blocked = PeerDiscovery.unavailable(node:try node(),issue:issue,cached:nil,recent:[:])
            XCTAssertFalse(blocked.available)
            XCTAssertFalse(blocked.canWake)
            XCTAssertNil(blocked.url)
            XCTAssertFalse(issue.text(korean:true).isEmpty)
            XCTAssertFalse(issue.text(korean:false).isEmpty)
        }
    }
    func testDNSExpiryAndReplyClassification() throws {
        XCTAssertEqual(try node(["DNSName":""]).inventoryIssue,.missingAddress)
        XCTAssertEqual(try node(["DNSName":"not a valid name"]).inventoryIssue,.missingAddress)
        XCTAssertEqual(try node(["OS":"tvOS"]).inventoryIssue,.unsupported)
        XCTAssertEqual(try node(["Online":false,"Expired":true]).inventoryIssue,.expired)
        XCTAssertNil(try node().inventoryIssue)
        XCTAssertEqual(PeerIssue.response(status:403,error:nil),.denied)
        XCTAssertEqual(PeerIssue.response(status:410,error:nil),.ended)
        XCTAssertEqual(PeerIssue.response(status:nil,error:URLError(.timedOut)),.timedOut)
        XCTAssertEqual(PeerIssue.response(status:nil,error:URLError(.serverCertificateUntrusted)),.certificate)
        XCTAssertEqual(PeerIssue.response(status:nil,error:URLError(.cannotFindHost)),.lookup)
        XCTAssertEqual(PeerIssue.reason("password"),.password)
        XCTAssertEqual(PeerIssue.reason("invented"),.notReady)
    }
    func testReadyRequiredAndNewSignalsWin() throws {
        let node = try node()
        let url = try XCTUnwrap(node.url)
        let response = try XCTUnwrap(HTTPURLResponse(url:url,statusCode:200,httpVersion:nil,headerFields:nil))
        func result(_ extra: [String:Any]) throws -> DesktopPeer {
            var dict: [String:Any] = ["service":"alpharemote","name":"Desk","platform":"windows"]
            dict.merge(extra) { _, x in x }
            let raw = try JSONSerialization.data(withJSONObject:dict)
            return PeerDiscovery.interpret(node:node, cached:nil, recent:[:], data:raw, response:response, error:nil, latency:12)
        }
        XCTAssertFalse(try result([:]).available)
        XCTAssertFalse(try result(["service":"other","ready":true]).available)
        XCTAssertEqual(try result(["ready":false,"reason":"screen"]).issue,.screen)
        XCTAssertTrue(try result(["ready":true]).available)
        XCTAssertTrue(try result(["ready":true,"platform":"ios","viewOnly":false]).viewOnly)
        XCTAssertTrue(try result(["ready":true,"platform":"android"]).viewOnly)
    }

    func testNewSnapshotDropsPreviousAccountAndReclassifiesOlderRows() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at:dir,withIntermediateDirectories:true)
        defer {try? FileManager.default.removeItem(at:dir)}
        let was = DesktopPeer(id:"n1",name:"Old",available:true,url:try node().url)
        var now = try node(["Online":false])
        now.sameOwner=true
        var other = try node(["ID":"previous"])
        other.sameOwner=false
        let old = DesktopPeer(id:"previous",name:"Old account",available:true,url:other.url)
        let results=PeerDiscovery.finalizeDiscoveredPeers(probed:[was,old],latestNodes:[other,now],wolCacheURL:dir.appendingPathComponent("fixture.json"))
        XCTAssertEqual(results.map(\.id),["n1"])
        XCTAssertEqual(results[0].issue,.offline)
        XCTAssertNil(results[0].url)
    }

    @MainActor func testInventoryWindowAndUnavailableActions() throws {
        _=NSApplication.shared
        let before=AppLanguage.shared.overrideCode
        AppLanguage.shared.overrideCode="ko"
        defer {AppLanguage.shared.overrideCode=before}
        var opened=0
        let model=HubViewModel(host:HostController(),onSyncTailnet:{$0()},onOpenPeer:{ _ in opened+=1 },
                               onPeersUpdated:{_ in},readRecent:{[:]})
        let target=URL(string:"https://pad.demo.ts.net:7443")
        let demo=[
            DesktopPeer(id:"tablet",name:"Galaxy Tab S10+",available:true,latencyMs:14,deviceType:"tablet",platform:"android",url:target),
            DesktopPeer(id:"phone",name:"Galaxy S25 Ultra",available:true,latencyMs:21,deviceType:"phone",platform:"android",url:URL(string:"https://phone.demo.ts.net:7443")),
            DesktopPeer(id:"ipad",name:"iPad Air",available:true,deviceType:"tablet",platform:"ios",url:URL(string:"https://ios.demo.ts.net:7443")),
            DesktopPeer(id:"pc",name:"작업실 PC",available:false,platform:"windows",issue:.unreachable),
            DesktopPeer(id:"mac",name:"Mac mini",available:false,platform:"macos",issue:.screen),
            DesktopPeer(id:"linux",name:"Linux 노트북",available:false,deviceType:"laptop",platform:"linux",issue:.offline)
        ]
        model.performBatch {
            model.deviceName="Mac Studio";model.screenRecording=true;model.accessibility=true
            model.passwordSet=true;model.shareTab = .tailscale
            model.remoteURL="https://studio.demo.ts.net:7443";model.networkError=nil;model.peers=demo
        }
        model.connect(to:demo[3])
        XCTAssertEqual(opened,0)
        model.connect(to:demo[0])
        XCTAssertEqual(opened,1)
        let vc=HubViewController(model:model)
        let view=vc.view
        let win=NSWindow(contentRect:NSRect(x:0,y:0,width:500,height:772),styleMask:.borderless,backing:.buffered,defer:false)
        win.appearance=NSAppearance(named:.darkAqua)
        win.contentView=view
        win.setContentSize(NSSize(width:500,height:772))
        vc.render(model.makeState(),force:true)
        view.layoutSubtreeIfNeeded()
        XCTAssertFalse(vc.peersCard.isHidden)
        func labels(_ item:NSView)->[String] {
            (item as? NSTextField).map { [$0.stringValue] } ?? item.subviews.flatMap { labels($0) }
        }
        let text=labels(view)
        XCTAssertTrue(text.contains { $0.contains("앱 응답 없음") })
        XCTAssertTrue(text.contains { $0.contains("오프라인") })
        if let folder=ProcessInfo.processInfo.environment["ALPHA_DIRECTORY_PREVIEW"] {
            let screen=try XCTUnwrap(view.bitmapImageRepForCachingDisplay(in:view.bounds))
            view.cacheDisplay(in:view.bounds,to:screen)
            let png=try XCTUnwrap(screen.representation(using:.png,properties:[:]))
            try png.write(to:URL(fileURLWithPath:folder).appendingPathComponent("mac-inventory.png"))
        }
        model.peers = []
        model.connect(to:demo[0])
        XCTAssertEqual(opened,1)
    }
    func testFavoritesAndRecencyNeverInventDevices() throws {
        let suite="DirectoryTest-" + UUID().uuidString
        let storage=try XCTUnwrap(UserDefaults(suiteName:suite))
        defer {storage.removePersistentDomain(forName:suite)}
        var order=DeviceOrder(storage:storage)
        order.toggle("gone")
        order.toggle("pinned")
        order.toggle("offline")
        order.opened("old");order.opened("recent")
        let fresh=DeviceOrder(storage:storage)
        let items=["a","offline","recent","pinned","old"]
        let result=fresh.sorted(items, key:{$0}, rank:{$0=="offline" ? 3:0})
        XCTAssertEqual(result,["pinned","recent","old","a","offline"])
        order.toggle("pinned")
        XCTAssertFalse(DeviceOrder(storage:storage).contains("pinned"))
    }
}

extension DeviceInventoryTests {
    func testGroupingDoesNotChangeControlAuthority() throws {
        let suite = "test.groups." + UUID().uuidString
        let store = try XCTUnwrap(UserDefaults(suiteName:suite))
        defer { store.removePersistentDomain(forName:suite) }
        var order = DeviceOrder(storage:store)
        func row(_ id:String,_ os:String,_ ready:Bool = false,_ vpn:String? = nil) -> DesktopPeer {
            DesktopPeer(id:id,name:"Shared name",available:ready,platform:os,
                url:ready ? URL(string:"https://"+id+".example.ts.net:7443") : nil,
                registrationHost:id,vpnNodeID:vpn)
        }
        let other = [row("mac","macos",true),row("mini","macos"),row("desk","linux"),
            row("office","windows"),row("phone","android"),row("minis-android","android"),
            row("droidpod","android"),row("nvsync-office","macos")]
        let idle=other+[row("alpha-android-1","android")]
        let first=order.grouped(idle)
        XCTAssertEqual(first.filter{$0.place == .main}.count,5)
        XCTAssertEqual(first.filter{$0.place == .apps}.count,4)
        let active=other+[row("alpha-android-1","android",true,"phone")]
        let groups=order.grouped(active)
        XCTAssertEqual(groups.count,8)
        let phone=try XCTUnwrap(groups.first{$0.id=="phone"})
        XCTAssertTrue(phone.paired)
        XCTAssertEqual(phone.route.url?.host,"alpha-android-1.example.ts.net")
        order.move("phone",to:.hidden)
        XCTAssertEqual(DeviceOrder(storage:store).grouped(active).filter{$0.place == .hidden}.map(\.id),["phone"])
        order.move("phone",to:.automatic)
        XCTAssertEqual(order.grouped(idle).count,9)
        XCTAssertEqual(order.grouped(active+[row("alpha-android-2","android",true,"phone")]).count,10)
        XCTAssertEqual(order.grouped([row("alpha-android","android",true,"mac"),row("mac","macos")]).count,2)
        XCTAssertEqual(order.grouped([row("alpha-android","android",true,"p"),row("p","android",true)]).count,2)
        XCTAssertEqual(order.grouped([row("alpha-android-work","android"),row("minis-android","windows")]).filter{$0.place == .main}.count,2)
    }
}

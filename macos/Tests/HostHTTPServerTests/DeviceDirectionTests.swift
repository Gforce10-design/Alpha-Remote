import XCTest
@testable import AlphaRemote

final class DeviceDirectionTests: XCTestCase {
    func testIncomingAndOutgoingAreDistinct() {
        let phone = DesktopPeer(id:"test",name:"S25 Ultra",available:true,deviceType:"phone",platform:"android")
        XCTAssertEqual(phone.symbol,"iphone")
        XCTAssertEqual(phone.direction(incoming:false,korean:true),"이 Mac → 폰")
        XCTAssertEqual(phone.direction(incoming:true,korean:true),"폰 → 이 Mac")
        XCTAssertFalse(phone.viewOnly)
    }
    func testTabletViewOnly() {
        let pad = DesktopPeer(id:"test",name:"Test tablet",available:true,deviceType:"tablet",platform:"iOS")
        XCTAssertTrue(pad.viewOnly)
        XCTAssertEqual(pad.symbol,"ipad.landscape")
        XCTAssertEqual(pad.direction(incoming:false,korean:true),"이 Mac → iPad · 보기 전용")
        XCTAssertEqual(pad.direction(incoming:true,korean:false),"iPad → This Mac")
        let tab = DesktopPeer(id:"test",name:"Test tablet",available:true,deviceType:"tablet",platform:"android",viewOnly:true)
        XCTAssertEqual(tab.direction(incoming:false,korean:false),"This Mac → Tablet · View only")
    }
}

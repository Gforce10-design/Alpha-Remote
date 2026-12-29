import Foundation

/// Only local observations and the agreed, non-sensitive host reasons are displayed.
/// A missing response does not establish that the app isn't installed.
enum PeerIssue: String, Sendable {
    case offline, expired, unknown, unsupported, checking, password, screen, control
    case missingAddress = "no-address"
    case noDisplay = "no-display"
    case noInput = "no-input"
    case notReady = "not-ready"
    case lookup, certificate, denied, ended, unreachable, invalid
    case timedOut = "timeout"

    static func reason(_ value: String?) -> Self {
        guard let reason = Self(rawValue: value ?? "") else { return .notReady }
        switch reason {
        case .password, .screen, .control, .noDisplay, .noInput, .ended: return reason
        default: return .notReady
        }
    }

    static func response(status: Int?, error: Error?) -> Self {
        if let code = (error as? URLError)?.code {
            switch code {
            case .timedOut: return .timedOut
            case .cannotFindHost, .dnsLookupFailed: return .lookup
            case .secureConnectionFailed, .serverCertificateHasBadDate, .serverCertificateUntrusted,
                 .serverCertificateHasUnknownRoot, .serverCertificateNotYetValid: return .certificate
            default: break
            }
        }
        switch status {
        case 401,403: return .denied
        case 410: return .ended
        case 200, 404: return .invalid
        default: return .unreachable
        }
    }

    var remoteOffline: Bool { self == .offline || self == .expired || self == .unknown }
    func text(korean ko: Bool) -> String {
        switch self {
        case .offline: return ko ? "오프라인 · 상대 기기의 Tailscale 연결 확인" : "Offline · Check Tailscale on the device"
        case .expired: return ko ? "등록 만료 · Tailscale 재로그인 필요" : "Expired · Sign back in to Tailscale"
        case .unknown: return ko ? "Tailscale 상태 확인 불가" : "Tailscale status unknown"
        case .unsupported: return ko ? "지원하지 않는 기기 유형" : "Unsupported device"
        case .checking: return ko ? "공유 상태 확인 중" : "Checking sharing"
        case .missingAddress: return ko ? "접속 주소 없음 · MagicDNS 확인" : "No address · Check MagicDNS"
        case .lookup: return ko ? "주소 확인 실패 · MagicDNS 확인" : "Address not resolved · Check MagicDNS"
        case .certificate: return ko ? "HTTPS 인증서 확인 실패" : "HTTPS certificate check failed"
        case .denied: return ko ? "접근 거부 · 계정과 권한 확인" : "Access denied · Check account and permissions"
        case .password: return ko ? "상대 기기에서 원격 비밀번호 설정 필요" : "Set a remote password on the host"
        case .screen: return ko ? "상대 Mac에서 화면 기록 허용 필요" : "Allow screen recording on the Mac"
        case .control: return ko ? "상대 Mac에서 손쉬운 사용 허용 필요" : "Allow Accessibility on the Mac"
        case .noDisplay: return ko ? "공유할 화면 없음 · 디스플레이 확인" : "No display to share"
        case .noInput: return ko ? "상대 기기의 입력 제어 준비 필요" : "Input control unavailable"
        case .notReady: return ko ? "공유 준비 안 됨 · 상대 앱 확인" : "Not ready · Check the host app"
        case .ended: return ko ? "화면 공유가 종료됨" : "Screen sharing stopped"
        case .timedOut: return ko ? "응답 시간 초과 · 공유와 네트워크 확인" : "Timed out · Check sharing and network"
        case .invalid: return ko ? "Alpha Remote 응답 확인 불가" : "Unexpected host response"
        case .unreachable: return ko ? "앱 응답 없음 · 실행 및 공유 확인" : "No response · Check the app and sharing"
        }
    }
    func label(korean ko: Bool) -> String {
        (remoteOffline ? "" : ko ? "온라인 · " : "Online · ") + text(korean:ko)
    }
}

extension PeerIssue {
    func help(platform:String,service:Bool,korean ko:Bool)->String {
        if service {
            return ko ? "이 항목은 앱이 따로 등록한 서비스일 수 있습니다. 상대 기기에서 Alpha Remote 공유를 시작하세요. 실제 기기라면 ‘내 기기’로 이동할 수 있습니다." :
                "This may be a separate app registration. Start sharing on the target. If this is a physical device, move it to My devices."
        }
        let next:String
        switch self {
        case .screen,.control:
            next = ko ? "상대 Mac의 시스템 설정 → 개인정보 보호 및 보안에서 Alpha Remote를 허용하고 앱을 다시 여세요." : "On the Mac, open System Settings → Privacy & Security, allow Alpha Remote, then reopen it."
        case .certificate,.lookup,.invalid:
            next = ko ? "두 기기에서 Tailscale 계정과 MagicDNS, HTTPS 설정을 확인하세요. 인증서 오류가 계속되면 연결하지 마세요." : "Check the Tailscale account, MagicDNS and HTTPS. Do not proceed with a certificate warning."
        case .password,.notReady,.unreachable,.ended,.timedOut,.noInput:
            switch platform {
            case "android": next = ko ? "상대 기기에서 Alpha Remote → 이 기기 화면 공유 → 공유 준비를 선택하세요. 원격 비밀번호를 처음 한 번 정하고, 필요한 경우 터치 제어를 허용한 뒤 화면 공유를 승인하세요." : "On Android, open Alpha Remote → Share this screen, set a host password once, optionally allow touch, then approve sharing."
            case "ios": next = ko ? "상대 iPhone 또는 iPad에서 화면 공유를 시작하세요. 화면 보기만 지원합니다." : "Start sharing on the iPhone or iPad. View only."
            case "macos": next = ko ? "상대 Mac에서 Alpha Remote를 열고 화면 기록과 손쉬운 사용, 원격 비밀번호를 설정하세요." : "Open Alpha Remote on the Mac, allow Screen Recording and Accessibility and set a remote password."
            case "linux": next = ko ? "상대 PC의 바탕화면에서 Alpha Remote → 공유 시작 → 비밀번호 설정을 선택하세요." : "Open Alpha Remote in the Linux desktop session, start sharing and set the password."
            default: next = ko ? "상대 컴퓨터에서 Alpha Remote를 실행하고 화면 공유와 원격 비밀번호를 설정하세요." : "Open Alpha Remote on the target computer, start sharing and set a remote password."
            }
        default: next = ""
        }
        return [label(korean:ko),next].filter{!$0.isEmpty}.joined(separator:"\n\n")
    }
}

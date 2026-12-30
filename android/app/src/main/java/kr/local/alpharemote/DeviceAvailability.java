package kr.local.alpharemote;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import javax.net.ssl.SSLException;

/** Localized, bounded states only. Neither exception messages nor arbitrary remote text are displayed. */
final class DeviceAvailability {
    private DeviceAvailability() {}
    static int compare(int leftRank, boolean leftStar, long leftWhen, int rightRank, boolean rightStar, long rightWhen) {
        if (leftRank!=rightRank) return Integer.compare(leftRank,rightRank);
        if (leftStar!=rightStar) return leftStar ? -1 : 1;
        return Long.compare(rightWhen,leftWhen);
    }
    static String failure(Exception error) {
        if (error instanceof SocketTimeoutException) return "timeout";
        if (error instanceof UnknownHostException) return "lookup";
        if (error instanceof SSLException) return "certificate";
        return "unreachable";
    }
    static String http(int status) {
        return switch (status) {
            case 401, 403 -> "denied";
            case 410 -> "ended";
            case 200, 404 -> "invalid";
            default -> "unreachable";
        };
    }
    static String hostReason(String raw) {
        return switch (raw) {
            case "screen","control","password","no-display","no-input","ended","locked","screen-off","vpn" -> raw;
            default -> "not-ready";
        };
    }
    static String state(String issue) {
        return switch (issue) {
            case "offline" -> "오프라인";
            case "expired" -> "등록 만료";
            case "unknown" -> "확인 불가";
            case "checking" -> "확인 중";
            default -> "온라인";
        };
    }
    static String message(String issue) {
        return switch (issue) {
            case "checking" -> "공유 상태를 확인하고 있습니다.";
            case "offline" -> "상대 기기의 전원과 Tailscale 연결을 확인하세요.";
            case "expired" -> "상대 기기에서 Tailscale에 다시 로그인하세요.";
            case "unsupported" -> "지원하지 않는 기기 유형입니다.";
            case "no-address" -> "접속 주소 없음 · MagicDNS를 확인하세요.";
            case "lookup" -> "주소 확인 실패 · MagicDNS를 확인하세요.";
            case "certificate" -> "HTTPS 인증서를 확인할 수 없습니다.";
            case "denied" -> "접근 거부 · 계정과 접근 권한을 확인하세요.";
            case "password" -> "원격 비밀번호 설정 필요";
            case "screen" -> "상대 Mac에서 화면 기록을 허용하세요.";
            case "control" -> "상대 Mac에서 손쉬운 사용을 허용하세요.";
            case "no-display" -> "상대 기기에 공유 가능한 화면이 없습니다.";
            case "no-input" -> "상대 기기에서 입력 제어를 확인하세요.";
            case "locked" -> "대상 기기가 잠겨 있습니다. 잠금 해제 후 자동으로 대기합니다.";
            case "screen-off" -> "대상 기기의 화면이 꺼져 있습니다. 화면을 켜면 다시 대기합니다.";
            case "vpn" -> "대상 기기의 Tailscale 연결을 확인하세요.";
            case "ended" -> "상대 기기에서 화면 공유가 종료됐습니다.";
            case "not-ready" -> "상대 기기에서 공유 준비를 마쳐 주세요.";
            case "timeout" -> "응답 시간 초과 · 네트워크와 공유 상태를 확인하세요.";
            case "invalid" -> "Alpha Remote 응답을 확인할 수 없습니다.";
            case "unreachable" -> "앱 응답 없음 · 실행과 화면 공유를 확인하세요.";
            default -> "Tailscale 상태를 확인할 수 없습니다.";
        };
    }
    static String steps(String issue, String os, boolean service) {
        if (service) return "앱이 따로 등록한 항목일 수 있습니다. 같은 이름의 실제 기기에서 공유를 시작하세요. 실물 기기라면 기기 정보에서 ‘내 기기에 표시’를 선택하세요.";
        String prepare = switch (os) {
            case "android" -> "처음에는 대상 기기의 ‘이 기기 화면 공유’에서 원격 비밀번호와 항상 대기를 설정하세요. 고속 공유를 선택하면 이 기기에서 새 공유를 직접 승인합니다.";
            case "ios" -> "상대 iPhone 또는 iPad의 Alpha Remote에서 화면 공유를 시작하세요. iOS는 보기만 지원합니다.";
            case "macos" -> "상대 Mac에서 Alpha Remote를 열고 화면 기록과 손쉬운 사용을 허용한 뒤 원격 비밀번호를 설정하세요.";
            case "linux" -> "상대 PC의 바탕화면에서 Alpha Remote → 공유 시작 → 비밀번호 설정을 선택하세요. 화면 공유 창이 뜨면 공유할 화면을 선택하세요.";
            case "windows" -> "상대 Windows PC에서 Alpha Remote를 실행하고 화면 공유와 원격 비밀번호를 설정하세요.";
            default -> "상대 기기에서 Alpha Remote를 실행하고 화면 공유와 원격 비밀번호를 설정하세요.";
        };
        String detail=switch (issue) {
            case "offline","expired","unsupported","checking","no-address","denied","unknown","locked","screen-off","vpn" -> "";
            case "certificate","lookup","invalid" -> "두 기기의 Tailscale 계정과 MagicDNS, HTTPS 설정을 확인하세요. 인증서 오류가 계속되면 연결하지 마세요.";
            case "screen","control" -> "시스템 설정 → 개인정보 보호 및 보안에서 Alpha Remote를 허용하고 앱을 다시 여세요.";
            case "no-display" -> "상대 기기에서 모니터를 연결하거나 가상 화면을 만든 뒤 다시 확인하세요.";
            default -> prepare;
        };
        return message(issue)+(detail.isEmpty()?"":"\n\n"+detail);
    }
}

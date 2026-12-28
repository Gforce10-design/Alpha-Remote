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
            case "screen","control","password","no-display","no-input","ended" -> raw;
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
            case "ended" -> "상대 기기에서 화면 공유가 종료됐습니다.";
            case "not-ready" -> "상대 기기에서 공유 준비를 마쳐 주세요.";
            case "timeout" -> "응답 시간 초과 · 네트워크와 공유 상태를 확인하세요.";
            case "invalid" -> "Alpha Remote 응답을 확인할 수 없습니다.";
            case "unreachable" -> "앱 응답 없음 · 실행과 화면 공유를 확인하세요.";
            default -> "Tailscale 상태를 확인할 수 없습니다.";
        };
    }
}

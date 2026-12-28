#pragma once
#include <stdbool.h>
#include <string.h>

// A verified Alpha Remote response is required in addition to an online Tailscale node.
// Only these fixed codes are used for status text, never arbitrary response messages.
typedef enum {
    AR_OK, AR_OFFLINE, AR_EXPIRED, AR_UNKNOWN, AR_UNSUPPORTED, AR_NO_ADDRESS,
    AR_LOOKUP, AR_CERTIFICATE, AR_DENIED, AR_ENDED, AR_TIMEOUT, AR_INVALID,
    AR_UNREACHABLE, AR_PASSWORD, AR_SCREEN, AR_CONTROL, AR_NO_DISPLAY, AR_NO_INPUT,
    AR_NOT_READY, AR_ISSUE_COUNT
} alpha_device_issue;

static inline const char *alpha_issue_code(alpha_device_issue state) {
    static const char *const names[] = {
        "", "offline", "expired", "unknown", "unsupported", "no-address",
        "lookup", "certificate", "denied", "ended", "timeout", "invalid",
        "unreachable", "password", "screen", "control", "no-display", "no-input", "not-ready"
    };
    return names[(unsigned)state < AR_ISSUE_COUNT ? (unsigned)state : (unsigned)AR_UNKNOWN];
}
static inline alpha_device_issue alpha_issue_from_code(const char *code) {
    for (int i=0;code && i<AR_ISSUE_COUNT;i++)
        if (!strcmp(code,alpha_issue_code((alpha_device_issue)i))) return (alpha_device_issue)i;
    return AR_UNKNOWN;
}
static inline alpha_device_issue alpha_host_issue(const char *code) {
    const alpha_device_issue state=alpha_issue_from_code(code);
    switch (state) {
      case AR_PASSWORD: case AR_SCREEN: case AR_CONTROL: case AR_NO_DISPLAY: case AR_NO_INPUT: case AR_ENDED:
        return state;
      default: return AR_NOT_READY;
    }
}
static inline alpha_device_issue alpha_reply_issue(unsigned long http) {
    switch(http) {
      case 401: case 403: return AR_DENIED;
      case 410: return AR_ENDED;
      case 200: case 404: return AR_INVALID;
      default: return AR_UNREACHABLE;
    }
}
static inline bool alpha_valid_peer_dns(const char *name) {
    if (!name || !*name || strlen(name)>253) return false;
    int len=0;
    char last=0;
    for (const char *p=name;*p;++p) {
        char c=*p;
        if (c=='.') {
            if (!len || last=='-') return false;
            len=0;
        } else {
            if (!((c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||(c=='-'&&len))) return false;
            if (++len>63) return false;
        }
        last=c;
    }
    return len>0 && last!='-';
}
static inline alpha_device_issue alpha_node_issue(bool known,bool online,bool expired,const char *os,const char *dns) {
    if (expired) return AR_EXPIRED;
    if (!known) return AR_UNKNOWN;
    if (!online) return AR_OFFLINE;
    char lower[12]={0};
    if (!os || strlen(os)>=sizeof(lower)) return AR_UNSUPPORTED;
    for (int i=0;os[i];++i) lower[i]=(char)(os[i]>='A' && os[i]<='Z' ? os[i]-'A'+'a':os[i]);
    if (strcmp(lower,"macos") && strcmp(lower,"windows") && strcmp(lower,"linux") &&
        strcmp(lower,"android") && strcmp(lower,"ios")) return AR_UNSUPPORTED;
    return alpha_valid_peer_dns(dns) ? AR_OK : AR_NO_ADDRESS;
}
static inline const char *alpha_issue_label(alpha_device_issue state,bool ko) {
    switch (state) {
      case AR_OK: return ko?"제어 가능":"Control available";
      case AR_OFFLINE: return ko?"오프라인 · Tailscale 연결 확인":"Offline · Check Tailscale";
      case AR_EXPIRED: return ko?"등록 만료 · Tailscale 재로그인 필요":"Expired · Sign back in to Tailscale";
      case AR_UNSUPPORTED: return ko?"온라인 · 지원하지 않는 기기 유형":"Online · Unsupported device";
      case AR_NO_ADDRESS: return ko?"온라인 · 접속 주소 없음 · MagicDNS 확인":"Online · No address, check MagicDNS";
      case AR_LOOKUP: return ko?"온라인 · 주소 확인 실패 · MagicDNS 확인":"Online · Name lookup failed";
      case AR_CERTIFICATE: return ko?"온라인 · HTTPS 인증서 확인 실패":"Online · HTTPS certificate check failed";
      case AR_DENIED: return ko?"온라인 · 접근 거부 · 계정과 권한 확인":"Online · Access denied, check permissions";
      case AR_ENDED: return ko?"온라인 · 화면 공유가 종료됨":"Online · Screen sharing stopped";
      case AR_TIMEOUT: return ko?"온라인 · 응답 시간 초과 · 공유 상태 확인":"Online · Timed out, check sharing";
      case AR_INVALID: return ko?"온라인 · Alpha Remote 응답 확인 불가":"Online · Unexpected host response";
      case AR_UNREACHABLE: return ko?"온라인 · 앱 응답 없음 · 실행 및 공유 확인":"Online · No response, check app and sharing";
      case AR_PASSWORD: return ko?"온라인 · 상대 기기에서 원격 비밀번호 설정 필요":"Online · Set a remote password on the host";
      case AR_SCREEN: return ko?"온라인 · 상대 Mac에서 화면 기록 허용 필요":"Online · Allow screen recording on the Mac";
      case AR_CONTROL: return ko?"온라인 · 상대 Mac에서 손쉬운 사용 허용 필요":"Online · Allow Accessibility on the Mac";
      case AR_NO_DISPLAY: return ko?"온라인 · 공유할 화면 없음":"Online · No display to share";
      case AR_NO_INPUT: return ko?"온라인 · 입력 제어 준비 필요":"Online · Input control unavailable";
      case AR_NOT_READY: return ko?"온라인 · 공유 준비 안 됨 · 상대 앱 확인":"Online · Not ready, check the host app";
      default: return ko?"Tailscale 상태 확인 불가":"Tailscale status unknown";
    }
}

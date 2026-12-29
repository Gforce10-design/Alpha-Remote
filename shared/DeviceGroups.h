#pragma once
#include "DeviceAvailability.h"
#include <stddef.h>

typedef enum {AR_AUTOMATIC, AR_MAIN, AR_APPS, AR_HIDDEN} alpha_place;
typedef struct {
    const char *id, *dns, *os, *vpn_id;
    bool available;
    alpha_place choice;
} alpha_registration;
typedef struct {
    size_t route;                 /* the actual, live row to use */
    alpha_place section;
    bool combined;                /* this endpoint is already shown with its parent */
} alpha_group;

static inline char alpha_lower(char c) {
    return c>='A' && c<='Z' ? (char)(c+('a'-'A')) : c;
}
static inline bool alpha_os_equal(const char *a,const char *b) {
    while (*a && alpha_lower(*a)==alpha_lower(*b)) { ++a; ++b; }
    return !*a && !*b;
}
static inline bool alpha_service_pattern(const char *label,const char *name) {
    size_t n=strlen(name);
    if (strncmp(label,name,n)) return false;
    if (!label[n]) return true;
    if (label[n]!='-' || !label[n+1]) return false;
    return strspn(label+n+1,"0123456789")==strlen(label+n+1);
}
/* Display hint only. A matching hostname never creates a connection or a pair. */
static inline bool alpha_service_host(const char *dns,const char *os) {
    size_t n=strcspn(dns,".");
    char label[64]={0};
    if (!n || n>=sizeof label) return false;
    for (size_t i=0;i<n;i++) label[i]=alpha_lower(dns[i]);
    if (alpha_os_equal(os,"android"))
        return alpha_service_pattern(label,"droidpod") || alpha_service_pattern(label,"minis-android") ||
               alpha_service_pattern(label,"alpha-android");
    if (alpha_os_equal(os,"ios"))
        return alpha_service_pattern(label,"minis-ios") || alpha_service_pattern(label,"alpha-ios");
    return (alpha_os_equal(os,"macos") || alpha_os_equal(os,"windows") || alpha_os_equal(os,"linux")) &&
        n>7 && !strncmp(label,"nvsync-",7) && label[7]!='-' &&
        strspn(label+7,"abcdefghijklmnopqrstuvwxyz0123456789-")==n-7;
}

/* Pass only the current account's directory. The UI key is the parent ID,
   the actual target is always the separately verified route. */
static inline void alpha_group_registrations(const alpha_registration *items,size_t count,alpha_group *out) {
    for (size_t i=0;i<count;i++) {
        const alpha_registration *d=&items[i];
        out[i].route=i;
        out[i].combined=false;
        out[i].section=d->choice==AR_AUTOMATIC ?
            (!d->available && alpha_service_host(d->dns,d->os) ? AR_APPS : AR_MAIN) : d->choice;
    }
    for (size_t i=0;i<count;i++) {
        const alpha_registration *d=&items[i];
        if (!d->available || !d->vpn_id[0] || !d->id[0] || d->choice!=AR_AUTOMATIC ||
            (!alpha_os_equal(d->os,"android") && !alpha_os_equal(d->os,"ios"))) continue;
        size_t parent=count, matches=0, duplicate=0;
        for (size_t j=0;j<count;j++) {
            if (!strcmp(d->id,items[j].id)) duplicate++;
            if (!strcmp(d->vpn_id,items[j].id)) {parent=j;matches++;}
        }
        if (matches!=1 || duplicate!=1 || parent==i) continue;
        const alpha_registration *p=&items[parent];
        if (p->available || p->vpn_id[0] || !alpha_os_equal(d->os,p->os) || p->choice==AR_APPS ||
            alpha_service_host(p->dns,p->os)) continue;
        out[parent].route=out[parent].route==parent ? i : count;
    }
    for (size_t i=0;i<count;i++) {
        if (out[i].route==count) out[i].route=i; /* ambiguous */
        else if (out[i].route!=i) out[out[i].route].combined=true;
    }
}
static inline const char *alpha_setup_help(alpha_device_issue issue,const char *os,bool service,bool ko) {
    if (service) return ko ? "앱이 따로 등록한 서비스일 수 있습니다. 실제 기기라면 ‘내 기기’로 이동하세요." :
        "This may be a separate app registration. Move physical devices to My devices.";
    switch (issue) {
        case AR_CONTROL: case AR_SCREEN:
            return ko ? "상대 Mac에서 시스템 설정 → 개인정보 보호 및 보안 → 화면 기록과 손쉬운 사용을 확인하고 Alpha Remote를 다시 여세요." :
                "On the Mac, check Screen Recording and Accessibility in Privacy & Security, then reopen Alpha Remote.";
        case AR_PASSWORD: case AR_UNREACHABLE: case AR_NOT_READY: case AR_TIMEOUT: case AR_ENDED: case AR_NO_INPUT:
            if (alpha_os_equal(os,"android")) return ko ?
                "상대 기기에서 Alpha Remote → 이 기기 화면 공유 → 공유 준비를 선택하세요. 원격 비밀번호를 처음 한 번 정하고 필요한 경우 터치 제어를 허용한 뒤 화면 공유를 승인하세요." :
                "On Android, choose Share this screen, set a host password once, optionally allow touch and approve sharing.";
            if (alpha_os_equal(os,"ios")) return ko ? "상대 iPhone 또는 iPad에서 화면 공유를 시작하세요. 화면 보기만 지원합니다." :
                "Start screen sharing on the iPhone or iPad. View only.";
            if (alpha_os_equal(os,"linux")) return ko ? "상대 PC에서 Alpha Remote → 공유 시작 → 비밀번호 설정을 선택하세요." :
                "Start Alpha Remote in the desktop session, start sharing and set the password.";
            return ko ? "상대 컴퓨터에서 Alpha Remote를 열고 화면 공유와 원격 비밀번호를 설정하세요." :
                "Open Alpha Remote on the other computer, start sharing and set a remote password.";
        default: return alpha_issue_label(issue,ko);
    }
}

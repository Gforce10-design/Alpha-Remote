#include "../shared/DeviceAvailability.h"
#ifdef NDEBUG
#undef NDEBUG
#endif
#include <assert.h>
#include <stdio.h>
#include <string.h>
int main(void) {
    assert(alpha_node_issue(1,0,0,"android","") == AR_OFFLINE);
    assert(alpha_node_issue(1,0,1,"linux","") == AR_EXPIRED);
    assert(alpha_node_issue(0,0,0,"windows","") == AR_UNKNOWN);
    assert(alpha_node_issue(1,1,0,"tv","tv.home.ts.net") == AR_UNSUPPORTED);
    assert(alpha_node_issue(1,1,0,"macOS","") == AR_NO_ADDRESS);
    assert(alpha_node_issue(1,1,0,"linux","bad name") == AR_NO_ADDRESS);
    assert(alpha_node_issue(1,1,0,"MacOS","office.home.ts.net") == AR_OK);
    assert(alpha_node_issue(1,1,0,"iOS","pad.home.ts.net") == AR_OK);
    assert(alpha_node_issue(1,1,0,"Windows","desk.home.ts.net") == AR_OK);
    assert(alpha_reply_issue(403) == AR_DENIED);
    assert(alpha_reply_issue(410) == AR_ENDED);
    assert(alpha_reply_issue(200) == AR_INVALID);
    assert(alpha_reply_issue(0) == AR_UNREACHABLE);
    assert(alpha_host_issue("alien") == AR_NOT_READY);
    assert(alpha_host_issue("offline") == AR_NOT_READY);
    assert(alpha_host_issue("password") == AR_PASSWORD);
    assert(alpha_host_issue("no-display") == AR_NO_DISPLAY);
    assert(alpha_host_issue("no-input") == AR_NO_INPUT);
    for(int i=1;i<AR_ISSUE_COUNT;i++) {
        alpha_device_issue issue=(alpha_device_issue)i;
        assert(alpha_issue_from_code(alpha_issue_code(issue))==issue);
        assert(*alpha_issue_label(issue,true));
        assert(*alpha_issue_label(issue,false));
    }
    puts("PASS node eligibility, HTTP classification and bilingual labels");
}

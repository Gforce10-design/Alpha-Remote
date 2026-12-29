#include "../shared/DeviceAvailability.h"
#include "../shared/DeviceGroups.h"
#ifdef NDEBUG
#undef NDEBUG
#endif
#include <assert.h>
#include <stdio.h>
#include <string.h>
static void test_groups(void) {
    alpha_registration nodes[]={
        {"phone","phone.example.ts.net","Android","",false,AR_AUTOMATIC},
        {"app","alpha-android-1.example.ts.net","android","phone",true,AR_AUTOMATIC},
        {"pc","nvsync-office.example.ts.net","macOS","",false,AR_AUTOMATIC},
        {"tablet","tablet.example.ts.net","android","",false,AR_AUTOMATIC},
        {"pod","droidpod.example.ts.net","android","",false,AR_AUTOMATIC},
        {"old","minis-android.example.ts.net","android","",false,AR_AUTOMATIC}
    };
    alpha_group row[6];
    alpha_group_registrations(nodes,6,row);
    assert(row[0].route==1 && row[0].section==AR_MAIN && row[1].combined);
    assert(row[2].section==AR_APPS && row[4].section==AR_APPS && row[5].section==AR_APPS);
    assert(row[3].section==AR_MAIN && !row[3].combined);
    nodes[0].choice=AR_HIDDEN;
    nodes[4].choice=AR_MAIN;
    alpha_group_registrations(nodes,6,row);
    assert(row[0].section==AR_HIDDEN && row[4].section==AR_MAIN);
    nodes[0].choice=AR_AUTOMATIC;
    nodes[0].available=true;
    alpha_group_registrations(nodes,6,row);
    assert(row[0].route==0 && !row[1].combined);
    nodes[0].available=false;
    nodes[3].available=true;
    nodes[3].vpn_id="phone";
    alpha_group_registrations(nodes,6,row);
    assert(!row[1].combined && !row[3].combined);
    nodes[3].available=false;
    nodes[0].os="iOS";
    alpha_group_registrations(nodes,6,row);
    assert(!row[1].combined);
    nodes[1].available=false;
    nodes[0].os="android";
    alpha_group_registrations(nodes,6,row);
    assert(!row[1].combined && row[1].section==AR_APPS);
    assert(!alpha_service_host("nvsync-","windows"));
    assert(!alpha_service_host("alpha-android-test.home.ts.net","android"));
    assert(!alpha_service_host("minis-android","macos"));
    assert(alpha_service_host("ALPHA-IOS-2.example.ts.net","iOS"));
}

int main(void) {
    test_groups();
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

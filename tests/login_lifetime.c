// Test-only clock, never used by product targets. Outputs pass/fail only.
#include "PasswordAuth.h"
#ifdef NDEBUG
#undef NDEBUG
#endif
#include <assert.h>
#include <stdio.h>
#include <string.h>

static uint64_t now = 50000;
uint64_t alpha_test_now(void) { return now; }
int main(void) {
    const char *fixture = "synthetic session test";
    const char *peer = "100.64.0.8";
    char verifier[TR_AUTH_RECORD_CAP];
    assert(tr_password_hash(fixture,strlen(fixture),verifier));
    tr_auth *host = tr_auth_create(verifier);
    assert(host);
    const char *choices[]={"300","900","3600","14400","43200"};
    const unsigned lengths[]={300,900,3600,14400,43200};
    tr_auth_reply out;
    char app[65];
    for (int i=0;i<5;i++) {
        uint64_t start = now;
        assert(ar_auth_route(host,peer,"POST","/api/auth/password",NULL,NULL,choices[i],
                             fixture,strlen(fixture),&out)==200);
        assert(!out.cookie[0]);
        assert(sscanf(out.json,"{\"session\":\"%64[0-9a-f]",app)==1);
        assert(tr_auth_route(host,peer,"GET","/api/status",app,NULL,NULL,0,&out)==0);
        uint64_t id=out.id;
        now+=121;
        assert(!tr_auth_live(host,id));
        assert(tr_auth_route(host,peer,"POST","/api/auth/ping",app,NULL,NULL,0,&out)==200);
        assert(tr_auth_live(host,id));
        now=start+lengths[i]-1;
        assert(tr_auth_route(host,peer,"GET","/api/status",app,NULL,NULL,0,&out)==0);
        now++;
        assert(tr_auth_route(host,peer,"POST","/api/auth/ping",app,NULL,NULL,0,&out)==401);
        assert(!tr_auth_live(host,id));
    }
    assert(ar_auth_route(host,peer,"POST","/api/auth/password",NULL,NULL,"forever",
                         fixture,strlen(fixture),&out)==400);
    assert(ar_auth_route(host,peer,"POST","/api/auth/password",NULL,NULL,"14400",
                         fixture,strlen(fixture),&out)==200);
    assert(sscanf(out.json,"{\"session\":\"%64[0-9a-f]",app)==1);
    assert(tr_auth_route(host,peer,"POST","/api/auth/logout",app,NULL,NULL,0,&out)==200);
    assert(tr_auth_route(host,peer,"POST","/api/auth/ping",app,NULL,NULL,0,&out)==401);
    assert(tr_auth_route(host,peer,"POST","/api/auth/password",NULL,NULL,fixture,strlen(fixture),&out)==200);
    assert(sscanf(out.json,"{\"session\":\"%64[0-9a-f]",app)==1);
    now+=121;
    assert(tr_auth_route(host,peer,"POST","/api/auth/ping",app,NULL,NULL,0,&out)==401);
    assert(ar_auth_route(host,peer,"POST","/api/auth/password",NULL,NULL,"900",
                         fixture,strlen(fixture),&out)==200);
    assert(sscanf(out.json,"{\"session\":\"%64[0-9a-f]",app)==1);
    assert(tr_auth_route(host,peer,"GET","/api/status",app,NULL,NULL,0,&out)==0);
    uint64_t before_lock=out.id;
    assert(tr_auth_live(host,before_lock));
    tr_auth_end_sessions(host);
    assert(!tr_auth_live(host,before_lock) && tr_auth_has_password(host));
    assert(tr_auth_route(host,peer,"POST","/api/auth/ping",app,NULL,NULL,0,&out)==401);
    assert(ar_auth_route(host,peer,"POST","/api/auth/password",NULL,NULL,"900",
                         fixture,strlen(fixture),&out)==200);
    tr_auth_free(host);
    puts("PASS 5 durations, foreground resume, media idle, expiry, logout, legacy clients, lock and fresh login");
}

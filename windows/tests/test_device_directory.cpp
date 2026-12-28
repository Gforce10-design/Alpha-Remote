#include "../host/Tailnet.h"
#include <cstdio>
#include <vector>

// No network traffic, no live input. Every owned probe is unnecessary here.
int main() {
    std::vector<tv::TailnetPeer> items;
    for (int i = 0; i < 84; i++) {
        tv::TailnetPeer p;
        p.id = "fixture-" + std::to_string(i);
        p.name = i < 40 ? "Tablet" : "Desk";
        p.online = i > 79;
        p.sameOwner = i != 83;
        p.expired = i == 80;
        p.os = i == 82 ? "unknown" : "android";
        if (i == 83) p.dns = "excluded.example.ts.net";
        items.push_back(p);
    }
    auto rows = tv::availableDesktops(items);
    if (rows.size() != 83) return 1;
    int offline=0, expired=0, unsupported=0, noDns=0;
    for (const auto& r : rows) {
        if (r.available || !r.url.empty() || !r.sameOwner || r.id == "fixture-83") return 1;
        if (r.issue==AR_OFFLINE) offline++;
        if (r.issue==AR_EXPIRED) expired++;
        if (r.issue==AR_UNSUPPORTED) unsupported++;
        if (r.issue==AR_NO_ADDRESS) noDns++;
    }
    if (offline!=80 || expired!=1 || unsupported!=1 || noDns!=1) return 1;
    std::puts("PASS owned devices, duplicate names, empty URLs and offline reasons");
    return 0;
}

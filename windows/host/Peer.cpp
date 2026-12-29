#include "HttpClient.h"
#include "SmallContainers.h"
#include "Tailnet.h"
#include <windows.h>
#include <winhttp.h>
#include <algorithm>
#include <cctype>
#include <chrono>
#include <cmath>
#include <mutex>
#include <optional>
#include <thread>
namespace tv {
namespace {
const tv::http::Session& sharedSession() {
    static const tv::http::Session session(true, 1500, 1500, 2000, 2000);
    return session;
}
bool validDns(const std::string& dns) {
    return alpha_valid_peer_dns(dns.c_str());
}
JsonDoc requestOnConnection(const tv::http::Connection& connect, const std::wstring& host, const wchar_t* path, bool post, alpha_device_issue* issue = nullptr) {
    auto origin = L"Origin: https://" + host + L":7443\r\n";
    tv::http::RequestOptions opts;
    opts.method = post ? L"POST" : L"GET";
    opts.path = path;
    opts.headers = post ? origin.c_str() : nullptr;
    opts.secure = true;
    opts.maxBytes = 32768;
    auto resp = connect.send(opts);
    if (issue) {
        switch (resp.winHttpError) {
        case ERROR_WINHTTP_TIMEOUT: *issue = AR_TIMEOUT; break;
        case ERROR_WINHTTP_NAME_NOT_RESOLVED: *issue = AR_LOOKUP; break;
        case ERROR_WINHTTP_SECURE_FAILURE: *issue = AR_CERTIFICATE; break;
        default: *issue = alpha_reply_issue(resp.status); break;
        }
    }
    if (!resp.transportOk || resp.truncated || resp.status != 200) return {};
    return JsonDoc::parse(resp.body);
}
JsonDoc request(const std::string& dns, const wchar_t* path, bool post) {
    if (!validDns(dns)) return {};
    const auto& session = sharedSession();
    if (!session) return {};
    std::wstring name(dns.begin(), dns.end());
    auto connect = session.connect(name.c_str(), 7443);
    if (!connect) return {};
    return requestOnConnection(connect, name, path, post);
}
TailnetPeer unavailablePeer(const TailnetPeer& p, alpha_device_issue reason) {
    TailnetPeer out = p;
    out.available = false;
    out.viewing = false;
    out.issue = reason;
    out.url.clear();
    out.lan.clear();
    if (out.name.empty()) out.name = out.dns.empty() ? out.id : out.dns.substr(0, out.dns.find('.'));
    if (out.os == "android" || out.os == "ios" || out.os == "iOS") out.deviceType = "mobile";
    return out;
}
void sortPeersByName(std::vector<TailnetPeer>& list) {
    auto lessIgnoreCase = [](const std::string& a, const std::string& b) {
        const size_t n = std::min(a.size(), b.size());
        for (size_t i = 0; i < n; ++i) {
            unsigned char ca = static_cast<unsigned char>(std::tolower(static_cast<unsigned char>(a[i])));
            unsigned char cb = static_cast<unsigned char>(std::tolower(static_cast<unsigned char>(b[i])));
            if (ca != cb) return ca < cb;
        }
        return a.size() < b.size();
    };
    insertionSort(list.begin(), list.end(), [&](const TailnetPeer& a, const TailnetPeer& b) {
        if (a.available != b.available) return a.available;
        if (a.available && a.viewOnly != b.viewOnly) return !a.viewOnly;
        if (!a.available && a.online != b.online) return a.online;
        if (lessIgnoreCase(a.name, b.name)) return true;
        if (lessIgnoreCase(b.name, a.name)) return false;
        return a.dns < b.dns;
    });
}
}
std::vector<TailnetPeer> availableDesktops(
    const std::vector<TailnetPeer>& peers,
    std::function<void(const std::vector<TailnetPeer>&)> onPartial) {
    std::vector<TailnetPeer> desktopPeers;
    desktopPeers.reserve(peers.size());
    std::vector<TailnetPeer> found;
    for (const auto& p : peers) {
        if (!p.sameOwner) continue;
        auto issue = alpha_node_issue(p.onlineKnown, p.online, p.expired, p.os.c_str(), p.dns.c_str());
        if (issue == AR_OK) desktopPeers.push_back(p);
        else found.push_back(unavailablePeer(p, issue));
    }

    const bool streaming = static_cast<bool>(onPartial);
    auto probePeer = [streaming](const TailnetPeer& peer) -> std::optional<TailnetPeer> {
        const auto& session = sharedSession();
        if (!session) return unavailablePeer(peer, AR_UNREACHABLE);
        std::wstring name(peer.dns.begin(), peer.dns.end());
        auto connect = session.connect(name.c_str(), 7443);
        if (!connect) return unavailablePeer(peer, AR_UNREACHABLE);
        const auto started = std::chrono::steady_clock::now();
        auto issue = AR_UNREACHABLE;
        auto response = requestOnConnection(connect, name, L"/api/device", false, &issue);
        if (response.isObject() && response.root().str("service") == "alpharemote" && !response.root().boolean("ready", false)) {
            auto entry = unavailablePeer(peer,alpha_host_issue(response.root().str("reason").c_str()));
            entry.name = response.root().str("name",entry.name);
            return entry;
        }
        if (response.isObject() && response.root().str("service") == "alpharemote" && response.root().boolean("ready", false)) {
            double elapsedMs = std::chrono::duration<double, std::milli>(
                std::chrono::steady_clock::now() - started).count();
            bool viewing = response.root().boolean("viewing", false);
            // On background refreshes, take a warm 1-RTT sample if the first probe paid cold TCP + TLS cost.
            if (elapsedMs > 100.0 && !streaming) {
                const auto warmStarted = std::chrono::steady_clock::now();
                auto warm = requestOnConnection(connect, name, L"/api/device", false);
                if (warm.isObject() && warm.root().str("service") == "alpharemote") {
                    if (!warm.root().boolean("ready",false)) return unavailablePeer(peer,alpha_host_issue(warm.root().str("reason").c_str()));
                    elapsedMs = std::chrono::duration<double, std::milli>(
                        std::chrono::steady_clock::now() - warmStarted).count();
                    viewing = warm.root().boolean("viewing", viewing);
                }
            }
            TailnetPeer out = peer;
            out.id = peer.id.empty() ? peer.dns : peer.id;
            out.name = response.root().str("name", peer.name);
            if (out.name.empty()) out.name = peer.dns;
            out.dns = peer.dns;
            out.url = "https://" + peer.dns + ":7443";
            out.deviceType = response.root().str("deviceType", "laptop");
            if (out.deviceType != "desktop" && out.deviceType != "phone" && out.deviceType != "tablet" &&
                out.deviceType != "mobile") out.deviceType = "laptop";
            out.os = response.root().str("platform", peer.os);
            out.viewOnly = out.os == "ios" || out.os == "iOS" || response.root().boolean("viewOnly",out.os == "android");
            if (_stricmp(out.os.c_str(),peer.os.c_str())==0) {
                auto vpn=response.root().str("vpnNodeID");
                if (vpn.size()<128 && vpn.find('\0')==std::string::npos) out.vpnNodeId=vpn;
            }
            out.available = true;
            out.viewing = viewing;
            out.latencyMs = std::max(1, static_cast<int>(std::lround(elapsedMs)));
            out.networkPath = peer.activeNetworkPath();
            response.root()["lan"].forEachArray([&](JsonVal item) {
                if (!item.isObject()) return;
                auto mac = wol::normalizeMac(item.str("mac"));
                std::string ip = item.str("ip");
                std::string bcast = item.str("broadcast");
                std::string sub = item.str("subnet");
                uint32_t dummy = 0;
                if (!mac || !wol::parseIPv4(ip, dummy) || !wol::isValidBroadcastIPv4(bcast)) return;
                out.lan.push_back(LanInterface{"", *mac, std::move(ip), std::move(bcast), std::move(sub)});
            });
            return out;
        }
        return unavailablePeer(peer, issue);
    };

    std::mutex foundMutex;
    constexpr size_t kBatch = 16;
    for (size_t base = 0; base < desktopPeers.size(); base += kBatch) {
        const size_t count = std::min(kBatch, desktopPeers.size() - base);
        std::vector<std::thread> workers;
        workers.reserve(count);
        struct JoinGuard {
            std::vector<std::thread>& threads;
            ~JoinGuard() {
                for (auto& w : threads) {
                    if (w.joinable()) w.join();
                }
            }
        } joinGuard{workers};
        for (size_t i = 0; i < count; ++i) {
            const TailnetPeer& peer = desktopPeers[base + i];
            workers.emplace_back([&probePeer, &found, &foundMutex, &onPartial, peer]() {
                if (auto item = probePeer(peer)) {
                    std::vector<TailnetPeer> snapshot;
                    {
                        std::lock_guard lock(foundMutex);
                        found.push_back(std::move(*item));
                        sortPeersByName(found);
                        if (onPartial) snapshot = found;
                    }
                    if (onPartial && !snapshot.empty()) {
                        onPartial(snapshot);
                    }
                }
            });
        }
        for (auto& w : workers) {
            if (w.joinable()) w.join();
        }
    }
    // Re-read Tailscale status once after probing so Active/CurAddr/Relay reflect the fresh traffic.
    if (std::any_of(found.begin(),found.end(),[](const auto& p){return p.available;})) {
        auto latestRes = readTailnet();
        if (latestRes.ok()) {
            found.erase(std::remove_if(found.begin(),found.end(),[&](auto& peer) {
                auto now = std::find_if(latestRes.net.peers.begin(),latestRes.net.peers.end(),
                    [&](const auto& p){return p.sameOwner && p.id==peer.id;});
                if (now==latestRes.net.peers.end()) return true;
                auto reason=alpha_node_issue(now->onlineKnown,now->online,now->expired,now->os.c_str(),now->dns.c_str());
                if (reason!=AR_OK) peer=unavailablePeer(*now,reason);
                else if (peer.dns!=now->dns || !peer.online) peer=unavailablePeer(*now,AR_UNKNOWN);
                return false;
            }),found.end());
            FlatMap<std::string, std::string> pathById, pathByDns;
            for (const auto& node : latestRes.net.peers) {
                auto path = node.activeNetworkPath();
                if (path.empty()) continue;
                if (!node.id.empty()) pathById[node.id] = path;
                if (!node.dns.empty()) pathByDns[node.dns] = path;
            }
            for (auto& p : found) {
                if (auto it = pathById.find(p.id); it != pathById.end()) {
                    p.networkPath = it->second;
                } else if (auto it2 = pathByDns.find(p.dns); it2 != pathByDns.end()) {
                    p.networkPath = it2->second;
                }
            }
        }
        wol::cacheOnlinePeers(found);
    }

    // Old wake metadata may decorate a currently registered offline node only.
    const auto cached = wol::loadCachedPeers();
    for (auto& p : found) {
        if (p.issue!=AR_OFFLINE) continue;
        for (const auto& c : cached) {
            if (c.id.empty() || c.id!=p.id || c.lan.empty()) continue;
            p.lan=c.lan;
            if (!c.name.empty()) p.name=c.name;
            if (!c.deviceType.empty()) p.deviceType=c.deviceType;
            break;
        }
    }
    sortPeersByName(found);
    return found;
}
bool reverseActive(const std::string& dns,bool switchDirection) {
    auto result=request(dns,L"/api/control-state",switchDirection);
    return result.isObject() && result.root().boolean("viewing",false);
}
}

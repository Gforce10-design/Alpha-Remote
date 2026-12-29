#include "tr_panel_internal.h"
#include "tr_json.h"
#include "util/tr_curl.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <time.h>

static void unavailable(tr_panel_peer_t *row,const tr_ts_peer_t *peer,alpha_device_issue reason) {
    memset(row,0,sizeof(*row));
    snprintf(row->id,sizeof(row->id),"%s",peer->id);
    snprintf(row->platform,sizeof(row->platform),"%s",peer->os);
    snprintf(row->dns,sizeof(row->dns),"%s",peer->dns);
    snprintf(row->hostname,sizeof(row->hostname),"%.*s",(int)sizeof(row->hostname)-1,
             peer->hostname[0] ? peer->hostname : peer->dns[0] ? peer->dns : peer->id);
    snprintf(row->device_label,sizeof(row->device_label),"%.19s",peer->os);
    row->issue=reason;
    row->mobile_kind=(!strcasecmp(peer->os,"android") || !strcasecmp(peer->os,"ios")) ? 1 : 0;
    row->latency_ms=-1;
    row->last_seen_epoch=peer->last_seen_epoch;
}

static alpha_device_issue probe_issue(const tr_curl_probe_item_t *reply) {
    if (!reply) return AR_UNREACHABLE;
    switch (reply->error_code) {
        case 6: return AR_LOOKUP; /* CURLE_COULDNT_RESOLVE_HOST */
        case 28: return AR_TIMEOUT;
        case 35: case 51: case 60: return AR_CERTIFICATE;
        default: return alpha_reply_issue(reply->http_code);
    }
}

static int compare_panel_peers(const void *va, const void *vb) {
    const tr_panel_peer_t *a = (const tr_panel_peer_t *)va;
    const tr_panel_peer_t *b = (const tr_panel_peer_t *)vb;
    if (a->online != b->online) return a->online ? -1 : 1;
    if (a->online && a->view_only != b->view_only) return a->view_only ? 1 : -1;
    if (!a->online && (a->issue==AR_OFFLINE)!=(b->issue==AR_OFFLINE)) return a->issue==AR_OFFLINE ? 1 : -1;
    if (a->online) {
        if (a->is_relayed != b->is_relayed) return a->is_relayed ? 1 : -1;
        bool a_lat = (a->latency_ms >= 0);
        bool b_lat = (b->latency_ms >= 0);
        if (a_lat != b_lat) return a_lat ? -1 : 1;
        if (a_lat && a->latency_ms != b->latency_ms) {
            return (a->latency_ms < b->latency_ms) ? -1 : 1;
        }
    }
    return strcasecmp(a->hostname, b->hostname);
}

typedef struct {
    tr_ts_peer_t ts_peer;
    char probe_url[340];
} tr_probe_meta_t;

static size_t probe_owned(atomic_bool *stop_flag, const tr_ts_peer_t *nodes, size_t count,
                          tr_panel_peer_t *out_peers) {
    if (!out_peers || !count) return 0;
    tr_wol_cached_peer_t wol_updates[TR_WOL_MAX_CACHED_PEERS];
    size_t wol_update_count = 0;
    tr_probe_meta_t *meta = calloc(count, sizeof(*meta));
    size_t job_count = 0, out_count = 0;
    for (size_t i=0;i<count;++i) {
        const tr_ts_peer_t *tp=&nodes[i];
        if (!tp->same_owner) continue;
        alpha_device_issue reason=alpha_node_issue(tp->online_known,tp->online,tp->expired,tp->os,tp->dns);
        if (reason!=AR_OK || !meta) {
            unavailable(&out_peers[out_count++],tp,reason!=AR_OK?reason:AR_UNREACHABLE);
            continue;
        }
        tr_probe_meta_t *m=&meta[job_count++];
        m->ts_peer=*tp;
        snprintf(m->probe_url,sizeof(m->probe_url),"https://%s:%u/api/device",tp->dns,
                 (unsigned)TR_TS_DEFAULT_HTTPS_PORT);
    }

    tr_curl_probe_item_t *items = NULL;
    if (job_count > 0 && (!stop_flag || !atomic_load(stop_flag))) {
        items = (tr_curl_probe_item_t *)calloc(job_count, sizeof(*items));
        if (items) {
            for (size_t i = 0; i < job_count; ++i) {
                items[i].url = meta[i].probe_url;
            }
            tr_curl_probe_opts_t opts = {
                .max_concurrent = 16,
                .timeout_ms = 2200,
                .connect_timeout_ms = 1500,
                .deadline_ms = 0,
                .stop_flag = stop_flag,
                .measure_latency = true,
            };
            (void)tr_curl_probe_urls(items, job_count, &opts);
        }
    }

    if (stop_flag && atomic_load(stop_flag)) {
        free(items);
        free(meta);
        return 0;
    }

    bool any_online = false;

    for (size_t i = 0; i < job_count; ++i) {
        const tr_probe_meta_t *m = &meta[i];
        const tr_curl_probe_item_t *it = items ? &items[i] : NULL;
        if (!it || !it->ok || it->http_code != 200 || it->body_len == 0) {
            unavailable(&out_peers[out_count++],&m->ts_peer,probe_issue(it));
            continue;
        }

        tr_jv_t *root = tr_json_parse(it->body, it->body_len);
        if (!tr_jv_is_obj(root)) {
            unavailable(&out_peers[out_count++],&m->ts_peer,AR_INVALID);
            tr_json_free(root);
            continue;
        }
        const char *svc = tr_jv_str(tr_jv_get(root, "service"), "");
        if (strcmp(svc, "alpharemote") != 0 || !tr_jv_bool(tr_jv_get(root,"ready"),false)) {
            unavailable(&out_peers[out_count++],&m->ts_peer,strcmp(svc,"alpharemote") ? AR_INVALID :
                        alpha_host_issue(tr_jv_str(tr_jv_get(root,"reason"),"")));
            tr_json_free(root);
            continue;
        }

        const char *name = tr_jv_str(tr_jv_get(root, "name"), "");
        const char *dev_type = tr_jv_str(tr_jv_get(root, "deviceType"), "desktop");
        bool viewing = tr_jv_bool(tr_jv_get(root, "viewing"), false);

        tr_panel_peer_t *dst = &out_peers[out_count++];
        memset(dst, 0, sizeof(*dst));
        snprintf(dst->id, sizeof(dst->id), "%s", m->ts_peer.id);
        snprintf(dst->hostname, sizeof(dst->hostname), "%s",
                 name[0] ? name : (m->ts_peer.hostname[0] ? m->ts_peer.hostname : m->ts_peer.dns));
        snprintf(dst->dns, sizeof(dst->dns), "%s", m->ts_peer.dns);
        snprintf(dst->ipv4, sizeof(dst->ipv4), "%s", m->ts_peer.ipv4);
        snprintf(dst->ipv6, sizeof(dst->ipv6), "%s", m->ts_peer.ipv6);
        if (m->ts_peer.dns[0]) {
            snprintf(dst->url, sizeof(dst->url), "https://%s:%u",
                     m->ts_peer.dns, (unsigned)TR_TS_DEFAULT_HTTPS_PORT);
        } else if (m->ts_peer.ipv4[0]) {
            snprintf(dst->url, sizeof(dst->url), "https://%s:%u",
                     m->ts_peer.ipv4, (unsigned)TR_TS_DEFAULT_HTTPS_PORT);
        }
        snprintf(dst->relay, sizeof(dst->relay), "%s", m->ts_peer.relay);
        dst->online = true;
        dst->viewing = viewing;
        dst->is_relayed = (m->ts_peer.cur_addr[0] == '\0' && m->ts_peer.relay[0] != '\0');
        dst->is_desktop = (strcasecmp(dev_type, "laptop") != 0);
        const char *platform = tr_jv_str(tr_jv_get(root, "platform"), m->ts_peer.os);
        snprintf(dst->platform,sizeof(dst->platform),"%s",m->ts_peer.os);
        const char *paired=tr_jv_str(tr_jv_get(root,"vpnNodeID"),"");
        if (!strcasecmp(platform,m->ts_peer.os) && strlen(paired)<sizeof dst->vpn_node_id)
            memcpy(dst->vpn_node_id,paired,strlen(paired)+1);
        bool ios = strcasecmp(platform, "ios") == 0;
        bool android = strcasecmp(platform, "android") == 0;
        dst->view_only = ios || tr_jv_bool(tr_jv_get(root, "viewOnly"), android);
        dst->mobile_kind = !strcmp(dev_type, "tablet") ? 2 :
            (android || ios || !strcmp(dev_type, "phone") || !strcmp(dev_type, "mobile")) ? 1 : 0;
        const char *label = ios ? (!strcmp(dev_type, "tablet") ? "iPad" : !strcmp(dev_type, "phone") ? "iPhone" : "iOS") :
            android ? (!strcmp(dev_type, "tablet") ? "Tablet" : !strcmp(dev_type, "phone") ? "Phone" : "Android") :
            !strcasecmp(platform,"macos") ? "Mac" : !strcasecmp(platform,"windows") ? "Windows" :
            !strcasecmp(platform,"linux") ? "Linux" : "Device";
        snprintf(dst->device_label, sizeof(dst->device_label), "%s", label);
        dst->latency_ms = it->latency_ms;
        dst->last_seen_epoch = m->ts_peer.last_seen_epoch;
        any_online = true;

        const tr_jv_t *lan = tr_jv_get(root, "lan");
        if (tr_jv_is_arr(lan) && tr_jv_len(lan) > 0) {
            tr_wol_cached_peer_t entry;
            memset(&entry, 0, sizeof(entry));
            snprintf(entry.id, sizeof(entry.id), "%s", dst->id);
            snprintf(entry.dns, sizeof(entry.dns), "%s", dst->dns);
            snprintf(entry.name, sizeof(entry.name), "%s", dst->hostname);
            snprintf(entry.device_type, sizeof(entry.device_type), "%s",
                     dev_type[0] ? dev_type : "desktop");
            entry.updated_at = (int64_t)time(NULL);
            size_t ln = tr_jv_len(lan);
            for (size_t li = 0; li < ln && entry.lan_count < TR_WOL_MAX_PEER_LANS; ++li) {
                const tr_jv_t *item = tr_jv_at(lan, li);
                if (!tr_jv_is_obj(item)) continue;
                const char *raw_mac = tr_jv_str(tr_jv_get(item, "mac"), "");
                char norm_mac[18];
                if (!tr_wol_normalize_mac(raw_mac, norm_mac)) continue;
                tr_lan_iface_t *wl = &entry.lans[entry.lan_count++];
                memset(wl, 0, sizeof(*wl));
                snprintf(wl->mac, sizeof(wl->mac), "%s", norm_mac);
                snprintf(wl->ip, sizeof(wl->ip), "%s", tr_jv_str(tr_jv_get(item, "ip"), ""));
                snprintf(wl->broadcast, sizeof(wl->broadcast), "%s",
                         tr_jv_str(tr_jv_get(item, "broadcast"), ""));
                snprintf(wl->subnet, sizeof(wl->subnet), "%s",
                         tr_jv_str(tr_jv_get(item, "subnet"), ""));
            }
            if (entry.lan_count > 0) {
                dst->wol_lan_count = entry.lan_count;
                memcpy(dst->wol_lans, entry.lans, entry.lan_count * sizeof(entry.lans[0]));
                if (wol_update_count < TR_WOL_MAX_CACHED_PEERS) {
                    wol_updates[wol_update_count++] = entry;
                }
            }
        }
        tr_json_free(root);
    }
    free(items);
    free(meta);

    if (wol_update_count > 0) {
        (void)tr_wol_cache_merge_and_save(wol_updates, wol_update_count);
    }
    tr_wol_cached_peer_t wol_cache[TR_WOL_MAX_CACHED_PEERS];
    size_t wol_count = tr_wol_cache_load(wol_cache, TR_WOL_MAX_CACHED_PEERS);

    /* Refresh Tailscale peer relay/address status after probing. */
    if (any_online && (!stop_flag || !atomic_load(stop_flag))) {
        tr_ts_status_t fresh;
        if (tr_tailscale_query(&fresh, TR_TS_DEFAULT_HTTPS_PORT) == 0) {
            for (size_t i = 0; i < out_count; ++i) {
                for (size_t k = 0; k < fresh.peer_count; ++k) {
                    const tr_ts_peer_t *fp = &fresh.peers[k];
                    bool match = (out_peers[i].id[0] && fp->id[0] && strcmp(out_peers[i].id, fp->id) == 0) ||
                                 (out_peers[i].dns[0] && fp->dns[0] && strcmp(out_peers[i].dns, fp->dns) == 0);
                    if (match) {
                        snprintf(out_peers[i].relay, sizeof(out_peers[i].relay), "%s", fp->relay);
                        out_peers[i].is_relayed = (fp->cur_addr[0] == '\0' && fp->relay[0] != '\0');
                        break;
                    }
                }
            }
        }
    }

    // Only a current, offline registration may inherit its own wake information.
    for (size_t i=0;i<out_count;++i) {
        tr_panel_peer_t *dst=&out_peers[i];
        if (dst->issue!=AR_OFFLINE) continue;
        const tr_wol_cached_peer_t *cached=tr_wol_cache_find_by_id_or_dns(wol_cache,wol_count,dst->id,NULL);
        if (!cached || strcmp(cached->id,dst->id)!=0) continue;
        if (cached->name[0]) snprintf(dst->hostname,sizeof(dst->hostname),"%s",cached->name);
        dst->wol_lan_count=cached->lan_count<=TR_WOL_MAX_PEER_LANS ? cached->lan_count : TR_WOL_MAX_PEER_LANS;
        memcpy(dst->wol_lans,cached->lans,dst->wol_lan_count*sizeof(*dst->wol_lans));
        dst->can_wake=dst->wol_lan_count>0;
        dst->is_desktop=strcasecmp(cached->device_type,"laptop")!=0;
    }
    if (out_count > 1) {
        qsort(out_peers, out_count, sizeof(tr_panel_peer_t), compare_panel_peers);
    }
    return out_count;
}

int alpha_discover_peers(tr_panel_peer_t **peers,size_t *size) {
    tr_ts_peer_t *nodes=NULL;
    size_t n=0;
    *size=0;
    *peers=NULL;
    if (tr_tailscale_owned(&nodes,&n)!=0) return -1;
    if (!n) { free(nodes); return 0; }
    *peers=calloc(n,sizeof(**peers));
    if (!*peers) { free(nodes); return -1; }
    *size=probe_owned(NULL,nodes,n,*peers);
    free(nodes);
    return 0;
}

static void merge_probed_peers(tr_panel_state_t *st, const tr_panel_peer_t *fresh, size_t fresh_count) {
    tr_panel_peer_t prev[TR_TS_MAX_PEERS];
    size_t prev_count = st->peer_count;
    if (prev_count > TR_TS_MAX_PEERS) prev_count = TR_TS_MAX_PEERS;
    if (prev_count > 0) {
        memcpy(prev, st->peers, prev_count * sizeof(tr_panel_peer_t));
    }

    if (fresh_count > TR_TS_MAX_PEERS) fresh_count = TR_TS_MAX_PEERS;
    st->peer_count = fresh_count;
    for (size_t i = 0; i < fresh_count; ++i) {
        st->peers[i] = fresh[i];
        tr_panel_peer_t *dst = &st->peers[i];
        dst->probe_misses = 0;
        for (size_t k = 0; k < prev_count; ++k) {
            bool match = (dst->id[0] && prev[k].id[0] && strcmp(dst->id, prev[k].id) == 0) ||
                         (dst->dns[0] && strcmp(dst->dns, prev[k].dns) == 0) ||
                         (!dst->dns[0] && strcmp(dst->hostname, prev[k].hostname) == 0);
            if (match) {
                dst->connecting_until_ms = prev[k].connecting_until_ms;
                dst->waking_until_ms = prev[k].waking_until_ms;
                dst->copied_until_ms = prev[k].copied_until_ms;
                dst->pending_wake_is_err = prev[k].pending_wake_is_err;
                snprintf(dst->pending_wake_feedback, sizeof(dst->pending_wake_feedback), "%s",
                         prev[k].pending_wake_feedback);
                dst->wake_feedback_is_err = prev[k].wake_feedback_is_err;
                dst->wake_feedback_until_ms = prev[k].wake_feedback_until_ms;
                snprintf(dst->wake_feedback, sizeof(dst->wake_feedback), "%s", prev[k].wake_feedback);
                break;
            }
        }
    }

    tr_panel_sync_peer_incoming_flags(st);
}

static void *peer_probe_worker(void *arg) {
    tr_wl_panel_t *p = (tr_wl_panel_t *)arg;
    tr_panel_peer_t found[TR_TS_MAX_PEERS];
    tr_ts_peer_t *nodes=NULL;
    size_t n=0,count=0;
    if (tr_tailscale_owned(&nodes,&n)==0)
        count=probe_owned(&p->probe_stop,nodes,n<TR_TS_MAX_PEERS?n:TR_TS_MAX_PEERS,found);
    free(nodes);

    pthread_mutex_lock(&p->probe_mu);
    if (!atomic_load(&p->probe_stop)) {
        if (count > TR_TS_MAX_PEERS) count = TR_TS_MAX_PEERS;
        if (count > 0) {
            memcpy(p->probe_result, found, count * sizeof(tr_panel_peer_t));
        }
        p->probe_result_count = count;
        p->probe_has_result = true;
    }
    p->probe_done = true;
    pthread_mutex_unlock(&p->probe_mu);
    return NULL;
}

void tr_panel_start_peer_probe_async(tr_wl_panel_t *p) {
    if (p->cfg.fuzz_steps > 0 || !p->probe_mu_init) return;
    if (p->probe_thread_active) {
        pthread_mutex_lock(&p->probe_mu);
        bool finished = p->probe_done;
        pthread_mutex_unlock(&p->probe_mu);
        if (!finished) return;
        pthread_join(p->probe_thread, NULL);
        p->probe_thread_active = false;
    }
    pthread_mutex_lock(&p->probe_mu);
    p->probe_done = false;
    p->probe_has_result = false;
    pthread_mutex_unlock(&p->probe_mu);
    atomic_store(&p->probe_stop, false);
    if (pthread_create(&p->probe_thread, NULL, peer_probe_worker, p) == 0) {
        p->probe_thread_active = true;
        if (p->state.peer_count == 0) {
            p->state.peers_scanning = true;
            p->dirty = true;
        }
    }
}

void tr_panel_poll_peer_probe_result(tr_wl_panel_t *p) {
    if (!p->probe_thread_active || !p->probe_mu_init) return;
    bool done = false;
    bool has_res = false;
    tr_panel_peer_t fresh[TR_TS_MAX_PEERS];
    size_t fresh_count = 0;

    pthread_mutex_lock(&p->probe_mu);
    done = p->probe_done;
    has_res = p->probe_has_result;
    if (has_res) {
        fresh_count = p->probe_result_count;
        if (fresh_count > TR_TS_MAX_PEERS) fresh_count = TR_TS_MAX_PEERS;
        if (fresh_count > 0) {
            memcpy(fresh, p->probe_result, fresh_count * sizeof(tr_panel_peer_t));
        }
        p->probe_has_result = false;
    }
    pthread_mutex_unlock(&p->probe_mu);

    if (done) {
        pthread_join(p->probe_thread, NULL);
        p->probe_thread_active = false;
        p->state.peers_scanning = false;
        if (has_res) {
            merge_probed_peers(&p->state, fresh, fresh_count);
            if (p->pressed.kind == TR_HIT_PEER_ACTION ||
                p->pressed.kind == TR_HIT_PEER_NAME ||
                p->pressed.kind == TR_HIT_PEER_ROW) {
                p->pressed.kind = TR_HIT_NONE;
                p->pressed.peer_index = -1;
            }
            if (p->hovered.kind == TR_HIT_PEER_ACTION ||
                p->hovered.kind == TR_HIT_PEER_NAME ||
                p->hovered.kind == TR_HIT_PEER_ROW) {
                p->hovered.kind = TR_HIT_NONE;
                p->hovered.peer_index = -1;
            }
            double max_sc = tr_panel_max_peers_scroll(&p->layout, p->state.peer_count);
            if (p->scroll_y > max_sc) p->scroll_y = max_sc;
        }
        p->next_probe_ms = tr_panel_monotonic_ms() + 8000;
        p->dirty = true;
    }
}

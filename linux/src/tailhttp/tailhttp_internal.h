#pragma once

#include "tailhttp.h"

#include <pthread.h>
#include <stdatomic.h>

struct tailhttp_conn {
    int fd;
    char peer_ip[64];
    uint16_t peer_port;
    uint8_t *rx_buf;
    size_t rx_len;
    size_t rx_pos;
    size_t rx_cap;
    int64_t content_length;
    bool chunked;
    bool response_sent;
    bool keep_alive;
    bool body_complete;
    bool send_failed;
    bool is_head;
    tailhttp_server_t *srv;
};

#define TAILHTTP_MAX_CONNS 64
struct tailhttp_server {
    char bind_addr[64];
    uint16_t port;
    int listen_fd;
    int wake_pipe[2];
    tailhttp_handler_cb on_request;
    tailhttp_is_streaming_cb is_streaming;
    void *userdata;
    pthread_t accept_thread;
    pthread_mutex_t jobs_lock;
    pthread_cond_t jobs_available;
    pthread_t workers[TAILHTTP_MAX_CONNS];
    tailhttp_conn_t *queue[TAILHTTP_MAX_CONNS];
    unsigned worker_count, queued, head;
    bool started;
    atomic_bool running;
    atomic_int active_conns;
};

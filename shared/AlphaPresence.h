#ifndef ALPHA_PRESENCE_H
#define ALPHA_PRESENCE_H
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#ifdef _WIN32
#include <winsock2.h>
#include <ws2tcpip.h>
#else
#include <arpa/inet.h>
#include <sys/socket.h>
#include <unistd.h>
#endif

// A hint for other devices owned by the same user. No login, session, remote
// name, capability, or input is sent here. The viewer verifies HTTPS separately.
#define ALPHA_BEACON_PORT 52483
static inline bool alpha_tail_ip(const char *s, struct in_addr *out) {
    if (!s || inet_pton(AF_INET, s, out) != 1) return false;
    return (ntohl(out->s_addr) & 0xffc00000u) == 0x64400000u;
}
static inline bool alpha_authority_valid(const char *value) {
    if (!value || !*value || strlen(value) > 145) return false;
    const char *p = value;
    for (int n = 0; n < 2; ++n) {
        const char *start = p;
        while ((*p >= 'a' && *p <= 'z') || (*p >= '0' && *p <= '9') || *p == '-') ++p;
        if (p == start || p - start > 63 || start[0] == '-' || p[-1] == '-' || *p != '.') return false;
        p++;
    }
    return strcmp(p, "ts.net:7443") == 0 || strcmp(p, "ts.net:443") == 0;
}
static inline bool alpha_presence_send(const char *from, const char *dest, const char *authority) {
    struct sockaddr_in source, target;
    memset(&source, 0, sizeof(source));
    memset(&target, 0, sizeof(target));
    if (!alpha_authority_valid(authority) || !alpha_tail_ip(from, &source.sin_addr) ||
        !alpha_tail_ip(dest, &target.sin_addr) || source.sin_addr.s_addr == target.sin_addr.s_addr) return false;
    source.sin_family = AF_INET;
    target.sin_family = AF_INET;
    target.sin_port = htons(ALPHA_BEACON_PORT);
#ifdef _WIN32
    SOCKET fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    if (fd == INVALID_SOCKET) return false;
#else
    int fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    if (fd < 0) return false;
#endif
    char message[160];
    int n = snprintf(message, sizeof(message), "AlphaRemote/1 %s", authority);
    bool sent = bind(fd, (struct sockaddr *)&source, sizeof(source)) == 0 &&
        sendto(fd, message, n, 0, (struct sockaddr *)&target, sizeof(target)) == n;
#ifdef _WIN32
    closesocket(fd);
#else
    close(fd);
#endif
    return sent;
}
#endif

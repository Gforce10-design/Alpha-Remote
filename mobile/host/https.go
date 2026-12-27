package main

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"errors"
	"net"
	"slices"
	"strings"
	"time"

	"tailscale.com/client/local"
	"tailscale.com/ipn/ipnstate"
)

type certificateSource interface {
	CertPair(context.Context, string) ([]byte, []byte, error)
}

// The provider's errors can include the device name, a URL or a DNS
// challenge. Only return a fixed category to the app. Never log the error.
func tlsPhase(err error) string {
	if err == nil {
		return "ready"
	}
	if _, limited := local.RateLimitRetryAfter(err); limited {
		return "cert-limit"
	}
	msg := strings.ToLower(err.Error())
	contains := func(words ...string) bool {
		for _, word := range words {
			if strings.Contains(msg, word) {
				return true
			}
		}
		return false
	}
	switch {
	case errors.Is(err, context.Canceled):
		return "off"
	case contains("rate limited", "rate-limited", "ratelimited", "rate limit", "too many", "retry-after", "429 "):
		return "cert-limit"
	case contains("invalid domain", "invalid sni", "not valid for", "not one of", "hostname mismatch", "doesn't contain"):
		return "cert-name"
	case contains("expired", "not yet valid", "not valid yet", "bad time"):
		return "cert-clock"
	case contains("unknown authority", "untrusted", "unknown ca", "system roots", "certificate verify failed"):
		return "cert-trust"
	case contains("setdns", "dns-01", "challenge", "incorrect txt", "unauthorized", "caa record"):
		return "cert-challenge"
	case contains("no such host", "name resolution", "server misbehaving", "dns lookup", "network is unreachable", "connection refused", "network unreachable", "network is down", "connection reset"):
		return "cert-network"
	case errors.Is(err, context.DeadlineExceeded), contains("timeout", "deadline exceeded", "timed out"):
		return "cert-timeout"
	case contains("tailscalevarroot", "permission denied", "read-only", "operation not permitted", "no such file", "no space left", "acmekey"):
		return "cert-storage"
	case contains("account does not support", "https disabled", "https certificates", "no netmap", "not enabled for"):
		return "https-required"
	case contains("account", "acme.register", "getreg"):
		return "cert-account"
	case contains("order", "acme:", "acme.", "issuing"):
		return "cert-order"
	case contains("embedded https unavailable", "disabled on android", "disabled on ios", "404 not found"):
		return "cert-unavailable"
	case contains("403", "denied", "forbidden", "not authorized"):
		return "cert-denied"
	default:
		return "cert-provider"
	}
}

func certificateName(state *ipnstate.Status) (string, string) {
	if state == nil || state.Self == nil || state.CurrentTailnet == nil ||
		!state.CurrentTailnet.MagicDNSEnabled || len(state.CertDomains) == 0 {
		return "", "https-required"
	}
	name := strings.TrimSuffix(state.Self.DNSName, ".")
	if !strings.HasSuffix(name, ".ts.net") || !slices.Contains(state.CertDomains, name) {
		return "", "cert-name"
	}
	return name, ""
}

// Validate the chain and device name in the app's process before any OS
// projection prompt. Only a TLS certificate held in RAM reaches the listener.
// Production passes nil for roots, which selects the system trust store.
func verifiedCertificate(ctx context.Context, source certificateSource, name string, roots *x509.CertPool) (*tls.Certificate, string) {
	ctx, cancel := context.WithTimeout(ctx, 85*time.Second)
	defer cancel()
	cert, key, err := source.CertPair(ctx, name)
	defer clear(key)
	if ctx.Err() != nil {
		return nil, tlsPhase(ctx.Err())
	}
	if err != nil {
		return nil, tlsPhase(err)
	}
	pair, err := tls.X509KeyPair(cert, key)
	if err != nil || len(pair.Certificate) == 0 {
		return nil, "cert-format"
	}
	leaf, err := x509.ParseCertificate(pair.Certificate[0])
	if err != nil {
		return nil, "cert-format"
	}
	if leaf.VerifyHostname(name) != nil || net.ParseIP(name) != nil {
		return nil, "cert-name"
	}
	intermediates := x509.NewCertPool()
	for _, raw := range pair.Certificate[1:] {
		issuer, e := x509.ParseCertificate(raw)
		if e != nil {
			return nil, "cert-format"
		}
		intermediates.AddCert(issuer)
	}
	_, err = leaf.Verify(x509.VerifyOptions{DNSName: name, Roots: roots, Intermediates: intermediates})
	if err != nil {
		return nil, tlsPhase(err)
	}
	pair.Leaf = leaf
	return &pair, "ready"
}

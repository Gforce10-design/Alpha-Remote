package main

import (
	"context"
	"crypto/x509"
	"errors"
	"testing"
)

type fixtureProvider struct{ err error }

func (f fixtureProvider) CertPair(context.Context, string) ([]byte, []byte, error) {
	return nil, nil, f.err
}

func TestHTTPSPreparation(t *testing.T) {
	for message, want := range map[string]string{
		"429 too many certificates":                        "cert-limit",
		"certificate signed by unknown authority":          "cert-trust",
		"ACME: authorization failed: incorrect TXT record": "cert-challenge",
		"acme.GetReg: no such host":                        "cert-network",
		"open: permission denied":                          "cert-storage",
		"context deadline exceeded":                        "cert-timeout",
		"invalid domain":                                   "cert-name",
		"certificate has expired":                          "cert-clock",
		"failed to create account":                         "cert-account",
		"order rejected":                                   "cert-order",
		"account does not support getting TLS certs":       "https-required",
		"unexpected provider response":                     "cert-provider",
	} {
		if checkHTTPS(t.Context(), fixtureProvider{errors.New(message)}, "test.example.ts.net", nil) != want {
			t.Errorf("expected safe status %s", want)
		}
	}
	if checkHTTPS(t.Context(), fixtureProvider{}, "test.example.ts.net", nil) != "cert-format" {
		t.Fatal("missing certificate accepted")
	}
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	if checkHTTPS(ctx, fixtureProvider{}, "test.example.ts.net", nil) != "off" {
		t.Fatal("cancelled certificate became active")
	}
}

func checkHTTPS(ctx context.Context, source certificateSource, name string, roots *x509.CertPool) string {
	_, phase := verifiedCertificate(ctx, source, name, roots)
	return phase
}

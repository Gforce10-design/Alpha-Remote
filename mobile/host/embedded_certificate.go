package main

import (
	"bytes"
	"context"
	"errors"
	"sync"

	"tailscale.com/ipn/ipnext"
	"tailscale.com/ipn/ipnlocal"
	"tailscale.com/tsd"
	"tailscale.com/tsnet"
	"tailscale.com/types/logger"
)

// tsnet's LocalAPI cert route is desktop-only. For our embedded node, ask
// Tailscale's own in-process HTTPS provider to issue its own certificate.
// No network route for certificate access is registered by this extension.
// GetCertPEM is called after startup, never from an extension callback.
type nodeIssuer interface {
	GetCertPEM(context.Context, string) (*ipnlocal.TLSCertKeyPair, error)
}

const extensionName = "alpharemote-mobile-https"

type nodeHTTPS struct {
	system *tsd.System
	issuer nodeIssuer
}

var providers sync.Map // *tsd.System -> *nodeHTTPS, one per active node

func init() {
	ipnext.RegisterExtension(extensionName, func(_ logger.Logf, backend ipnext.SafeBackend) (ipnext.Extension, error) {
		issuer, ok := backend.(nodeIssuer)
		if !ok {
			return nil, ipnext.SkipExtension
		}
		return &nodeHTTPS{system: backend.Sys(), issuer: issuer}, nil
	})
}

func (*nodeHTTPS) Name() string { return extensionName }
func (provider *nodeHTTPS) Init(ipnext.Host) error {
	providers.Store(provider.system, provider)
	return nil
}
func (provider *nodeHTTPS) Shutdown() error {
	providers.CompareAndDelete(provider.system, provider)
	return nil
}

type selfCertificate struct {
	server *tsnet.Server
	name   string
}

func (self selfCertificate) CertPair(ctx context.Context, name string) ([]byte, []byte, error) {
	if name == "" || name != self.name || self.server == nil {
		return nil, nil, errors.New("invalid domain")
	}
	entry, available := providers.Load(self.server.Sys())
	if !available {
		return nil, nil, errors.New("embedded HTTPS unavailable")
	}
	pair, err := entry.(*nodeHTTPS).issuer.GetCertPEM(ctx, name)
	if err != nil {
		return nil, nil, err
	}
	if pair == nil {
		return nil, nil, errors.New("certificate unavailable")
	}
	// The provider owns the cache. Give the caller its own short-lived copy.
	return pair.CertPEM, bytes.Clone(pair.KeyPEM), nil
}

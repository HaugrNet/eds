// Package stonetls holds the TLS settings of Tolk for a stone: TLS 1.3 only,
// and the key exchange groups of the stone, the hybrid of ML-KEM-1024 and
// P-384 first (post-quantum, which the stone offers) and P-384 after it. A
// stone behind a proxy which offers X25519 only (a CDN, a default Caddy) is
// refused, as is one which speaks TLS 1.2: the proxy of the stone must be set
// to TLS 1.3 and P-384 (RUNNING.md). Go does not make the TLS 1.3 cipher
// suites configurable, so none is set.
package stonetls

import (
	"crypto/tls"
	"net/http"
)

// Config returns a fresh TLS configuration for a connection to a stone.
func Config() *tls.Config {
	return &tls.Config{
		MinVersion:       tls.VersionTLS13,
		CurvePreferences: []tls.CurveID{tls.SecP384r1MLKEM1024, tls.CurveP384},
	}
}

// Transport returns a transport for the HTTP clients of Tolk: a clone of the
// default transport, so the proxy of the environment (HTTPS_PROXY, NO_PROXY)
// and HTTP/2 stay, with the TLS settings of Config.
func Transport() *http.Transport {
	transport, ok := http.DefaultTransport.(*http.Transport)
	if ok {
		transport = transport.Clone()
	} else {
		// Another package replaced the default transport: a fresh one, with the proxy of the environment and HTTP/2.
		transport = &http.Transport{Proxy: http.ProxyFromEnvironment, ForceAttemptHTTP2: true}
	}
	transport.TLSClientConfig = Config()
	return transport
}

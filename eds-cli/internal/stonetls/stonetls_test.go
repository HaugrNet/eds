package stonetls

import (
	"crypto/tls"
	"crypto/x509"
	"io"
	"log"
	"net/http"
	"net/http/httptest"
	"testing"
)

// serve starts an HTTPS server with the TLS settings given and returns it and
// a Config of Tolk which trusts its certificate (the only thing changed in it).
func serve(t *testing.T, server *tls.Config) (*httptest.Server, *tls.Config) {
	t.Helper()
	srv := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_, _ = w.Write([]byte("ok"))
	}))
	srv.TLS = server
	srv.Config.ErrorLog = log.New(io.Discard, "", 0)
	srv.StartTLS()
	t.Cleanup(srv.Close)
	roots := x509.NewCertPool()
	roots.AddCert(srv.Certificate())
	config := Config()
	config.RootCAs = roots
	return srv, config
}

func get(srv *httptest.Server, config *tls.Config) error {
	client := &http.Client{Transport: &http.Transport{TLSClientConfig: config}}
	defer client.CloseIdleConnections()
	response, err := client.Get(srv.URL)
	if err == nil {
		_ = response.Body.Close()
	}
	return err
}

func TestConfigIsTLS13WithTheBaselineGroups(t *testing.T) {
	config := Config()
	if config.MinVersion != tls.VersionTLS13 {
		t.Fatalf("MinVersion = %#x, want TLS 1.3", config.MinVersion)
	}
	want := []tls.CurveID{tls.SecP384r1MLKEM1024, tls.CurveP384}
	if len(config.CurvePreferences) != len(want) || config.CurvePreferences[0] != want[0] || config.CurvePreferences[1] != want[1] {
		t.Fatalf("CurvePreferences = %v, want %v", config.CurvePreferences, want)
	}
	// A fresh value each time: a caller may change its own.
	config.CurvePreferences[0] = tls.X25519
	if Config().CurvePreferences[0] != tls.SecP384r1MLKEM1024 {
		t.Fatal("Config shares its curve list between calls")
	}
}

func TestStoneServerOfTheBaselineIsReached(t *testing.T) {
	for name, groups := range map[string][]tls.CurveID{
		"P-384":                 {tls.CurveP384},
		"ML-KEM-1024 and P-384": {tls.SecP384r1MLKEM1024, tls.CurveP384},
	} {
		srv, config := serve(t, &tls.Config{MinVersion: tls.VersionTLS13, CurvePreferences: groups})
		if err := get(srv, config); err != nil {
			t.Errorf("%s: %v", name, err)
		}
	}
}

func TestStoneServerOfAnOlderProtocolIsRefused(t *testing.T) {
	srv, config := serve(t, &tls.Config{MaxVersion: tls.VersionTLS12})
	if err := get(srv, config); err == nil {
		t.Fatal("a TLS 1.2 server was reached")
	}
	// The same server is reached by a client which allows TLS 1.2: the refusal is the version.
	config.MinVersion = tls.VersionTLS12
	if err := get(srv, config); err != nil {
		t.Fatalf("the control: %v", err)
	}
}

func TestStoneServerWithGroupsOutsideTheBaselineIsRefused(t *testing.T) {
	for name, groups := range map[string][]tls.CurveID{
		"X25519":         {tls.X25519},
		"P-256":          {tls.CurveP256},
		"X25519MLKEM768": {tls.X25519MLKEM768},
	} {
		srv, config := serve(t, &tls.Config{MinVersion: tls.VersionTLS13, CurvePreferences: groups})
		if err := get(srv, config); err == nil {
			t.Errorf("%s: a server with only this group was reached", name)
		}
		// The control: the same server is reached with the group in the client's list.
		config.CurvePreferences = groups
		if err := get(srv, config); err != nil {
			t.Errorf("%s: the control: %v", name, err)
		}
	}
}

func TestTransportKeepsTheProxyAndHTTP2OfTheDefaultTransport(t *testing.T) {
	transport := Transport()
	if transport == http.DefaultTransport.(*http.Transport) {
		t.Fatal("Transport is the shared default transport")
	}
	if transport.Proxy == nil {
		t.Error("Transport lost the proxy of the environment (HTTPS_PROXY, NO_PROXY)")
	}
	if !transport.ForceAttemptHTTP2 {
		t.Error("Transport lost HTTP/2")
	}
	if transport.TLSClientConfig == nil || transport.TLSClientConfig.MinVersion != tls.VersionTLS13 || transport.TLSClientConfig.CurvePreferences[0] != tls.SecP384r1MLKEM1024 {
		t.Errorf("Transport has not the stone TLS settings: %+v", transport.TLSClientConfig)
	}
	if shared := http.DefaultTransport.(*http.Transport).TLSClientConfig; shared != nil && shared.MinVersion == tls.VersionTLS13 {
		t.Error("the default transport was changed")
	}
}

func TestTransportDoesNotPanicWhenTheDefaultTransportIsNotATransport(t *testing.T) {
	saved := http.DefaultTransport
	http.DefaultTransport = roundTripper{}
	defer func() { http.DefaultTransport = saved }()

	transport := Transport()
	if transport.Proxy == nil || !transport.ForceAttemptHTTP2 || transport.TLSClientConfig.MinVersion != tls.VersionTLS13 {
		t.Errorf("the fallback transport is not the stone one: %+v", transport)
	}
}

type roundTripper struct{}

func (roundTripper) RoundTrip(*http.Request) (*http.Response, error) { return nil, nil }

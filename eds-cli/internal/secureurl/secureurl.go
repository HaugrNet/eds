// Package secureurl decides which stone addresses Tolk talks to. A stone's
// address is https (or wss): over plain http (or ws) the passphrase, the
// session and every answer cross the network readable and changeable. The one
// exception is a computer's own address, for development. Anything else
// needs a decision of the person: --insecure-http on the command which
// registers the stone (kept with it), or TOLK_ALLOW_HTTP=true for a run.
package secureurl

import (
	"net"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
)

// EnvAllow is the environment variable which allows plain http for every
// stone in a run.
const EnvAllow = "TOLK_ALLOW_HTTP"

var (
	mu      sync.Mutex
	allowed = map[string]bool{}
)

// Allow records that the person chose plain http for the stones at these
// addresses (the ones registered with --insecure-http).
func Allow(rawURLs ...string) {
	mu.Lock()
	defer mu.Unlock()
	for _, raw := range rawURLs {
		if u, err := url.Parse(raw); err == nil {
			allowed[strings.ToLower(u.Host)] = true
		}
	}
}

// Reset forgets what Allow recorded.
func Reset() {
	mu.Lock()
	defer mu.Unlock()
	clear(allowed)
}

// Loopback reports whether a host is the computer itself: a loopback
// address, or the name localhost, which the hosts file gives. Other names
// under .localhost are not: one which isn't in the hosts file is asked of the
// network's DNS, which may answer with any address.
func Loopback(host string) bool {
	if strings.EqualFold(host, "localhost") {
		return true
	}
	ip := net.ParseIP(host)
	return ip != nil && ip.IsLoopback()
}

// Plain reports whether the address is plain http or ws.
func Plain(u *url.URL) bool {
	scheme := strings.ToLower(u.Scheme)
	return scheme == "http" || scheme == "ws"
}

// Check says whether Tolk may talk to the address: nil for https and wss,
// for the computer itself, and where the person allowed plain http; else an
// error which says why and what to do.
func Check(raw string) error {
	u, err := url.Parse(raw)
	if err != nil {
		return nil // not an address: the caller's own check says so
	}
	return CheckURL(u)
}

// CheckURL is Check for a parsed address.
func CheckURL(u *url.URL) error {
	return checkURL(u, EnvAllows())
}

// CheckDecided is Check with the decision about TOLK_ALLOW_HTTP given, not
// read from this process's environment: the agent lives longer than the run
// which allowed plain http, so it takes the decision of the command which
// asks, for that request only.
func CheckDecided(raw string, plainAllowed bool) error {
	u, err := url.Parse(raw)
	if err != nil {
		return nil // not an address: the caller's own check says so
	}
	return checkURL(u, plainAllowed)
}

func checkURL(u *url.URL, plainAllowed bool) error {
	if !Plain(u) || Loopback(u.Hostname()) || plainAllowed {
		return nil
	}
	mu.Lock()
	chosen := allowed[strings.ToLower(u.Host)]
	mu.Unlock()
	if chosen {
		return nil
	}
	return exit.New(exit.Usage, "%s", i18n.T("%s is plain http: the passphrase and everything which is said would cross the network readable and changeable. Use https. For a stone you trust on a network you trust, register it with --insecure-http, or set TOLK_ALLOW_HTTP=true for a run.", Redact(u)))
}

// EnvAllows reports whether TOLK_ALLOW_HTTP=true allows plain http for this run.
func EnvAllows() bool {
	return strings.EqualFold(strings.TrimSpace(os.Getenv(EnvAllow)), "true")
}

// proxyFor is the decision of the transport and of the websocket dial; a test
// replaces it to check what is made of the answer.
var proxyFor = http.ProxyFromEnvironment

// ProxyOf is the host (and port) of the proxy which the environment sends a
// request to this address through, "" when there is none. It is never the
// user, the password or the error text, which quotes the variable.
func ProxyOf(u *url.URL) string {
	proxy, err := proxyFor(&http.Request{URL: u})
	if err != nil || proxy == nil {
		return ""
	}
	return proxy.Host
}

// Redact is the address without a password in it, for a message.
func Redact(u *url.URL) string {
	copied := *u
	copied.User = nil
	copied.RawQuery, copied.Fragment = "", ""
	return copied.String()
}

// CheckRedirect is for an http.Client: a redirect may not lead from https to
// plain http, nor to a plain address which isn't allowed.
func CheckRedirect(req *http.Request, via []*http.Request) error {
	if len(via) >= 10 {
		return exit.New(exit.Network, "%s", i18n.T("The stone redirected too often."))
	}
	if len(via) > 0 && via[0].URL.Scheme == "https" && Plain(req.URL) {
		return exit.New(exit.Network, "%s", i18n.T("The stone redirected from https to plain http, which Tolk doesn't follow."))
	}
	return CheckURL(req.URL)
}

package secureurl

import (
	"errors"
	"net/http"
	"net/url"
	"testing"
)

func TestCheck(t *testing.T) {
	t.Setenv(EnvAllow, "")
	t.Cleanup(Reset)
	for raw, ok := range map[string]bool{
		"https://eds.example.com/api/v1": true,
		"wss://eds.example.com/socket":   true,
		"http://localhost:18402/api/v1":  true,
		"http://LOCALHOST/api/v1":        true,
		"http://dev.localhost/api/v1":    false,
		"http://127.0.0.1:8080":          true,
		"http://127.1.2.3":               true,
		"http://[::1]:8080/x":            true,
		"ws://localhost/socket":          true,
		"http://203.0.113.9/api/v1":      false,
		"http://eds.example.com":         false,
		"ws://eds.example.com/socket":    false,
		"http://localhost.example.com":   false,
		"http://127.0.0.1.example.com":   false,
		"HTTP://eds.example.com":         false,
		"http://user:pw@eds.example.com": false,
		"::not a url":                    true, // the caller's own check says so
	} {
		if err := Check(raw); (err == nil) != ok {
			t.Errorf("Check(%q) = %v, want ok %v", raw, err, ok)
		}
	}
	err := Check("http://user:pw@eds.example.com/api/v1?x=1")
	if err == nil || contains(err.Error(), "pw") || !contains(err.Error(), "--insecure-http") || !contains(err.Error(), EnvAllow) {
		t.Errorf("the message: %v", err)
	}
}

func contains(s, sub string) bool {
	for i := 0; i+len(sub) <= len(s); i++ {
		if s[i:i+len(sub)] == sub {
			return true
		}
	}
	return false
}

func TestTheChoiceOfThePerson(t *testing.T) {
	t.Setenv(EnvAllow, "")
	t.Cleanup(Reset)
	if Check("http://203.0.113.9/api/v1") == nil {
		t.Fatal("plain http was allowed")
	}
	Allow("http://203.0.113.9/api/v1", "::bad")
	if err := Check("http://203.0.113.9/api/v1"); err != nil {
		t.Errorf("the chosen address: %v", err)
	}
	if Check("http://203.0.113.10/api/v1") == nil {
		t.Error("another address was allowed with it")
	}
	Reset()
	if Check("http://203.0.113.9/api/v1") == nil {
		t.Error("the choice was kept after Reset")
	}
	for value, ok := range map[string]bool{"true": true, " TRUE ": true, "1": false, "yes": false, "false": false} {
		t.Setenv(EnvAllow, value)
		if err := Check("http://203.0.113.9"); (err == nil) != ok {
			t.Errorf("%s=%q: %v", EnvAllow, value, err)
		}
	}
}

func TestCheckRedirect(t *testing.T) {
	t.Setenv(EnvAllow, "")
	t.Cleanup(Reset)
	request := func(raw string) *http.Request {
		u, _ := url.Parse(raw)
		return &http.Request{URL: u}
	}
	secure := []*http.Request{request("https://eds.example.com/a")}
	if err := CheckRedirect(request("http://localhost/b"), secure); err == nil {
		t.Error("https to plain http, even to this computer, was followed")
	}
	if err := CheckRedirect(request("https://other.example.com/b"), secure); err != nil {
		t.Errorf("https to https: %v", err)
	}
	if err := CheckRedirect(request("http://203.0.113.9/b"), []*http.Request{request("http://localhost/a")}); err == nil {
		t.Error("plain to another plain address was followed")
	}
	if err := CheckRedirect(request("http://localhost/b"), []*http.Request{request("http://localhost/a")}); err != nil {
		t.Errorf("this computer to itself: %v", err)
	}
	if err := CheckRedirect(request("https://eds.example.com/b"), make([]*http.Request, 10)); err == nil {
		t.Error("ten redirects were followed")
	}
}

func TestProxyOfNamesOnlyTheHost(t *testing.T) {
	stone, _ := url.Parse("http://203.0.113.9/api/v1")
	defer func(old func(*http.Request) (*url.URL, error)) { proxyFor = old }(proxyFor)
	secret := "http://user:secret@proxy.example:3128/path"
	proxyFor = func(*http.Request) (*url.URL, error) { return url.Parse(secret) }
	if got := ProxyOf(stone); got != "proxy.example:3128" {
		t.Errorf("ProxyOf = %q, want proxy.example:3128", got)
	}
	proxyFor = func(*http.Request) (*url.URL, error) { return nil, nil }
	if got := ProxyOf(stone); got != "" {
		t.Errorf("no proxy: ProxyOf = %q", got)
	}
	proxyFor = func(*http.Request) (*url.URL, error) { return nil, errors.New("bad " + secret) }
	if got := ProxyOf(stone); got != "" {
		t.Errorf("an error: ProxyOf = %q", got)
	}
}

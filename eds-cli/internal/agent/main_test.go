package agent

import (
	"os"
	"testing"
)

// http.ProxyFromEnvironment reads the proxy variables once per process, so a test cannot set them
// itself: a developer's proxy must not reach the tests, which talk to 0.0.0.0 and loopback.
func TestMain(m *testing.M) {
	for _, name := range []string{"HTTP_PROXY", "http_proxy", "HTTPS_PROXY", "https_proxy"} {
		os.Unsetenv(name)
	}
	os.Exit(m.Run())
}

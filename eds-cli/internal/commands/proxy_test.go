package commands

import (
	"fmt"
	"os"
	"os/exec"
	"runtime"
	"strings"
	"testing"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/agent"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/secureurl"
)

// TestProxyChild is the other half of runProxyChild: it runs one command in a
// process of its own, whose environment the parent chose, and prints what the
// command wrote to stderr. The environment is read once per process by
// http.ProxyFromEnvironment, so t.Setenv in the parent would not be reliable.
func TestProxyChild(t *testing.T) {
	scenario := os.Getenv("TOLK_PROXY_CHILD")
	if scenario == "" {
		t.Skip("only as the child of runProxyChild")
	}
	stone := os.Getenv("TOLK_PROXY_STONE")
	setup(t)
	t.Setenv(secureurl.EnvAllow, "")
	t.Cleanup(secureurl.Reset)
	must(t, "", "init")
	var args []string
	switch scenario {
	case "register":
		args = []string{"register", "stone", "lan", "--url", stone, "--account", "a", "--passphrase-stdin", "--no-check", "--insecure-http"}
	case "register-de":
		args = []string{"--lang", "de", "register", "stone", "lan", "--url", stone, "--account", "a", "--passphrase-stdin", "--no-check", "--insecure-http"}
	case "update":
		must(t, "pass\n", "register", "stone", "lan", "--url", "https://203.0.113.9", "--account", "a", "--passphrase-stdin", "--no-check")
		args = []string{"update", "stone", "lan", "--url", stone, "--insecure-http"}
	case "login":
		must(t, "pass\n", "register", "stone", "lan", "--url", stone, "--account", "a", "--passphrase-stdin", "--no-check", "--insecure-http")
		secureurl.Reset()
		args = []string{"login"}
	}
	_, _, errOut := run("pass\n", args...)
	if scenario == "login" {
		stopTheAgent(t)
	}
	fmt.Printf("<<<%s>>>\n", errOut)
}

// stopTheAgent ends the agent which `tolk login` started, so that no process outlives the test, and
// checks that it did stop: the logout is answered and the socket is gone (the agent removes it
// just after the answer, so it is looked for until a deadline, without a sleep).
func stopTheAgent(t *testing.T) {
	t.Helper()
	path, err := agent.SocketPath()
	if err != nil {
		t.Fatal(err)
	}
	if _, err := os.Lstat(path); err != nil {
		t.Fatalf("login left no agent socket: %v", err)
	}
	code, _, errOut := run("", "logout")
	if code != exit.OK || !strings.Contains(errOut, "Logged out") {
		t.Fatalf("logout: code %d, %q", code, errOut)
	}
	for deadline := time.Now().Add(10 * time.Second); ; runtime.Gosched() {
		if _, err := os.Lstat(path); os.IsNotExist(err) {
			return
		}
		if time.Now().After(deadline) {
			t.Fatalf("the agent's socket %s is still there after logout", path)
		}
	}
}

// runProxyChild runs a scenario with exactly this environment and returns
// what the command wrote to stderr.
func runProxyChild(t *testing.T, scenario, stone string, env ...string) string {
	t.Helper()
	exe, err := os.Executable()
	if err != nil {
		t.Fatal(err)
	}
	cmd := exec.Command(exe, "-test.run=^TestProxyChild$", "-test.count=1")
	cmd.Env = append([]string{"PATH=" + os.Getenv("PATH"), "HOME=" + t.TempDir(), "TOLK_PROXY_CHILD=" + scenario, "TOLK_PROXY_STONE=" + stone}, env...)
	out, err := cmd.CombinedOutput()
	if err != nil {
		t.Fatalf("child %s: %v\n%s", scenario, err, out)
	}
	text := string(out)
	start, end := strings.Index(text, "<<<"), strings.LastIndex(text, ">>>")
	if start < 0 || end < start {
		t.Fatalf("child %s printed no result:\n%s", scenario, text)
	}
	return text[start+3 : end]
}

func TestProxyIsNamedInThePlainHTTPNote(t *testing.T) {
	const withUserinfo = "http://user:secret@127.0.0.1:1"
	const note = "NO_PROXY"
	cases := []struct {
		name, scenario, stone string
		env                   []string
		proxy                 string // the host which must be named, "" for no note
		host                  string // the stone's host which must be named
	}{
		{"register", "register", "http://203.0.113.9", []string{"HTTP_PROXY=" + withUserinfo}, "127.0.0.1:1", "203.0.113.9"},
		{"lowercase variable", "register", "http://203.0.113.9", []string{"http_proxy=" + withUserinfo}, "127.0.0.1:1", "203.0.113.9"},
		{"IPv6 stone", "register", "http://[2001:db8::9]", []string{"HTTP_PROXY=" + withUserinfo}, "127.0.0.1:1", "2001:db8::9"},
		{"update --url", "update", "http://203.0.113.9", []string{"HTTP_PROXY=" + withUserinfo}, "127.0.0.1:1", "203.0.113.9"},
		{"login", "login", "http://203.0.113.9", []string{"HTTP_PROXY=" + withUserinfo}, "127.0.0.1:1", "203.0.113.9"},
		{"CGI ignores the variable", "register", "http://203.0.113.9", []string{"HTTP_PROXY=" + withUserinfo, "REQUEST_METHOD=GET"}, "", ""},
		{"NO_PROXY names the host", "register", "http://203.0.113.9", []string{"HTTP_PROXY=" + withUserinfo, "NO_PROXY=203.0.113.9"}, "", ""},
		{"NO_PROXY names the network", "register", "http://203.0.113.9", []string{"HTTP_PROXY=" + withUserinfo, "NO_PROXY=203.0.113.0/24"}, "", ""},
		{"loopback", "register", "http://127.0.0.1:18402", []string{"HTTP_PROXY=" + withUserinfo}, "", ""},
		{"HTTPS_PROXY does not apply to http", "register", "http://203.0.113.9", []string{"HTTPS_PROXY=" + withUserinfo}, "", ""},
		{"https stone with a proxy set", "register", "https://203.0.113.9", []string{"HTTP_PROXY=" + withUserinfo}, "", ""},
		{"https stone with a lowercase proxy set", "register", "https://203.0.113.9", []string{"http_proxy=" + withUserinfo}, "", ""},
		{"no_proxy names the host", "register", "http://203.0.113.9", []string{"http_proxy=" + withUserinfo, "no_proxy=203.0.113.9"}, "", ""},
		{"no proxy at all", "register", "http://203.0.113.9", nil, "", ""},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			got := runProxyChild(t, tc.scenario, tc.stone, tc.env...)
			for _, secret := range []string{"secret", "user:", "user@"} {
				if strings.Contains(got, secret) {
					t.Errorf("the output holds %q:\n%s", secret, got)
				}
			}
			if tc.proxy == "" {
				if strings.Contains(got, note) || strings.Contains(got, "proxy") {
					t.Errorf("no note expected:\n%s", got)
				}
				return
			}
			if !strings.Contains(got, tc.proxy) || !strings.Contains(got, "(the variable HTTP_PROXY or http_proxy)") ||
				!strings.Contains(got, "add "+tc.host+" to NO_PROXY or no_proxy.") {
				t.Errorf("the note should name %s, both variables, and say to add %s to NO_PROXY or no_proxy:\n%s", tc.proxy, tc.host, got)
			}
		})
	}
}

func TestProxyNoteIsGerman(t *testing.T) {
	for _, variable := range []string{"HTTP_PROXY", "http_proxy"} {
		got := runProxyChild(t, "register-de", "http://203.0.113.9", variable+"=http://127.0.0.1:1")
		if !strings.Contains(got, "127.0.0.1:1") || !strings.Contains(got, "(die Variable HTTP_PROXY oder http_proxy)") ||
			!strings.Contains(got, "nimm 203.0.113.9 in NO_PROXY oder no_proxy auf.") {
			t.Errorf("the German note with %s:\n%s", variable, got)
		}
	}
}

package agent

import (
	"errors"
	"net/url"
	"path/filepath"
	"runtime"
	"slices"
	"sync/atomic"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// The agent outlives the run which set TOLK_ALLOW_HTTP: it never reads the
// variable, and logs in over plain http only for a request whose command
// allowed it.
func TestTheAgentTakesTheDecisionOfTheRequestNotItsEnvironment(t *testing.T) {
	if runtime.GOOS != "linux" {
		t.Skip("0.0.0.0 reaches this computer's listeners on Linux")
	}
	t.Setenv(EnvDir, filepath.Join(t.TempDir(), "agent"))
	// Set in this process, which is the agent's here: it must not count.
	t.Setenv("TOLK_ALLOW_HTTP", "true")
	srv, logins, _ := fakeStone(t)
	u, _ := url.Parse(srv.URL)
	// Not a loopback address by its spelling, so plain http to it needs a decision.
	plain := "http://0.0.0.0:" + u.Port() + "/api/v1"
	container := config.NewContainer()
	container.Default = "lan"
	container.Stones["lan"] = config.Stone{URL: plain, Account: "kim", Passphrase: "secret"}

	listener, err := Listen()
	if err != nil {
		t.Fatal(err)
	}
	server := NewServer(container, 0)
	served := make(chan error, 1)
	go func() { served <- server.Serve(listener) }()
	defer func() {
		_, _ = Ask(Request{Op: "logout"})
		<-served
	}()

	var e *exit.Error
	if _, err := Ask(Request{Op: "session", Stone: "lan"}); !errors.As(err, &e) || e.Code != exit.Usage {
		t.Errorf("without the command's decision: %v, want a refusal", err)
	}
	if n := atomic.LoadInt32(logins); n != 0 {
		t.Fatalf("%d logins over plain http which nobody allowed", n)
	}
	resp, err := Ask(Request{Op: "session", Stone: "lan", AllowHTTP: true})
	if err != nil || resp.Token == "" || atomic.LoadInt32(logins) != 1 {
		t.Errorf("with the command's decision: %+v, %v, %d logins", resp, err, atomic.LoadInt32(logins))
	}
}

// The agent's environment is the command's without what holds for one run.
func TestTheAgentInheritsNothingOfOneRun(t *testing.T) {
	got := agentEnv([]string{"HOME=/home/kim", "TOLK_ALLOW_HTTP=true", "tolk_allow_http=TRUE", "EDS_CLAIM_CODE=ABCD", "TOLK_CONFIG_DIR=/x", "PATH=/bin"})
	if !slices.Equal(got, []string{"HOME=/home/kim", "TOLK_CONFIG_DIR=/x", "PATH=/bin"}) {
		t.Errorf("agent environment: %q", got)
	}
}

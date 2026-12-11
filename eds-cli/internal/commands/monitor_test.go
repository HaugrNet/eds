package commands

import (
	"bytes"
	"context"
	"errors"
	"io"
	"os"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/agent"
	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
	"github.com/HaugrNet/eds/eds-cli/internal/status"
)

// withTerminal runs a command line as if standard input and output were a terminal.
func withTerminal(args ...string) (int, string, string) {
	var out, errOut bytes.Buffer
	code := Run(args, &Env{In: strings.NewReader(""), Out: &out, Err: &errOut, StdinTTY: true, StdoutTTY: true, ErrTTY: true})
	return code, out.String(), errOut.String()
}

// 15: 'tolk monitor' needs a terminal and says where to go instead; 'tolk stones' still lists the stones.
func TestMonitorNeedsATerminal(t *testing.T) {
	world(t)
	t.Setenv("TERM", "xterm-256color")
	for _, c := range []struct {
		what string
		run  func() (int, string, string)
	}{
		{"a pipe", func() (int, string, string) { return run("", "monitor") }},
		{"a pipe in, a terminal out", func() (int, string, string) {
			var out, errOut bytes.Buffer
			code := Run([]string{"monitor"}, &Env{In: strings.NewReader(""), Out: &out, Err: &errOut, StdoutTTY: true})
			return code, out.String(), errOut.String()
		}},
		{"JSON", func() (int, string, string) { return withTerminal("monitor", "--output", "json") }},
	} {
		code, out, errOut := c.run()
		if code != exit.Usage || !strings.Contains(errOut, "tolk status") || out != "" {
			t.Errorf("%s: code %d, out %q, err %q", c.what, code, out, errOut)
		}
	}
	t.Setenv("TERM", "dumb")
	if code, _, errOut := withTerminal("monitor"); code != exit.Usage || !strings.Contains(errOut, "tolk status") {
		t.Errorf("TERM=dumb: code %d, %q", code, errOut)
	}
	if out := must(t, "", "stones"); !strings.Contains(out, "work") || !strings.Contains(out, "home") {
		t.Errorf("tolk stones: %q", out)
	}
	if code, _, errOut := run("", "monitor", "nobody"); code != exit.Usage {
		t.Errorf("a stone which does not exist, without a terminal: %d, %q", code, errOut)
	}
}

// 23: the help, the manual page and the completion name the verb.
func TestMonitorIsInTheHelpTheManPageAndTheCompletion(t *testing.T) {
	setup(t)
	for _, topic := range [][]string{{"help", "status"}, {"man"}, {"help", "all"}} {
		if out := must(t, "", topic...); !strings.Contains(out, "tolk monitor") || !strings.Contains(out, "100 x 30") {
			t.Errorf("tolk %s does not say what monitor is", strings.Join(topic, " "))
		}
	}
	for _, lang := range []string{"de"} {
		if out := must(t, "", "--lang", lang, "man"); !strings.Contains(out, "tolk monitor") || !strings.Contains(out, "Terminal") {
			t.Errorf("the manual page in %s lacks monitor", lang)
		}
	}
	got := completeWords([]string{"mon"}, func() []string { return nil })
	if len(got) != 1 || got[0] != "monitor" {
		t.Errorf("completion of mon: %v", got)
	}
	if got := completeWords([]string{"monitor", ""}, func() []string { return []string{"home", "work"} }); len(got) != 2 {
		t.Errorf("the stones are completed after monitor: %v", got)
	}
}

// watchAccess is an Access which fails nothing by itself but records what the view does: it has three stones, one with
// a status key, one with an account and none of the two.
type watchAccess struct {
	mu       sync.Mutex
	stones   []agent.StoneInfo
	secrets  map[string][2]string // url and key by name
	sessions []string
	logins   map[string]func(ctx context.Context) (string, error)
}

func (a *watchAccess) Stones() ([]agent.StoneInfo, map[string][]string, error) {
	return a.stones, nil, nil
}

func (a *watchAccess) Secrets(name string) (string, string, error) {
	return a.secrets[name][0], a.secrets[name][1], nil
}

func (a *watchAccess) Session(ctx context.Context, name string, _ bool) (string, string, error) {
	a.mu.Lock()
	a.sessions = append(a.sessions, name)
	a.mu.Unlock()
	token, err := a.logins[name](ctx)
	return a.secrets[name][0], token, err
}

func (a *watchAccess) Close() {}

type guarded struct {
	mu  sync.Mutex
	buf bytes.Buffer
}

func (g *guarded) Write(p []byte) (int, error) {
	g.mu.Lock()
	defer g.mu.Unlock()
	return g.buf.Write(p)
}

func asked(stone *fakestone.Stone) bool {
	for _, request := range stone.Requests() {
		if strings.Contains(request, "/status") {
			return true
		}
	}
	return false
}

// 16: with a keyed stone, a stone read by the session of its account and a stone with neither, the view logs in only for the
// stone with an account and no key, asks the stones, saves nothing in the configuration directory and ends on q. What it does
// NOT prove: that no passphrase is asked. monitorRun is handed an open service and has no way to reach Env.ReadPassword or
// ReadLine (they are only reached by c.service() and c.proof(), which it never calls), so the counter below can not fail by
// construction; that is the design, not a check of it. The keys come from the pipe the view is given, as from the terminal.
func TestMonitorAsksForNothing(t *testing.T) {
	dir := setup(t)
	keyed, account := fakestone.New("admin secret"), fakestone.New("admin secret")
	t.Cleanup(keyed.Close)
	t.Cleanup(account.Close)
	key := keyed.AddStatusKey("ops")
	access := &watchAccess{
		stones: []agent.StoneInfo{{Name: "keyed", URL: keyed.URL()}, {Name: "account", URL: account.URL(), Account: "admin"}, {Name: "nokey", URL: "http://127.0.0.1:1/api/v1"}},
		secrets: map[string][2]string{
			"keyed": {keyed.URL(), key}, "account": {account.URL(), ""}, "nokey": {"http://127.0.0.1:1/api/v1", ""},
		},
		logins: map[string]func(context.Context) (string, error){
			"account": func(ctx context.Context) (string, error) {
				return client.New(account.URL()).Login(ctx, "admin", "admin secret")
			},
		},
	}

	var prompts atomic.Int32
	c := &command{env: &Env{
		In: strings.NewReader(""), Out: io.Discard, Err: io.Discard, StdinTTY: true, StdoutTTY: true,
		ReadPassword: func(string) (string, error) { prompts.Add(1); return "", errors.New("asked") },
		ReadLine:     func(string) (string, error) { prompts.Add(1); return "", errors.New("asked") },
	}, opts: options{output: "text"}}
	svc := service.NewService(access)
	stones, err := chooseStones(svc, nil)
	if err != nil || len(stones) != 3 {
		t.Fatalf("the stones: %v, %v", stones, err)
	}
	before, _ := os.ReadDir(dir)

	keys, screen := io.Pipe()
	out := &guarded{}
	done := make(chan error, 1)
	go func() {
		list := make([]status.View, len(stones))
		for i, stone := range stones {
			list[i] = *stone
		}
		done <- c.monitorRun(context.Background(), svc, list, keys, out, 100, 30)
	}()
	deadline := time.Now().Add(10 * time.Second)
	for !(asked(keyed) && asked(account)) && time.Now().Before(deadline) {
		time.Sleep(20 * time.Millisecond)
	}
	if !asked(keyed) || !asked(account) {
		t.Fatal("the stones were not asked")
	}
	if _, err := screen.Write([]byte("q")); err != nil {
		t.Fatal(err)
	}
	select {
	case err := <-done:
		if err != nil {
			t.Errorf("the view ended with %v", err)
		}
	case <-time.After(10 * time.Second):
		t.Fatal("the view does not end")
	}
	if prompts.Load() != 0 {
		t.Errorf("the view asked for a passphrase %d times", prompts.Load())
	}
	access.mu.Lock()
	sessions := strings.Join(access.sessions, ",")
	access.mu.Unlock()
	if sessions != "account" {
		t.Errorf("logged in to: %q", sessions)
	}
	after, _ := os.ReadDir(dir)
	if len(before) != len(after) {
		t.Errorf("the view saved something: %d files before, %d after", len(before), len(after))
	}
	if path, err := config.Path(); err == nil {
		if _, err := os.Stat(path); err == nil {
			t.Errorf("a container was written: %s", path)
		}
	}
}

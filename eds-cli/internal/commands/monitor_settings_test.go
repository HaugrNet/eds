package commands

import (
	"bytes"
	"context"
	"io"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/agent"
	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
	"github.com/HaugrNet/eds/eds-cli/internal/status"
)

// What drives the stones view over the real wiring (T8): the view reads and changes the settings of a fake stone through the Configurer
// which 'tolk monitor' passes. The output is watched, so a test waits for what the view drew and never for a time.

type awaiting struct {
	mu      sync.Mutex
	buf     bytes.Buffer
	changed chan struct{}
}

func newAwaiting() *awaiting { return &awaiting{changed: make(chan struct{}, 1)} }

func (a *awaiting) Write(p []byte) (int, error) {
	a.mu.Lock()
	a.buf.Write(p)
	a.mu.Unlock()
	select {
	case a.changed <- struct{}{}:
	default:
	}
	return len(p), nil
}

func (a *awaiting) String() string {
	a.mu.Lock()
	defer a.mu.Unlock()
	return a.buf.String()
}

// await returns when the output holds the text. The deadline turns a view which hangs into a failure, nothing else.
func (a *awaiting) await(t *testing.T, text string) {
	t.Helper()
	deadline := time.After(30 * time.Second)
	for !strings.Contains(a.String(), text) {
		select {
		case <-a.changed:
		case <-deadline:
			t.Fatalf("the view never drew %q:\n%s", text, a.String())
		}
	}
}

// monitorWorld runs the view of the stones of an Access, on a terminal of 100 x 30 without colour, and returns the keys to write, the
// output and the end of the program.
func monitorWorld(t *testing.T, access *watchAccess) (keys io.Writer, out *awaiting, done chan error) {
	t.Helper()
	setup(t)
	t.Setenv("TERM", "dumb")
	svc := service.NewService(access)
	stones, err := chooseStones(svc, nil)
	if err != nil {
		t.Fatal(err)
	}
	views := make([]status.View, len(stones))
	for i, stone := range stones {
		views[i] = *stone
	}
	reader, writer := io.Pipe()
	out, done = newAwaiting(), make(chan error, 1)
	c := &command{env: &Env{In: strings.NewReader(""), Out: io.Discard, Err: io.Discard, StdinTTY: true, StdoutTTY: true}, opts: options{output: "text"}}
	go func() { done <- c.monitorRun(context.Background(), svc, views, reader, out, 100, 30) }()
	t.Cleanup(func() { writer.Close() })
	return writer, out, done
}

func send(t *testing.T, keys io.Writer, text string) {
	t.Helper()
	if _, err := keys.Write([]byte(text)); err != nil {
		t.Fatal(err)
	}
}

func ended(t *testing.T, done chan error) {
	t.Helper()
	select {
	case err := <-done:
		if err != nil {
			t.Errorf("the view ended with %v", err)
		}
	case <-time.After(30 * time.Second):
		t.Fatal("the view does not end")
	}
}

// 28: the view of 'tolk monitor' reads the settings of a stone which the container keeps with an account: s, and the rows of the fake's
// settings are on the screen; the read is with the session of the account and no settings were changed.
func TestMonitorReadsTheSettings(t *testing.T) {
	stone := fakestone.New("admin secret")
	t.Cleanup(stone.Close)
	stone.Set("eds.stream.max.downloads", "16")
	stone.Set("eds.status.load.interval.seconds", "0")
	access := &watchAccess{
		stones:  []agent.StoneInfo{{Name: "account", URL: stone.URL(), Account: "admin"}},
		secrets: map[string][2]string{"account": {stone.URL(), ""}},
		logins: map[string]func(context.Context) (string, error){"account": func(ctx context.Context) (string, error) {
			return client.New(stone.URL()).Login(ctx, "admin", "admin secret")
		}},
	}
	keys, out, done := monitorWorld(t, access)
	out.await(t, "Tolk")
	send(t, keys, "s")
	out.await(t, "eds.stream.max.downloads")
	out.await(t, "eds.session.timeout.minutes")
	// The flag of the setting which the fake holds is on the screen too: the stone gathers no load.
	out.await(t, "gathers no load")
	send(t, keys, "q")
	ended(t, done)
	reads := 0
	for _, request := range stone.Requests() {
		if strings.Contains(request, "/settings") {
			reads++
			if !strings.Contains(request, `"credentialType":"SESSION"`) || strings.Contains(request, `"settings":{`) {
				t.Errorf("the read of the settings: %s", request)
			}
		}
	}
	if reads != 1 {
		t.Errorf("%d reads of the settings", reads)
	}
}

// 28: a stone kept with a status key only: the login is typed in the view, the settings are read and one changed with the PASSPHRASE
// credential, and the agent (any session of the Access) is not used for it; the passphrase is not in what the view drew.
func TestMonitorTypedLoginIsNotTheAgents(t *testing.T) {
	stone := fakestone.New("admin secret")
	t.Cleanup(stone.Close)
	stone.Set("eds.stream.max.downloads", "16")
	key := stone.AddStatusKey("ops")
	access := &watchAccess{
		stones:  []agent.StoneInfo{{Name: "keyed", URL: stone.URL()}},
		secrets: map[string][2]string{"keyed": {stone.URL(), key}},
		logins: map[string]func(context.Context) (string, error){"keyed": func(context.Context) (string, error) {
			t.Error("the view asked the Access (the agent) for a session of a stone with a key only")
			return "", nil
		}},
	}
	keys, out, done := monitorWorld(t, access)
	out.await(t, "Tolk")
	send(t, keys, "s")
	out.await(t, "kept with a status key only")
	send(t, keys, "l")
	out.await(t, "Login to")
	send(t, keys, "admin\r")
	send(t, keys, "admin secret\r")
	out.await(t, "eds.stream.max.downloads")
	send(t, keys, "jj\r\x15"+"9"+"\r") // down to the limit of streams, edit, clear, a 9, to the confirm
	out.await(t, "Send this change?")
	send(t, keys, "y")
	out.await(t, "set eds.stream.max.downloads to 9")
	send(t, keys, "q")
	ended(t, done)
	if stone.Setting("eds.stream.max.downloads") != "9" {
		t.Errorf("the change did not reach the stone: %q", stone.Setting("eds.stream.max.downloads"))
	}
	changes := 0
	for _, request := range stone.Requests() {
		if strings.Contains(request, "/settings") && strings.Contains(request, `"settings":{"eds.stream.max.downloads":"9"}`) {
			changes++
			if !strings.Contains(request, `"credentialType":"PASSPHRASE"`) || strings.Contains(request, "SESSION") {
				t.Errorf("the change: %s", request)
			}
		}
	}
	if changes != 1 {
		t.Errorf("%d changes reached the stone", changes)
	}
	access.mu.Lock()
	sessions := strings.Join(access.sessions, ",")
	access.mu.Unlock()
	if sessions != "" {
		t.Errorf("the Access was asked for sessions: %q", sessions)
	}
	if got := out.String(); strings.Contains(got, "admin secret") {
		t.Error("the passphrase is in what the view drew")
	}
}

package commands

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"strings"
	"testing"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/e2e"
	"github.com/HaugrNet/eds/eds-cli/internal/socket"
)

// passed returns the text of the next signal of the feature location which
// a connection of another member gets.
func passed(t *testing.T, browser *socket.Client) string {
	t.Helper()
	timeout := time.After(10 * time.Second)
	for {
		select {
		case frame := <-browser.Events():
			if frame.Type == client.SocketSignal && frame.Feature == "location" {
				return frame.Signal
			}
		case <-timeout:
			t.Fatal("no signal of the location came")
		}
	}
}

// 'tolk location report --passing': in a room the signal is the JSON as it
// always was; in a chamber it is sealed, and no position crosses the stone.
func TestPassingPositionInARoomAndInAChamber(t *testing.T) {
	work, _ := world(t)
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	must(t, "", "features", "on", "location", "--room", "Projects")
	must(t, "", "room", "new", "work:Vault", "--chamber", "--features", "location")
	must(t, "birgit secret\n", "register", "stone", "birgit", "--url", work.URL(), "--account", "birgit", "--passphrase-stdin")
	must(t, "", "key", "create", "birgit")
	must(t, "", "add", "birgit", "--room", "work:Vault", "--access", "write")
	token, err := client.New(work.URL()).Login(ctx, "birgit", "birgit secret")
	if err != nil {
		t.Fatal(err)
	}
	browser, err := socket.Dial(ctx, work.URL(), token)
	if err != nil {
		t.Fatal(err)
	}
	defer browser.Close()
	for _, room := range []string{"Projects", "Vault"} {
		if _, err := browser.Join(ctx, work.RoomID(room), false); err != nil {
			t.Fatal(err)
		}
	}

	must(t, "", "location", "report", "52.52", "13.405", "--room", "Projects", "--passing")
	var body map[string]any
	if err := json.Unmarshal([]byte(passed(t, browser)), &body); err != nil || body["lat"] != 52.52 || body["lon"] != 13.405 {
		t.Errorf("in a room the signal is the JSON as it was: %v, %v", body, err)
	}

	must(t, "", "location", "report", "52.52", "13.405", "--room", "Vault", "--passing")
	signal := passed(t, browser)
	stored, err := base64.StdEncoding.DecodeString(signal)
	if err != nil || !e2e.IsProtected(stored) {
		t.Errorf("in a chamber the signal is sealed content as Base64: %q, %v", signal, err)
	}
	if strings.Contains(signal, "52.52") || strings.Contains(signal, "{") || strings.Contains(string(stored), "52.52") {
		t.Errorf("a position crossed the stone in a chamber: %q", signal)
	}
}

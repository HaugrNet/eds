package commands

import (
	"context"
	"encoding/json"
	"strings"
	"testing"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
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
// always was; in a chamber Tolk refuses before it opens the socket, and no
// position crosses the stone.
func TestPassingPositionInARoomAndInAChamber(t *testing.T) {
	work, _ := vaultWorld(t)
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	must(t, "", "features", "on", "location", "--room", "Projects")
	token, err := client.New(work.URL()).Login(ctx, "admin", "admin secret")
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

	// Criterion 22: the refusal comes before the socket, so the stone sees no
	// request of the position and no connection joins the room.
	before := len(work.Requests())
	listeners := work.Listeners("Vault")
	code, _, errOut := run("", "location", "report", "52.52", "13.405", "--room", "Vault", "--passing")
	refusedWith(t, "--passing in a chamber", code, errOut, "is a chamber")
	for _, request := range work.Requests()[before:] {
		if strings.Contains(request, "52.52") {
			t.Errorf("a position was sent: %s", request)
		}
	}
	if work.Listeners("Vault") != listeners {
		t.Error("a connection joined the chamber")
	}
	select {
	case frame := <-browser.Events():
		t.Errorf("a position crossed the stone in a chamber: %+v", frame)
	case <-time.After(300 * time.Millisecond):
	}
}

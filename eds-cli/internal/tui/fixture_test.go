package tui

import (
	"flag"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	tea "charm.land/bubbletea/v2"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/format"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/status"
	"github.com/HaugrNet/eds/eds-cli/internal/theme"
)

var update = flag.Bool("update", false, "write the golden files")

// The tests run in UTC, so that the times which are drawn do not depend on the computer.
// What bubbletea says of a panic goes to the standard error, from goroutines which may outlive a test: it is
// pointed at nowhere once, here, and not changed again.
func TestMain(m *testing.M) {
	time.Local = time.UTC
	if null, err := os.OpenFile(os.DevNull, os.O_WRONLY, 0); err == nil {
		os.Stderr = null
	}
	os.Exit(m.Run())
}

// now is the clock of the tests.
var now = time.Date(2026, 12, 1, 12, 10, 0, 0, time.UTC)

var (
	unicodePlain = Profile{Depth: theme.None, Unicode: true}
	asciiPlain   = Profile{Depth: theme.None, Unicode: false}
	unicodeColor = Profile{Depth: theme.True, Unicode: true}
)

// loadSamples are n samples of a stone's load, with values which differ from one sample to the next.
func loadSamples(n int, share, requests float64, without ...string) []client.StatusSample {
	out := make([]client.StatusSample, 0, n)
	for i := 1; i <= n; i++ {
		values := map[string]float64{
			"requests": requests * (1.8 - float64((i+4)%5)/5) * 5, "failed": float64(i % 3), "requestMillis": 4.5 + float64(i%4)*3, "requestMillisMax": 20,
			"databaseMillis": 0.8 + float64(i%2), "accounts": float64(1 + i%4), "connections": float64(i % 3),
			"processShare": min(1, share*(0.8+float64((i+4)%5)/20)), "systemLoad": 1.2 + float64(i%3)/2, "processors": 4,
			"memoryUsed": float64((200 + i%16*4) << 20), "memoryMax": 1 << 30, "threads": 30,
		}
		for _, name := range without {
			delete(values, name)
		}
		out = append(out, client.StatusSample{Sequence: int64(i), Time: "2026-12-01T12:00:00", Values: values})
	}
	return out
}

func daySamples(n int, requests float64) []client.StatusSample {
	out := make([]client.StatusSample, 0, n)
	for i := 1; i <= n; i++ {
		out = append(out, client.StatusSample{Sequence: int64(i), Time: "2026-11-30T12:00:00", Values: map[string]float64{
			"requests": requests * 300, "processShare": 0.2, "accounts": 2, "memoryUsed": 200 << 20, "requestMillis": 5,
		}})
	}
	return out
}

func inventorySamples(used, ceiling float64) []client.StatusSample {
	out := []client.StatusSample{}
	for i := 0; i < 5; i++ {
		out = append(out, client.StatusSample{Sequence: int64(i + 1), Time: fmt.Sprintf("2026-12-01T%02d:00:00", 8+i), Values: map[string]float64{
			"storageUsed": used * (0.8 + float64(i)/20), "storageCeiling": ceiling, "accounts": 12, "circles": 3, "files": 40, "entries": 0, "sessions": 2,
		}})
	}
	return out
}

// answered is a stone which answered 30 seconds before now.
func answered(name, own string, share, requests float64, without ...string) status.View {
	return status.View{
		Name: name, URL: "https://" + name + ".example/api/v1",
		Status: &client.StatusResponse{Name: own, Version: "2.0-TEST", Awake: true, Database: "PostgreSQL", Started: "2026-11-30T08:00:00",
			Load: &client.StatusSeries{Interval: 5}},
		Load: loadSamples(60, share, requests, without...), Inventory: inventorySamples(300<<20, 1<<30), Day: daySamples(288, requests),
		Answered: now.Add(-30 * time.Second),
	}
}

// gone is a stone which answered before and does not now.
func gone(name string) status.View {
	v := answered(name, "", 0.1, 1)
	v.Problem, v.Answered, v.Fails = "does not answer", now.Add(-185*time.Second), 3
	return v
}

func fixture() []status.View {
	return []status.View{answered("bravo", "Bravo stone", 0.30, 4), gone("charlie"), answered("alpha", "Alpha stone", 0.93, 12)}
}

// testModel is a model of a size, with the clock stopped and no waiting.
func testModel(t *testing.T, w, h int, profile Profile, views ...status.View) *stonesModel {
	t.Helper()
	i18n.Set("en")
	m := newStones(Options{Stones: views, Profile: profile, Palette: "rune", Dark: true, Locale: format.Locale{Language: "en", Region: "GB", Clock: "24"},
		Now: func() time.Time { return now }})
	m.after = func(time.Duration, tea.Msg) tea.Cmd { return nil }
	m.Update(tea.WindowSizeMsg{Width: w, Height: h})
	return m
}

func key(text string) tea.KeyPressMsg {
	switch text {
	case "esc":
		return tea.KeyPressMsg{Code: tea.KeyEscape}
	case "up":
		return tea.KeyPressMsg{Code: tea.KeyUp}
	case "down":
		return tea.KeyPressMsg{Code: tea.KeyDown}
	case "pgdown":
		return tea.KeyPressMsg{Code: tea.KeyPgDown}
	case "ctrl+c":
		return tea.KeyPressMsg{Code: 'c', Mod: tea.ModCtrl}
	}
	return tea.KeyPressMsg{Code: []rune(text)[0], Text: text}
}

// press sends a key and returns what the model asks for.
func press(m *stonesModel, text string) tea.Cmd {
	_, cmd := m.Update(key(text))
	return cmd
}

func lines(screen string) []string { return strings.Split(screen, "\n") }

// golden compares a screen with a file in testdata, or writes it with -update.
func golden(t *testing.T, name, screen string) {
	t.Helper()
	path := filepath.Join("testdata", name)
	if *update {
		if err := os.MkdirAll("testdata", 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(path, []byte(screen+"\n"), 0o644); err != nil {
			t.Fatal(err)
		}
		return
	}
	want, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if string(want) != screen+"\n" {
		t.Errorf("%s differs from the screen (run with -update and review the diff):\n%s", name, screen)
	}
}

// scheduled records what the model waits for.
type scheduled struct {
	after time.Duration
	msg   tea.Msg
}

func recording(m *stonesModel) *[]scheduled {
	var out []scheduled
	m.after = func(d time.Duration, msg tea.Msg) tea.Cmd {
		out = append(out, scheduled{d, msg})
		return nil
	}
	return &out
}

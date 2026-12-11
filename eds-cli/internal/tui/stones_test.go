package tui

import (
	"context"
	"math"
	"os"
	"reflect"
	"regexp"
	"strings"
	"sync"
	"testing"
	"time"

	tea "charm.land/bubbletea/v2"
	"github.com/charmbracelet/x/ansi"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/status"
)

// checkShape fails unless the screen is h lines of w cells.
func checkShape(t *testing.T, what, screen string, w, h int) {
	t.Helper()
	all := lines(screen)
	if len(all) != h {
		t.Errorf("%s: %d lines, want %d", what, len(all), h)
	}
	for i, line := range all {
		if got := width(line); got != w {
			t.Errorf("%s: line %d is %d cells wide, want %d: %q", what, i, got, w, line)
		}
	}
}

// 1, 3: the stones in a table and the panels of the selected one, at the smallest size, drawn
// with braille and with ASCII; the goldens are looked at by a person after every change.
func TestMonitorGolden100x30(t *testing.T) {
	// The stone which is near its limits is selected: charlie, which is gone, is first, then alpha.
	selecting := func(profile Profile) string {
		m := testModel(t, 100, 30, profile, fixture()...)
		press(m, "j")
		return m.render()
	}
	braille := selecting(unicodePlain)
	checkShape(t, "braille", braille, 100, 30)
	golden(t, "monitor_100x30_braille.golden", braille)
	ascii := selecting(asciiPlain)
	checkShape(t, "ascii", ascii, 100, 30)
	golden(t, "monitor_100x30_ascii.golden", ascii)

	// A row for each stone with its level mark, state, people, req/s, processors, memory and storage.
	for _, want := range []string{"!! o Alpha stone (alpha)", "x charlie", "o Bravo stone (bravo)", "93 %", "248 MB", "29.3%", "Storage", "People", "Req/s", "CPU", "Memory"} {
		if !strings.Contains(braille, want) {
			t.Errorf("the screen lacks %q:\n%s", want, braille)
		}
	}
}

// 2: the stones which are gone come first, then the busiest; the selection stays on its stone.
func TestGoneFirstThenBusiest(t *testing.T) {
	m := testModel(t, 100, 30, unicodePlain, fixture()...)
	names := func() []string {
		var out []string
		for _, r := range m.rows {
			out = append(out, r.view.Name)
		}
		return out
	}
	if got := strings.Join(names(), " "); got != "charlie alpha bravo" {
		t.Fatalf("the order: %s", got)
	}
	press(m, "j")
	if m.sel != "alpha" {
		t.Fatalf("selected %s", m.sel)
	}
	// Bravo gets busier than alpha, charlie answers again: the order changes, the selection does not.
	busy := answered("bravo", "Bravo stone", 0.97, 4)
	m.Update(stoneMsg{name: "bravo", view: busy})
	back := answered("charlie", "", 0.01, 1)
	m.Update(stoneMsg{name: "charlie", view: back})
	if got := strings.Join(names(), " "); got != "bravo alpha charlie" {
		t.Errorf("the order after: %s", got)
	}
	if m.sel != "alpha" || m.selected() != 1 {
		t.Errorf("the selection moved to %s at %d", m.sel, m.selected())
	}
}

// 3: six panels in two columns up to 149 cells, three from 150; every line as wide as the screen.
func TestPanelsFollowTheSize(t *testing.T) {
	titles := []string{"Requests per second", "People active", "Processors", "Memory", "Time a request takes", "Storage"}
	for _, size := range []struct{ w, h, cols int }{{100, 30, 2}, {140, 40, 2}, {149, 35, 2}, {150, 35, 3}, {200, 50, 3}} {
		for _, profile := range []Profile{unicodePlain, asciiPlain} {
			screen := testModel(t, size.w, size.h, profile, fixture()...).render()
			checkShape(t, "size", screen, size.w, size.h)
			g := testModel(t, size.w, size.h, profile, fixture()...).geometry()
			if g.cols != size.cols {
				t.Errorf("%dx%d: %d columns, want %d", size.w, size.h, g.cols, size.cols)
			}
			// The first line of the panels has one corner for each column.
			corner := "╭"
			if !profile.Unicode {
				corner = "+-"
			}
			first := lines(screen)[g.panelsY]
			if got := strings.Count(first, corner); got != size.cols {
				t.Errorf("%dx%d: %d panels in a line: %s", size.w, size.h, got, first)
			}
			for _, title := range titles {
				if !strings.Contains(screen, title) {
					t.Errorf("%dx%d lacks the panel %q", size.w, size.h, title)
				}
			}
		}
	}
	// The values are in the panels: requests and failures, people, host load, memory, database time, full date.
	screen := testModel(t, 140, 40, unicodePlain, fixture()...).render()
	for _, want := range []string{"Refused or failed", "Connections", "Load of the host", "Answer of the database", "Threads"} {
		if !strings.Contains(screen, want) {
			t.Errorf("the panels lack %q", want)
		}
	}
}

// 4: d shows the day, the graph has all 288 steps of it, and d shows the recent load again.
func TestDayShowsAllSteps(t *testing.T) {
	// A day which is quiet but for its first step: that step is in the graph, though 288 are more than it is wide.
	day := daySamples(288, 1)
	day[0].Values["requests"] = 100000
	v := answered("alpha", "Alpha", 0.3, 1)
	v.Day = day
	m := testModel(t, 100, 30, unicodePlain, v)
	recent := m.render()
	press(m, "d")
	days := m.render()
	checkShape(t, "day", days, 100, 30)
	if !m.day || days == recent || !strings.Contains(days, "Day") {
		t.Errorf("the day is not shown")
	}
	// The graph of the requests, drawn alone: the spike of the first step stands in the first cell.
	steps := m.series(&m.find("alpha").view, "requests", true)
	if len(steps) != 288 {
		t.Fatalf("%d steps of the day", len(steps))
	}
	dots := func(rows []string, cell int) (n int) {
		for _, row := range rows {
			for mask := []rune(row)[cell] - 0x2800; mask != 0; mask &= mask - 1 {
				n++
			}
		}
		return n
	}
	top := 100000 / 300.0
	binned, cut := graph(steps, 46, 3, top, true, true), graph(steps, 46, 3, top, true, false)
	if dots(binned, 0) <= 2 || dots(binned, 10) != 2 {
		t.Errorf("the first step is not in the graph, or a quiet step is as high: %d and %d dots\n%s", dots(binned, 0), dots(binned, 10), strings.Join(binned, "\n"))
	}
	// Without binning the first step would have been cut off, as the recent view cuts what is older than its width.
	if dots(cut, 0) != 2 {
		t.Errorf("the first step is in a graph which should have cut it: %d dots", dots(cut, 0))
	}
	press(m, "d")
	if m.day || m.render() != recent {
		t.Errorf("d does not go back")
	}
}

// 5: a measure which the stone does not tell is a gap, shown as a dash, and never 0.
func TestUnknownMeasure(t *testing.T) {
	none := answered("alpha", "Alpha", 0.5, 4, "processShare", "systemLoad", "databaseMillis")
	m := testModel(t, 100, 30, unicodePlain, none)
	screen := m.render()
	row := lines(screen)[m.geometry().firstRow]
	if !strings.Contains(row, "–") || strings.Contains(row, "0 %") {
		t.Errorf("the table row of a stone without processShare: %q", row)
	}
	g := m.geometry()
	panel := strings.Join(lines(screen)[g.panelsY:], "\n")
	for _, want := range []string{"Stone's processors -", "Load of the host -", "Answer of the database -"} {
		if !strings.Contains(panel, want) {
			t.Errorf("the panels lack %q:\n%s", want, panel)
		}
	}
	if strings.Contains(panel, "Stone's processors 0") || strings.Contains(panel, "database 0") {
		t.Errorf("a missing measure is 0:\n%s", panel)
	}
	// The graph of what is unknown is all gaps; a measure which is 0 has its lowest mark.
	spec := m.specs(&m.rows[0].view)[2]
	for _, line := range graph(spec.values, 20, 2, 1, true, false) {
		if strings.Trim(line, "\u2800") != "" {
			t.Errorf("a gap is drawn: %q", line)
		}
	}
	zero := graph([]float64{0, 0, math.NaN(), 0}, 2, 1, 1, true, false)
	if zero[0] != "⣀⢀" {
		t.Errorf("0 is the lowest dot and a gap is empty: %q", zero[0])
	}
	asciiGap := graph([]float64{math.NaN(), 0}, 2, 1, 1, false, false)
	if asciiGap[0] != " ." {
		t.Errorf("ASCII gap and zero: %q", asciiGap[0])
	}
}

// answers is an ask for tests: it counts the asks of each stone, and a stone can be made to hang.
type answers struct {
	mu      sync.Mutex
	asked   map[string]int
	hang    map[string]chan struct{}
	started chan string
}

func newAnswers() *answers {
	return &answers{asked: map[string]int{}, hang: map[string]chan struct{}{}, started: make(chan string, 100)}
}

func (a *answers) ask(ctx context.Context, name string, since int64, history bool) (*client.StatusResponse, error) {
	a.mu.Lock()
	a.asked[name]++
	wait := a.hang[name]
	a.mu.Unlock()
	a.started <- name
	if wait != nil {
		<-wait // does not heed its context
	}
	return &client.StatusResponse{Name: strings.ToUpper(name), Version: "2.0-TEST", Awake: true,
		Load: &client.StatusSeries{Interval: 5, Samples: loadSamples(3, 0.2, 1)[:]}}, nil
}

func (a *answers) count(name string) int {
	a.mu.Lock()
	defer a.mu.Unlock()
	return a.asked[name]
}

// 6: every stone has its own command and at most one ask is out; a stone which hangs does not hold the others.
func TestOneSlowStoneDoesNotBlock(t *testing.T) {
	a := newAnswers()
	hang := make(chan struct{})
	a.hang["bravo"] = hang
	defer close(hang)
	m := testModel(t, 100, 30, unicodePlain, status.View{Name: "alpha"}, status.View{Name: "bravo"})
	m.opts.Ask, m.timeout = a.ask, time.Minute
	ticks := recording(m)
	cmds := m.refresh()
	if len(cmds) != 2 {
		t.Fatalf("%d commands for 2 stones", len(cmds))
	}
	// Bravo's ask hangs in a goroutine of its own; alpha's is run here and answers.
	results := make(chan tea.Msg, 4)
	for _, cmd := range cmds {
		go func() { results <- cmd() }()
	}
	<-a.started // both stones have been asked, one each
	<-a.started
	msg := <-results
	if got := msg.(stoneMsg).name; got != "alpha" {
		t.Fatalf("the first answer is %s's", got)
	}
	m.Update(msg)
	if m.find("alpha").view.Status == nil || m.find("alpha").inFlight || !m.find("bravo").inFlight {
		t.Fatalf("alpha: %+v, bravo in flight: %v", m.find("alpha").view.Status, m.find("bravo").inFlight)
	}
	if len(*ticks) != 1 || (*ticks)[0].after != 5*time.Second {
		t.Fatalf("alpha is asked again at its interval: %+v", *ticks)
	}
	// Alpha's next ask comes at its interval, while bravo's is still out: bravo is not asked twice.
	_, next := m.Update((*ticks)[0].msg)
	if next == nil {
		t.Fatal("alpha was not asked again")
	}
	m.Update(next())
	press(m, "r")
	if a.count("alpha") < 2 || a.count("bravo") != 1 {
		t.Errorf("asks: alpha %d, bravo %d", a.count("alpha"), a.count("bravo"))
	}
	// A render of the screen while bravo hangs shows alpha's numbers.
	if !strings.Contains(m.render(), "ALPHA (alpha)") {
		t.Errorf("alpha is not shown:\n%s", m.render())
	}
}

// A call which hangs and does not heed its context is given up at the deadline.
func TestAskIsGivenUpAtTheDeadline(t *testing.T) {
	a := newAnswers()
	hang := make(chan struct{})
	a.hang["alpha"] = hang
	defer close(hang)
	m := testModel(t, 100, 30, unicodePlain, status.View{Name: "alpha", Status: &client.StatusResponse{Version: "1"}, Answered: now.Add(-time.Minute)})
	m.opts.Ask, m.timeout = a.ask, 50*time.Millisecond
	cmds := m.refresh()
	msg := cmds[0]()
	got := msg.(stoneMsg).view
	if got.Problem != "does not answer" || got.Fails != 1 || got.Status == nil {
		t.Errorf("after the deadline: %q, %d fails", got.Problem, got.Fails)
	}
}

// A stone which was given up on stays "in flight" until its call returns: it shows as gone, is not asked again by r or by
// a tick, and is asked again (after its backoff) only once the call has returned.
func TestGivenUpAskIsNotOverlapped(t *testing.T) {
	a := newAnswers()
	hang := make(chan struct{})
	a.hang["alpha"] = hang
	m := testModel(t, 100, 30, unicodePlain, status.View{Name: "alpha", Status: &client.StatusResponse{Version: "1"}, Answered: now.Add(-time.Minute)})
	m.opts.Ask, m.timeout = a.ask, 50*time.Millisecond
	ticks := recording(m)
	given := m.refresh()[0]()
	_, wait := m.Update(given)
	r := m.find("alpha")
	if !r.gone() || !r.inFlight || wait == nil || len(*ticks) != 0 {
		t.Fatalf("after the deadline: gone %v, in flight %v, ticks %d", r.gone(), r.inFlight, len(*ticks))
	}
	if cmd := press(m, "r"); cmd != nil {
		t.Error("r asked a stone whose call is still out")
	}
	if _, cmd := m.Update(tickMsg{name: "alpha", gen: r.gen}); cmd != nil {
		t.Error("a tick asked a stone whose call is still out")
	}
	released := make(chan tea.Msg, 1)
	go func() { released <- wait() }()
	select {
	case <-released:
		t.Fatal("released before the call returned")
	case <-time.After(30 * time.Millisecond):
	}
	close(hang)
	msg := <-released
	m.Update(msg)
	if r.inFlight || len(*ticks) != 1 || (*ticks)[0].after != 10*time.Second {
		t.Errorf("after the release: in flight %v, ticks %+v", r.inFlight, *ticks)
	}
	if _, cmd := m.Update((*ticks)[0].msg); cmd == nil {
		t.Error("the stone is not asked after the release")
	}
}

// A panic in the call of an ask (a goroutine of its own, outside Bubble Tea's recovery) is a problem of that stone, not a
// crash; the panics of Update are still a panic (TestRunPanics).
func TestPanicInAnAskIsTheStonesProblem(t *testing.T) {
	m := testModel(t, 100, 30, unicodePlain, answered("alpha", "Alpha", 0.4, 4))
	m.opts.Ask = func(context.Context, string, int64, bool) (*client.StatusResponse, error) { panic("the ask broke") }
	msg := m.refresh()[0]().(stoneMsg)
	if !strings.Contains(msg.view.Problem, "the ask broke") || msg.view.Fails != 1 || msg.view.Status == nil || msg.late != nil {
		t.Errorf("a panic in an ask: %q, %d fails", msg.view.Problem, msg.view.Fails)
	}
	m.Update(msg)
	if !m.find("alpha").gone() || m.find("alpha").inFlight {
		t.Error("the stone is not shown as gone and free for the next ask")
	}
}

// 17: a stone is asked at its own interval, but not more often than every second.
func TestNextDelay(t *testing.T) {
	for _, c := range []struct {
		interval float64
		previous time.Duration
		failed   bool
		want     time.Duration
	}{
		{5, 0, false, 5 * time.Second}, {0.2, 0, false, time.Second}, {60, 0, false, time.Minute}, {1, 0, false, time.Second},
		{5, 0, true, 10 * time.Second}, {5, 10 * time.Second, true, 20 * time.Second}, {5, 20 * time.Second, true, 30 * time.Second},
		{5, 30 * time.Second, true, 30 * time.Second}, {5, 30 * time.Second, false, 5 * time.Second}, {1, 0, true, 2 * time.Second},
	} {
		if got := nextDelay(c.interval, c.previous, c.failed); got != c.want {
			t.Errorf("nextDelay(%v, %v, %v) = %v, want %v", c.interval, c.previous, c.failed, got, c.want)
		}
	}
	// The interval is the stone's own.
	v := answered("alpha", "", 0.1, 1)
	v.Status.Load.Interval = 7
	if v.Interval() != 7 {
		t.Errorf("the stone's interval: %v", v.Interval())
	}
	m := testModel(t, 100, 30, unicodePlain, v)
	ticks := recording(m)
	m.Update(stoneMsg{name: "alpha", view: v})
	if len(*ticks) != 1 || (*ticks)[0].after != 7*time.Second {
		t.Errorf("scheduled: %+v", *ticks)
	}
}

// 7: a stone which fails keeps its numbers and shows x, why, and when it last answered; it backs off to 30
// seconds and starts again at its interval when it answers; a stone which never answered says so; asleep is z.
func TestFailureShowsGoneAndBacksOff(t *testing.T) {
	good := answered("alpha", "Alpha", 0.4, 4)
	m := testModel(t, 100, 30, unicodePlain, good, answered("bravo", "Bravo", 0.1, 1))
	ticks := recording(m)
	failing := func(v status.View) status.View {
		v.Problem, v.Fails = "does not answer", v.Fails+1
		return v
	}
	v := good
	var delays []time.Duration
	for i := 0; i < 5; i++ {
		v = failing(v)
		m.Update(stoneMsg{name: "alpha", view: v})
		delays = append(delays, (*ticks)[len(*ticks)-1].after)
	}
	want := []time.Duration{10 * time.Second, 20 * time.Second, 30 * time.Second, 30 * time.Second, 30 * time.Second}
	for i := range want {
		if delays[i] != want[i] {
			t.Errorf("delays %v, want %v", delays, want)
			break
		}
	}
	screen := m.render()
	alpha := ""
	table := lines(screen)
	for _, line := range table[m.geometry().firstRow : m.geometry().firstRow+m.geometry().tableRows] {
		if strings.Contains(line, "Alpha (alpha)") {
			alpha = line
		}
	}
	if !strings.Contains(alpha, "x Alpha (alpha)") || !strings.Contains(alpha, "does not answer") || !strings.Contains(alpha, "12:09") || !strings.Contains(alpha, "40 %") {
		t.Errorf("the row of a stone which is gone: %q", alpha)
	}
	if !strings.Contains(screen, "last answer 12:09 (30 s ago)") && !strings.Contains(screen, "last answer 12:09 (") {
		t.Errorf("the detail line lacks the last answer:\n%s", screen)
	}
	// It answers: the interval is its own again.
	m.Update(stoneMsg{name: "alpha", view: good})
	if got := (*ticks)[len(*ticks)-1].after; got != 5*time.Second || m.find("alpha").gone() {
		t.Errorf("after the recovery: %v", got)
	}

	// A stone which never answered: no time, "no answer yet".
	never := testModel(t, 100, 30, unicodePlain, status.View{Name: "delta"}, answered("alpha", "Alpha", 0.4, 4))
	row := lines(never.render())[never.geometry().firstRow]
	if !strings.Contains(row, "x delta") || !strings.Contains(row, "no answer yet") || strings.Contains(row, ":") {
		t.Errorf("a stone never answered: %q", row)
	}
	// A stone which sleeps: z, not x.
	asleep := answered("echo", "Echo", 0.1, 1)
	asleep.Status.Awake = false
	sleeping := testModel(t, 100, 30, unicodePlain, asleep)
	if row := lines(sleeping.render())[sleeping.geometry().firstRow]; !strings.Contains(row, "z Echo (echo)") {
		t.Errorf("a stone which sleeps: %q", row)
	}
}

// 8: r brings the next ask forward and does nothing for a stone which is being asked.
func TestRefreshKey(t *testing.T) {
	a := newAnswers()
	m := testModel(t, 100, 30, unicodePlain, answered("alpha", "Alpha", 0.4, 4), answered("bravo", "Bravo", 0.1, 1))
	m.opts.Ask = a.ask
	ticks := recording(m)
	// Alpha's next ask is waiting (its tick); r asks now and the tick of the wait is out of date.
	m.Update(stoneMsg{name: "alpha", view: m.find("alpha").view})
	waiting := (*ticks)[0].msg
	cmd := press(m, "r")
	if cmd == nil || !m.find("alpha").inFlight || !m.find("bravo").inFlight {
		t.Fatalf("r did not ask: %v", cmd)
	}
	// Both are in flight now: r does nothing.
	if again := press(m, "r"); again != nil {
		t.Errorf("r while asking made a command")
	}
	if _, late := m.Update(waiting); late != nil {
		t.Errorf("the old tick started a second ask")
	}
	// The ask finished: the tick of the new wait starts the next ask.
	m.Update(stoneMsg{name: "alpha", view: m.find("alpha").view})
	if _, next := m.Update((*ticks)[len(*ticks)-1].msg); next == nil {
		t.Errorf("the new tick did not ask")
	}
	if a.count("alpha") != 0 {
		t.Errorf("the model asked by itself: %d", a.count("alpha"))
	}
}

// 9: a terminal which is too small gets one line which says so, at any size, and q ends it; a resize back draws the panels.
func TestTooSmall(t *testing.T) {
	m := testModel(t, 99, 30, unicodePlain, fixture()...)
	if got := m.render(); got != m.st.fit("Tolk needs 100 x 30, this is 99 x 30", 99) {
		t.Errorf("99 x 30: %q", got)
	}
	m.Update(tea.WindowSizeMsg{Width: 20, Height: 6})
	one := m.render()
	if strings.Contains(one, "\n") || width(one) != 20 || !strings.HasPrefix(one, "Tolk needs 100") {
		t.Errorf("20 x 6: %q", one)
	}
	for _, size := range [][2]int{{1, 1}, {0, 0}, {100, 29}, {3, 40}} {
		m.Update(tea.WindowSizeMsg{Width: size[0], Height: size[1]})
		_ = m.render() // no panic
	}
	press(m, "j")
	m.Update(tea.MouseClickMsg{X: 3, Y: 3, Button: tea.MouseLeft})
	if _, cmd := m.Update(key("q")); cmd == nil || cmd() != tea.Quit() {
		t.Errorf("q does not end the view when it is too small")
	}
	m.Update(tea.WindowSizeMsg{Width: 100, Height: 30})
	if screen := m.render(); !strings.Contains(screen, "Requests per second") {
		t.Errorf("no panels after a resize back:\n%s", screen)
	}
}

// 10: without colour the screen has no escape sequence; with it, it has colours; the text mark is there in both.
func TestColour(t *testing.T) {
	plain := testModel(t, 100, 30, unicodePlain, fixture()...)
	coloured := testModel(t, 100, 30, unicodeColor, fixture()...)
	if strings.Contains(plain.render(), "\x1b") || strings.Contains(plain.View().Content, "\x1b") {
		t.Error("an escape sequence without colour")
	}
	if got := coloured.render(); !strings.Contains(got, "\x1b[") || !strings.Contains(got, "38;2;") {
		t.Errorf("no colour with colour: %q", got[:200])
	}
	for _, m := range []*stonesModel{plain, coloured} {
		if !strings.Contains(ansi.Strip(m.render()), "!! o Alpha") {
			t.Errorf("the text mark of the level is missing")
		}
	}
	// The same text, with or without the colour.
	if ansi.Strip(coloured.render()) != plain.render() {
		t.Error("colour changes the text")
	}
}

// 11: braille where the terminal has Unicode, ASCII where it has not; every line as wide as the screen.
func TestProfiles(t *testing.T) {
	env := func(pairs ...string) func(string) string {
		return func(name string) string {
			for i := 0; i+1 < len(pairs); i += 2 {
				if pairs[i] == name {
					return pairs[i+1]
				}
			}
			return ""
		}
	}
	for _, c := range []struct {
		what    string
		getenv  func(string) string
		goos    string
		unicode bool
		colour  bool
	}{
		{"utf-8 locale", env("LANG", "en_US.UTF-8", "TERM", "xterm-256color"), "linux", true, true},
		{"utf8 in LC_ALL wins", env("LC_ALL", "C.utf8", "LANG", "C"), "linux", true, true},
		{"LC_ALL=C is not UTF-8", env("LC_ALL", "C", "LANG", "en_US.UTF-8"), "linux", false, true},
		{"no locale", env(), "linux", false, true},
		{"latin-1", env("LANG", "de_DE.ISO-8859-1"), "linux", false, true},
		{"TERM=dumb", env("LANG", "en_US.UTF-8", "TERM", "dumb"), "linux", false, false},
		{"the old Windows console", env("LANG", "en_US.UTF-8"), "windows", false, true},
		{"Windows Terminal", env("WT_SESSION", "abc"), "windows", true, true},
	} {
		got := DetectProfile(3, c.getenv, c.goos)
		if got.Unicode != c.unicode || (got.Depth != 0) != c.colour {
			t.Errorf("%s: %+v", c.what, got)
		}
	}
	braille := testModel(t, 100, 30, unicodePlain, fixture()...).render()
	ascii := testModel(t, 100, 30, asciiPlain, fixture()...).render()
	if !strings.ContainsAny(braille, "⠁⡀⣀⣿⢀⠇⡇") || strings.ContainsAny(ascii, "⠁⡀⣀⣿⢀⠇⡇") {
		t.Error("braille where it should not be, or not where it should")
	}
	for _, r := range ascii {
		if r > 0x7e {
			t.Fatalf("not ASCII in the ASCII screen: %q", r)
		}
	}
	checkShape(t, "braille", braille, 100, 30)
	checkShape(t, "ascii", ascii, 100, 30)
	// No wide or ambiguous runes in what is drawn: a cell for each rune.
	for i, line := range lines(braille) {
		if len([]rune(line)) != 100 {
			t.Errorf("line %d has %d runes, a rune is not a cell: %q", i, len([]rune(line)), line)
		}
	}
}

// 12: a click on a row selects it, the wheel over the table moves the selection; a click on the header or a panel is ignored.
func TestMouse(t *testing.T) {
	m := testModel(t, 100, 30, unicodePlain, fixture()...)
	g := m.geometry()
	click := func(x, y int) { m.Update(tea.MouseClickMsg{X: x, Y: y, Button: tea.MouseLeft}) }
	click(10, g.firstRow+2)
	if m.sel != "bravo" {
		t.Errorf("a click on the third row: %s", m.sel)
	}
	click(10, g.firstRow-1) // the header
	click(10, g.panelsY+3)  // a panel
	click(10, g.firstRow+9) // under the last row
	click(0, g.firstRow)    // the border
	if m.sel != "bravo" {
		t.Errorf("a click elsewhere moved the selection to %s", m.sel)
	}
	m.Update(tea.MouseWheelMsg{X: 10, Y: g.firstRow, Button: tea.MouseWheelUp})
	if m.sel != "alpha" {
		t.Errorf("the wheel up: %s", m.sel)
	}
	m.Update(tea.MouseWheelMsg{X: 10, Y: g.panelsY + 2, Button: tea.MouseWheelDown})
	if m.sel != "alpha" {
		t.Errorf("the wheel over a panel moved the selection to %s", m.sel)
	}
	m.Update(tea.MouseWheelMsg{X: 10, Y: g.firstRow, Button: tea.MouseWheelDown})
	if m.sel != "bravo" {
		t.Errorf("the wheel down: %s", m.sel)
	}
	m.Update(tea.MouseClickMsg{X: 10, Y: g.firstRow, Button: tea.MouseRight})
	if m.sel != "bravo" {
		t.Errorf("a right click selected %s", m.sel)
	}
}

// 18: 30 stones: the table is as high as the screen allows and scrolls; the panels stay.
func TestManyStones(t *testing.T) {
	var views []status.View
	for i := 0; i < 30; i++ {
		views = append(views, answered(string(rune('a'+i/10))+string(rune('0'+i%10)), "", 0.1+float64(i)/100, 1))
	}
	m := testModel(t, 100, 30, unicodePlain, views...)
	screen := m.render()
	checkShape(t, "30 stones", screen, 100, 30)
	g := m.geometry()
	if g.tableRows >= 30 || g.panelsH < 3*panelMin {
		t.Fatalf("table of %d lines, panels of %d", g.tableRows, g.panelsH)
	}
	if !strings.Contains(screen, "Requests per second") || !strings.Contains(screen, "Storage") {
		t.Errorf("the panels are gone:\n%s", screen)
	}
	press(m, "G")
	if m.selected() != 29 || m.top != 30-g.tableRows {
		t.Errorf("G: selected %d, top %d", m.selected(), m.top)
	}
	last := m.rows[29].view.Name
	if !strings.Contains(m.render(), last) {
		t.Errorf("the last stone %s is not shown", last)
	}
	press(m, "g")
	if m.selected() != 0 || m.top != 0 {
		t.Errorf("g: selected %d, top %d", m.selected(), m.top)
	}
	for i := 0; i < 3; i++ {
		press(m, "pgdown")
	}
	if m.selected() != 3*(g.tableRows-1) || m.selected() < m.top || m.selected() >= m.top+g.tableRows {
		t.Errorf("PgDn: selected %d, top %d", m.selected(), m.top)
	}
	// A click on a row of a scrolled table selects the stone which is there.
	m.Update(tea.MouseClickMsg{X: 5, Y: g.firstRow, Button: tea.MouseLeft})
	if m.sel != m.rows[m.top].view.Name {
		t.Errorf("a click on the first line of a scrolled table: %s", m.sel)
	}
}

// 24 (T8): T7's criterion 20 said that the hook exists and is not called in T7; the hook is now the Configurer. With none, the view is
// T7's as it was: no s, no f, no flags in the detail line. With one, a whole run of status asks, and every key which does not open the
// settings, makes no call of it.
func TestNoConfigurerNoSettingsKey(t *testing.T) {
	m := testModel(t, 100, 30, unicodePlain, fixture()...)
	before := m.render()
	for _, k := range []string{"s", "f", "l", "p", "x"} {
		press(m, k)
	}
	if m.screen != screenMain || m.render() != before || strings.Contains(before, "flag") || strings.Contains(before, "settings") {
		t.Errorf("a key of T8 did something without a Configurer:\n%s", m.render())
	}

	conf := newFakeConfig()
	conf.accounts["alpha"] = "admin"
	m.opts.Configure = conf
	a := newAnswers()
	m.opts.Ask = a.ask
	for _, k := range []string{"j", "k", "d", "G", "g", "pgdown"} {
		press(m, k)
	}
	m.Update(tea.MouseClickMsg{X: 5, Y: 3, Button: tea.MouseLeft})
	// A whole run of status asks: every stone asked, three times each, each answer fed back.
	for round := 0; round < 3; round++ {
		for _, cmd := range m.refresh() {
			m.Update(cmd())
		}
	}
	m.Update(stoneMsg{name: "alpha", view: gone("alpha")})
	m.Update(tea.InterruptMsg{})
	_ = m.render()
	if a.count("alpha") != 3 || a.count("bravo") != 3 || a.count("charlie") != 3 {
		t.Errorf("the status asks: %d %d %d", a.count("alpha"), a.count("bravo"), a.count("charlie"))
	}
	if n := len(conf.calls()); n != 0 {
		t.Errorf("the Configurer was called %d times by a run of status asks", n)
	}
}

// 14: what comes from a stone is cleaned before it is drawn; a stone has no names of people, rooms or files to show.
func TestHostileStoneName(t *testing.T) {
	hostile := "\x1b]0;owned\x07\x1b[2Jevil\x1b[31m"
	v := answered("alpha", hostile, 0.2, 1)
	bad := gone("beta")
	bad.Problem = "refused \x1b[31mred\x1b]52;c;AAAA\x07"
	for _, profile := range []Profile{unicodePlain, unicodeColor} {
		m := testModel(t, 100, 30, profile, v, bad)
		screen := m.render()
		// The only escape sequences are those of the styles: none of the stone's, and none of what they carry.
		stripped := ansi.Strip(screen)
		if strings.Contains(stripped, "\x1b") || strings.Contains(stripped, "\x07") || strings.Contains(screen, "\x1b]") || strings.Contains(screen, "\x1b[2J") ||
			strings.Contains(stripped, "owned") || strings.Contains(stripped, "AAAA") {
			t.Errorf("a hostile text got through: %q", screen)
		}
		if !strings.Contains(stripped, "evil") || !strings.Contains(stripped, "refused") {
			t.Errorf("the cleaned text is not shown:\n%s", stripped)
		}
		if profile == unicodePlain && strings.Contains(screen, "\x1b") {
			t.Errorf("an escape in a plain screen: %q", screen)
		}
	}
}

// The view reads only the general numbers of the status: no field of a room, a person or a file.
func TestViewReadsOnlyGeneralNumbers(t *testing.T) {
	// The whole answer of a stone is of this kind: a field added to it has to be looked at here.
	allowed := map[string]bool{"Envelope": true, "Name": true, "Version": true, "Awake": true, "Time": true, "Started": true, "Database": true,
		"Persistent": true, "DatabaseMark": true, "Load": true, "Day": true, "Inventory": true}
	answer := reflect.TypeOf(client.StatusResponse{})
	for i := 0; i < answer.NumField(); i++ {
		if !allowed[answer.Field(i).Name] {
			t.Errorf("the status has a new field %s: is it a general number?", answer.Field(i).Name)
		}
	}
	// Only the types of the status are used from the client, and no name of a room, a person or a file is spoken of.
	used := map[string]bool{}
	for _, file := range []string{"stones.go", "view.go", "graph.go", "run.go", "ui.go"} {
		source, err := os.ReadFile(file)
		if err != nil {
			t.Fatal(err)
		}
		for _, found := range regexp.MustCompile(`client\.(\w+)`).FindAllStringSubmatch(string(source), -1) {
			used[found[1]] = true
		}
		for _, banned := range []string{"Circle", "Room", "Member", "Users", "FileName", "Entry", "Chat"} {
			if strings.Contains(string(source), banned) {
				t.Errorf("%s speaks of %q", file, banned)
			}
		}
	}
	for name := range used {
		if name != "StatusSample" && name != "StatusResponse" && name != "StatusSeries" {
			t.Errorf("the view uses client.%s", name)
		}
	}
}

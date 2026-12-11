package tui

import (
	"bytes"
	"context"
	"encoding/base64"
	"errors"
	"io"
	"strings"
	"sync"
	"testing"
	"time"

	tea "charm.land/bubbletea/v2"

	"github.com/HaugrNet/eds/eds-cli/internal/status"
)

// The slot, the panics and the secrets of the settings (T8): one ask in flight per stone, the typed passphrase held in one slice which is
// zeroed, and never drawn.

// changeTo types the edit of the session timeout to a value and confirms it with y, with the login held: the command it gives is returned.
func changeTo(m *stonesModel, value string) tea.Cmd {
	hit(m, "enter")
	hit(m, "ctrl+u")
	typeIn(m, value)
	hit(m, "enter")
	return hit(m, "y")
}

// loggedIn is a world with alpha open on the settings screen and the login of its account held.
func loggedIn(t *testing.T, conf *fakeConfig) (*stonesModel, *answers) {
	t.Helper()
	conf.has("alpha", "eds.session.timeout.minutes", "60")
	m, a := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	drive(m, login(m, "", pass))
	return m, a
}

// 21: with a status ask of the stone out, a confirmed change waits for it, then runs exactly once, started by the end of that ask and not
// by the tick; the calls at once on the stone are never more than one; another stone's asks go on at their interval meanwhile; the tick of
// the stone which was held runs after the change.
func TestOneAskInFlightWithSettings(t *testing.T) {
	conf := newFakeConfig()
	m, a := loggedIn(t, conf)
	ticks := recording(m)
	m.timeout = time.Hour // the asks of this test are never given up by a clock

	// A status ask of alpha, really out and held.
	hang := make(chan struct{})
	a.hang["alpha"] = hang
	statusAsk := m.startAsk(m.find("alpha"))
	result := make(chan tea.Msg, 1)
	go func() { result <- statusAsk() }()
	for name := <-a.started; name != "alpha"; name = <-a.started {
	}

	// The change is confirmed while it is out: it waits, and nothing is sent.
	if cmd := changeTo(m, "90"); cmd != nil {
		t.Fatal("the change was started in a slot which is taken")
	}
	r := m.find("alpha")
	if r.set.pending == nil || conf.count("change", "") != 0 || !strings.Contains(m.render(), "waiting for the stone's status ask to end") {
		t.Fatalf("pending %v, %d changes\n%s", r.set.pending, conf.count("change", ""), m.render())
	}
	reads := conf.count("read", "alpha")
	// Neither the tick nor a second y starts anything.
	if _, cmd := m.Update(tickMsg{name: "alpha", gen: r.gen}); cmd != nil {
		t.Error("a tick started an ask in a slot which is taken")
	}
	if hit(m, "y") != nil || r.set.pending == nil {
		t.Error("a second y started an ask in a slot which is taken")
	}
	// The other stone is asked at its interval meanwhile.
	before := len(*ticks)
	m.Update(m.startAsk(m.find("bravo"))())
	if len(*ticks) != before+1 || (*ticks)[len(*ticks)-1].after != 5*time.Second || (*ticks)[len(*ticks)-1].msg.(tickMsg).name != "bravo" {
		t.Errorf("the other stone: %+v", (*ticks)[before:])
	}
	// The status ask ends: its answer starts the change, and no tick of alpha was scheduled.
	close(hang)
	_, start := m.Update(<-result)
	if start == nil || r.set.pending != nil {
		t.Fatal("the end of the status ask did not start the pending change")
	}
	for _, tick := range (*ticks)[before+1:] {
		if tick.msg.(tickMsg).name == "alpha" {
			t.Errorf("the status ask of alpha was scheduled before the change: %+v", tick)
		}
	}
	drive(m, start)
	if conf.count("change", "alpha") != 1 || conf.count("read", "alpha") != reads+1 || conf.value("alpha", "eds.session.timeout.minutes") != "90" {
		t.Errorf("the change: %d changes, %d reads, %q", conf.count("change", "alpha"), conf.count("read", "alpha"), conf.value("alpha", "eds.session.timeout.minutes"))
	}
	if conf.maxAtOnce("alpha") != 1 {
		t.Errorf("%d calls were out at once on alpha", conf.maxAtOnce("alpha"))
	}
	// The held tick of the stone runs after the change, at its interval.
	last := (*ticks)[len(*ticks)-1]
	if last.msg.(tickMsg).name != "alpha" || last.after != r.delay {
		t.Errorf("the tick after the change: %+v", last)
	}
	if _, cmd := m.Update(last.msg); cmd == nil {
		t.Error("the tick after the change did not ask the stone")
	}
}

// 21 and 38: a status ask which was given up on keeps the stone's slot until its call returns; the change which waits is started by that
// release, not by the tick. Esc on the waiting screen gives up visibly, and nothing is asked.
func TestPendingAskWaitsForTheRelease(t *testing.T) {
	conf := newFakeConfig()
	m, _ := loggedIn(t, conf)
	ticks := recording(m)
	r := m.find("alpha")

	// The call was given up on: the stone shows as gone and stays in flight until `late` yields.
	late := make(chan status.View)
	lost := r.view
	lost.Problem = "does not answer"
	r.inFlight = true
	_, wait := m.Update(stoneMsg{name: "alpha", view: lost, late: late})
	if wait == nil || !r.inFlight || !r.gone() {
		t.Fatal("the given-up ask does not hold the slot")
	}
	changeTo(m, "90")
	if r.set.pending == nil || conf.count("change", "") != 0 {
		t.Fatalf("the change did not wait: %v", r.set.pending)
	}
	if _, cmd := m.Update(tickMsg{name: "alpha", gen: r.gen}); cmd != nil || len(*ticks) != 0 {
		t.Error("the tick started something, or a tick was scheduled, while the call is out")
	}
	// Esc on the waiting screen gives up, visibly.
	hit(m, "esc")
	if r.set.pending != nil || m.sub != subNone || !strings.Contains(m.render(), "given up waiting for the stone: nothing was sent") {
		t.Errorf("Esc did not give up visibly: pending %v, sub %v\n%s", r.set.pending, m.sub, m.render())
	}
	// A change which waits again is started by the release.
	changeTo(m, "90")
	if r.set.pending == nil {
		t.Fatal("the second change did not wait")
	}
	close(late)
	_, start := m.Update(wait())
	if start == nil || r.set.pending != nil || !r.inFlight || len(*ticks) != 0 {
		t.Fatalf("the release did not start the change: cmd %v, ticks %d", start != nil, len(*ticks))
	}
	drive(m, start)
	if conf.count("change", "") != 1 || conf.value("alpha", "eds.session.timeout.minutes") != "90" || r.inFlight {
		t.Errorf("%d changes, in flight %v", conf.count("change", ""), r.inFlight)
	}
	if len(*ticks) != 1 || (*ticks)[0].msg.(tickMsg).name != "alpha" {
		t.Errorf("the held tick did not run after the change: %+v", *ticks)
	}
}

// 22: a panic in the Configurer is the stone's problem: said on the screen, the copy of the passphrase zeroed, the login forgotten, the view
// goes on, and the text of the panic does not show the passphrase.
func TestPanicInTheConfigurer(t *testing.T) {
	conf := newFakeConfig()
	conf.panicChange = "the stone broke while holding " + pass
	m, _ := loggedIn(t, conf)
	drive(m, changeTo(m, "90"))
	screen := m.render()
	if !strings.Contains(screen, "the settings ask failed") || strings.Contains(screen, pass) || !strings.Contains(screen, "…") {
		t.Errorf("a panic in the Configurer:\n%s", screen)
	}
	calls := conf.calls()
	if held := calls[len(calls)-1].ref; !zero(held) {
		t.Errorf("the copy of the ask was not zeroed: %q", held)
	}
	r := m.find("alpha")
	if len(r.set.secret) != 0 || r.inFlight || m.sub != subNone {
		t.Errorf("secret %q, in flight %v, sub %v", r.set.secret, r.inFlight, m.sub)
	}
	hit(m, "r") // the view goes on
	if m.screen != screenSettings {
		t.Error("the view did not go on")
	}
}

// 22 and 26: a panic in Update ends the program with ErrPanic and the passphrases are zeroed; so are they at a cancelled context and at q.
func TestRunZeroesTheSecrets(t *testing.T) {
	held := func(m *stonesModel) []byte {
		m.find("alpha").set = newStoneSettings()
		m.find("alpha").set.secret = []byte("a secret passphrase")
		return m.find("alpha").set.secret
	}
	var secret []byte
	err, _ := program(t, func(m *stonesModel, _ <-chan struct{}) tea.Model {
		secret = held(m)
		return wrapped{stonesModel: m, onKey: map[string]func(){"p": func() { panic("the model broke") }}}
	}, "p", Options{}, nil)
	if !errorsIsPanic(err) || !zero(secret) {
		t.Errorf("a panic in Update: %v, secret %q", err, secret)
	}
	ctx, cancel := context.WithCancel(context.Background())
	err, _ = program(t, func(m *stonesModel, _ <-chan struct{}) tea.Model {
		secret = held(m)
		return m
	}, "", Options{Context: ctx}, cancel)
	if err != nil || !zero(secret) {
		t.Errorf("a cancelled context: %v, secret %q", err, secret)
	}
	err, _ = program(t, func(m *stonesModel, _ <-chan struct{}) tea.Model {
		secret = held(m)
		return m
	}, "q", Options{}, nil)
	if err != nil || !zero(secret) {
		t.Errorf("q: %v, secret %q", err, secret)
	}
}

func errorsIsPanic(err error) bool { return errors.Is(err, ErrPanic) }

// 26: the logins are forgotten after 5 minutes without a key by the model's clock, not at 5 minutes; the next change asks again.
func TestIdleForgetsTheLogin(t *testing.T) {
	conf := newFakeConfig()
	m, _ := loggedIn(t, conf)
	clock := now
	m.now = func() time.Time { return clock }
	hit(m, "j") // a key: the clock of the idle time starts here
	held := m.find("alpha").set.secret
	if len(held) == 0 {
		t.Fatal("no login held")
	}
	clock = clock.Add(5 * time.Minute)
	hit(m, "k")
	if len(m.find("alpha").set.secret) == 0 || zero(held) {
		t.Fatal("the login was forgotten at exactly 5 minutes")
	}
	clock = clock.Add(5*time.Minute + time.Second)
	m.Update(clockMsg{}) // not even a key is needed: the clock of the view forgets it
	if len(m.find("alpha").set.secret) != 0 || !zero(held) {
		t.Fatalf("the login was not forgotten after 5 minutes and a second: %q", m.find("alpha").set.secret)
	}
	if !strings.Contains(m.render(), "forgotten after 5 minutes") {
		t.Errorf("the screen does not say it:\n%s", m.render())
	}
	changeTo(m, "90")
	if m.sub != subPrompt || conf.count("change", "") != 0 {
		t.Errorf("the next change did not ask: sub %v, %d changes", m.sub, conf.count("change", ""))
	}
	// A key on the main screen does not keep a login on the settings screen alive.
	typeIn(m, pass)
	drive(m, hit(m, "enter"))
	if conf.count("change", "") != 1 {
		t.Fatal("the change after the new login was not sent")
	}
	hit(m, "esc")
	clock = clock.Add(5*time.Minute + time.Second)
	hit(m, "j")
	if len(m.find("alpha").set.secret) != 0 {
		t.Error("the login outlived the idle time on the main screen")
	}
}

// 35: wipeAll while an ask is out does not touch the copy of that ask: it is sent whole and zeroed when the ask returns; an ask begun after it
// finds no login and asks for one; no call ever had a passphrase of zeroes.
func TestWipeNeverSendsZeroes(t *testing.T) {
	conf := newFakeConfig()
	m, _ := loggedIn(t, conf)
	held := m.find("alpha").set.secret
	release := conf.hold("alpha")
	defer release()
	m.timeout = time.Hour

	cmd := changeTo(m, "90")
	if cmd == nil {
		t.Fatal("no ask")
	}
	done := make(chan tea.Msg, 1)
	go func() { done <- cmd() }()
	for entered := <-conf.entered; entered != "read:alpha"; entered = <-conf.entered {
	} // the read before the change is out and held
	m.wipeAll()
	if !zero(held) || len(m.find("alpha").set.secret) != 0 {
		t.Fatal("wipeAll did not zero the model's passphrase")
	}
	release()
	msg := <-done
	calls := conf.calls()
	sent := calls[len(calls)-1]
	if sent.op != "change" || string(sent.pass) != pass {
		t.Errorf("the ask in flight was sent as %+v: wipeAll touched its copy", sent)
	}
	if !zero(sent.ref) {
		t.Errorf("the ask did not zero its copy when it returned: %q", sent.ref)
	}
	m.Update(msg)
	if conf.value("alpha", "eds.session.timeout.minutes") != "90" {
		t.Error("the change which was out was lost")
	}

	// An ask begun after wipeAll finds no passphrase and asks for the login.
	changeTo(m, "100")
	if m.sub != subPrompt {
		t.Fatalf("no prompt after wipeAll: sub %v", m.sub)
	}
	// A change which waited while the login was forgotten is not sent from zeroes either.
	typeIn(m, pass)
	drive(m, hit(m, "enter")) // a new login: the change goes out at once
	r := m.find("alpha")
	r.inFlight = true // the slot is taken by an ask of the status
	m.edit = editState{key: "eds.session.timeout.minutes", old: "100", value: "110"}
	m.sub = subConfirm
	hit(m, "y") // waits
	if r.set.pending == nil {
		t.Fatal("not pending")
	}
	m.wipeAll() // the login is forgotten while the change waits
	r.inFlight = false
	if cmd := m.afterSlot(r); cmd != nil {
		t.Error("an ask was started from a login which was forgotten")
	}
	if m.sub != subPrompt || r.set.pending != nil || !strings.Contains(m.render(), "the login was forgotten") {
		t.Errorf("the change which waited was not turned into a prompt: sub %v\n%s", m.sub, m.render())
	}
	for _, c := range conf.calls() {
		if c.login && zero(c.pass) {
			t.Errorf("a call had a passphrase of zeroes: %+v", c)
		}
	}
}

// 25: the passphrase is not drawn: not at any key of the typing, not even as a count; not in the confirm; not in the error after a refusal
// whose text echoes it (the redaction replaces it, in both forms).
func TestPassphraseIsNeverDrawn(t *testing.T) {
	conf := newFakeConfig()
	conf.has("alpha", "eds.session.timeout.minutes", "60")
	echo := base64.StdEncoding.EncodeToString([]byte(pass))
	conf.failChange = func(string, Login, string, string) error { return refusal(492, "bad: "+pass+" / "+echo) }
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	hit(m, "enter")
	hit(m, "ctrl+u")
	typeIn(m, "90")
	hit(m, "enter")
	hit(m, "y")
	if m.sub != subPrompt {
		t.Fatal("no prompt")
	}
	empty := m.render()
	for i, r := range pass {
		hit(m, string(r))
		screen := m.render()
		if screen != empty || strings.Contains(m.View().Content, string(pass[:max(2, i+1)])) {
			t.Fatalf("the screen changed or shows the passphrase after %d characters:\n%s", i+1, screen)
		}
	}
	hit(m, "backspace")
	typeIn(m, string(pass[len(pass)-1]))
	if m.render() != empty {
		t.Error("the screen changed with a backspace")
	}
	drive(m, hit(m, "enter"))
	for _, view := range []string{m.render(), m.View().Content} {
		if strings.Contains(view, pass) || strings.Contains(view, echo) || strings.Contains(view, pass[:12]) {
			t.Errorf("the passphrase is on the screen after a refusal:\n%s", view)
		}
	}
	if !strings.Contains(m.render(), "bad: … / …") {
		t.Errorf("the refusal is not shown with the passphrase replaced:\n%s", m.render())
	}
	if last := conf.calls()[len(conf.calls())-1]; last.op != "change" || string(last.pass) != pass {
		t.Errorf("the test never sent the passphrase: %+v", last)
	}
}

// watched is an output which tells when it was written, so that a test waits for what the program drew and not for a time.
type watched struct {
	mu      sync.Mutex
	buf     bytes.Buffer
	changed chan struct{}
}

func newWatched() *watched { return &watched{changed: make(chan struct{}, 1)} }

func (w *watched) Write(p []byte) (int, error) {
	w.mu.Lock()
	w.buf.Write(p)
	w.mu.Unlock()
	select {
	case w.changed <- struct{}{}:
	default:
	}
	return len(p), nil
}

func (w *watched) String() string {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.buf.String()
}

// await returns when the output holds the text; the deadline only turns a hang of the program into a failure.
func (w *watched) await(t *testing.T, text string) {
	t.Helper()
	deadline := time.After(20 * time.Second)
	for !strings.Contains(w.String(), text) {
		select {
		case <-w.changed:
		case <-deadline:
			t.Fatalf("the program never drew %q:\n%s", text, w.String())
		}
	}
}

// 25: the passphrase is not in the output of the whole program, run into a buffer and driven by keys as from a terminal.
func TestPassphraseIsNotInTheProgramOutput(t *testing.T) {
	conf := newFakeConfig()
	conf.has("alpha", "eds.stream.max.downloads", "16")
	conf.accounts["alpha"] = "admin"
	reader, writer := io.Pipe()
	out := newWatched()
	a := newAnswers()
	opts := Options{Stones: []status.View{answered("alpha", "Alpha", 0.3, 4)}, Ask: a.ask, Configure: conf, Profile: unicodePlain, Palette: "rune", Dark: true,
		Input: reader, Output: out, Width: 100, Height: 30}
	done := make(chan error, 1)
	go func() { done <- RunStones(opts) }()
	send := func(keys string) {
		t.Helper()
		if _, err := writer.Write([]byte(keys)); err != nil {
			t.Fatal(err)
		}
	}
	out.await(t, "Tolk")
	send("s")
	out.await(t, "eds.stream.max.downloads")
	send("\r\x15" + "9" + "\r") // edit, clear, a 9, to the confirm
	out.await(t, "Send this change?")
	send("y")
	out.await(t, "Login to")
	send(pass + "\r")
	out.await(t, "set eds.stream.max.downloads to 9")
	send("q")
	if err := <-done; err != nil {
		t.Fatalf("the view ended with %v", err)
	}
	writer.Close()
	if got := out.String(); strings.Contains(got, pass) || strings.Contains(got, "passphrase 42") || strings.Contains(got, base64.StdEncoding.EncodeToString([]byte(pass))) {
		t.Errorf("the passphrase is in the output of the program")
	}
	if last := conf.calls()[len(conf.calls())-1]; last.op != "change" || string(last.pass) != pass || conf.value("alpha", "eds.stream.max.downloads") != "9" {
		t.Errorf("the change did not go through with the typed passphrase: %+v", last)
	}
}

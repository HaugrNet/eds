package tui

import (
	"context"
	"strings"
	"sync"
	"testing"

	tea "charm.land/bubbletea/v2"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// What the tests of the settings screen stand on: a Configurer which keeps its calls, can hold a stone's calls until the test lets go,
// and refuses as a stone does; and helpers which run the commands of the model in order, without a clock and without waiting.

// callRecord is a call of the Configurer.
type callRecord struct {
	op, stone, account, key, value string
	login                          bool
	pass                           []byte // a copy of the passphrase at the time of the call
	ref                            []byte // the slice the call was given
}

type fakeConfig struct {
	mu       sync.Mutex
	accounts map[string]string
	stored   map[string]map[string]string
	allowed  map[string][]string
	log      []callRecord
	inside   map[string]int
	peak     map[string]int
	holds    map[string]chan struct{}
	entered  chan string
	// failRead and failChange make a call fail; they run with no lock held, so they may call back into the fake.
	failRead    func(stone string, login *Login) error
	failChange  func(stone string, login Login, key, value string) error
	panicChange any
}

func newFakeConfig() *fakeConfig {
	return &fakeConfig{accounts: map[string]string{}, stored: map[string]map[string]string{}, allowed: map[string][]string{},
		inside: map[string]int{}, peak: map[string]int{}, holds: map[string]chan struct{}{}, entered: make(chan string, 100)}
}

// has gives a stone its settings.
func (f *fakeConfig) has(stone string, pairs ...string) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.stored[stone] = map[string]string{}
	for i := 0; i+1 < len(pairs); i += 2 {
		f.stored[stone][pairs[i]] = pairs[i+1]
	}
}

func (f *fakeConfig) store(stone, key, value string) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.stored[stone][key] = value
}

func (f *fakeConfig) value(stone, key string) string {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.stored[stone][key]
}

func (f *fakeConfig) calls() []callRecord {
	f.mu.Lock()
	defer f.mu.Unlock()
	return append([]callRecord(nil), f.log...)
}

// count is the number of calls of an operation ("read" or "change"), on a stone or on any ("").
func (f *fakeConfig) count(op, stone string) int {
	n := 0
	for _, c := range f.calls() {
		if c.op == op && (stone == "" || c.stone == stone) {
			n++
		}
	}
	return n
}

// hold makes the calls on a stone wait, not heeding their context, until the returned function is called.
func (f *fakeConfig) hold(stone string) (release func()) {
	ch := make(chan struct{})
	f.mu.Lock()
	f.holds[stone] = ch
	f.mu.Unlock()
	var once sync.Once
	return func() { once.Do(func() { close(ch) }) }
}

// enter and leave count the calls inside at once on a stone, of the settings and of the status alike.
func (f *fakeConfig) enter(stone string) {
	f.mu.Lock()
	f.inside[stone]++
	f.peak[stone] = max(f.peak[stone], f.inside[stone])
	f.mu.Unlock()
}

func (f *fakeConfig) leave(stone string) {
	f.mu.Lock()
	f.inside[stone]--
	f.mu.Unlock()
}

func (f *fakeConfig) maxAtOnce(stone string) int {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.peak[stone]
}

func (f *fakeConfig) record(op, stone string, login *Login, key, value string) {
	c := callRecord{op: op, stone: stone, key: key, value: value}
	if login != nil {
		c.login, c.account, c.ref = true, login.Account, login.Passphrase
		c.pass = append([]byte(nil), login.Passphrase...)
	}
	f.mu.Lock()
	f.log = append(f.log, c)
	f.mu.Unlock()
	select {
	case f.entered <- op + ":" + stone:
	default:
	}
}

func (f *fakeConfig) wait(stone string) {
	f.mu.Lock()
	ch := f.holds[stone]
	f.mu.Unlock()
	if ch != nil {
		<-ch
	}
}

func (f *fakeConfig) answer(stone string) Settings {
	f.mu.Lock()
	defer f.mu.Unlock()
	values := map[string]string{}
	for key, value := range f.stored[stone] {
		values[key] = value
	}
	return Settings{Values: values, Allowed: f.allowed}
}

func (f *fakeConfig) Account(stone string) string {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.accounts[stone]
}

func (f *fakeConfig) Settings(_ context.Context, stone string, login *Login) (Settings, error) {
	f.record("read", stone, login, "", "")
	f.enter(stone)
	defer f.leave(stone)
	f.wait(stone)
	if f.failRead != nil {
		if err := f.failRead(stone, login); err != nil {
			return Settings{}, err
		}
	}
	return f.answer(stone), nil
}

func (f *fakeConfig) Change(_ context.Context, stone string, login Login, key, value string) (Settings, error) {
	f.record("change", stone, &login, key, value)
	f.enter(stone)
	defer f.leave(stone)
	f.wait(stone)
	if f.panicChange != nil {
		panic(f.panicChange)
	}
	if f.failChange != nil {
		if err := f.failChange(stone, login, key, value); err != nil {
			return Settings{}, err
		}
	}
	f.store(stone, key, value)
	return f.answer(stone), nil
}

// refusal is an error as the stone gives it: with its return code and its text.
func refusal(code int, text string) error {
	return &exit.Error{Code: exit.Other, ReturnCode: code, ReturnMessage: text, Message: "Tolk's own words for " + text}
}

// zero says whether a slice is all zeroes (and not empty).
func zero(b []byte) bool {
	if len(b) == 0 {
		return false
	}
	for _, c := range b {
		if c != 0 {
			return false
		}
	}
	return true
}

// keyOf is a key by its name, for those the main tests do not need.
func keyOf(text string) tea.KeyPressMsg {
	switch text {
	case "enter":
		return tea.KeyPressMsg{Code: tea.KeyEnter}
	case "backspace":
		return tea.KeyPressMsg{Code: tea.KeyBackspace}
	case "tab":
		return tea.KeyPressMsg{Code: tea.KeyTab}
	case "left":
		return tea.KeyPressMsg{Code: tea.KeyLeft}
	case "right":
		return tea.KeyPressMsg{Code: tea.KeyRight}
	case "pgup":
		return tea.KeyPressMsg{Code: tea.KeyPgUp}
	case "ctrl+u":
		return tea.KeyPressMsg{Code: 'u', Mod: tea.ModCtrl}
	}
	return key(text)
}

// hit sends a key and returns the command which the model asks for.
func hit(m *stonesModel, text string) tea.Cmd {
	_, cmd := m.Update(keyOf(text))
	return cmd
}

// typeIn types a text, a key for each character.
func typeIn(m *stonesModel, text string) {
	for _, r := range text {
		hit(m, string(r))
	}
}

// drive runs a command and feeds its message back, and the command that gives, until there is none. A given-up ask would wait for its
// call: the tests which have one run it themselves.
func drive(m *stonesModel, cmd tea.Cmd) {
	for cmd != nil {
		msg := cmd()
		if msg == nil {
			return
		}
		_, cmd = m.Update(msg)
	}
}

// settingsWorld is the model of the fixture's stones with a Configurer: "alpha" has an account in the container, "bravo" a status key only.
func settingsWorld(t *testing.T, conf *fakeConfig, w, h int, profile Profile) (*stonesModel, *answers) {
	t.Helper()
	m := testModel(t, w, h, profile, fixture()...)
	a := newAnswers()
	m.opts.Configure = conf
	m.opts.Ask = func(ctx context.Context, stone string, since int64, history bool) (*client.StatusResponse, error) {
		conf.enter(stone)
		defer conf.leave(stone)
		return a.ask(ctx, stone, since, history)
	}
	conf.accounts["alpha"] = "admin"
	return m, a
}

// open opens the settings screen of a stone and runs what that asks.
func open(m *stonesModel, stone string) {
	m.sel = stone
	drive(m, hit(m, "s"))
}

// login types the login of the stone which is open: the passphrase, and the account first when the stone has none in the container.
func login(m *stonesModel, account, pass string) tea.Cmd {
	hit(m, "l")
	if m.stage == 0 {
		typeIn(m, account)
		hit(m, "enter")
	}
	typeIn(m, pass)
	return hit(m, "enter")
}

// row of the settings screen: the line which shows a key.
func screenLine(m *stonesModel, text string) string {
	for _, line := range lines(m.render()) {
		if strings.Contains(line, text) {
			return line
		}
	}
	return ""
}

package tui

import (
	"context"
	"strings"
	"testing"

	tea "charm.land/bubbletea/v2"
	"github.com/charmbracelet/x/ansi"

	"github.com/HaugrNet/eds/eds-cli/internal/status"
	"github.com/HaugrNet/eds/eds-cli/internal/stonesettings"
)

// pass is a passphrase which has every letter the keys of the view use: q l s p f r d.
const pass = "q l s p f r d passphrase 42"

// threeSettings are the settings of the golden: one which differs from its default, one which counts only later (n), and the limit of
// streams which, with a pool of 20 stated, is not below its budget of 16.
func threeSettings(conf *fakeConfig, stone string) {
	conf.has(stone, "eds.crypto.hash.algorithm", "SHA_512", "eds.session.timeout.minutes", "60", "eds.stream.max.downloads", "16")
	conf.allowed["eds.crypto.hash.algorithm"] = []string{"SHA_384", "SHA_512"}
}

// 12: the screen of the settings of a stone which has a flag, in braille and in ASCII; every line as wide as the screen.
func TestSettingsScreenGolden100x30(t *testing.T) {
	screen := func(profile Profile) string {
		conf := newFakeConfig()
		threeSettings(conf, "alpha")
		m, _ := settingsWorld(t, conf, 100, 30, profile)
		open(m, "alpha")
		hit(m, "j")
		hit(m, "j") // the limit of streams
		hit(m, "p")
		typeIn(m, "20")
		hit(m, "enter")
		return m.render()
	}
	braille := screen(unicodePlain)
	checkShape(t, "braille", braille, 100, 30)
	golden(t, "settings_100x30_braille.golden", braille)
	ascii := screen(asciiPlain)
	checkShape(t, "ascii", ascii, 100, 30)
	golden(t, "settings_100x30_ascii.golden", ascii)
	for _, want := range []string{"Settings of Alpha stone (alpha)", "eds.stream.max.downloads", "eds.session.timeout.minutes", "Flags 1", "On the container", "EDS_DB_POOL_SIZE", "read 12:10 (0 s ago)"} {
		if !strings.Contains(braille, want) {
			t.Errorf("the screen lacks %q:\n%s", want, braille)
		}
	}
	if !strings.Contains(braille, "!! ") || !strings.Contains(braille, "fix: eds.stream.max.downloads=15 (x)") || !strings.Contains(braille, "EDS_DB_POOL_SIZE=") {
		t.Errorf("the flag, its mark and its fix are not shown:\n%s", braille)
	}
}

// 12: at larger sizes every line is as wide as the screen and there are as many lines as the screen is high, with the titles; at 99 x 30 and
// 20 x 6 one line says what Tolk needs, with no panic, on every screen of the settings.
func TestSettingsScreenStructure(t *testing.T) {
	for _, size := range [][2]int{{100, 30}, {140, 40}, {200, 50}} {
		for _, profile := range []Profile{unicodePlain, asciiPlain} {
			conf := newFakeConfig()
			threeSettings(conf, "alpha")
			m, _ := settingsWorld(t, conf, size[0], size[1], profile)
			open(m, "alpha")
			screen := m.render()
			checkShape(t, "settings", screen, size[0], size[1])
			for _, title := range []string{"Settings of Alpha stone (alpha)", "Flags", "On the container (set there, not here)", "Setting", "Esc back"} {
				if !strings.Contains(screen, title) {
					t.Errorf("%dx%d lacks %q", size[0], size[1], title)
				}
			}
			// What is open over it keeps the shape.
			hit(m, "j")
			hit(m, "j")
			for _, open := range []string{"enter", "enter", "esc", "l", "esc", "p"} {
				hit(m, open)
				checkShape(t, "settings with "+open, m.render(), size[0], size[1])
			}
			hit(m, "esc")
			hit(m, "esc")
			press(m, "f")
			checkShape(t, "flags", m.render(), size[0], size[1])
		}
	}
	conf := newFakeConfig()
	threeSettings(conf, "alpha")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	m.Update(tea.WindowSizeMsg{Width: 99, Height: 30})
	if got := m.render(); got != m.st.fit("Tolk needs 100 x 30, this is 99 x 30", 99) {
		t.Errorf("99 x 30: %q", got)
	}
	m.Update(tea.WindowSizeMsg{Width: 20, Height: 6})
	if one := m.render(); strings.Contains(one, "\n") || width(one) != 20 {
		t.Errorf("20 x 6: %q", one)
	}
	for _, size := range [][2]int{{1, 1}, {0, 0}, {100, 29}} {
		m.Update(tea.WindowSizeMsg{Width: size[0], Height: size[1]})
		_ = m.render()
	}
	m.Update(tea.MouseClickMsg{X: 3, Y: 3, Button: tea.MouseLeft})
	m.Update(tea.MouseWheelMsg{X: 3, Y: 3, Button: tea.MouseWheelDown})
}

// 13: a stone kept with a key only: s asks nothing and shows no value, the hints, the flags of the status and a line which says that a
// login is asked.
func TestKeyOnlyStoneAsksNothing(t *testing.T) {
	conf := newFakeConfig()
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	no := false
	m.find("bravo").view.Status.Persistent = &no
	m.sel = "bravo"
	if cmd := hit(m, "s"); cmd != nil {
		t.Errorf("s made a command for a stone with a key only")
	}
	screen := m.render()
	for _, want := range []string{"kept with a status key only", "a login is asked at the first change", "EDS_DB_POOL_SIZE", "in-memory database", "Flags 1"} {
		if !strings.Contains(screen, want) {
			t.Errorf("the screen lacks %q:\n%s", want, screen)
		}
	}
	if strings.Contains(screen, "eds.stream.max.downloads") {
		t.Errorf("a value is shown:\n%s", screen)
	}
	if hit(m, "r") != nil || hit(m, "enter") != nil {
		t.Error("a key asked a stone which has no login")
	}
	if len(conf.calls()) != 0 {
		t.Errorf("the Configurer was called: %v", conf.calls())
	}
}

// 14: a stone with an account: s reads once with no login, the rows appear, r reads again, and no prompt is drawn.
func TestAccountStoneReadsWithNoLogin(t *testing.T) {
	conf := newFakeConfig()
	threeSettings(conf, "alpha")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	calls := conf.calls()
	if len(calls) != 1 || calls[0].op != "read" || calls[0].login {
		t.Fatalf("the first read: %+v", calls)
	}
	screen := m.render()
	for _, want := range []string{"eds.session.timeout.minutes", "60", "480", "eds.stream.max.downloads"} {
		if !strings.Contains(screen, want) {
			t.Errorf("the screen lacks %q:\n%s", want, screen)
		}
	}
	if strings.Contains(screen, "Login to") || m.sub != subNone {
		t.Error("a prompt is drawn for a read")
	}
	conf.store("alpha", "eds.session.timeout.minutes", "120")
	drive(m, hit(m, "r"))
	if conf.count("read", "alpha") != 2 || conf.calls()[1].login || !strings.Contains(m.render(), "120") {
		t.Errorf("r: %+v", conf.calls())
	}
}

// 15: the first change asks for the login before any call of Change; the second within the idle time asks nothing; after l it asks again.
func TestLoginIsAskedAtTheFirstChange(t *testing.T) {
	conf := newFakeConfig()
	threeSettings(conf, "alpha")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	hit(m, "j") // the session timeout
	change := func(value string) {
		hit(m, "enter")
		for range 4 {
			hit(m, "backspace")
		}
		typeIn(m, value)
		hit(m, "enter") // to the confirm
	}
	change("90")
	drive(m, hit(m, "y"))
	if m.sub != subPrompt || conf.count("change", "") != 0 || !strings.Contains(m.render(), "Login to Alpha stone (alpha)") {
		t.Fatalf("no prompt before the change: sub %v, %d changes", m.sub, conf.count("change", ""))
	}
	if strings.Contains(m.render(), "Account:  ") || !strings.Contains(m.render(), "Account: admin") {
		t.Errorf("the account of the container is not shown:\n%s", m.render())
	}
	typeIn(m, pass)
	drive(m, hit(m, "enter"))
	if conf.count("change", "alpha") != 1 || conf.value("alpha", "eds.session.timeout.minutes") != "90" {
		t.Fatalf("the change after the login: %d, %q", conf.count("change", "alpha"), conf.value("alpha", "eds.session.timeout.minutes"))
	}
	last := conf.calls()[len(conf.calls())-1]
	if string(last.pass) != pass || last.account != "admin" || last.key != "eds.session.timeout.minutes" || last.value != "90" {
		t.Errorf("the change was sent as %+v", last)
	}
	if !strings.Contains(m.render(), "set eds.session.timeout.minutes to 90") {
		t.Errorf("the screen does not say what was set:\n%s", m.render())
	}
	// The second change asks nothing.
	change("100")
	drive(m, hit(m, "y"))
	if m.sub == subPrompt || conf.count("change", "alpha") != 2 || conf.value("alpha", "eds.session.timeout.minutes") != "100" {
		t.Errorf("the second change asked again: sub %v, %d changes", m.sub, conf.count("change", "alpha"))
	}
	// After l it asks again.
	hit(m, "l")
	change("110")
	drive(m, hit(m, "y"))
	if m.sub != subPrompt || conf.count("change", "alpha") != 2 {
		t.Errorf("after l: sub %v, %d changes", m.sub, conf.count("change", "alpha"))
	}
	// A stone with no account in the container asks for the account too.
	conf.has("bravo", "eds.session.timeout.minutes", "60")
	hit(m, "esc")
	hit(m, "esc")
	hit(m, "esc")
	hit(m, "esc")
	if m.screen != screenMain {
		t.Fatalf("still on screen %v, sub %v", m.screen, m.sub)
	}
	m.sel = "bravo"
	drive(m, hit(m, "s"))
	drive(m, login(m, "ops", pass))
	if conf.count("read", "bravo") != 1 || !conf.calls()[len(conf.calls())-1].login || conf.calls()[len(conf.calls())-1].account != "ops" {
		t.Errorf("the read of a stone with a key only: %+v", conf.calls())
	}
}

// 16: the value is checked by its kind before anything is sent; the range is the stone's: its refusal is shown and the edit stays.
func TestEditIsCheckedLocally(t *testing.T) {
	conf := newFakeConfig()
	conf.has("alpha", "eds.stream.max.downloads", "16", "eds.recovery.enabled", "true", "eds.crypto.hash.algorithm", "SHA_512", "eds.stone.name", "x")
	conf.allowed["eds.crypto.hash.algorithm"] = []string{"SHA_384", "SHA_512"}
	conf.failChange = func(_ string, _ Login, key, value string) error {
		if key == "eds.stream.max.downloads" && value == "1001" {
			return refusal(492, "The setting eds.stream.max.downloads needs a value from 0 to 1000.")
		}
		return nil
	}
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	m.field = ""
	rowOf := func(key string) {
		for i, ln := range m.settingLines(m.find("alpha")) {
			if ln.key == key {
				m.moveSetting(m.find("alpha"), i)
			}
		}
	}
	// A letter in a number.
	rowOf("eds.stream.max.downloads")
	hit(m, "enter")
	typeIn(m, "x")
	hit(m, "enter")
	if m.sub != subEdit || !strings.Contains(m.render(), "digits only") {
		t.Errorf("a letter in a number:\n%s", m.render())
	}
	// Nothing to change.
	hit(m, "backspace")
	hit(m, "enter")
	if !strings.Contains(m.render(), "nothing to change") {
		t.Errorf("the same value:\n%s", m.render())
	}
	hit(m, "esc")
	// A text which is longer than 256 characters is refused for the name; an empty line clears it; another key takes no empty line.
	rowOf("eds.stone.name")
	hit(m, "enter")
	typeIn(m, strings.Repeat("y", 256))
	hit(m, "enter")
	if m.sub != subEdit || !strings.Contains(m.render(), "at most 256") {
		t.Errorf("257 characters:\n%s", m.render())
	}
	hit(m, "ctrl+u")
	hit(m, "enter")
	if m.sub != subConfirm {
		t.Errorf("the name can not be cleared: sub %v\n%s", m.sub, m.render())
	}
	hit(m, "esc")
	rowOf("eds.stream.max.downloads")
	hit(m, "enter")
	hit(m, "ctrl+u")
	hit(m, "enter")
	if m.sub != subEdit || !strings.Contains(m.render(), "needs a value") {
		t.Errorf("an empty line for a number:\n%s", m.render())
	}
	hit(m, "esc")
	// maybe in a bool, and the choice of a bool is true or false.
	rowOf("eds.recovery.enabled")
	hit(m, "enter")
	typeIn(m, "maybe")
	if m.edit.value != "true" {
		t.Errorf("a bool took text: %q", m.edit.value)
	}
	hit(m, "space")
	if m.edit.value != "false" {
		t.Errorf("space did not choose: %q", m.edit.value)
	}
	hit(m, "esc")
	// An enum is one of what the stone offers.
	rowOf("eds.crypto.hash.algorithm")
	hit(m, "enter")
	typeIn(m, "MD5")
	hit(m, "right")
	if m.edit.value != "SHA_384" && m.edit.value != "SHA_512" {
		t.Errorf("the choice: %q", m.edit.value)
	}
	m.edit.value = "MD5"
	hit(m, "enter")
	if m.sub != subEdit || !strings.Contains(m.render(), "takes one of: SHA_384, SHA_512") {
		t.Errorf("a value the stone does not offer:\n%s", m.render())
	}
	hit(m, "esc")
	if n := conf.count("change", ""); n != 0 {
		t.Errorf("a change was sent by a value which is wrong: %d", n)
	}
	// The range is not checked here: 1001 is sent, the stone's text is shown, the edit stays with the value.
	rowOf("eds.stream.max.downloads")
	hit(m, "enter")
	hit(m, "ctrl+u")
	typeIn(m, "1001")
	hit(m, "enter")
	hit(m, "y")
	typeIn(m, pass)
	drive(m, hit(m, "enter"))
	if conf.count("change", "") != 1 || m.sub != subEdit || m.edit.value != "1001" || conf.value("alpha", "eds.stream.max.downloads") != "16" {
		t.Fatalf("a refusal of the range: %d changes, sub %v, value %q", conf.count("change", ""), m.sub, m.edit.value)
	}
	if !strings.Contains(m.render(), "needs a value from 0 to 1000") {
		t.Errorf("the stone's text is not shown:\n%s", m.render())
	}
	if n := len(conf.calls()); conf.calls()[n-1].op != "change" {
		t.Errorf("the last call: %+v", conf.calls()[n-1])
	}
}

// 17: the confirm shows what is to be sent; n, Esc and any other key send nothing; y sends exactly one change with the one key; a change
// which would make a flag shows it and is not forbidden.
func TestConfirm(t *testing.T) {
	conf := newFakeConfig()
	conf.has("alpha", "eds.stream.max.downloads", "16", "eds.crypto.hash.algorithm", "SHA_512", "eds.recovery.enabled", "true")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	drive(m, login(m, "", pass))
	edit := func(key, value string) {
		for i, ln := range m.settingLines(m.find("alpha")) {
			if ln.key == key {
				m.moveSetting(m.find("alpha"), i)
			}
		}
		hit(m, "enter")
		if m.edit.kind == stonesettings.Bool || len(m.edit.allowed) > 0 {
			m.edit.value = value
		} else {
			hit(m, "ctrl+u")
			typeIn(m, value)
		}
		hit(m, "enter")
	}
	edit("eds.stream.max.downloads", "24") // the budget of the assumed pool
	screen := m.render()
	for _, want := range []string{"Stone: Alpha stone (alpha)", "Setting: eds.stream.max.downloads", "From: 16", "To: 24", "the stone applies it at once", "This makes the flag: ! "} {
		if !strings.Contains(screen, want) {
			t.Errorf("the confirm lacks %q:\n%s", want, screen)
		}
	}
	hit(m, "esc")
	for _, leave := range []string{"n", "esc", "x", "enter"} {
		edit("eds.stream.max.downloads", "24")
		drive(m, hit(m, leave))
		if m.sub != subNone || conf.count("change", "") != 0 {
			t.Errorf("%s sent something or did not leave: sub %v", leave, m.sub)
		}
	}
	// A change which is only effective later says so; one which weakens says so.
	edit("eds.crypto.hash.algorithm", "SHA_384")
	conf.allowed["eds.crypto.hash.algorithm"] = []string{"SHA_384", "SHA_512"}
	if screen := m.render(); !strings.Contains(screen, "it counts only for what is made after it") {
		t.Errorf("the effect of a setting which counts later:\n%s", screen)
	}
	hit(m, "esc")
	edit("eds.recovery.enabled", "false")
	if screen := m.render(); !strings.Contains(screen, "this weakens the stone") {
		t.Errorf("the care of a setting which weakens:\n%s", screen)
	}
	hit(m, "esc")
	// y sends exactly one change, with the one key.
	edit("eds.stream.max.downloads", "24")
	drive(m, hit(m, "y"))
	if conf.count("change", "") != 1 {
		t.Fatalf("%d changes", conf.count("change", ""))
	}
	only := conf.calls()[len(conf.calls())-1]
	if only.key != "eds.stream.max.downloads" || only.value != "24" || conf.value("alpha", "eds.recovery.enabled") != "true" {
		t.Errorf("the change: %+v", only)
	}
	// It was not forbidden, and its flag is now there.
	if got := m.findings(m.find("alpha")); len(got) != 1 || got[0].Rule != stonesettings.StreamsPool {
		t.Errorf("the flags after the change: %+v", got)
	}
}

// 18: the stone holds another value than the one the edit began from: nothing is sent, the screen says so, and a second y sends.
func TestChangedMeanwhile(t *testing.T) {
	conf := newFakeConfig()
	conf.has("alpha", "eds.session.timeout.minutes", "60")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	drive(m, login(m, "", pass))
	hit(m, "enter")
	hit(m, "backspace")
	hit(m, "backspace")
	typeIn(m, "90")
	hit(m, "enter")
	conf.store("alpha", "eds.session.timeout.minutes", "75") // another administrator, in the same second
	drive(m, hit(m, "y"))
	if conf.count("change", "") != 0 || m.sub != subConfirm || !strings.Contains(m.render(), "changed meanwhile: now 75") {
		t.Fatalf("a value which moved: %d changes, sub %v\n%s", conf.count("change", ""), m.sub, m.render())
	}
	if !strings.Contains(m.render(), "From: 75") {
		t.Errorf("the confirm does not begin from the new value:\n%s", m.render())
	}
	drive(m, hit(m, "y"))
	if conf.count("change", "") != 1 || conf.value("alpha", "eds.session.timeout.minutes") != "90" {
		t.Errorf("the second y: %d changes, %q", conf.count("change", ""), conf.value("alpha", "eds.session.timeout.minutes"))
	}
}

// settingChange runs a change of the session timeout of alpha to 90 to the point where the stone has answered.
func settingChange(t *testing.T, conf *fakeConfig) *stonesModel {
	t.Helper()
	conf.has("alpha", "eds.session.timeout.minutes", "60")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	drive(m, login(m, "", pass))
	hit(m, "enter")
	hit(m, "backspace")
	hit(m, "backspace")
	typeIn(m, "90")
	hit(m, "enter")
	drive(m, hit(m, "y"))
	return m
}

// 19: refusals. 403 marks the stone read-only for this login, shows the stone's text and offers no edit; 401 forgets the login (the slice
// is zeroed) and says the stone refused it; 503 says busy and keeps the edit; none of them repeats the call by itself.
func TestRefusals(t *testing.T) {
	// 403.
	conf := newFakeConfig()
	conf.failChange = func(string, Login, string, string) error {
		return refusal(403, "Cannot complete this request, as it is only allowed for the Stone Administrator.")
	}
	m := settingChange(t, conf)
	if !m.find("alpha").set.readOnly || m.sub != subNone || !strings.Contains(m.render(), "only allowed for the Stone Administrator") || !strings.Contains(m.render(), "read-only for this login") {
		t.Errorf("403:\n%s", m.render())
	}
	hit(m, "enter")
	if m.sub != subNone || !strings.Contains(m.render(), "refused changes to this login") {
		t.Errorf("an edit is offered after 403: sub %v", m.sub)
	}
	drive(m, hit(m, "r"))
	if conf.count("read", "alpha") < 2 || conf.count("change", "") != 1 {
		t.Errorf("the read does not work after 403, or the change was repeated: %d reads, %d changes", conf.count("read", "alpha"), conf.count("change", ""))
	}

	// 401.
	conf = newFakeConfig()
	conf.failChange = func(string, Login, string, string) error {
		return refusal(401, "Cannot authenticate the Account from the given Credentials.")
	}
	m = settingChange(t, conf)
	held := conf.calls()[len(conf.calls())-1].ref // the copy the call was given
	model := m.find("alpha").set
	if len(model.secret) != 0 || !strings.Contains(m.render(), "the stone refused the login") || m.sub != subNone || conf.count("change", "") != 1 {
		t.Errorf("401: secret %q, change calls %d\n%s", model.secret, conf.count("change", ""), m.render())
	}
	if !zero(held) {
		t.Errorf("the copy of the ask was not zeroed: %q", held)
	}

	// 503.
	conf = newFakeConfig()
	conf.failChange = func(string, Login, string, string) error { return refusal(503, "The stone is checking passphrases.") }
	m = settingChange(t, conf)
	if m.sub != subEdit || len(m.find("alpha").set.secret) == 0 || conf.count("change", "") != 1 || !strings.Contains(m.render(), "busy") || m.edit.value != "90" {
		t.Errorf("503: sub %v\n%s", m.sub, m.render())
	}
	// Sending again is the person's act, not the program's.
	hit(m, "enter")
	drive(m, hit(m, "y"))
	if conf.count("change", "") != 2 {
		t.Errorf("the second y: %d changes", conf.count("change", ""))
	}
}

// 36: a change whose answer did not come is read again, and the stored value is shown; it never says "not changed". A 503 on a stone with a
// key only keeps the edit and the login and makes no second call by itself.
func TestChangeCutOffIsReRead(t *testing.T) {
	conf := newFakeConfig()
	conf.failChange = func(stone string, _ Login, key, value string) error {
		conf.store(stone, key, value) // the stone took it; the answer did not come
		return context.DeadlineExceeded
	}
	m := settingChange(t, conf)
	if conf.count("change", "") != 1 || conf.count("read", "alpha") != 4 {
		t.Errorf("the calls: %d changes, %d reads (on opening, with the login, before the change, after it)", conf.count("change", ""), conf.count("read", "alpha"))
	}
	screen := m.render()
	if !strings.Contains(screen, "the answer did not come; the stone now holds eds.session.timeout.minutes = 90") || strings.Contains(screen, "not changed") {
		t.Errorf("the unknown outcome is not said:\n%s", screen)
	}
	if m.sub != subNone || !strings.Contains(screen, "90") {
		t.Errorf("sub %v", m.sub)
	}

	// A stone with a key only: a 503 keeps the edit and the login, with no call by itself.
	conf = newFakeConfig()
	conf.has("bravo", "eds.session.timeout.minutes", "60")
	conf.failChange = func(string, Login, string, string) error { return refusal(503, "busy") }
	m, _ = settingsWorld(t, conf, 100, 30, unicodePlain)
	m.sel = "bravo"
	hit(m, "s")
	drive(m, login(m, "ops", pass))
	hit(m, "enter")
	hit(m, "backspace")
	hit(m, "backspace")
	typeIn(m, "90")
	hit(m, "enter")
	drive(m, hit(m, "y"))
	if m.sub != subEdit || len(m.find("bravo").set.secret) == 0 || conf.count("change", "") != 1 || conf.count("read", "bravo") != 2 {
		t.Errorf("503 on a stone with a key only: sub %v, %d changes, %d reads", m.sub, conf.count("change", ""), conf.count("read", "bravo"))
	}
	for _, call := range conf.calls() {
		if call.op == "read" && !call.login {
			t.Errorf("a read of a stone with a key only went without the login: %+v", call)
		}
	}
}

// 20: x opens the edit with the value a flag suggests; the flags are made again from the answer of a change, and the flag is gone.
func TestFixEndsTheFlag(t *testing.T) {
	conf := newFakeConfig()
	conf.has("alpha", "eds.stream.max.downloads", "24", "eds.data.max.total.size", "10", "eds.data.max.inline.size", "20")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	if got := m.findings(m.find("alpha")); len(got) != 2 {
		t.Fatalf("the flags: %+v", got)
	}
	// The flags are in the order of the rules: the streams first.
	hit(m, "x")
	if m.sub != subEdit || m.edit.key != "eds.stream.max.downloads" || m.edit.value != "23" || m.edit.old != "24" {
		t.Fatalf("x: sub %v, edit %+v", m.sub, m.edit)
	}
	hit(m, "enter")
	if screen := m.render(); !strings.Contains(screen, "This ends the flag") {
		t.Errorf("the confirm does not say that it ends the flag:\n%s", screen)
	}
	drive(m, hit(m, "y")) // the prompt
	typeIn(m, pass)
	drive(m, hit(m, "enter"))
	if conf.value("alpha", "eds.stream.max.downloads") != "23" {
		t.Fatalf("the fix was not sent: %q", conf.value("alpha", "eds.stream.max.downloads"))
	}
	for _, f := range m.findings(m.find("alpha")) {
		if f.Rule == stonesettings.StreamsPool {
			t.Errorf("the flag is still there: %+v", f)
		}
	}
	// The other flag is selected with Tab and ended too; a flag with no fix says so.
	hit(m, "x")
	if m.edit.key != "eds.data.max.total.size" || m.edit.value != "0" {
		t.Errorf("x on the next flag: %+v", m.edit)
	}
	hit(m, "esc")
	no := false
	m.find("alpha").view.Status.Persistent = &no
	conf.store("alpha", "eds.data.max.total.size", "0")
	drive(m, hit(m, "r"))
	hit(m, "x")
	if m.sub != subNone || !strings.Contains(m.render(), "No setting ends this flag") {
		t.Errorf("a flag with no fix: sub %v\n%s", m.sub, m.render())
	}
}

// The flags are a function of the pool the person states.
func TestPoolStated(t *testing.T) {
	conf := newFakeConfig()
	conf.has("alpha", "eds.stream.max.downloads", "24")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	got := m.findings(m.find("alpha"))
	if len(got) != 1 || got[0].Level != status.Watch || !strings.Contains(m.render(), "assumed") {
		t.Fatalf("the assumed pool: %+v", got)
	}
	hit(m, "p")
	typeIn(m, "0")
	hit(m, "enter")
	if m.sub != subPool || !strings.Contains(m.render(), "A whole number from 1 to 100000") {
		t.Errorf("a pool of 0:\n%s", m.render())
	}
	hit(m, "backspace")
	typeIn(m, "50")
	hit(m, "enter")
	if got := m.findings(m.find("alpha")); len(got) != 0 {
		t.Errorf("24 streams in a pool of 50: %+v", got)
	}
	hit(m, "p")
	hit(m, "esc")
	if m.find("alpha").set.pool != (stonesettings.Pool{Size: 50, Stated: true}) {
		t.Errorf("Esc changed the pool: %+v", m.find("alpha").set.pool)
	}
	typeIn(m, "") // nothing
	conf.store("alpha", "eds.stream.max.downloads", "40")
	drive(m, hit(m, "r"))
	if got := m.findings(m.find("alpha")); len(got) != 1 || got[0].Level != status.Near || !strings.Contains(m.render(), "stated") {
		t.Errorf("40 in a pool of 50: %+v", got)
	}
}

// The flags of all stones and the detail line: the status-only flag is there before anything is read; the detail line is as the plain stones view's when there
// is none.
func TestFlagsOfAllStones(t *testing.T) {
	conf := newFakeConfig()
	conf.has("alpha", "eds.stream.max.downloads", "0")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	m.sel = "alpha"
	if strings.Contains(m.render(), "(f)") {
		t.Errorf("a flag before anything is known:\n%s", m.render())
	}
	no := false
	m.find("bravo").view.Status.Persistent = &no
	m.sel = "bravo"
	if !strings.Contains(m.render(), "! 1 flag (f)") {
		t.Errorf("the detail line of a stone with a flag:\n%s", m.render())
	}
	open(m, "alpha")
	hit(m, "esc")
	if !strings.Contains(m.render(), "! 1 flag (f)") {
		t.Errorf("the flag of the settings is not in the detail line:\n%s", m.render())
	}
	hit(m, "f")
	screen := m.render()
	checkShape(t, "flags", screen, 100, 30)
	if !strings.Contains(screen, "Flags of all stones") || !strings.Contains(screen, "bravo") || !strings.Contains(screen, "in-memory") || !strings.Contains(screen, "No limit of streams") {
		t.Errorf("the list of the flags:\n%s", screen)
	}
	hit(m, "esc")
	if m.screen != screenMain {
		t.Error("Esc does not leave the flags")
	}
}

// 37: what a stone says is cleaned before it is drawn: the name, a value, a custom key and the text of a refusal.
func TestHostileSettingValue(t *testing.T) {
	hostile := "\x1b]0;owned\x07\x1b[2Jevil\x1b[31m\r\u202e"
	conf := newFakeConfig()
	conf.has("alpha", "eds.stone.name", hostile, "eds.cors.value", hostile, "my\x1b[31mkey"+hostile, hostile, "eds.session.timeout.minutes", "60")
	conf.failChange = func(string, Login, string, string) error { return refusal(492, "no \x1b]52;c;AAAA\x07"+hostile) }
	for _, profile := range []Profile{unicodePlain, unicodeColor} {
		m, _ := settingsWorld(t, conf, 100, 30, profile)
		open(m, "alpha")
		check := func(what string) {
			t.Helper()
			screen := m.render()
			stripped := ansi.Strip(screen)
			if strings.ContainsAny(stripped, "\x1b\x07\r\u202e") || strings.Contains(stripped, "owned") || strings.Contains(stripped, "AAAA") {
				t.Errorf("%s: a hostile text got through: %q", what, screen)
			}
			if profile == unicodePlain && strings.Contains(screen, "\x1b") {
				t.Errorf("%s: an escape in a plain screen: %q", what, screen)
			}
		}
		check("the list")
		for i := range m.settingLines(m.find("alpha")) {
			m.moveSetting(m.find("alpha"), i)
			check("a row")
		}
		// The edit and the confirm of the name show the old value, the refusal shows the stone's text.
		for i, ln := range m.settingLines(m.find("alpha")) {
			if ln.key == "eds.session.timeout.minutes" {
				m.moveSetting(m.find("alpha"), i)
			}
		}
		hit(m, "enter")
		check("the edit")
		typeIn(m, "5")
		hit(m, "enter")
		check("the confirm")
		hit(m, "y")
		typeIn(m, pass)
		drive(m, hit(m, "enter"))
		check("the refusal")
		if !strings.Contains(ansi.Strip(m.render()), "evil") {
			t.Errorf("the cleaned text is not shown:\n%s", m.render())
		}
	}
}

// 34: a passphrase which has q, l, s, p, f, r and d in it is typed without quitting, switching or opening anything; Esc ends the prompt only;
// Ctrl-C ends the view.
func TestKeysInTheModesAreText(t *testing.T) {
	conf := newFakeConfig()
	threeSettings(conf, "alpha")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	hit(m, "l")
	if m.sub != subPrompt {
		t.Fatal("l did not open the prompt")
	}
	for _, r := range pass {
		_, cmd := m.Update(keyOf(string(r)))
		if cmd != nil {
			t.Fatalf("the key %q made a command (quit?)", r)
		}
		if m.sub != subPrompt || m.screen != screenSettings || m.cur != "alpha" || m.day {
			t.Fatalf("the key %q changed the mode: screen %v, sub %v, day %v", r, m.screen, m.sub, m.day)
		}
	}
	if string(m.typed) != pass {
		t.Errorf("the passphrase was not typed whole")
	}
	if n := len(conf.calls()); n != 1 {
		t.Errorf("a key asked a stone: %d calls", n)
	}
	hit(m, "esc")
	if m.sub != subNone || m.screen != screenSettings || len(m.typed) != 0 || len(m.find("alpha").set.secret) != 0 {
		t.Errorf("Esc: screen %v, sub %v, typed %q", m.screen, m.sub, m.typed)
	}
	// The same letters in an edit are text, and in the pool, where they are refused as not numbers.
	hit(m, "enter")
	for _, r := range "qlspfrd" {
		hit(m, string(r))
	}
	if m.sub != subEdit || m.screen != screenSettings {
		t.Errorf("letters in an edit: sub %v", m.sub)
	}
	hit(m, "esc")
	hit(m, "p")
	for _, r := range "qlspfrd" {
		hit(m, string(r))
	}
	if m.sub != subPool || m.screen != screenSettings {
		t.Errorf("letters in the pool: sub %v", m.sub)
	}
	hit(m, "esc")
	// Ctrl-C ends the view from every mode.
	for _, setup := range []func(){func() {}, func() { hit(m, "l") }, func() { hit(m, "esc"); hit(m, "enter") }, func() { hit(m, "esc"); hit(m, "p") }} {
		setup()
		if _, cmd := m.Update(key("ctrl+c")); cmd == nil || cmd() != tea.Quit() {
			t.Errorf("Ctrl-C does not end the view in sub %v", m.sub)
		}
	}
}

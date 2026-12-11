package tui

import (
	"strings"
	"testing"
	"time"

	tea "charm.land/bubbletea/v2"
)

// 21, 36, 38: a change which is given up (the clock ended it while the call still ran) keeps the stone's slot, says so, and is read again
// when the call has returned (the release): the screen then shows what the stone holds. The call is held by a channel, never by a time.
func TestGivenUpChangeIsReRead(t *testing.T) {
	conf := newFakeConfig()
	release := make(chan struct{})
	conf.failChange = func(stone string, _ Login, key, value string) error {
		conf.store(stone, key, value) // the stone took it
		<-release                     // and the answer does not come until the test lets it
		return nil
	}
	conf.has("alpha", "eds.session.timeout.minutes", "60")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	m.timeout = time.Hour
	open(m, "alpha")
	drive(m, login(m, "", pass))
	hit(m, "enter")
	hit(m, "backspace")
	hit(m, "backspace")
	typeIn(m, "90")
	hit(m, "enter")

	m.timeout = time.Nanosecond // the ask is given up at once; the call goes on
	cmd := hit(m, "y")
	msg, ok := cmd().(settingsMsg)
	if !ok || msg.late == nil || !msg.failed || msg.ask.kind != askChange {
		t.Fatalf("the ask was not given up: %#v", msg)
	}
	m.timeout = time.Hour // the re-read after the release is not given up
	_, wait := m.Update(msg)
	r := m.find("alpha")
	if !r.inFlight || r.set.pending == nil || r.set.pending.kind != askRead || r.set.pending.cut != "eds.session.timeout.minutes" {
		t.Fatalf("the slot after the give-up: inFlight %v, pending %+v", r.inFlight, r.set.pending)
	}
	if m.sub != subNone {
		t.Errorf("the edit stays open after a change which may have happened: sub %v", m.sub)
	}
	if conf.count("change", "alpha") > 1 {
		t.Errorf("%d changes", conf.count("change", "alpha"))
	}

	close(release) // the call returns
	released, ok := wait().(settingsReleased)
	if !ok || released.name != "alpha" {
		t.Fatalf("the release: %#v", released)
	}
	_, next := m.Update(released)
	drive(m, next)
	if conf.count("change", "alpha") != 1 {
		t.Errorf("%d changes in all", conf.count("change", "alpha"))
	}
	if conf.count("read", "alpha") != 4 {
		t.Errorf("%d reads (on opening, with the login, before the change, the re-read)", conf.count("read", "alpha"))
	}
	if screen := m.render(); !strings.Contains(screen, "the answer did not come; the stone now holds eds.session.timeout.minutes = 90") {
		t.Errorf("the unknown outcome is not said:\n%s", screen)
	}
	if r.inFlight || r.set.pending != nil {
		t.Errorf("the slot is not free: inFlight %v, pending %+v", r.inFlight, r.set.pending)
	}
}

// The flags screen has no table: a click or the wheel on it does not move the selection of the main table.
func TestFlagsScreenIsInertToTheMouse(t *testing.T) {
	conf := newFakeConfig()
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	hit(m, "f")
	if m.screen != screenFlags {
		t.Fatal("the flags screen did not open")
	}
	sel, top := m.sel, m.top
	g := m.geometry()
	for y := 0; y < 30; y++ {
		m.Update(tea.MouseClickMsg{X: 10, Y: y, Button: tea.MouseLeft})
		m.Update(tea.MouseWheelMsg{X: 10, Y: y, Button: tea.MouseWheelDown})
		m.Update(tea.MouseWheelMsg{X: 10, Y: y, Button: tea.MouseWheelUp})
	}
	m.Update(tea.MouseClickMsg{X: 10, Y: g.firstRow + 1, Button: tea.MouseLeft})
	if m.sel != sel || m.top != top {
		t.Errorf("the main table moved from %q/%d to %q/%d", sel, top, m.sel, m.top)
	}
}

// The passphrase being typed lives in one buffer of fixed capacity: it never grows (no partial copy is left by a reallocation), what does
// not fit is not taken, and a wipe zeroes the whole buffer.
func TestSecretBufferNeverGrows(t *testing.T) {
	conf := newFakeConfig()
	conf.has("alpha", "eds.session.timeout.minutes", "60")
	m, _ := settingsWorld(t, conf, 100, 30, unicodePlain)
	open(m, "alpha")
	hit(m, "l")
	typeIn(m, "abc")
	if cap(m.typed) != maxSecret {
		t.Fatalf("capacity %d", cap(m.typed))
	}
	buf := m.typed[:cap(m.typed)]
	m.Update(tea.PasteMsg{Content: strings.Repeat("x", maxSecret*2)}) // does not fit whole: not taken
	typeIn(m, strings.Repeat("y", maxSecret))
	if cap(m.typed) != maxSecret || len(m.typed) > maxSecret || &m.typed[:1][0] != &buf[0] {
		t.Errorf("the buffer was replaced or grew: len %d cap %d", len(m.typed), cap(m.typed))
	}
	if string(m.typed[:3]) != "abc" {
		t.Errorf("what was typed first is lost")
	}
	hit(m, "backspace")
	hit(m, "backspace")
	m.wipeAll()
	for i, b := range buf {
		if b != 0 {
			t.Fatalf("byte %d of the buffer is not zeroed", i)
		}
	}
}

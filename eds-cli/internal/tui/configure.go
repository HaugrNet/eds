package tui

import (
	"context"
	"encoding/base64"
	"errors"
	"strings"
	"time"

	tea "charm.land/bubbletea/v2"

	"github.com/HaugrNet/eds/eds-cli/internal/clean"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/stonesettings"
)

// Configuring (T8): the settings of one stone, read and changed by the stone's own route with a login which the person types in the view.

// Login is an account of a stone and its passphrase, typed in the view. The passphrase is a byte slice so that it can be zeroed.
type Login struct {
	Account    string
	Passphrase []byte
}

// Settings are the settings of a stone as it says them, and the values it offers for some.
type Settings struct {
	Values  map[string]string
	Allowed map[string][]string
}

// Configurer reads and changes the settings of a stone. The view never asks a stone by itself.
type Configurer interface {
	// Account is the account the container keeps for the stone, empty for a stone kept with a status key only.
	Account(stone string) string
	// Settings reads the settings: with the session of the container's account when login is nil, else with the typed login.
	Settings(ctx context.Context, stone string, login *Login) (Settings, error)
	// Change changes one setting with the typed login, and answers with the settings as the stone now has them.
	Change(ctx context.Context, stone string, login Login, key, value string) (Settings, error)
}

// idleLimit is how long the screen of the settings may stand without a key before the typed logins are forgotten.
const idleLimit = 5 * time.Minute

// The codes of the stone which the view tells apart.
const (
	codeForbidden  = 403
	codeRefused    = 401
	codeNotAllowed = 406
	codeSetting    = 492
	codeBusy       = 503
)

// stoneSettings is what the view holds of the settings of one stone.
type stoneSettings struct {
	read     bool
	values   Settings
	readAt   time.Time
	readOnly bool // the stone refused a change to this login (403)
	pool     stonesettings.Pool
	note     string
	// The typed login: the passphrase is zeroed when it is forgotten. The account is typed only for a stone which has none in the container.
	secret  []byte
	account string
	sel     int // the selected line of the list of settings
	top     int
	flag    int // the selected flag
	hint    int // the first line of the hints which is shown
	// pending waits for the end of the status ask which is out; out is the ask of the settings which is out. They never both hold an ask.
	pending *settingsAsk
	out     *settingsAsk
}

func newStoneSettings() *stoneSettings {
	return &stoneSettings{pool: stonesettings.Assumed()}
}

// forget zeroes the typed passphrase and everything which goes with the login.
func (s *stoneSettings) forget() {
	wipe(s.secret)
	s.secret, s.account, s.readOnly = nil, "", false
}

// wipe zeroes a byte slice in place, over its whole capacity (what a longer slice held before it was cut is zeroed too).
func wipe(b []byte) {
	b = b[:cap(b)]
	for i := range b {
		b[i] = 0
	}
}

// askKind is what an ask of the settings is.
type askKind int

const (
	askRead askKind = iota
	askChange
)

// settingsAsk is an ask of the settings which waits for the stone's slot, or is out.
type settingsAsk struct {
	kind  askKind
	key   string
	old   string // the value the edit began from
	value string
	// cut says that the ask re-reads after a change whose answer did not come: the key which was changed.
	cut string
}

// settingsMsg is the answer of an ask of the settings.
type settingsMsg struct {
	name     string
	ask      settingsAsk
	settings *Settings // nil when there is none
	moved    bool      // the stone held another value than the one the edit began from: nothing was sent
	failed   bool
	code     int    // the stone's return code, 0 when it did not answer
	text     string // why, cleaned, the passphrase replaced
	pre      bool   // the failure was in the read before a change
	panicked bool
	// late is set when the ask was given up on: it yields when the call has returned.
	late <-chan settingsMsg
}

// settingsReleased is the end of a call of the settings which had been given up on.
type settingsReleased struct{ name string }

// redact replaces the typed passphrase, and its Base64 form (which is how it is sent), in a text of the stone.
func redact(text string, secret []byte) string {
	if len(secret) == 0 {
		return text
	}
	text = strings.ReplaceAll(text, string(secret), "…")
	return strings.ReplaceAll(text, base64.StdEncoding.EncodeToString(secret), "…")
}

// stoneText is how a refusal of the stone is shown: what the stone says, cleaned, with the typed passphrase replaced; and its return code.
func stoneText(err error, secret []byte) (int, string) {
	var e *exit.Error
	if errors.As(err, &e) {
		text := e.ReturnMessage
		if text == "" {
			text = e.Message
		}
		return e.ReturnCode, clean.Line(redact(text, secret))
	}
	return 0, clean.Line(redact(err.Error(), secret))
}

// moved says whether the stone holds another value than the one an edit began from.
func moved(stored, began string) bool { return stored != began }

// run is the ask itself, in a goroutine of its own: the read, or for a change the read before it and then the change. login is the copy of
// the ask, wiped by its owner.
func runAsk(ctx context.Context, conf Configurer, name string, a settingsAsk, readWith, changeWith *Login) settingsMsg {
	msg := settingsMsg{name: name, ask: a}
	fail := func(err error, pre bool) settingsMsg {
		var secret []byte
		if changeWith != nil {
			secret = changeWith.Passphrase
		} else if readWith != nil {
			secret = readWith.Passphrase
		}
		msg.failed, msg.pre = true, pre
		msg.code, msg.text = stoneText(err, secret)
		return msg
	}
	if a.kind == askChange && changeWith == nil {
		return fail(errors.New(i18n.T("no login")), true)
	}
	got, err := conf.Settings(ctx, name, readWith)
	if err != nil {
		return fail(err, true)
	}
	if a.kind == askRead {
		msg.settings = &got
		return msg
	}
	if moved(got.Values[a.key], a.old) {
		msg.settings, msg.moved = &got, true
		return msg
	}
	changed, err := conf.Change(ctx, name, *changeWith, a.key, a.value)
	if err != nil {
		return fail(err, false)
	}
	msg.settings = &changed
	return msg
}

// startConfigure puts an ask of the settings out in the slot of the stone, which the caller has seen free. It makes the tick which was
// waiting out of date; the status of the stone is not asked while this is out.
func (m *stonesModel) startConfigure(r *row, a settingsAsk) tea.Cmd {
	r.inFlight = true
	r.gen++
	s := r.set
	s.out = &a
	// The ask works on its OWN copy of the passphrase, made here (not in the command: a wipe of the model's slice could come between) and
	// zeroed by the ask when it returns, also when it panics. A passphrase which is already zero is never sent.
	var typed *Login
	if len(s.secret) > 0 {
		typed = &Login{Account: m.accountOf(r), Passphrase: append([]byte(nil), s.secret...)}
	}
	var readWith, changeWith *Login
	if m.opts.Configure.Account(r.view.Name) == "" || (a.kind == askRead && typed != nil) {
		readWith = typed
	}
	changeWith = typed
	conf, parent, timeout, name := m.opts.Configure, m.ctx, m.timeout, r.view.Name
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(parent, timeout)
		defer cancel()
		done := make(chan settingsMsg, 1)
		go func() {
			// A goroutine of its own: a panic in the call would end the process with the alternate screen still on. It is the stone's
			// problem, and the login of this ask is forgotten. The copy of the passphrase is zeroed after the call has returned or has
			// panicked (the text of a panic is redacted first) and BEFORE the answer is delivered, so that nobody sees it half wiped.
			var got settingsMsg
			func() {
				defer func() {
					if p := recover(); p != nil {
						var secret []byte
						if typed != nil {
							secret = typed.Passphrase
						}
						got = settingsMsg{name: name, ask: a, failed: true, panicked: true, text: clean.Line(redact(i18n.T("the settings ask failed: %v", p), secret))}
					}
				}()
				got = runAsk(ctx, conf, name, a, readWith, changeWith)
			}()
			if typed != nil {
				wipe(typed.Passphrase)
			}
			done <- got
		}()
		select {
		case got := <-done:
			return got
		case <-ctx.Done():
			return settingsMsg{name: name, ask: a, failed: true, text: problemGone(), late: done}
		}
	}
}

// accountOf is the account of the login of a stone: the container's, else the one which was typed.
func (m *stonesModel) accountOf(r *row) string {
	if account := m.opts.Configure.Account(r.view.Name); account != "" {
		return account
	}
	return r.set.account
}

// afterSlot is what the stone's slot does when it is free again: the ask which waited for it, else the tick of the status.
func (m *stonesModel) afterSlot(r *row) tea.Cmd {
	if r.set != nil && r.set.pending != nil {
		a := *r.set.pending
		r.set.pending = nil
		if cmd := m.begin(r, a); cmd != nil {
			return cmd
		}
	}
	return m.after(r.delay, tickMsg{name: r.view.Name, gen: r.gen})
}

// begin starts an ask in the free slot of the stone. A change which finds no login (it was forgotten while the ask waited) is not sent:
// the login is asked for again, and a zeroed passphrase is never sent.
func (m *stonesModel) begin(r *row, a settingsAsk) tea.Cmd {
	s := r.set
	if a.kind == askChange && len(s.secret) == 0 {
		s.note = i18n.T("the login was forgotten: type it again, nothing was sent")
		if m.screen == screenSettings && m.cur == r.view.Name && m.edit.key == a.key {
			m.promptFor(r, forChange)
		}
		return nil
	}
	if a.kind == askRead && m.opts.Configure.Account(r.view.Name) == "" && len(s.secret) == 0 {
		return nil
	}
	return m.startConfigure(r, a)
}

// ask puts an ask of the settings in the stone's slot: at once when it is free, else it waits for the end of the ask which is out, and
// the screen says so.
func (m *stonesModel) ask(r *row, a settingsAsk) tea.Cmd {
	if r.inFlight {
		r.set.pending = &a
		return nil
	}
	return m.begin(r, a)
}

// settled takes the answer of an ask of the settings.
func (m *stonesModel) settled(msg settingsMsg) tea.Cmd {
	r := m.find(msg.name)
	if r == nil || r.set == nil {
		return nil
	}
	s := r.set
	if msg.late == nil {
		s.out = nil
	}
	if msg.late != nil {
		// Given up: the stone is not asked again before the call has returned (the slot stays taken). A change which was cut off has an
		// unknown outcome: it is read again then.
		s.note = i18n.T("the stone did not answer in time; its ask has not ended")
		if msg.ask.kind == askChange {
			s.pending = &settingsAsk{kind: askRead, cut: msg.ask.key}
			m.closeEdit()
		}
		late, name := msg.late, r.view.Name
		return func() tea.Msg { <-late; return settingsReleased{name} }
	}
	if msg.panicked {
		// The stone's problem: said on the screen, the login forgotten, the program goes on.
		s.forget()
		s.note = msg.text
		m.closeEdit()
		r.inFlight = false
		return m.afterSlot(r)
	}
	if msg.failed {
		cmd := m.refused(r, msg)
		if cmd != nil {
			return cmd
		}
		r.inFlight = false
		return m.afterSlot(r)
	}
	if msg.moved {
		s.values = *msg.settings
		s.read, s.readAt = true, m.now()
		now := s.values.Values[msg.ask.key]
		if m.editOf(msg) {
			m.edit.old, m.sub = now, subConfirm
		}
		s.note = i18n.T("changed meanwhile: now %s. Check it, and send again with y.", clean.Line(now))
		r.inFlight = false
		return m.afterSlot(r)
	}
	s.values, s.read, s.readAt = *msg.settings, true, m.now()
	switch {
	case msg.ask.kind == askChange:
		s.note = i18n.T("set %s to %s", clean.Line(msg.ask.key), clean.Line(msg.ask.value)) + "; " + m.effectText(msg.ask.key)
		m.closeEdit()
	case msg.ask.cut != "":
		s.note = i18n.T("the answer did not come; the stone now holds %s = %s", clean.Line(msg.ask.cut), clean.Line(s.values.Values[msg.ask.cut]))
	default:
		s.note = ""
	}
	s.sel = min(s.sel, max(0, len(m.settingLines(r))-1))
	r.inFlight = false
	return m.afterSlot(r)
}

// refused takes a failed ask: what the stone's code says, and what stays open. It returns a command when the slot goes on at once.
func (m *stonesModel) refused(r *row, msg settingsMsg) tea.Cmd {
	s := r.set
	change := msg.ask.kind == askChange && !msg.pre
	switch msg.code {
	case codeRefused:
		s.forget()
		s.note = i18n.T("the stone refused the login: %s", msg.text)
		m.closeEdit()
	case codeForbidden:
		s.readOnly = true
		s.note = msg.text
		m.closeEdit()
	case codeSetting, codeNotAllowed:
		s.note = msg.text
		if m.editOf(msg) {
			m.sub, m.edit.err = subEdit, msg.text
		}
	case codeBusy:
		s.note = i18n.T("the stone is busy (it is checking passphrases or has no room), try again: %s", msg.text)
		if m.editOf(msg) {
			m.sub, m.edit.err = subEdit, i18n.T("the stone is busy, try again")
		}
	case 0:
		if change {
			// The answer did not come, or the call failed on its way: the outcome is unknown, so the settings are read again and the stored
			// value is shown, never "not changed".
			s.note = i18n.T("the answer did not come: %s", msg.text)
			m.closeEdit()
			r.inFlight = false
			return m.begin(r, settingsAsk{kind: askRead, cut: msg.ask.key})
		}
		s.note = msg.text
		if m.editOf(msg) {
			m.sub = subConfirm
			s.note = i18n.T("nothing was changed: %s", msg.text)
		}
	default:
		s.note = msg.text
		if m.editOf(msg) {
			m.sub, m.edit.err = subEdit, msg.text
		}
	}
	return nil
}

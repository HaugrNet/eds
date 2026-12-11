package tui

import (
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	tea "charm.land/bubbletea/v2"

	"github.com/HaugrNet/eds/eds-cli/internal/clean"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/stonesettings"
)

// The keys of the screens of the settings (T8). While a prompt, an edit, a confirm or the pool is open the keys are for it alone: q, l, s,
// p, f, r, d are letters of a passphrase or a value, never commands, and Esc ends what is open and nothing else; Ctrl-C ends the view.

type screenKind int

const (
	screenMain screenKind = iota
	screenSettings
	screenFlags
)

type subKind int

const (
	subNone subKind = iota
	subPrompt
	subEdit
	subConfirm
	subPool
)

// purposeKind is what a login is asked for.
type purposeKind int

const (
	forLogin purposeKind = iota
	forChange
)

// editState is the change which is being made: the setting, the value it began from and the one it goes to.
type editState struct {
	key, old, value string
	kind            stonesettings.Kind
	allowed         []string
	err             string
}

// openSettings opens the settings of the selected stone and reads them where that needs no prompt.
func (m *stonesModel) openSettings() tea.Cmd {
	r := m.find(m.sel)
	if r == nil {
		return nil
	}
	if r.set == nil {
		r.set = newStoneSettings()
	}
	m.screen, m.cur, m.sub = screenSettings, r.view.Name, subNone
	m.lastKey = m.now()
	r.set.note = ""
	return m.read(r)
}

// read reads the settings of a stone: with the session of the container's account, or with the typed login. A stone kept with a status
// key only, and no login typed yet, is not asked: it has nothing to read with.
func (m *stonesModel) read(r *row) tea.Cmd {
	if m.opts.Configure.Account(r.view.Name) == "" && len(r.set.secret) == 0 {
		return nil
	}
	return m.ask(r, settingsAsk{kind: askRead})
}

// expire forgets the typed logins when the screen of the settings has stood without a key for longer than idleLimit, by the model's clock.
func (m *stonesModel) expire() {
	if m.lastKey.IsZero() || m.now().Sub(m.lastKey) <= idleLimit {
		return
	}
	m.lastKey = time.Time{}
	held := len(m.typed) > 0
	for _, r := range m.rows {
		held = held || (r.set != nil && len(r.set.secret) > 0)
	}
	if !held {
		return
	}
	m.wipeAll()
	for _, r := range m.rows {
		if r.set != nil {
			r.set.note = i18n.T("the login was forgotten after 5 minutes without a key")
		}
	}
}

// wipeAll zeroes the passphrases the model holds: the one being typed and those of every stone. It never touches the copy which an ask holds
// (the ask wipes that itself when it returns), and what is open for a login is closed, so that nothing asks from a zeroed slice.
func (m *stonesModel) wipeAll() {
	wipe(m.typed)
	m.typed, m.field, m.stage = nil, "", 0
	for _, r := range m.rows {
		if r.set != nil {
			r.set.forget()
		}
	}
	if m.sub == subPrompt {
		m.closeEdit()
	}
}

func (m *stonesModel) closeEdit() {
	m.edit, m.sub = editState{}, subNone
}

// editOf says whether the edit which is open is the one an answer is for.
func (m *stonesModel) editOf(msg settingsMsg) bool {
	return m.cur == msg.name && m.edit.key != "" && m.edit.key == msg.ask.key
}

// textOf is what a key types: its text, unless it is a command with Ctrl or Alt.
func textOf(msg tea.KeyPressMsg) string {
	if msg.Mod&(tea.ModCtrl|tea.ModAlt) != 0 || msg.Text == "" {
		return ""
	}
	return msg.Text
}

// settingsKeys is the key on any screen but the main one.
func (m *stonesModel) settingsKeys(msg tea.KeyPressMsg) (tea.Model, tea.Cmd) {
	if msg.String() == "ctrl+c" {
		return m, tea.Quit
	}
	if m.screen == screenFlags {
		return m.flagsKeys(msg)
	}
	r := m.find(m.cur)
	if r == nil || r.set == nil {
		m.screen = screenMain
		return m, nil
	}
	switch m.sub {
	case subPrompt:
		return m, m.promptKeys(r, msg)
	case subEdit:
		return m, m.editKeys(r, msg)
	case subConfirm:
		return m, m.confirmKeys(r, msg)
	case subPool:
		return m, m.poolKeys(r, msg)
	}
	return m, m.listKeys(r, msg)
}

func (m *stonesModel) flagsKeys(msg tea.KeyPressMsg) (tea.Model, tea.Cmd) {
	switch msg.String() {
	case "q":
		return m, tea.Quit
	case "esc":
		m.screen = screenMain
	case "up", "k":
		m.flagsTop = max(0, m.flagsTop-1)
	case "down", "j":
		m.flagsTop++
	case "pgup":
		m.flagsTop = max(0, m.flagsTop-10)
	case "pgdown":
		m.flagsTop += 10
	}
	return m, nil
}

// move selects a line of the list of settings and keeps it in view.
func (m *stonesModel) moveSetting(r *row, to int) {
	n := len(m.settingLines(r))
	if n == 0 {
		return
	}
	s := r.set
	s.sel = max(0, min(n-1, to))
	rows := m.settingsGeometry().rows
	if s.sel < s.top {
		s.top = s.sel
	}
	if s.sel >= s.top+rows {
		s.top = s.sel - rows + 1
	}
	s.top = max(0, min(s.top, max(0, n-rows)))
	s.hint = 0
}

// listKeys is the key on the list of settings with nothing open.
func (m *stonesModel) listKeys(r *row, msg tea.KeyPressMsg) tea.Cmd {
	s := r.set
	page := max(1, m.settingsGeometry().rows-1)
	switch msg.String() {
	case "q":
		return tea.Quit
	case "esc":
		if s.pending != nil {
			// Gives up visibly: what was asked is not asked.
			s.pending = nil
			s.note = i18n.T("given up waiting for the stone: nothing was asked")
			return nil
		}
		m.screen = screenMain
	case "up", "k":
		m.moveSetting(r, s.sel-1)
	case "down", "j":
		m.moveSetting(r, s.sel+1)
	case "pgup":
		m.moveSetting(r, s.sel-page)
	case "pgdown":
		m.moveSetting(r, s.sel+page)
	case "g", "home":
		m.moveSetting(r, 0)
	case "G", "end":
		m.moveSetting(r, len(m.settingLines(r))-1)
	case "enter", "e":
		m.beginEdit(r)
	case "x":
		m.applyFix(r)
	case "tab":
		if n := len(m.findings(r)); n > 0 {
			s.flag = (s.flag + 1) % n
		}
	case "[":
		s.hint = max(0, s.hint-1)
	case "]":
		s.hint++
	case "p":
		m.sub, m.field, m.edit = subPool, "", editState{}
	case "r":
		return m.read(r)
	case "l":
		if len(s.secret) > 0 {
			m.wipeAll()
			s.note = i18n.T("the login is forgotten")
			return nil
		}
		m.promptFor(r, forLogin)
	}
	return nil
}

// beginEdit opens the edit of the selected setting, beginning from the value the stone has.
func (m *stonesModel) beginEdit(r *row) {
	s := r.set
	lines := m.settingLines(r)
	if len(lines) == 0 {
		return
	}
	ln := lines[min(s.sel, len(lines)-1)]
	switch {
	case !ln.standard:
		s.note = i18n.T("This key is shown read-only here: 'tolk stone set' changes it.")
		return
	case s.readOnly:
		s.note = i18n.T("The stone refused changes to this login (only the Stone Administrator may change the settings): l forgets it, and then logs in as another account.")
		return
	}
	def, _ := stonesettings.Find(ln.key)
	m.edit = editState{key: ln.key, old: ln.value, value: ln.value, kind: def.Kind, allowed: s.values.Allowed[ln.key]}
	m.sub = subEdit
	s.note = ""
}

// applyFix opens the edit with the change which the selected flag suggests.
func (m *stonesModel) applyFix(r *row) {
	s := r.set
	found := m.findings(r)
	if len(found) == 0 {
		return
	}
	f := found[min(s.flag, len(found)-1)]
	if len(f.Fixes) == 0 {
		s.note = i18n.T("No setting ends this flag: see the hints.")
		return
	}
	fix := f.Fixes[0]
	for i, ln := range m.settingLines(r) {
		if ln.key == fix.Key && ln.standard {
			m.moveSetting(r, i)
			m.beginEdit(r)
			if m.sub == subEdit {
				m.edit.value = fix.Value
			}
			return
		}
	}
	s.note = i18n.T("The stone does not list %s.", clean.Line(fix.Key))
}

// promptFor opens the prompt for the login of the stone which is open.
func (m *stonesModel) promptFor(r *row, why purposeKind) {
	wipe(m.typed)
	m.typed, m.field, m.purpose = nil, "", why
	m.stage = 0
	if m.opts.Configure.Account(r.view.Name) != "" || r.set.account != "" {
		m.stage = 1
	}
	m.sub = subPrompt
}

// maxSecret is the most bytes of a passphrase the prompt takes. The buffer is made once with this capacity and never grows, so no
// partial copy of the passphrase is left behind by a reallocation; what does not fit is dropped.
const maxSecret = 512

// addSecret appends text to the passphrase being typed, within the fixed buffer; text which does not fit whole is not taken.
func (m *stonesModel) addSecret(text string) {
	if m.typed == nil {
		m.typed = make([]byte, 0, maxSecret)
	}
	if len(m.typed)+len(text) <= cap(m.typed) {
		m.typed = append(m.typed, text...)
	}
}

// typing appends what a key types to the line or the passphrase which is being typed; false when it did not type.
func (m *stonesModel) typing(msg tea.KeyPressMsg, secret bool) {
	switch msg.String() {
	case "backspace":
		if secret {
			if n := len(m.typed); n > 0 {
				_, size := utf8.DecodeLastRune(m.typed)
				wipe(m.typed[n-size:])
				m.typed = m.typed[:n-size]
			}
		} else if n := len(m.field); n > 0 {
			_, size := utf8.DecodeLastRune([]byte(m.field))
			m.field = m.field[:n-size]
		}
	case "ctrl+u":
		wipe(m.typed)
		m.typed, m.field = nil, ""
	default:
		if text := textOf(msg); text != "" {
			if secret {
				m.addSecret(text)
			} else {
				m.field += clean.Line(text)
			}
		}
	}
}

// paste takes pasted text into what is open.
func (m *stonesModel) paste(text string) {
	switch m.sub {
	case subPrompt:
		if m.stage == 1 {
			m.addSecret(strings.TrimRight(text, "\r\n"))
		} else {
			m.field += clean.Line(text)
		}
	case subEdit:
		m.edit.value += clean.Line(text)
	case subPool:
		m.field += clean.Line(text)
	}
}

// promptKeys is the key in the prompt for the login.
func (m *stonesModel) promptKeys(r *row, msg tea.KeyPressMsg) tea.Cmd {
	s := r.set
	switch msg.String() {
	case "esc":
		wipe(m.typed)
		m.typed, m.field, m.stage = nil, "", 0
		if m.purpose == forChange {
			m.sub = subConfirm
		} else {
			m.sub = subNone
		}
	case "enter":
		if m.stage == 0 {
			if account := strings.TrimSpace(m.field); account != "" {
				s.account, m.field, m.stage = account, "", 1
			}
			return nil
		}
		if len(m.typed) == 0 {
			return nil
		}
		// The slice is handed over, not copied: there is one copy of the passphrase in the model.
		wipe(s.secret)
		s.secret, m.typed, m.stage = m.typed, nil, 0
		s.readOnly = false
		m.sub = subNone
		if m.purpose == forChange {
			return m.send(r)
		}
		return m.read(r)
	default:
		m.typing(msg, m.stage == 1)
	}
	return nil
}

// editKeys is the key in the edit of a value.
func (m *stonesModel) editKeys(r *row, msg tea.KeyPressMsg) tea.Cmd {
	e := &m.edit
	choices := e.allowed
	if e.kind == stonesettings.Bool {
		choices = []string{"true", "false"}
	}
	switch k := msg.String(); {
	case k == "esc":
		m.closeEdit()
	case k == "enter":
		value := strings.TrimSpace(e.value)
		switch {
		case stonesettings.Valid(e.key, value, e.allowed) != "":
			e.err = stonesettings.Valid(e.key, value, e.allowed)
		case value == e.old:
			e.err = i18n.T("That is the value the stone has: nothing to change.")
		default:
			e.value, e.err = value, ""
			m.sub = subConfirm
			r.set.note = ""
		}
	case len(choices) > 0 && (k == "left" || k == "up" || k == "right" || k == "down" || k == "space"):
		at := 0
		for i, one := range choices {
			if one == e.value {
				at = i
			}
		}
		if k == "left" || k == "up" {
			at += len(choices) - 1
		} else {
			at++
		}
		e.value, e.err = choices[at%len(choices)], ""
	case k == "backspace":
		if e.kind != stonesettings.Bool && len(e.allowed) == 0 && e.value != "" {
			_, size := utf8.DecodeLastRune([]byte(e.value))
			e.value = e.value[:len(e.value)-size]
		}
		e.err = ""
	case k == "ctrl+u":
		if len(choices) == 0 {
			e.value, e.err = "", ""
		}
	default:
		if text := textOf(msg); text != "" && len(choices) == 0 {
			e.value += clean.Line(text)
			e.err = ""
		}
	}
	return nil
}

// confirmKeys is the key in the confirm: y sends, anything else leaves and sends nothing.
func (m *stonesModel) confirmKeys(r *row, msg tea.KeyPressMsg) tea.Cmd {
	s := r.set
	if s.out != nil {
		return nil // it has been sent: the answer closes this
	}
	if msg.String() == "y" {
		return m.send(r)
	}
	if s.pending != nil {
		s.pending = nil
		s.note = i18n.T("given up waiting for the stone: nothing was sent")
	}
	m.closeEdit()
	return nil
}

// send sends the change which is confirmed: it asks for the login first when none is held, and else puts the ask in the stone's slot.
func (m *stonesModel) send(r *row) tea.Cmd {
	s := r.set
	if s.out != nil || s.pending != nil {
		return nil
	}
	m.sub = subConfirm
	if len(s.secret) == 0 {
		m.promptFor(r, forChange)
		return nil
	}
	return m.ask(r, settingsAsk{kind: askChange, key: m.edit.key, old: m.edit.old, value: m.edit.value})
}

// poolKeys is the key where the pool of the stone is stated.
func (m *stonesModel) poolKeys(r *row, msg tea.KeyPressMsg) tea.Cmd {
	switch k := msg.String(); k {
	case "esc":
		m.field, m.edit = "", editState{}
		m.sub = subNone
	case "enter":
		n, err := strconv.Atoi(strings.TrimSpace(m.field))
		if err != nil || n < 1 || n > stonesettings.LargestPool {
			m.edit.err = i18n.T("A whole number from 1 to %d.", stonesettings.LargestPool)
			return nil
		}
		r.set.pool = stonesettings.Pool{Size: n, Stated: true}
		m.field, m.edit = "", editState{}
		m.sub = subNone
	default:
		m.typing(msg, false)
		m.edit.err = ""
	}
	return nil
}

// clickSettings selects the setting of a clicked line of the list.
func (m *stonesModel) clickSettings(x, y int) {
	r := m.find(m.cur)
	if r == nil || r.set == nil || m.sub != subNone || m.tooSmall() || x < 1 || x > m.w-2 {
		return
	}
	g := m.settingsGeometry()
	if i := y - (g.listY + 2); i >= 0 && i < g.rows && r.set.top+i < len(m.settingLines(r)) {
		m.moveSetting(r, r.set.top+i)
	}
}

// wheelSettings moves the selection when the pointer is over the list.
func (m *stonesModel) wheelSettings(msg tea.MouseWheelMsg) {
	r := m.find(m.cur)
	g := m.settingsGeometry()
	if r == nil || r.set == nil || m.sub != subNone || m.tooSmall() || msg.Y < g.listY || msg.Y >= g.listY+g.listH {
		return
	}
	switch msg.Button {
	case tea.MouseWheelUp:
		m.moveSetting(r, r.set.sel-1)
	case tea.MouseWheelDown:
		m.moveSetting(r, r.set.sel+1)
	}
}

package tui

import (
	"fmt"
	"sort"
	"strconv"
	"strings"

	"github.com/charmbracelet/x/ansi"

	"github.com/HaugrNet/eds/eds-cli/internal/clean"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/status"
	"github.com/HaugrNet/eds/eds-cli/internal/stonesettings"
)

// The screen of the settings of one stone (T8): a box with the settings, a box with the flags of the stone, a box with what only the
// container can change, a line of what happened last and the keys. A prompt, an edit, a confirm or the pool is a box over it. Like the
// main screen it is a pure function of the model and its size. Everything a stone says passes through clean.Line.

// settingLine is a line of the list of the settings.
type settingLine struct {
	key, value, def string
	standard        bool // a row of the table: the view may change it
	newOnly         bool
	differs         bool
}

// settingLines are the settings of the stone as they are read: the rows of the table which the stone lists, in the table's order, then
// every other key in the stone's, read-only. The key which only EDS sets is not shown.
func (m *stonesModel) settingLines(r *row) []settingLine {
	if r.set == nil || !r.set.read {
		return nil
	}
	values := r.set.values.Values
	var out []settingLine
	known := map[string]bool{}
	for _, s := range stonesettings.Table() {
		known[s.Key] = true
		if value, ok := values[s.Key]; ok {
			out = append(out, settingLine{key: s.Key, value: value, def: s.Default, standard: true, newOnly: s.Effect == stonesettings.New, differs: value != s.Default})
		}
	}
	var others []string
	for key := range values {
		if !known[key] && !stonesettings.IsInternal(key) {
			others = append(others, key)
		}
	}
	sort.Strings(others)
	for _, key := range others {
		out = append(out, settingLine{key: key, value: values[key]})
	}
	return out
}

// findings are the flags of a stone: the rules on what is known of it. Those which need the settings exist once they have been read.
func (m *stonesModel) findings(r *row) []stonesettings.Finding {
	return stonesettings.Check(m.inputOf(r, nil))
}

// inputOf is what the rules look at for a stone, with the values a change would make.
func (m *stonesModel) inputOf(r *row, changes map[string]string) stonesettings.Input {
	in := stonesettings.Input{Stone: r.view.Name, Pool: stonesettings.Assumed()}
	if r.view.Status != nil {
		in.Persistent = r.view.Status.Persistent
	}
	if r.set != nil {
		in.Pool = r.set.pool
		if r.set.read {
			in.Settings = map[string]string{}
			for key, value := range r.set.values.Values {
				in.Settings[key] = value
			}
			for key, value := range changes {
				in.Settings[key] = value
			}
		}
	}
	return in
}

// flagText is a finding as a line: its mark and its message, cleaned.
func flagText(f stonesettings.Finding) string {
	return status.Mark(f.Level) + " " + clean.Line(f.Message)
}

// fixText says how a flag is ended.
func fixText(f stonesettings.Finding) string {
	var parts []string
	for i, fix := range f.Fixes {
		parts = append(parts, clean.Line(fix.Key)+"="+clean.Line(fix.Value))
		if i == 0 {
			parts[0] += " (x)"
		}
	}
	text := i18n.T("fix: %s", strings.Join(parts, ", "))
	if f.Variable != "" {
		text += " " + i18n.T("or on the container %s=%s", f.Variable, f.VariableValue)
	}
	if len(parts) == 0 && f.Variable == "" {
		text = i18n.T("no setting ends this: see the hints")
	}
	return text
}

// wrap breaks a text into lines of at most w cells, at blanks.
func wrap(text string, w int) []string {
	if w < 8 {
		return []string{text}
	}
	var out []string
	line := ""
	for _, word := range strings.Fields(text) {
		switch {
		case line == "":
			line = word
		case width(line)+1+width(word) <= w:
			line += " " + word
		default:
			out = append(out, line)
			line = word
		}
	}
	if line != "" {
		out = append(out, line)
	}
	for i, one := range out {
		if width(one) > w {
			out[i] = ansi.Truncate(one, w, "…")
		}
	}
	return out
}

// sgeo is where the parts of the settings screen are.
type sgeo struct {
	listY, listH   int
	flagsY, flagsH int
	hintsY, hintsH int
	statusY        int
	rows           int // the lines of the list which are shown
}

func (m *stonesModel) settingsGeometry() sgeo {
	body := m.h - 4 // the title, the two lines of what is going on and what happened last, and the keys
	g := sgeo{flagsH: max(5, body/5), hintsH: max(8, body/3), listY: 1}
	g.listH = body - g.flagsH - g.hintsH
	g.flagsY = g.listY + g.listH
	g.hintsY = g.flagsY + g.flagsH
	g.statusY = g.hintsY + g.hintsH
	g.rows = max(1, g.listH-3)
	return g
}

// renderSettings draws the screen of the settings of the stone which is open.
func (m *stonesModel) renderSettings() string {
	r := m.find(m.cur)
	if r == nil || r.set == nil {
		return m.st.fit("", m.w)
	}
	g := m.settingsGeometry()
	lines := []string{m.settingsTitle(r)}
	lines = append(lines, strings.Split(m.listBox(r, g), "\n")...)
	lines = append(lines, strings.Split(m.flagsBox(r, g), "\n")...)
	lines = append(lines, strings.Split(m.hintsBox(r, g), "\n")...)
	lines = append(lines, m.statusLine(r), m.noteLine(r))
	lines = append(lines, m.settingsHelp(r))
	if popup := m.popup(r); len(popup) > 0 {
		lines = overlay(lines, popup, m.w)
	}
	return strings.Join(lines, "\n")
}

func (m *stonesModel) settingsTitle(r *row) string {
	left := " Tolk - " + i18n.T("Settings of %s", name(&r.view))
	right := m.opts.Locale.Time(m.now()) + " "
	gap := max(1, m.w-width(left)-width(right))
	return m.st.title.Render(m.st.fit(left+strings.Repeat(" ", gap)+right, m.w))
}

// listBox is the box of the settings, or what stands in its place when there are none to show.
func (m *stonesModel) listBox(r *row, g sgeo) string {
	s := r.set
	inner := m.w - 2
	title := i18n.T("Settings of %s", name(&r.view))
	lines := m.settingLines(r)
	if len(lines) == 0 {
		var body []string
		for _, line := range m.emptyText(r) {
			body = append(body, m.st.muted.Render(m.st.fit(" "+line, inner)))
		}
		return m.st.box(title, body, m.w, g.listH, true)
	}
	keyW := min(40, max(24, inner/3))
	valueW := max(10, min(24, inner/4))
	header := " " + fmt.Sprintf("%-*s %-*s %s", keyW, i18n.T("Setting"), valueW, i18n.T("Value"), i18n.T("Default"))
	body := []string{m.st.muted.Render(m.st.fit(header, inner))}
	if len(lines) > g.rows {
		title += fmt.Sprintf(" %d/%d", s.sel+1, len(lines))
	}
	for i := s.top; i < min(len(lines), s.top+g.rows); i++ {
		ln := lines[i]
		marks := "  "
		if ln.differs {
			marks = "* "
		}
		if ln.newOnly {
			marks = marks[:1] + "n"
		}
		def := clean.Line(ln.def)
		if !ln.standard {
			def = i18n.T("read-only")
		}
		text := " " + m.st.fit(clean.Line(ln.key), keyW) + " " + m.st.fit(clean.Line(ln.value), valueW) + " " + m.st.fit(def, 14) + " " + marks
		if i == s.sel {
			body = append(body, m.st.selected.Render(m.st.fit(">"+text[1:], inner)))
		} else {
			body = append(body, m.st.fit(text, inner))
		}
	}
	return m.st.box(title, body, m.w, g.listH, true)
}

// emptyText says why the list has no settings, in lines.
func (m *stonesModel) emptyText(r *row) []string {
	s := r.set
	switch {
	case m.opts.Configure.Account(r.view.Name) == "" && len(s.secret) == 0:
		return []string{i18n.T("This stone is kept with a status key only: its settings are not read."),
			i18n.T("l logs in; a login is asked at the first change."), i18n.T("The hints and the flags from the status are below.")}
	case s.out != nil || s.pending != nil:
		return []string{i18n.T("asking the stone for its settings…")}
	}
	return []string{i18n.T("The settings have not been read: r reads them.")}
}

// flagsBox is the box of the flags of the stone.
func (m *stonesModel) flagsBox(r *row, g sgeo) string {
	inner := m.w - 2
	found := m.findings(r)
	var body []string
	first := 0
	for i, f := range found {
		if i == r.set.flag {
			first = len(body)
		}
		sel := " "
		if i == r.set.flag && len(found) > 1 {
			sel = ">"
		}
		style := m.st.level(f.Level)
		for j, line := range wrap(flagText(f), inner-2) {
			body = append(body, style.Render(m.st.fit(sel+" "+line, inner)))
			if j == 0 {
				sel = " "
			}
		}
		for _, line := range wrap(fixText(f), inner-4) {
			body = append(body, m.st.muted.Render(m.st.fit("    "+line, inner)))
		}
	}
	if len(body) == 0 {
		body = []string{m.st.muted.Render(m.st.fit(" "+i18n.T("no flags"), inner))}
	}
	rows := g.flagsH - 2
	if first+rows > len(body) {
		first = max(0, len(body)-rows)
	}
	body = body[first:]
	title := i18n.T("Flags")
	if len(found) > 0 {
		title += fmt.Sprintf(" %d", len(found))
	}
	return m.st.box(title, body, m.w, g.flagsH, false)
}

// poolLine says which pool the rules use and what it allows.
func (m *stonesModel) poolLine(r *row) string {
	pool := r.set.pool
	how := i18n.T("assumed, p states it")
	if pool.Stated {
		how = i18n.T("stated")
	}
	text := i18n.T("Pool of connections: %d (%s). The writes and streams may take %d together, so a limit of streams up to %d leaves room for a write.",
		pool.Size, how, stonesettings.Budget(pool.Size), max(0, stonesettings.Budget(pool.Size)-1))
	if r.set.read {
		if limit, err := strconv.Atoi(r.set.values.Values["eds.stream.max.downloads"]); err == nil && limit > 0 {
			text += " " + i18n.T("For %d streams the pool is at least %d (EDS_DB_POOL_SIZE=%d).", limit, stonesettings.PoolFor(limit), stonesettings.PoolFor(limit))
		}
	}
	return text
}

// hintLines are the lines of the box on the container: the pool, then the hints which name the selected setting first.
func (m *stonesModel) hintLines(r *row, inner int) []string {
	key := ""
	if lines := m.settingLines(r); len(lines) > 0 {
		key = lines[min(r.set.sel, len(lines)-1)].key
	}
	out := wrap(m.poolLine(r), inner-1)
	for _, hint := range stonesettings.OrderedHints(key) {
		head := hint.Variable
		if hint.Default != "" {
			head += " (" + i18n.T("default %s", hint.Default) + ")"
		}
		out = append(out, "")
		out = append(out, wrap(head+": "+hint.Text+" "+hint.More, inner-1)...)
	}
	return out
}

func (m *stonesModel) hintsBox(r *row, g sgeo) string {
	inner := m.w - 2
	all := m.hintLines(r, inner)
	rows := g.hintsH - 2
	top := max(0, min(r.set.hint, max(0, len(all)-rows)))
	var body []string
	for _, line := range all[top:] {
		body = append(body, " "+line)
	}
	title := i18n.T("On the container (set there, not here)")
	if len(all) > rows {
		title += " [ ]"
	}
	return m.st.box(title, body, m.w, g.hintsH, false)
}

// readLine says when the settings were read.
func (m *stonesModel) readLine(r *row) string {
	s := r.set
	if !s.read {
		return i18n.T("not read")
	}
	return i18n.T("read %s", m.opts.Locale.Time(s.readAt)) + " (" + ago(m.now().Sub(s.readAt)) + ")"
}

// noteLine is what happened last, as the stone said it (cleaned).
func (m *stonesModel) noteLine(r *row) string {
	return m.st.accent.Render(m.st.fit(" "+clean.Line(r.set.note), m.w))
}

// statusLine is the line under the boxes: when the settings were read and what is going on.
func (m *stonesModel) statusLine(r *row) string {
	s := r.set
	parts := []string{m.readLine(r)}
	switch {
	case s.pending != nil:
		parts = append(parts, i18n.T("waiting for the stone's status ask to end (Esc gives up)"))
	case s.out != nil:
		parts = append(parts, i18n.T("asking the stone…"))
	}
	switch {
	case s.readOnly:
		parts = append(parts, i18n.T("read-only for this login"))
	case len(s.secret) > 0:
		parts = append(parts, i18n.T("logged in (l forgets)"))
	}
	return m.st.accent.Render(m.st.fit(" "+strings.Join(parts, "  "), m.w))
}

// settingsKeys is the line of the keys, by what is open.
func (m *stonesModel) settingsHelp(_ *row) string {
	text := ""
	switch m.sub {
	case subPrompt:
		text = i18n.T("Enter ok  Esc cancel  Ctrl-C quit")
	case subEdit:
		text = i18n.T("Enter next  Esc cancel  left/right choose  Ctrl-U clear  Ctrl-C quit")
	case subConfirm:
		text = i18n.T("y send  any other key leaves  Ctrl-C quit")
	case subPool:
		text = i18n.T("Enter ok  Esc cancel  Ctrl-C quit")
	default:
		text = i18n.T("Esc back  Enter edit  x fix  Tab flag  [ ] hints  p pool  r read  l login  q quit")
	}
	return m.st.muted.Render(m.st.fit(" "+text, m.w))
}

// popup is the box over the screen for what is open, or nil.
func (m *stonesModel) popup(r *row) []string {
	var title string
	var body []string
	switch m.sub {
	case subPrompt:
		title, body = m.promptBox(r)
	case subEdit:
		title, body = m.editBox(r)
	case subConfirm:
		title, body = m.confirmBox(r)
	case subPool:
		title, body = m.poolBox(r)
	default:
		return nil
	}
	w := min(m.w-4, 88)
	var wrapped []string
	for _, line := range body {
		if line == "" {
			wrapped = append(wrapped, "")
			continue
		}
		wrapped = append(wrapped, wrap(line, w-4)...)
	}
	for i := range wrapped {
		wrapped[i] = " " + wrapped[i]
	}
	h := min(len(wrapped)+2, m.h-4)
	return strings.Split(m.st.box(title, wrapped, w, h, true), "\n")
}

// overlay puts a box in the middle of the screen's lines.
func overlay(lines, popup []string, w int) []string {
	pw := width(popup[0])
	x := (w - pw) / 2
	y := max(1, (len(lines)-len(popup))/2)
	out := append([]string(nil), lines...)
	for i, line := range popup {
		if y+i >= len(out)-1 {
			break
		}
		out[y+i] = ansi.Cut(out[y+i], 0, x) + line + ansi.Cut(out[y+i], x+pw, w)
	}
	return out
}

// promptBox asks for the login. Nothing of the passphrase is drawn: no character, no bullet, no count.
func (m *stonesModel) promptBox(r *row) (string, []string) {
	title := i18n.T("Login to %s", name(&r.view))
	body := []string{
		i18n.T("The passphrase of an administrator account on the stone (not the container's) is typed here, held in memory only, and forgotten when you press l, when a stone refuses it, when you leave the view, and after 5 minutes without a key on this screen."),
		i18n.T("The stone counts a wrong passphrase against the account."),
		i18n.T("An account with the role ADMIN which is not the Stone Administrator may read the settings, but a change is refused (403)."),
		"",
	}
	if m.opts.Configure.Account(r.view.Name) == "" && m.stage == 0 {
		body = append(body, i18n.T("Account: %s", clean.Line(m.field))+"_")
	} else {
		body = append(body, i18n.T("Account: %s", clean.Line(m.accountOf(r))))
		body = append(body, i18n.T("Passphrase: (what you type is not shown)"))
	}
	return title, body
}

// editBox is the edit of one value.
func (m *stonesModel) editBox(r *row) (string, []string) {
	e := m.edit
	body := []string{
		i18n.T("Stone: %s", name(&r.view)),
		i18n.T("Now: %s", clean.Line(e.old)),
	}
	switch {
	case e.kind == stonesettings.Bool:
		body = append(body, i18n.T("New: %s  (left/right/space choose true or false)", clean.Line(e.value)))
	case len(e.allowed) > 0:
		body = append(body, i18n.T("New: %s  (left/right choose: %s)", clean.Line(e.value), clean.Line(strings.Join(e.allowed, ", "))))
	default:
		body = append(body, i18n.T("New: %s", clean.Line(e.value))+"_")
	}
	if e.err != "" {
		body = append(body, "", clean.Line(e.err))
	}
	if r.set.pending != nil || r.set.out != nil {
		body = append(body, "", i18n.T("asking the stone…"))
	}
	return i18n.T("Change %s", clean.Line(e.key)), body
}

// effectText says from when a changed value counts.
func (m *stonesModel) effectText(key string) string {
	if s, ok := stonesettings.Find(key); ok && s.Effect == stonesettings.New {
		return i18n.T("it counts only for what is made after it")
	}
	return i18n.T("the stone applies it at once, and the other stones of its database follow a moment later")
}

// confirmBox is what is asked of the person before one value is sent: the stone, the key, the old and the new value, from when it
// counts, the words of care and the flags the change makes or ends.
func (m *stonesModel) confirmBox(r *row) (string, []string) {
	e := m.edit
	body := []string{
		i18n.T("Stone: %s", name(&r.view)),
		i18n.T("Setting: %s", clean.Line(e.key)),
		i18n.T("From: %s", clean.Line(e.old)),
		i18n.T("To: %s", clean.Line(e.value)),
		i18n.T("Effect: %s", m.effectText(e.key)),
	}
	switch stonesettings.CareOf(e.key, e.value) {
	case stonesettings.Weakens:
		body = append(body, "", i18n.T("Care: this weakens the stone."))
	case stonesettings.Lockout:
		body = append(body, "", i18n.T("Care: this can lock you out: with few places to check a passphrase the stone may answer even your own logins with busy."))
	}
	makes, ends := m.flagChanges(r, e.key, e.value)
	for _, f := range makes {
		body = append(body, "", i18n.T("This makes the flag: %s", flagText(f)))
	}
	for _, f := range ends {
		body = append(body, "", i18n.T("This ends the flag: %s", flagText(f)))
	}
	switch s := r.set; {
	case s.pending != nil:
		body = append(body, "", i18n.T("waiting for the stone's status ask to end (Esc gives up)"))
	case s.out != nil:
		body = append(body, "", i18n.T("asking the stone…"))
	}
	if r.set.note != "" {
		body = append(body, "", clean.Line(r.set.note))
	}
	return i18n.T("Send this change?"), body
}

// flagChanges are the findings which a change to a value would make and those it would end, compared by rule and keys.
func (m *stonesModel) flagChanges(r *row, key, value string) (makes, ends []stonesettings.Finding) {
	identity := func(f stonesettings.Finding) string { return f.Rule + " " + strings.Join(f.Keys, " ") }
	before := m.findings(r)
	after := stonesettings.Check(m.inputOf(r, map[string]string{key: value}))
	has := func(list []stonesettings.Finding, f stonesettings.Finding) bool {
		for _, one := range list {
			if identity(one) == identity(f) && one.Message == f.Message {
				return true
			}
		}
		return false
	}
	for _, f := range after {
		if !has(before, f) {
			makes = append(makes, f)
		}
	}
	for _, f := range before {
		if !has(after, f) {
			ends = append(ends, f)
		}
	}
	return makes, ends
}

// poolBox is where the person states the pool of the stone.
func (m *stonesModel) poolBox(r *row) (string, []string) {
	body := []string{
		i18n.T("The stone does not tell its pool of database connections. State EDS_DB_POOL_SIZE of this stone (1 to %d); it is kept for this run only.", stonesettings.LargestPool),
		i18n.T("Pool: %s", clean.Line(m.field)) + "_",
	}
	if m.edit.err != "" {
		body = append(body, "", clean.Line(m.edit.err))
	}
	return i18n.T("Pool of %s", name(&r.view)), body
}

// flagsScreen is the list of the flags of all stones.
func (m *stonesModel) renderFlags() string {
	lines := []string{m.st.title.Render(m.st.fit(" Tolk - "+i18n.T("Flags of all stones"), m.w))}
	inner := m.w - 2
	var body []string
	for _, r := range m.rows {
		for _, f := range m.findings(r) {
			head := " " + name(&r.view) + ": "
			for i, line := range wrap(flagText(f), inner-width(head)-1) {
				prefix := strings.Repeat(" ", width(head))
				if i == 0 {
					prefix = head
				}
				body = append(body, m.st.level(f.Level).Render(m.st.fit(prefix+line, inner)))
			}
		}
	}
	if len(body) == 0 {
		body = []string{m.st.muted.Render(m.st.fit(" "+i18n.T("no flags"), inner))}
	}
	h := m.h - 2
	rows := h - 2
	top := max(0, min(m.flagsTop, max(0, len(body)-rows)))
	lines = append(lines, strings.Split(m.st.box(i18n.T("Flags of all stones"), body[top:], m.w, h, true), "\n")...)
	lines = append(lines, m.st.muted.Render(m.st.fit(" "+i18n.T("Esc back  q quit  arrows scroll  Settings are read per stone: s on a stone, then r"), m.w)))
	return strings.Join(lines, "\n")
}

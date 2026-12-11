package tui

import (
	"fmt"
	"strings"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/clean"
	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/status"
)

// The screen is a pure function of the model and its size: a title line, the
// table of the stones in a box, a line about the selected stone, the panels of
// that stone in two columns (three from 150 cells) and the line of the keys.

// geo is where the parts of the screen are.
type geo struct {
	tableY, tableH int // the box of the table
	firstRow       int // the screen line of its first stone
	tableRows      int // how many stones it shows
	panelsY        int
	panelsH        int
	cols, rows     int // of the panels
}

const panelCount = 6

// panelMin is the least height of a box of a panel: its border, a line of value, two lines of graph and a line of text.
const panelMin = 6

func (m *stonesModel) geometry() geo {
	g := geo{tableY: 1, cols: 2}
	if m.w >= 150 {
		g.cols = 3
	}
	g.rows = (panelCount + g.cols - 1) / g.cols
	most := max(5, min(maxTableLines, m.h-3-g.rows*panelMin))
	g.tableH = max(5, min(len(m.rows)+3, most))
	g.tableRows = g.tableH - 3
	g.firstRow = g.tableY + 2
	g.panelsY = g.tableY + g.tableH + 1 // after the detail line
	g.panelsH = m.h - 3 - g.tableH
	return g
}

// render draws the whole screen: h lines of w cells, or one line if the terminal is too small.
func (m *stonesModel) render() string {
	if m.w <= 0 || m.h <= 0 {
		return ""
	}
	if m.tooSmall() {
		return m.st.fit(i18n.T("Tolk needs %d x %d, this is %d x %d", minWidth, minHeight, m.w, m.h), m.w)
	}
	switch m.screen {
	case screenSettings:
		return m.renderSettings()
	case screenFlags:
		return m.renderFlags()
	}
	g := m.geometry()
	lines := []string{m.titleLine()}
	lines = append(lines, strings.Split(m.table(g), "\n")...)
	lines = append(lines, m.detailLine())
	lines = append(lines, m.panels(g)...)
	lines = append(lines, m.keysLine())
	return strings.Join(lines, "\n")
}

func (m *stonesModel) titleLine() string {
	mode := i18n.T("recent load")
	if m.day {
		mode = i18n.Rune("Day")
	}
	left := " Tolk - " + i18n.Rune("Stones")
	right := mode + "  " + m.opts.Locale.Time(m.now()) + " "
	gap := max(1, m.w-width(left)-width(right))
	return m.st.title.Render(m.st.fit(left+strings.Repeat(" ", gap)+right, m.w))
}

func (m *stonesModel) keysLine() string {
	if m.opts.Configure != nil {
		return m.st.muted.Render(m.st.fit(" "+i18n.T("q quit  arrows select  d day/recent  r ask now  s settings  f flags  g/G first/last  PgUp/PgDn page"), m.w))
	}
	return m.st.muted.Render(m.st.fit(" "+i18n.T("q quit  arrows select  d day/recent  r ask now  g/G first/last  PgUp/PgDn page"), m.w))
}

// dash is what a table shows for a measure which the stone does not tell.
func (m *stonesModel) dash() string {
	if m.st.ascii {
		return "-"
	}
	return "–"
}

// name is the stone's name as it may be shown: what a stone says of itself is cleaned.
func name(v *status.View) string { return clean.Line(v.Title()) }

// problem is why a stone gave no status, cleaned.
func problem(v *status.View) string { return clean.Line(v.Problem) }

func problemGone() string { return i18n.Rune("does not answer") }

// ago is how long it is since a time, as a person says it.
func ago(since time.Duration) string {
	switch {
	case since < time.Minute:
		return i18n.T("%d s ago", int(max(0, since)/time.Second))
	case since < time.Hour:
		return i18n.T("%d min ago", int(since/time.Minute))
	}
	return i18n.T("%d h ago", int(since/time.Hour))
}

// lastAnswer says when the stone last answered, or that it never did.
func (m *stonesModel) lastAnswer(v *status.View) string {
	if v.Answered.IsZero() {
		return i18n.T("no answer yet")
	}
	return i18n.T("last answer %s", m.opts.Locale.Time(v.Answered)) + " (" + ago(m.now().Sub(v.Answered)) + ")"
}

func (m *stonesModel) number(value float64, known bool, decimals int) string {
	if !known {
		return "-"
	}
	return m.opts.Locale.Number(value, decimals)
}

// table is the box with a line for each stone.
func (m *stonesModel) table(g geo) string {
	inner := m.w - 2
	rest := inner - 54
	nameW := max(8, rest/2)
	lastW := max(0, rest-nameW)
	header := strings.Repeat(" ", 7) + m.st.fit(i18n.T("Stone"), nameW+1) + fmt.Sprintf("%6s %7s %5s %8s ", i18n.T("People"), i18n.T("Req/s"), i18n.T("CPU"), i18n.Rune("Memory")) +
		m.st.fit(i18n.Rune("Storage"), 16) + i18n.T("Last answer")
	lines := []string{m.st.muted.Render(m.st.fit(header, inner))}
	for i := m.top; i < min(len(m.rows), m.top+g.tableRows); i++ {
		lines = append(lines, m.line(m.rows[i], nameW, lastW, inner))
	}
	title := i18n.Rune("Stones")
	if len(m.rows) > g.tableRows {
		title += fmt.Sprintf(" %d/%d", m.selected()+1, len(m.rows))
	}
	return m.st.box(title, lines, m.w, g.tableH, true)
}

// line is the table line of a stone: level mark, state, name, people, requests per second, processors,
// memory, storage and the last answer or why there is none.
func (m *stonesModel) line(r *row, nameW, lastW, inner int) string {
	v := &r.view
	known := func(series []client.StatusSample, key string) (float64, bool) { return status.Latest(series, key) }
	accounts, okAccounts := known(v.Load, "accounts")
	requests, okRequests := known(v.Load, "requests")
	share, okShare := known(v.Load, "processShare")
	memory, okMemory := known(v.Load, "memoryUsed")
	used, okUsed := known(v.Inventory, "storageUsed")
	ceiling, _ := known(v.Inventory, "storageCeiling")

	mark, state := "  ", "o"
	switch {
	case r.gone():
		state = "x"
	case !v.Status.Awake:
		state = "z"
	default:
		mark = status.Mark(v.Level())
	}
	req := m.dash()
	if okRequests {
		req = m.opts.Locale.Number(requests/v.Interval(), 1)
	}
	cpu := m.dash()
	if okShare {
		cpu = m.opts.Locale.Number(share*100, 0) + " %"
	}
	mem := m.dash()
	if okMemory {
		mem = m.opts.Locale.Size(int64(memory))
	}
	people := m.dash()
	if okAccounts {
		people = m.opts.Locale.Number(accounts, 0)
	}
	storage := m.dash()
	if okUsed && ceiling > 0 {
		storage = m.bar(used/ceiling, 8) + " " + fmt.Sprintf("%6s", m.opts.Locale.Number(used/ceiling*100, 1)+"%")
	}
	last := m.opts.Locale.Time(v.Answered)
	switch {
	case v.Answered.IsZero() && v.Problem == "":
		last = i18n.T("no answer yet")
	case v.Answered.IsZero():
		last = problem(v)
	case v.Problem != "":
		last += " " + problem(v)
	}
	text := fmt.Sprintf("%s %s %s %s %6s %7s %5s %8s %s %s", " ", mark, state, m.st.fit(name(v), nameW), people, req, cpu, mem,
		m.st.fit(storage, 15), m.st.fit(last, lastW))
	if v.Name == m.sel {
		return m.st.selected.Render(m.st.fit(">"+text[1:], inner))
	}
	text = m.st.fit(text, inner)
	switch {
	case r.gone():
		return m.st.muted.Render(text)
	case mark != "  ":
		// The mark has the colour of its level: the first characters are the sign and the mark.
		return text[:2] + m.st.level(v.Level()).Render(text[2:4]) + text[4:]
	}
	return text
}

// bar is a bar of a width filled as far as a share from 0 to 1.
func (m *stonesModel) bar(share float64, w int) string {
	if !m.st.ascii {
		return status.Bar(share, w)
	}
	filled := int(min(1, max(0, share))*float64(w) + 0.5)
	return strings.Repeat("#", filled) + strings.Repeat("-", w-filled)
}

// detailLine tells of the selected stone what the table has no room for: its name, state, version and why it
// does not answer.
func (m *stonesModel) detailLine() string {
	r := m.find(m.sel)
	if r == nil {
		return m.st.fit("", m.w)
	}
	v := &r.view
	parts := []string{name(v)}
	switch {
	case r.gone() && v.Problem != "":
		parts = append(parts, "x "+problem(v), m.lastAnswer(v))
	case r.gone():
		parts = append(parts, "x "+i18n.T("no answer yet"))
	case !v.Status.Awake:
		parts = append(parts, "z "+i18n.Rune("asleep: waits for its MasterKey"))
	default:
		parts = append(parts, i18n.Rune("awake"))
	}
	if v.Status != nil {
		parts = append(parts, clean.Line("EDS "+v.Status.Version))
		if v.Status.Database != "" {
			parts = append(parts, clean.Line(v.Status.Database))
		}
		if started, ok := status.Time(v.Status.Started); ok {
			parts = append(parts, i18n.T("running since %s", m.opts.Locale.DateTime(started.Local())))
		}
	}
	if m.opts.Configure != nil {
		switch n := len(m.findings(r)); n {
		case 0:
		case 1:
			parts = append(parts, i18n.T("! 1 flag (f)"))
		default:
			parts = append(parts, i18n.T("! %d flags (f)", n))
		}
	}
	return m.st.accent.Render(m.st.fit(" "+strings.Join(parts, "  "), m.w))
}

// panelSpec is what a panel shows: a value with its level, a graph, and a line of text under it.
type panelSpec struct {
	title, head, foot string
	level             string
	values            []float64
	top               float64
}

// series are the values of a measure for a graph: the recent load or the day; unknown stays NaN. A count of
// requests is turned into requests per second.
func (m *stonesModel) series(v *status.View, key string, perSecond bool) []float64 {
	source, step := v.Load, v.Interval()
	if m.day {
		source, step = v.Day, 300
	}
	out := status.Series(source, key)
	if perSecond {
		for i := range out {
			out[i] /= step
		}
	}
	return out
}

func (m *stonesModel) specs(v *status.View) []panelSpec {
	loc := m.opts.Locale
	levels := v.Levels()
	latest := func(key string) (float64, bool) { return status.Latest(v.Load, key) }
	count := func(key string) string { value, ok := latest(key); return m.number(value, ok, 0) }
	inventory := func(key string) string {
		value, ok := status.Latest(v.Inventory, key)
		return m.number(value, ok, 0)
	}
	size := func(value float64, ok bool) string {
		if !ok {
			return "-"
		}
		return loc.Size(int64(value))
	}

	requests, okRequests := latest("requests")
	perSecond := m.number(requests/v.Interval(), okRequests, 1)
	share, okShare := latest("processShare")
	system, okSystem := latest("systemLoad")
	processors, _ := latest("processors")
	host := "-"
	if okSystem && system >= 0 {
		host = i18n.Rune("{load} on {n} processors", "load", loc.Number(system, 2), "n", loc.Number(processors, 0))
	}
	memory, okMemory := latest("memoryUsed")
	most, _ := latest("memoryMax")
	memoryText := size(memory, okMemory)
	if okMemory && most > 0 {
		memoryText = i18n.Rune("{used} of {max}", "used", loc.Size(int64(memory)), "max", loc.Size(int64(most)))
	}
	millis, okMillis := latest("requestMillis")
	database, okDatabase := latest("databaseMillis")
	cpu := "-"
	if okShare {
		cpu = loc.Number(share*100, 0) + " %"
	}
	storage := "-"
	used, okUsed := status.Latest(v.Inventory, "storageUsed")
	ceiling, _ := status.Latest(v.Inventory, "storageCeiling")
	if okUsed && ceiling > 0 {
		storage = loc.Number(used/ceiling*100, 1) + " %  " + i18n.Rune("{used} of {max}", "used", loc.Size(int64(used)), "max", loc.Size(int64(ceiling)))
	} else if okUsed {
		storage = loc.Size(int64(used))
	}
	full := ""
	if at, ok := status.FullAt(v.Inventory); ok {
		full = i18n.T("full around %s", loc.DateTime(at.Local()))
	}
	ms := func(value float64, ok bool) string {
		if !ok {
			return "-"
		}
		return loc.Number(value, 1) + " ms"
	}

	return []panelSpec{
		{title: i18n.Rune("Requests per second"), head: perSecond, level: status.Fine,
			values: m.series(v, "requests", true), foot: i18n.Rune("Refused or failed") + " " + count("failed")},
		{title: i18n.Rune("People active"), head: count("accounts"), level: status.Fine,
			values: m.series(v, "accounts", false), foot: i18n.Rune("Connections") + " " + count("connections") + "  " + i18n.Rune("Accounts") + " " + inventory("accounts")},
		{title: i18n.T("Processors"), head: i18n.T("Stone's processors") + " " + cpu, level: levels.Processors,
			values: m.series(v, "processShare", false), top: 1, foot: i18n.Rune("Load of the host") + " " + host},
		{title: i18n.Rune("Memory"), head: memoryText, level: levels.Memory,
			values: m.series(v, "memoryUsed", false), top: most, foot: i18n.T("Threads") + " " + count("threads")},
		{title: i18n.Rune("Time a request takes"), head: ms(millis, okMillis), level: levels.Request,
			values: m.series(v, "requestMillis", false), foot: i18n.Rune("Answer of the database") + " " + ms(database, okDatabase)},
		{title: i18n.Rune("Storage"), head: storage, level: levels.Storage,
			values: status.Series(v.Inventory, "storageUsed"), top: ceiling, foot: full},
	}
}

// panel is a box with the value, the graph and a line of text.
func (m *stonesModel) panel(p panelSpec, w, h int) string {
	inner, lines := w-2, h-2
	head := status.Mark(p.level) + " " + p.head
	style := m.st.text
	if p.level != status.Fine {
		style = m.st.level(p.level)
	}
	body := []string{style.Render(m.st.fit(head, inner))}
	body = append(body, graph(p.values, inner, max(0, lines-2), p.top, !m.st.ascii, m.day)...)
	body = append(body, m.st.muted.Render(m.st.fit(" "+p.foot, inner)))
	return m.st.box(p.title, body, w, h, false)
}

// panels are the lines of the panels of the selected stone, in a grid.
func (m *stonesModel) panels(g geo) []string {
	r := m.find(m.sel)
	if r == nil {
		return make([]string, g.panelsH)
	}
	specs := m.specs(&r.view)
	var out []string
	for row := 0; row < g.rows; row++ {
		h := g.panelsH/g.rows + b2i(row < g.panelsH%g.rows)
		var boxes [][]string
		for col := 0; col < g.cols; col++ {
			w := m.w/g.cols + b2i(col < m.w%g.cols)
			boxes = append(boxes, strings.Split(m.panel(specs[row*g.cols+col], w, h), "\n"))
		}
		for line := 0; line < h; line++ {
			var b strings.Builder
			for _, box := range boxes {
				b.WriteString(box[line])
			}
			out = append(out, b.String())
		}
	}
	return out
}

func b2i(b bool) int {
	if b {
		return 1
	}
	return 0
}

package tui

import (
	"context"
	"io"
	"sort"
	"time"

	tea "charm.land/bubbletea/v2"

	"github.com/HaugrNet/eds/eds-cli/internal/format"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/status"
	"github.com/HaugrNet/eds/eds-cli/internal/theme"
)

// Profile is what the terminal can show.
type Profile struct {
	Depth   theme.Depth // None: no colour at all, not even bold
	Unicode bool        // braille and box drawing; else ASCII only
}

// Options are what the stones view starts with.
type Options struct {
	Context context.Context
	// Stones are the stones to show, by name and address; nothing else of them is read.
	Stones []status.View
	// Ask asks a stone for its status, by its name in the container.
	Ask status.Asker
	// Configure reads and changes the settings of a stone (T8). Nil: the view only looks, has no settings screen and no flags.
	Configure Configurer
	Profile   Profile
	Palette   string // a palette of internal/theme
	Dark      bool
	Locale    format.Locale
	Now       func() time.Time // the clock; time.Now if nil
	// Input and Output are the terminal; the standard ones if nil.
	Input  io.Reader
	Output io.Writer
	// Width and Height are the size of a terminal which can not be asked (a pipe, in the tests); 0 asks the terminal.
	Width, Height int
}

// The terminal asks.
const (
	askTimeout    = 15 * time.Second // a stone is given up for the moment after this
	minInterval   = time.Second      // a stone is asked at most this often
	maxBackoff    = 30 * time.Second // the longest wait after a failure
	historyEvery  = 5 * time.Minute  // the day and the inventories are asked for again after this
	minWidth      = 100
	minHeight     = 30
	maxTableLines = 12
)

// row is a stone in the table, with what its asking needs.
type row struct {
	view     status.View
	inFlight bool           // an ask of this stone is out: never two
	gen      int            // the tick which may start the next ask; an older one is ignored
	delay    time.Duration  // of the ask after the last one
	history  time.Time      // when the day was last asked for and answered
	set      *stoneSettings // what the view holds of the settings of the stone; nil until the screen was opened
}

// gone is whether the stone has not answered at its last ask, or never.
func (r *row) gone() bool { return r.view.Problem != "" || r.view.Status == nil }

// stoneMsg is the answer of an ask: the stone's view as it is now.
type stoneMsg struct {
	name    string
	view    status.View
	history bool
	// late is set when the ask was given up on: it yields when the call has returned, and until then the stone is
	// still being asked.
	late <-chan status.View
}

// releasedMsg is the end of a call which had been given up on.
type releasedMsg struct{ name string }

// tickMsg is the time to ask a stone again.
type tickMsg struct {
	name string
	gen  int
}

// clockMsg redraws the clock and the ages.
type clockMsg struct{}

// stonesModel is the view of the stones: a table and the panels of the selected stone.
type stonesModel struct {
	opts    Options
	ctx     context.Context
	rows    []*row
	sel     string // the selected stone, by name: it stays when the order changes
	top     int    // the first row shown of the table
	day     bool   // the graphs show the day, not the recent load
	w, h    int
	st      styles
	now     func() time.Time
	timeout time.Duration
	// after starts the wait for a message; time-based, and replaced by the tests.
	after func(d time.Duration, msg tea.Msg) tea.Cmd
	// The settings (T8): the screen, what is open over it, the stone it is of, and the keys typed into what is open.
	screen   screenKind
	sub      subKind
	cur      string
	edit     editState
	typed    []byte // the passphrase being typed: never drawn, zeroed when it is not needed
	field    string // the account or the pool being typed
	stage    int    // 0 the account, 1 the passphrase
	purpose  purposeKind
	lastKey  time.Time // the last key on a screen of the settings, for the forgetting of the logins
	flagsTop int
}

func newStones(opts Options) *stonesModel {
	m := &stonesModel{opts: opts, ctx: opts.Context, now: opts.Now, timeout: askTimeout}
	if m.ctx == nil {
		m.ctx = context.Background()
	}
	if m.now == nil {
		m.now = time.Now
	}
	m.st = plainStyles()
	if opts.Profile.Depth != theme.None {
		m.st = newStyles(opts.Palette, opts.Dark)
	}
	m.st.ascii = !opts.Profile.Unicode
	m.after = func(d time.Duration, msg tea.Msg) tea.Cmd {
		return tea.Tick(d, func(time.Time) tea.Msg { return msg })
	}
	for _, stone := range opts.Stones {
		m.rows = append(m.rows, &row{view: stone})
	}
	m.sortRows()
	return m
}

// nextDelay is the wait before a stone is asked again: its own interval (at
// least a second); after a failure twice what it was, up to 30 seconds, and
// back to the interval at its first answer.
func nextDelay(interval float64, previous time.Duration, failed bool) time.Duration {
	base := max(minInterval, time.Duration(interval*float64(time.Second)))
	if !failed {
		return base
	}
	return max(base, min(maxBackoff, max(previous, base)*2))
}

// Init asks every stone once, each by a command of its own.
func (m *stonesModel) Init() tea.Cmd {
	return tea.Batch(append(m.refresh(), m.after(time.Second, clockMsg{}))...)
}

// refresh brings the next ask of every stone forward; a stone which is being asked is left alone.
func (m *stonesModel) refresh() []tea.Cmd {
	var cmds []tea.Cmd
	for _, r := range m.rows {
		if !r.inFlight {
			cmds = append(cmds, m.startAsk(r))
		}
	}
	return cmds
}

// startAsk puts an ask of a stone out. It makes the tick which was waiting out of date.
func (m *stonesModel) startAsk(r *row) tea.Cmd {
	r.inFlight = true
	r.gen++
	history := r.history.IsZero() || m.now().Sub(r.history) >= historyEvery
	// The command works on a copy: only Update changes the row.
	view, ask, parent, timeout, now := r.view, m.opts.Ask, m.ctx, m.timeout, m.now
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(parent, timeout)
		defer cancel()
		work, lost := view, view // the call has one copy, the abandoning the other
		done := make(chan status.View, 1)
		go func() {
			// This goroutine is not one of Bubble Tea's commands: a panic in the ask would end the process with the
			// alternate screen and the mouse still on. It is the stone's problem, not a crash.
			defer func() {
				if r := recover(); r != nil {
					failed := lost
					failed.Problem, failed.Fails = i18n.T("the ask failed: %v", r), failed.Fails+1
					done <- failed
				}
			}()
			work.Ask(ctx, ask, history)
			done <- work
		}()
		select {
		case got := <-done:
			if got.Problem == "" {
				got.Answered = now()
			}
			return stoneMsg{name: got.Name, view: got, history: history}
		case <-ctx.Done():
			// The call does not heed its context: the stone counts as gone, and stays "in flight" until the call
			// returns (late), so that no second ask of it overlaps this one.
			lost.Problem, lost.Fails = problemGone(), lost.Fails+1
			return stoneMsg{name: lost.Name, view: lost, history: history, late: done}
		}
	}
}

func (m *stonesModel) find(name string) *row {
	for _, r := range m.rows {
		if r.view.Name == name {
			return r
		}
	}
	return nil
}

// sortRows puts the stones which are gone first, then the busiest, and keeps the selection on its stone.
func (m *stonesModel) sortRows() {
	sort.SliceStable(m.rows, func(i, j int) bool {
		a, b := m.rows[i], m.rows[j]
		if a.gone() != b.gone() {
			return a.gone()
		}
		if busy, other := status.Busy(a.view.Load), status.Busy(b.view.Load); busy != other {
			return busy > other
		}
		return a.view.Name < b.view.Name
	})
	if m.find(m.sel) == nil && len(m.rows) > 0 {
		m.sel = m.rows[0].view.Name
	}
	m.scrollToSelection()
}

func (m *stonesModel) selected() int {
	for i, r := range m.rows {
		if r.view.Name == m.sel {
			return i
		}
	}
	return 0
}

// scrollToSelection keeps the selected row in the part of the table which is shown.
func (m *stonesModel) scrollToSelection() {
	visible := max(1, m.geometry().tableRows)
	i := m.selected()
	if i < m.top {
		m.top = i
	}
	if i >= m.top+visible {
		m.top = i - visible + 1
	}
	m.top = max(0, min(m.top, max(0, len(m.rows)-visible)))
}

func (m *stonesModel) move(to int) {
	if len(m.rows) == 0 {
		return
	}
	m.sel = m.rows[max(0, min(len(m.rows)-1, to))].view.Name
	m.scrollToSelection()
}

// Update is the model of the program.
func (m *stonesModel) Update(msg tea.Msg) (tea.Model, tea.Cmd) {
	m.expire()
	switch msg := msg.(type) {
	case tea.WindowSizeMsg:
		m.w, m.h = msg.Width, msg.Height
		m.scrollToSelection()
	case tea.InterruptMsg:
		return m, tea.Quit
	case tea.KeyPressMsg:
		return m.key(msg)
	case tea.PasteMsg:
		m.paste(msg.Content)
	case tea.MouseClickMsg:
		if msg.Button == tea.MouseLeft {
			m.click(msg.X, msg.Y)
		}
	case tea.MouseWheelMsg:
		m.wheel(msg)
	case settingsMsg:
		return m, m.settled(msg)
	case settingsReleased:
		if r := m.find(msg.name); r != nil {
			r.inFlight = false
			if r.set != nil {
				r.set.out = nil
			}
			return m, m.afterSlot(r)
		}
	case clockMsg:
		return m, m.after(time.Second, clockMsg{})
	case stoneMsg:
		return m, m.answered(msg)
	case releasedMsg:
		if r := m.find(msg.name); r != nil {
			r.inFlight = false
			return m, m.afterSlot(r)
		}
	case tickMsg:
		if r := m.find(msg.name); r != nil && r.gen == msg.gen && !r.inFlight {
			return m, m.startAsk(r)
		}
	}
	return m, nil
}

// answered takes the view of a stone which has been asked, and plans the next ask.
func (m *stonesModel) answered(msg stoneMsg) tea.Cmd {
	r := m.find(msg.name)
	if r == nil {
		return nil
	}
	r.view = msg.view
	failed := r.view.Problem != ""
	if !failed && msg.history {
		r.history = m.now()
	}
	r.delay = nextDelay(r.view.Interval(), r.delay, failed)
	m.sortRows()
	if msg.late != nil {
		// Shown as gone, but not asked again before the call has returned.
		late, name := msg.late, r.view.Name
		return func() tea.Msg { <-late; return releasedMsg{name} }
	}
	r.inFlight = false
	return m.afterSlot(r)
}

func (m *stonesModel) key(msg tea.KeyPressMsg) (tea.Model, tea.Cmd) {
	if m.screen != screenMain {
		m.lastKey = m.now()
		return m.settingsKeys(msg)
	}
	page := max(1, m.geometry().tableRows-1)
	switch msg.String() {
	case "q", "esc", "ctrl+c":
		return m, tea.Quit
	case "up", "k":
		m.move(m.selected() - 1)
	case "down", "j":
		m.move(m.selected() + 1)
	case "pgup":
		m.move(m.selected() - page)
	case "pgdown":
		m.move(m.selected() + page)
	case "g", "home":
		m.move(0)
	case "G", "end":
		m.move(len(m.rows) - 1)
	case "d":
		m.day = !m.day
	case "r":
		return m, tea.Batch(m.refresh()...)
	case "s":
		if m.opts.Configure != nil {
			return m, m.openSettings()
		}
	case "f":
		if m.opts.Configure != nil {
			m.screen, m.flagsTop = screenFlags, 0
			m.lastKey = m.now()
		}
	}
	return m, nil
}

// click selects the stone of a row of the table; a click elsewhere is ignored.
func (m *stonesModel) click(x, y int) {
	if m.screen == screenFlags {
		return // the flags screen has no table to select in
	}
	if m.screen == screenSettings {
		m.clickSettings(x, y)
		return
	}
	g := m.geometry()
	if m.tooSmall() || x < 1 || x > m.w-2 {
		return
	}
	if i := y - g.firstRow; y >= g.firstRow && i < g.tableRows && m.top+i < len(m.rows) {
		m.sel = m.rows[m.top+i].view.Name
	}
}

// wheel moves the selection when the pointer is over the table.
func (m *stonesModel) wheel(msg tea.MouseWheelMsg) {
	if m.screen == screenFlags {
		return
	}
	if m.screen == screenSettings {
		m.wheelSettings(msg)
		return
	}
	g := m.geometry()
	if m.tooSmall() || msg.Y < g.tableY || msg.Y >= g.tableY+g.tableH {
		return
	}
	switch msg.Button {
	case tea.MouseWheelUp:
		m.move(m.selected() - 1)
	case tea.MouseWheelDown:
		m.move(m.selected() + 1)
	}
}

func (m *stonesModel) tooSmall() bool { return m.w < minWidth || m.h < minHeight }

// View is the screen: the alternate screen, with the mouse.
func (m *stonesModel) View() tea.View {
	v := tea.NewView(m.render())
	v.AltScreen = true
	v.MouseMode = tea.MouseModeCellMotion
	return v
}

package tui

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"strings"
	"sync"
	"testing"
	"time"

	tea "charm.land/bubbletea/v2"
)

// 13: how the program ended is told by the error, the panic before everything else (bubbletea wraps a panic in
// ErrProgramKilled, which is how an interrupt ends it too).
func TestEnded(t *testing.T) {
	other := errors.New("no terminal")
	for _, c := range []struct {
		what  string
		err   error
		panic bool
		clean bool
	}{
		{"no error", nil, false, true},
		{"a panic", fmt.Errorf("%w: %w", tea.ErrProgramKilled, tea.ErrProgramPanic), true, false},
		{"a panic and a cancelled context", fmt.Errorf("%w: %w: %w", tea.ErrProgramKilled, tea.ErrProgramPanic, context.Canceled), true, false},
		{"killed", tea.ErrProgramKilled, false, true},
		{"interrupted", fmt.Errorf("%w: %w", tea.ErrProgramKilled, tea.ErrInterrupted), false, true},
		{"cancelled", fmt.Errorf("%w: %w", tea.ErrProgramKilled, context.Canceled), false, true},
		{"cancelled alone", context.Canceled, false, true},
		{"another error", other, false, false},
	} {
		got := ended(c.err)
		if errors.Is(got, ErrPanic) != c.panic || (got == nil) != c.clean {
			t.Errorf("%s: %v", c.what, got)
		}
	}
	if got := ended(other); !errors.Is(got, other) || errors.Is(got, ErrPanic) {
		t.Errorf("another error is passed on: %v", got)
	}
}

// safeBuffer is an output which the program writes and the test reads.
type safeBuffer struct {
	mu  sync.Mutex
	buf bytes.Buffer
}

func (b *safeBuffer) Write(p []byte) (int, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.buf.Write(p)
}

func (b *safeBuffer) String() string {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.buf.String()
}

// wrapped is a model around the stones model which does something at a key or at the start.
type wrapped struct {
	*stonesModel
	atStart tea.Cmd
	onKey   map[string]func()
}

func (w wrapped) Init() tea.Cmd {
	return tea.Batch(w.stonesModel.Init(), w.atStart)
}

func (w wrapped) Update(msg tea.Msg) (tea.Model, tea.Cmd) {
	if k, ok := msg.(tea.KeyPressMsg); ok {
		if f := w.onKey[k.String()]; f != nil {
			f()
		}
	}
	m, cmd := w.stonesModel.Update(msg)
	w.stonesModel = m.(*stonesModel)
	return w, cmd
}

// program runs a model on a pipe and a buffer, as a terminal would, and returns how it ended and what it wrote.
func program(t *testing.T, build func(*stonesModel) tea.Model, input string, opts Options) (error, string) {
	t.Helper()
	reader, writer := io.Pipe()
	out := &safeBuffer{}
	opts.Input, opts.Output = reader, out
	opts.Stones = fixture()
	opts.Ask = newAnswers().ask
	opts.Profile, opts.Width, opts.Height = unicodePlain, 100, 30
	m := newStones(opts)
	done := make(chan error, 1)
	go func() { done <- run(build(m), opts) }()
	if input != "" {
		go func() {
			time.Sleep(100 * time.Millisecond)
			_, _ = writer.Write([]byte(input))
		}()
	}
	select {
	case err := <-done:
		writer.Close()
		return err, out.String()
	case <-time.After(10 * time.Second):
		t.Fatal("the program does not end")
		return nil, ""
	}
}

func plain(m *stonesModel) tea.Model { return m }

// The view is on the alternate screen with the mouse, so the terminal is left as it was.
func TestViewAsksForTheAlternateScreenAndTheMouse(t *testing.T) {
	v := testModel(t, 100, 30, unicodePlain, fixture()...).View()
	if !v.AltScreen || v.MouseMode != tea.MouseModeCellMotion || v.Content == "" {
		t.Errorf("alt screen %v, mouse %v", v.AltScreen, v.MouseMode)
	}
}

// off checks that the alternate screen and the mouse were turned on and, after that, turned off.
func off(t *testing.T, what, output string) {
	t.Helper()
	for _, mode := range []string{"1049", "1002", "1006"} {
		on, offAt := strings.LastIndex(output, "\x1b[?"+mode+"h"), strings.LastIndex(output, "\x1b[?"+mode+"l")
		if on < 0 || offAt < on {
			t.Errorf("%s: mode %s on at %d, off at %d", what, mode, on, offAt)
		}
	}
}

func TestRunEnds(t *testing.T) {
	// Ended by a person: q, Esc, Ctrl-C, each alone on the input.
	for _, c := range []struct{ what, input string }{{"q", "q"}, {"Esc", "\x1b"}, {"Ctrl-C", "\x03"}} {
		err, output := program(t, plain, c.input, Options{})
		if err != nil {
			t.Errorf("%s: %v", c.what, err)
		}
		off(t, c.what, output)
		if !strings.Contains(output, "Tolk") {
			t.Errorf("%s: nothing was drawn", c.what)
		}
	}
	// An interrupt of the program.
	err, output := program(t, func(m *stonesModel) tea.Model {
		return wrapped{stonesModel: m, atStart: func() tea.Msg { time.Sleep(150 * time.Millisecond); return tea.InterruptMsg{} }}
	}, "", Options{})
	if err != nil {
		t.Errorf("an interrupt: %v", err)
	}
	off(t, "an interrupt", output)
	// The end of the context.
	ctx, cancel := context.WithCancel(context.Background())
	time.AfterFunc(200*time.Millisecond, cancel)
	err, output = program(t, plain, "", Options{Context: ctx})
	if err != nil {
		t.Errorf("a cancelled context: %v", err)
	}
	off(t, "a cancelled context", output)
}

// 13: a panic in Update ends with an error which is a panic (exit code 1), after the terminal was given back.
func TestRunPanics(t *testing.T) {
	err, output := program(t, func(m *stonesModel) tea.Model {
		return wrapped{stonesModel: m, onKey: map[string]func(){"p": func() { panic("the model broke") }}}
	}, "p", Options{})
	if !errors.Is(err, ErrPanic) {
		t.Fatalf("a panic in Update ended with %v, not as a panic", err)
	}
	off(t, "a panic", output)
	// The old way of ending, which a panic passes through as a quiet end, would have said nothing.
	if old := oldEnd(fmt.Errorf("%w: %w", tea.ErrProgramKilled, tea.ErrProgramPanic)); old != nil {
		t.Errorf("the pattern of the old Run is not what this test knows: %v", old)
	}
}

// oldEnd is how the old interactive mode ended (tui.Run before T3): killed and cancelled were a quiet end.
func oldEnd(err error) error {
	if errors.Is(err, tea.ErrProgramKilled) || errors.Is(err, context.Canceled) {
		return nil
	}
	return err
}

// A command which panics in its goroutine is a panic as well.
func TestRunPanicInACommand(t *testing.T) {
	err, _ := program(t, func(m *stonesModel) tea.Model {
		return wrapped{stonesModel: m, atStart: func() tea.Msg { panic("a command broke") }}
	}, "", Options{})
	if !errors.Is(err, ErrPanic) {
		t.Errorf("a panic in a command ended with %v", err)
	}
}

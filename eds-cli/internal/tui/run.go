package tui

import (
	"context"
	"errors"
	"fmt"
	"strings"

	tea "charm.land/bubbletea/v2"

	"github.com/HaugrNet/eds/eds-cli/internal/theme"
)

// ErrPanic is what RunStones returns when the view panicked: the terminal has been restored, and Tolk ends with
// exit code 1, not 0.
var ErrPanic = errors.New("the stones view stopped by an internal error")

// RunStones shows the stones view until the person leaves it: nil when it ended by `q`, Esc, Ctrl-C, an
// interrupt or the end of the context; ErrPanic when it panicked.
func RunStones(opts Options) error {
	return run(newStones(opts), opts)
}

func run(model tea.Model, opts Options) error {
	programOptions := []tea.ProgramOption{}
	if opts.Context != nil {
		programOptions = append(programOptions, tea.WithContext(opts.Context))
	}
	if opts.Input != nil {
		programOptions = append(programOptions, tea.WithInput(opts.Input))
	}
	if opts.Output != nil {
		programOptions = append(programOptions, tea.WithOutput(opts.Output))
	}
	if opts.Width > 0 && opts.Height > 0 {
		programOptions = append(programOptions, tea.WithWindowSize(opts.Width, opts.Height))
	}
	// The typed passphrases are zeroed when the view ends, by whatever it ends: a key, the context, a panic.
	if wiper, ok := model.(interface{ wipeAll() }); ok {
		defer wiper.wipeAll()
	}
	_, err := tea.NewProgram(model, programOptions...).Run()
	return ended(err)
}

// ended says how the program ended. A panic is looked for first: bubbletea wraps it in ErrProgramKilled, which is
// otherwise how a person's interrupt ends it.
func ended(err error) error {
	switch {
	case err == nil:
		return nil
	case errors.Is(err, tea.ErrProgramPanic):
		return fmt.Errorf("%w: %v", ErrPanic, err)
	case errors.Is(err, tea.ErrInterrupted), errors.Is(err, tea.ErrProgramKilled), errors.Is(err, context.Canceled):
		return nil
	}
	return err
}

// DetectProfile says what a terminal can show, from its environment: colours at the depth detected; Unicode where the
// locale is UTF-8 (or the console is Windows Terminal), never with TERM=dumb. getenv and goos are os.Getenv and
// runtime.GOOS.
func DetectProfile(depth theme.Depth, getenv func(string) string, goos string) Profile {
	if getenv("TERM") == "dumb" {
		return Profile{Depth: theme.None}
	}
	unicode := false
	for _, name := range []string{"LC_ALL", "LC_CTYPE", "LANG"} {
		if value := getenv(name); value != "" {
			lower := strings.ToLower(value)
			unicode = strings.Contains(lower, "utf-8") || strings.Contains(lower, "utf8")
			break
		}
	}
	if goos == "windows" {
		// The old console has no braille; Windows Terminal says so.
		unicode = getenv("WT_SESSION") != ""
	}
	return Profile{Depth: depth, Unicode: unicode}
}

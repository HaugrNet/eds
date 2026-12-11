// Package commands holds Tolk's non-interactive commands, on the standard
// library's flag package.
package commands

import (
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"os"
	"strings"

	"github.com/HaugrNet/eds/eds-cli/internal/clean"
	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/format"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
	"github.com/HaugrNet/eds/eds-cli/internal/theme"
)

// Version is Tolk's version, set at build time.
var Version = "dev"

// Env is what a command runs in; tests replace all of it.
type Env struct {
	In           io.Reader
	Out, Err     io.Writer
	StdinTTY     bool
	StdoutTTY    bool
	ErrTTY       bool                               // standard error is a terminal: progress may be shown
	ReadPassword func(label string) (string, error) // asks without echo
	ReadLine     func(label string) (string, error) // asks with echo
}

// options are the flags every command has.
type options struct {
	output  string
	noInput bool
	lang    string
}

type command struct {
	env  *Env
	opts options
	ui   *config.UI
	// claimCode is the one-time code of a fresh stone, for the stone of
	// 'register stone' or 'update stone' only (claimCodeOf). It is never saved.
	claimCode string
	// opened is the container, once an act which lasts has asked for its passphrase: asked once for the command, not for each room.
	opened *config.Container
	// refused is the refusal of a stone which did not take the account's passphrase, by the stone's name: the rest of the targets of
	// the command get it without a further attempt, so a wrong passphrase counts once against the account, not once per room.
	refused map[string]error
	// issued are the account recovery codes the stone gave during the
	// command, shown once at its end (tellIssued) and never saved.
	issued []issuedCode
}

// settings are Tolk's own settings, read once.
func (c *command) uiSettings() config.UI {
	if c.ui == nil {
		ui := config.DefaultUI()
		if file, err := config.Load(); err == nil {
			ui = file.UI
		}
		c.ui = &ui
	}
	return *c.ui
}

// locale is how numbers, sizes, dates and times are written for a person.
func (c *command) locale() format.Locale {
	return format.Locale{Language: i18n.Language(), Region: format.Region(), Clock: c.uiSettings().Clock}
}

// style is Rune's palette for standard output; without colours when the
// output isn't a terminal or NO_COLOR is set.
func (c *command) style() theme.Style {
	ui := c.uiSettings()
	return theme.New(ui.Theme, ui.Appearance, theme.Detect(c.env.StdoutTTY && !c.json()))
}

// interactive reports whether a person is at the terminal and may be asked.
func (c *command) interactive() bool {
	return c.env.StdinTTY && c.env.StdoutTTY && os.Getenv("CI") == "" && !c.opts.noInput
}

// prompt is the passphrase prompt, or nil when nobody may be asked.
func (c *command) prompt() service.Prompt {
	if !c.interactive() || c.env.ReadPassword == nil {
		return nil
	}
	return c.env.ReadPassword
}

// proof is the proof of an act which lasts on a stone (service.ProofIn): the account and its passphrase, which the stone wants
// in place of the session. Tolk has the container open when it works without an agent; otherwise it asks for the container's
// passphrase, or reads TOLK_PASSPHRASE_FILE, once for the command (service.UnlockForProof).
func (c *command) proof(svc *service.Service, stone *service.Stone) (client.Proof, error) {
	if c.opened == nil {
		if c.opened = svc.Container(); c.opened == nil {
			container, err := service.UnlockForProof(c.prompt())
			if err != nil {
				return client.Proof{}, err
			}
			c.opened = container
		}
	}
	return service.ProofIn(c.opened, stone.Name)
}

// lasting does an act which lasts on a stone: it gets the proof, runs act with it, and words a refusal of the passphrase. Once the
// stone refused the passphrase in this command, later calls return that refusal without asking the stone again.
func (c *command) lasting(svc *service.Service, stone *service.Stone, act func(client.Proof) error) error {
	if err := c.refused[stone.Name]; err != nil {
		return err
	}
	proof, err := c.proof(svc, stone)
	if err != nil {
		return err
	}
	err = service.ProofRefused(act(proof), stone.Name)
	var e *exit.Error
	if errors.As(err, &e) && e.Code == exit.Auth && e.ReturnCode == 401 {
		if c.refused == nil {
			c.refused = map[string]error{}
		}
		c.refused[stone.Name] = err
	}
	return err
}

func (c *command) json() bool { return c.opts.output == "json" }

// printJSON writes a value as indented JSON to standard output.
func (c *command) printJSON(v any) error {
	enc := json.NewEncoder(c.env.Out)
	enc.SetEscapeHTML(false)
	enc.SetIndent("", "  ")
	return enc.Encode(v)
}

// say writes a line of data to standard output. The arguments may hold what a
// stone or a member wrote, so they are made safe for a terminal first: see
// package clean.
func (c *command) say(format string, args ...any) {
	fmt.Fprintf(c.env.Out, format+"\n", safeArgs(args)...)
}

// sayText is say for an argument which is several lines of text on purpose.
func (c *command) sayText(text string) {
	fmt.Fprintln(c.env.Out, clean.Text(text))
}

// safeArgs makes the strings, errors and texts among the arguments of a
// format safe for a terminal; numbers and the like pass as they are.
func safeArgs(args []any) []any {
	out := make([]any, len(args))
	for i, arg := range args {
		switch v := arg.(type) {
		case string:
			out[i] = clean.Line(v)
		case error:
			out[i] = clean.Line(v.Error())
		case fmt.Stringer:
			out[i] = clean.Line(v.String())
		default:
			out[i] = arg
		}
	}
	return out
}

// note writes a message for the person, on standard error, so that standard
// output stays data.
func (c *command) note(format string, args ...any) {
	if !c.json() {
		fmt.Fprintf(c.env.Err, format+"\n", safeArgs(args)...)
	}
}

// flags makes a flag set with the common flags.
func (c *command) flags(name string) *flag.FlagSet {
	fs := flag.NewFlagSet(name, flag.ContinueOnError)
	fs.SetOutput(io.Discard)
	fs.StringVar(&c.opts.output, "output", c.opts.output, "")
	fs.BoolVar(&c.opts.noInput, "no-input", c.opts.noInput, "")
	fs.StringVar(&c.opts.lang, "lang", c.opts.lang, "")
	return fs
}

// parse reads flags and positional arguments in any order, which the flag
// package alone doesn't do.
func parse(fs *flag.FlagSet, args []string) ([]string, error) {
	var positional []string
	for {
		if err := fs.Parse(args); err != nil {
			if errors.Is(err, flag.ErrHelp) {
				return nil, err
			}
			return nil, exit.New(exit.Usage, "%v", err)
		}
		if fs.NArg() == 0 {
			return positional, nil
		}
		positional = append(positional, fs.Arg(0))
		args = fs.Args()[1:]
	}
}

// noun normalises the word after a verb: a stone is also a server or haugr.
func noun(word string) string {
	switch strings.ToLower(word) {
	case "stone", "stones", "server", "servers", "haugr", "haugrs":
		return "stone"
	case "group", "groups":
		return "group"
	}
	return strings.ToLower(word)
}

// fail reports an error and returns its exit code.
func (c *command) fail(err error) int {
	var done reported
	if errors.As(err, &done) {
		return done.code
	}
	// What a stone said is put in Rune's words; returnMessage keeps EDS's.
	e := c.friendly(err)
	if c.json() {
		enc := json.NewEncoder(c.env.Err)
		enc.SetEscapeHTML(false)
		doc := map[string]any{
			"code": e.Code, "message": e.Message, "returnCode": e.ReturnCode, "returnMessage": e.ReturnMessage,
		}
		if e.Reason != "" {
			doc["reason"] = e.Reason
		}
		_ = enc.Encode(map[string]any{"error": doc})
	} else {
		fmt.Fprintf(c.env.Err, "tolk: %s\n", clean.Line(e.Message))
	}
	return e.Code
}

func usage(format string, args ...any) error {
	return exit.New(exit.Usage, "%s", i18n.T(format, args...))
}

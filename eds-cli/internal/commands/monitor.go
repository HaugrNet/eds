package commands

import (
	"context"
	"errors"
	"io"
	"os"
	"runtime"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
	"github.com/HaugrNet/eds/eds-cli/internal/status"
	"github.com/HaugrNet/eds/eds-cli/internal/theme"
	"github.com/HaugrNet/eds/eds-cli/internal/tui"
)

// monitorCommand is 'tolk monitor [stone …]': the stones on one screen (T7), and the settings of each (T8). Nothing is saved. The
// container is opened before the view, as 'tolk status' does; no passphrase is asked for monitoring. The administrator's login of a
// stone is typed in the view, at the first change of a setting, and forgotten again (TOLK.md, "Acts which last").
func (c *command) monitorCommand(args []string) error {
	fs := c.flags("monitor")
	pos, err := parse(fs, args)
	if err != nil {
		return err
	}
	if c.json() || !c.env.StdinTTY || !c.env.StdoutTTY || os.Getenv("TERM") == "dumb" {
		return usage("'tolk monitor' is the stones on one screen and needs a terminal. For scripts, and where there is none, use 'tolk status' (with --output json for the numbers).")
	}
	svc, err := c.service()
	if err != nil {
		return err
	}
	defer svc.Close()
	ctx, cancel := c.context()
	defer cancel()
	stones, err := chooseStones(svc, pos)
	if err != nil {
		return err
	}
	views := make([]status.View, len(stones))
	for i, stone := range stones {
		views[i] = *stone
	}
	return c.monitorRun(ctx, svc, views, c.env.In, c.env.Out, 0, 0)
}

// monitorRun shows the view of the stones until the person ends it. in and out are the terminal; a size other than
// 0 x 0 is for where the terminal can not be asked.
func (c *command) monitorRun(ctx context.Context, svc *service.Service, views []status.View, in io.Reader, out io.Writer, width, height int) error {
	ui := c.uiSettings()
	err := tui.RunStones(tui.Options{
		Context:   ctx,
		Stones:    views,
		Ask:       svc.Status,
		Configure: configurer{svc},
		Profile:   tui.DetectProfile(theme.Detect(true), os.Getenv, runtime.GOOS),
		Palette:   ui.Theme,
		Dark:      ui.Appearance != "light",
		Locale:    c.locale(),
		Input:     in,
		Output:    out,
		Width:     width,
		Height:    height,
	})
	if errors.Is(err, tui.ErrPanic) {
		// The terminal is as it was; the stack trace is on standard error.
		return exit.New(exit.Other, "%s", i18n.T("The stones view stopped by an internal error. The terminal is as it was."))
	}
	return err
}

// configurer reads and changes the settings of the stones of the view over the service (tui.Configurer). A typed login goes to the
// stone directly, never through an agent.
type configurer struct{ svc *service.Service }

// Account is the account the container keeps for the stone, empty for a stone kept with a status key only.
func (c configurer) Account(stone string) string {
	info, err := c.svc.Info(stone)
	if err != nil {
		return ""
	}
	return info.Account
}

func (c configurer) Settings(ctx context.Context, stone string, login *tui.Login) (tui.Settings, error) {
	var typed *service.Login
	if login != nil {
		typed = &service.Login{Account: login.Account, Passphrase: login.Passphrase}
	}
	got, err := c.svc.ReadSettings(ctx, stone, typed)
	if err != nil {
		return tui.Settings{}, err
	}
	return tui.Settings{Values: got.Settings, Allowed: got.AllowedValues}, nil
}

func (c configurer) Change(ctx context.Context, stone string, login tui.Login, key, value string) (tui.Settings, error) {
	got, err := c.svc.ChangeSetting(ctx, stone, service.Login{Account: login.Account, Passphrase: login.Passphrase}, key, value)
	if err != nil {
		return tui.Settings{}, err
	}
	return tui.Settings{Values: got.Settings, Allowed: got.AllowedValues}, nil
}

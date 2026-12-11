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

// monitorCommand is 'tolk monitor [stone …]': the stones on one screen (T7). It only looks: nothing is saved, and
// no passphrase is asked inside the view (the container is opened before it, as 'tolk status' does).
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
		Context: ctx,
		Stones:  views,
		Ask:     svc.Status,
		Profile: tui.DetectProfile(theme.Detect(true), os.Getenv, runtime.GOOS),
		Palette: ui.Theme,
		Dark:    ui.Appearance != "light",
		Locale:  c.locale(),
		Input:   in,
		Output:  out,
		Width:   width,
		Height:  height,
	})
	if errors.Is(err, tui.ErrPanic) {
		// The terminal is as it was; the stack trace is on standard error.
		return exit.New(exit.Other, "%s", i18n.T("The stones view stopped by an internal error. The terminal is as it was."))
	}
	return err
}

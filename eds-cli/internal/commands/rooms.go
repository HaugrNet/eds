package commands

import (
	"strings"

	"github.com/HaugrNet/eds/eds-cli/internal/format"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
)

func contains(values []string, value string) bool {
	for _, v := range values {
		if v == value {
			return true
		}
	}
	return false
}

// when writes a stone's time for a person, in the local time zone.
func (c *command) when(stamp string) string {
	t, ok := format.ParseTime(stamp)
	if !ok {
		return ""
	}
	return c.locale().DateTime(t.Local())
}

// iso writes a stone's time for machine-readable output.
func iso(stamp string) string {
	t, ok := format.ParseTime(stamp)
	if !ok {
		return ""
	}
	return format.ISO(t)
}

// rooms lists the rooms on a stone.
func (c *command) rooms(args []string) error {
	fs := c.flags("rooms")
	stoneName := fs.String("stone", "", "")
	pos, err := parse(fs, args)
	if err != nil {
		return err
	}
	if len(pos) > 0 {
		return usage("Use 'tolk rooms [--stone <name>]'.")
	}
	svc, err := c.service()
	if err != nil {
		return err
	}
	defer svc.Close()
	ctx, cancel := c.context()
	defer cancel()
	stone, err := svc.Stone(ctx, *stoneName)
	if err != nil {
		return err
	}
	rooms, err := stone.Rooms(ctx)
	if err != nil {
		return err
	}
	if c.json() {
		out := []map[string]any{}
		for _, room := range rooms {
			out = append(out, map[string]any{"stone": stone.Name, "id": room.ID, "name": room.Name, "avatar": room.Avatar, "access": accessWord(room.Trust), "member": room.In()})
		}
		return c.printJSON(map[string]any{"rooms": out})
	}
	if len(rooms) == 0 {
		c.note("%s", i18n.T("No rooms on the stone %q. Rooms are made in Rune.", stone.Name))
		return nil
	}
	width := 4
	for _, room := range rooms {
		width = max(width, len([]rune(room.Name)))
	}
	for _, room := range rooms {
		access := accessText(room.Trust)
		if !room.In() {
			access = c.style().Muted(access)
		}
		c.say("%s  %s", pad(room.Name, width), access)
	}
	return nil
}

// pad fills a text with spaces to a width, counted in characters.
func pad(text string, width int) string {
	if n := len([]rune(text)); n < width {
		return text + strings.Repeat(" ", width-n)
	}
	return text
}

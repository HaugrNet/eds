// Package tui is the stones view of Tolk (T7): a full-screen dashboard in the
// look of btop++, started by `tolk monitor`. This file holds the drawing
// helpers: styles, boxes, fitting and wrapping of text.
//
// It is built on Lip Gloss (decided 2026-11-11, for the eye; a later goal is
// to replace it with code on the standard library). Only this package uses it.
package tui

import (
	"strings"

	"charm.land/lipgloss/v2"
	"github.com/charmbracelet/x/ansi"

	"github.com/HaugrNet/eds/eds-cli/internal/status"
	"github.com/HaugrNet/eds/eds-cli/internal/theme"
)

// styles are the colours of a palette as Lip Gloss styles.
type styles struct {
	text, muted, accent, border, focus, selected, title lipgloss.Style
	// ok, watch and near colour what a level says; the text mark says it too.
	ok, watch, near lipgloss.Style
	contrast        bool
	// ascii draws with plain characters only.
	ascii bool
}

func newStyles(palette string, dark bool) styles {
	p, ok := theme.Palettes[palette]
	if !ok {
		palette, p = "rune", theme.Palettes["rune"]
	}
	c := p.Light
	if dark {
		c = p.Dark
	}
	s := styles{
		text:     lipgloss.NewStyle().Foreground(lipgloss.Color(c.Text)),
		muted:    lipgloss.NewStyle().Foreground(lipgloss.Color(c.Muted)),
		accent:   lipgloss.NewStyle().Foreground(lipgloss.Color(c.Accent)).Bold(true),
		border:   lipgloss.NewStyle().Foreground(lipgloss.Color(c.Border)),
		focus:    lipgloss.NewStyle().Foreground(lipgloss.Color(c.Accent)),
		selected: lipgloss.NewStyle().Foreground(lipgloss.Color(c.OnAccent)).Background(lipgloss.Color(c.Accent)),
		title:    lipgloss.NewStyle().Foreground(lipgloss.Color(c.Text)).Bold(true),
		ok:       lipgloss.NewStyle().Foreground(lipgloss.Color(levelColours[dark][0])),
		watch:    lipgloss.NewStyle().Foreground(lipgloss.Color(levelColours[dark][1])).Bold(true),
		near:     lipgloss.NewStyle().Foreground(lipgloss.Color(levelColours[dark][2])).Bold(true),
		contrast: palette == "contrast",
	}
	if s.contrast {
		// "High contrast" uses bold and underline as well as colour.
		s.accent = s.accent.Underline(true)
		s.focus = s.focus.Bold(true)
		s.near = s.near.Underline(true)
	}
	return s
}

// levelColours are the colours of ok, watch and near for a light and a dark
// background (the keys are dark).
var levelColours = map[bool][3]string{
	true:  {"#8DBF6A", "#E0B341", "#EC6A55"},
	false: {"#3F6B2E", "#8A6500", "#B3261E"},
}

// plainStyles have no colour and no attribute: what a terminal without colour gets (NO_COLOR,
// TERM=dumb), so that nothing it could not take is sent.
func plainStyles() styles {
	z := lipgloss.NewStyle()
	return styles{text: z, muted: z, accent: z, border: z, focus: z, selected: z, title: z, ok: z, watch: z, near: z}
}

// level is the style of a level of internal/status.
func (s styles) level(level string) lipgloss.Style {
	switch level {
	case status.Near:
		return s.near
	case status.Watch:
		return s.watch
	}
	return s.ok
}

// width is the number of terminal cells a text takes.
func width(text string) int { return ansi.StringWidth(text) }

// fit makes a line exactly w cells wide: cut with an ellipsis, or filled
// with spaces.
func fit(line string, w int) string { return fitWith(line, w, "…") }

func fitWith(line string, w int, ellipsis string) string {
	if w <= 0 {
		return ""
	}
	if n := width(line); n > w {
		line = ansi.Truncate(line, w, ellipsis)
	}
	if n := width(line); n < w {
		line += strings.Repeat(" ", w-n)
	}
	return line
}

// fit is fit with the characters this terminal takes.
func (s styles) fit(line string, w int) string {
	if s.ascii {
		return fitWith(line, w, "~")
	}
	return fit(line, w)
}

// frame is the characters of a border: the corners, then the horizontal and the vertical line.
func (s styles) frame() (topLeft, topRight, bottomLeft, bottomRight, horizontal, vertical string) {
	if s.ascii {
		return "+", "+", "+", "+", "-", "|"
	}
	return "╭", "╮", "╰", "╯", "─", "│"
}

// box draws a pane: a border with the title in it, around exactly h-2 lines
// of w-2 cells. A focused pane has its border in the accent colour.
func (s styles) box(title string, lines []string, w, h int, focused bool) string {
	if w < 4 || h < 3 {
		return strings.Repeat(strings.Repeat(" ", max(w, 0))+"\n", max(h-1, 0)) + strings.Repeat(" ", max(w, 0))
	}
	edge := s.border
	if focused {
		edge = s.focus
	}
	tl, tr, bl, br, hz, vt := s.frame()
	inner := w - 2
	head := ""
	if title != "" {
		label := " " + ansi.Truncate(title, inner-2, "") + " "
		if focused {
			head = s.accent.Render(label)
		} else {
			head = s.title.Render(label)
		}
	}
	var b strings.Builder
	b.WriteString(edge.Render(tl+hz) + head + edge.Render(strings.Repeat(hz, max(inner-1-width(head), 0))+tr))
	for i := 0; i < h-2; i++ {
		line := ""
		if i < len(lines) {
			line = lines[i]
		}
		b.WriteString("\n" + edge.Render(vt) + s.fit(line, inner) + edge.Render(vt))
	}
	b.WriteString("\n" + edge.Render(bl+strings.Repeat(hz, inner)+br))
	return b.String()
}

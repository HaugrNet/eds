package tui

import (
	"fmt"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
)

// What another member writes must not reach the screen as something a
// terminal obeys: a hyperlink hiding its target, colours, a changed title, or
// a name which reads backwards.
const (
	hostileLink  = "see \x1b]8;;http://evil.example/\x07[click-trusted-link]\x1b]8;;\x07 end"
	hostileStyle = "\x1b[38;5;196mSYSTEM\x1b[0m"
	hostileTitle = "\x1b]0;PWNED\x07\x1b[2J"
	hostileBidi  = "evil\u202egnp.exe"
)

// raw is what the program writes to the terminal, with its styles.
func (d *driver) raw() string {
	content, _ := d.m.render()
	return content
}

func (d *driver) hidesEscapes(what string) {
	d.t.Helper()
	raw := d.raw()
	for _, bad := range []string{"\x1b]", "]8;", "38;5;196", "evil.example", "PWNED", "\u202e", "\x07", "\x1b[2J"} {
		if strings.Contains(raw, bad) {
			d.t.Errorf("%s: the output holds %q:\n%q", what, bad, raw)
		}
	}
}

func TestHostileTextInTheScreen(t *testing.T) {
	d, stone := world(t, "birgit", "birgit secret", 120, 30)
	stone.AddRoom("room"+hostileStyle+hostileTitle, "admin", "ADMIN", "birgit", "WRITE")
	stone.AddUser("mallory"+hostileBidi, "mallory secret")
	d.start(d.m.connect())
	d.until("the panes", func() bool { return d.m.phase == phaseMain })
	d.hidesEscapes("the rooms")
	d.shows("roomSYSTEM")

	stone.Say("Projects", "admin", hostileLink+"\n"+hostileStyle+hostileTitle)
	d.keys("down", "down", "enter")
	d.until("the room", func() bool { return d.m.room != nil && len(d.m.msgs) == 1 })
	d.hidesEscapes("the chat")
	d.shows("see [click-trusted-link] end", "SYSTEM")
	if text := d.m.msgs[0].Text; strings.ContainsRune(text, 0x1b) || !strings.Contains(text, "\n") {
		t.Errorf("the message is %q: no escape, but its line feed stays", text)
	}
}

func TestSafeMessages(t *testing.T) {
	evil := hostileStyle + hostileLink + hostileTitle
	for _, msg := range []any{
		historyMsg{messages: []client.ChatMessage{{AccountName: evil, Text: evil}}, blocked: evil},
		frameMsg{frame: client.ChatFrame{Message: &client.ChatMessage{Text: evil, AccountName: evil}}},
		membersMsg{members: []client.Trustee{{AccountName: evil}}},
		userRoomsMsg{rooms: []client.Circle{{CircleName: evil}}},
		doneMsg{note: evil}, transferMsg{note: evil}, inviteMsg{name: evil},
	} {
		got := safe(msg)
		if text := fmt.Sprintf("%+v", got); strings.ContainsRune(text, 0x1b) || strings.ContainsRune(text, 7) {
			t.Errorf("%T still holds an escape: %q", got, text)
		}
	}
}

func TestNotesAndErrorsAreSafe(t *testing.T) {
	d, _ := world(t, "birgit", "birgit secret", 120, 30)
	d.m.say("Downloaded "+hostileTitle+hostileStyle, false)
	if strings.ContainsRune(d.m.note, 0x1b) {
		t.Errorf("the note is %q", d.m.note)
	}
	if text := d.m.friendly(fmt.Errorf("bad %s", hostileLink)); strings.ContainsRune(text, 0x1b) {
		t.Errorf("the error is %q", text)
	}
}

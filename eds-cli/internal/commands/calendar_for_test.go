package commands

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

const onlyAdministrators = "Only administrators of this room make events for others"

// forOf is the X-EDS-FOR line of an event as 'tolk calendar add --output json'
// shows its lines, without the name of the line; empty if the event is for no one.
func forOf(t *testing.T, added map[string]any) string {
	t.Helper()
	event, _ := added["event"].(map[string]any)
	other, _ := event["other"].([]any)
	for _, line := range other {
		if text, _ := line.(string); strings.HasPrefix(text, "X-EDS-FOR:") {
			return strings.ReplaceAll(strings.TrimPrefix(text, "X-EDS-FOR:"), "\\,", ",")
		}
	}
	return ""
}

// idOf is the member ID of an account, as 'tolk user' shows it.
func idOf(t *testing.T, account string) string {
	t.Helper()
	var user map[string]any
	if err := json.Unmarshal([]byte(must(t, "", "user", account, "--output", "json")), &user); err != nil {
		t.Fatal(err)
	}
	id, _ := user["id"].(string)
	if id == "" {
		t.Fatalf("no ID of %s: %v", account, user)
	}
	return id
}

// An event for other people, or for the family, from the command line: --for and
// --family make an activity, which only an administrator of the room makes; with
// neither option the event is about oneself, as before.
func TestCalendarAddForOthersAndTheFamily(t *testing.T) {
	work, _ := world(t)
	must(t, "", "room", "new", "work:Vault", "--chamber", "--features", "calendar")
	must(t, "birgit secret\n", "register", "stone", "birgit", "--url", work.URL(), "--account", "birgit", "--passphrase-stdin")
	must(t, "", "key", "create", "birgit")
	must(t, "", "add", "birgit", "--room", "work:Vault", "--access", "write")
	// An account of the stone which isn't in the room.
	work.AddUser("carl", "carl secret")
	birgit, admin := idOf(t, "birgit"), idOf(t, "admin")
	stored := func(kind string) int { return len(work.Stored("Vault", "calendar", kind)) }
	add := func(stone string, extra ...string) (int, string, map[string]any) {
		args := append([]string{"calendar", "add", "Picnic", "--room", stone + ":Vault", "--start", "2026-12-20 12:00", "--zone", "Europe/Berlin", "--output", "json"}, extra...)
		code, out, errOut := run("", args...)
		if code != exit.OK {
			return code, out + errOut, nil
		}
		return code, errOut, result(t, out)
	}

	// For oneself, as before: an event.
	code, _, mine := add("work")
	if code != exit.OK || forOf(t, mine) != admin || stored("event") != 1 || stored("activity") != 0 {
		t.Fatalf("for oneself: code %d, for %q, %d events, %d activities", code, forOf(t, mine), stored("event"), stored("activity"))
	}
	// For oneself named, it is the same.
	if code, _, named := add("work", "--for", "admin"); code != exit.OK || forOf(t, named) != admin || stored("event") != 2 {
		t.Errorf("for oneself by name: code %d, for %q, %d events", code, forOf(t, named), stored("event"))
	}
	// An administrator makes an activity for a member, however the member is written.
	if code, errOut, other := add("work", "--for", "BIRGIT"); code != exit.OK || forOf(t, other) != birgit || stored("activity") != 1 {
		t.Errorf("for a member: code %d, %s, for %q, %d activities", code, errOut, forOf(t, other), stored("activity"))
	}
	if code, _, both := add("work", "--for", "birgit", "--for", "admin"); code != exit.OK || forOf(t, both) != birgit+","+admin || stored("activity") != 2 {
		t.Errorf("for two members: code %d, for %q, %d activities", code, forOf(t, both), stored("activity"))
	}
	// For the family, nobody in particular: an activity with no For.
	if code, _, family := add("work", "--family"); code != exit.OK || forOf(t, family) != "" || stored("activity") != 3 {
		t.Errorf("for the family: code %d, for %q, %d activities", code, forOf(t, family), stored("activity"))
	}
	// Everyone sees them.
	if out := must(t, "", "calendar", "--room", "birgit:Vault", "--from", "2026-12-20", "--to", "2026-12-20"); strings.Count(out, "Picnic") != 5 {
		t.Errorf("birgit sees:\n%s", out)
	}

	// A member who may write is refused, with the stone's words, and nothing is stored.
	for _, extra := range [][]string{{"--for", "admin"}, {"--for", "admin", "--for", "birgit"}, {"--family"}} {
		if code, errOut, _ := add("birgit", extra...); code == exit.OK || !strings.Contains(errOut, onlyAdministrators) {
			t.Errorf("birgit made an activity with %v: code %d, %s", extra, code, errOut)
		}
	}
	if stored("activity") != 3 {
		t.Errorf("an activity of a member was stored: %d", stored("activity"))
	}
	// And for herself, an event.
	if code, _, own := add("birgit", "--for", "birgit"); code != exit.OK || forOf(t, own) != birgit || stored("event") != 3 {
		t.Errorf("birgit for herself: code %d, for %q, %d events", code, forOf(t, own), stored("event"))
	}

	// A name nobody has, and an account which isn't in the room, are said plainly.
	if code, errOut, _ := add("work", "--for", "nobody-here"); code == exit.OK || !strings.Contains(errOut, "No user named") {
		t.Errorf("an unknown name: code %d, %s", code, errOut)
	}
	if code, errOut, _ := add("work", "--for", "carl"); code == exit.OK || !strings.Contains(errOut, "is not a member of the room") {
		t.Errorf("a user who isn't in the room: code %d, %s", code, errOut)
	}
	if code, errOut, _ := add("work", "--for", "birgit", "--family"); code == exit.OK || !strings.Contains(errOut, "not both") {
		t.Errorf("--for with --family: code %d, %s", code, errOut)
	}
	if code, _, errOut := run("", "calendar", "change", "x", "--room", "work:Vault", "--family"); code == exit.OK || !strings.Contains(errOut, "belong to") {
		t.Errorf("--family with change: code %d, %s", code, errOut)
	}
	if stored("activity") != 3 || stored("event") != 3 {
		t.Errorf("after the refusals: %d activities, %d events", stored("activity"), stored("event"))
	}
}

// The events of an .ics file which name no one are for the person who brings them,
// or, with --for or --family, for those; an event which names someone keeps them.
func TestCalendarImportForOthersAndTheFamily(t *testing.T) {
	work, _ := world(t)
	must(t, "birgit secret\n", "register", "stone", "birgit", "--url", work.URL(), "--account", "birgit", "--passphrase-stdin")
	must(t, "", "key", "create", "birgit")
	file := filepath.Join(t.TempDir(), "plain.ics")
	ics := "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:one@other\r\nDTSTART;VALUE=DATE:20261220\r\nDTEND;VALUE=DATE:20261221\r\nSUMMARY:Picnic\r\nEND:VEVENT\r\nBEGIN:VEVENT\r\nUID:two@other\r\nDTSTART;VALUE=DATE:20261221\r\nDTEND;VALUE=DATE:20261222\r\nSUMMARY:Walk\r\nX-EDS-FOR:somebody-else\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
	if err := os.WriteFile(file, []byte(ics), 0o600); err != nil {
		t.Fatal(err)
	}
	room := func(name string) {
		must(t, "", "room", "new", "work:"+name, "--chamber", "--features", "calendar")
		must(t, "", "add", "birgit", "--room", "work:"+name, "--access", "write")
	}
	counts := func(name string) (events, activities int) {
		return len(work.Stored(name, "calendar", "event")), len(work.Stored(name, "calendar", "activity"))
	}

	// For the family: the event without a For is an activity for nobody; the other keeps its own.
	room("Family")
	must(t, "", "calendar", "import", file, "--room", "work:Family", "--family")
	if events, activities := counts("Family"); events != 0 || activities != 2 {
		t.Errorf("for the family: %d events, %d activities", events, activities)
	}
	// A member is refused, with the stone's words.
	if code, _, errOut := run("", "calendar", "import", file, "--room", "birgit:Family", "--for", "admin"); code == exit.OK || !strings.Contains(errOut, onlyAdministrators) {
		t.Errorf("birgit imported for admin: code %d, %s", code, errOut)
	}
	// With no option: for the person who brings them, an event; the other is an activity.
	room("Plain")
	must(t, "", "calendar", "import", file, "--room", "work:Plain")
	if events, activities := counts("Plain"); events != 1 || activities != 1 {
		t.Errorf("without options: %d events, %d activities", events, activities)
	}
	// For a member.
	room("Member")
	must(t, "", "calendar", "import", file, "--room", "work:Member", "--for", "birgit")
	if events, activities := counts("Member"); events != 0 || activities != 2 {
		t.Errorf("for a member: %d events, %d activities", events, activities)
	}
	// An unknown name stops before anything is stored.
	room("Unknown")
	if code, _, errOut := run("", "calendar", "import", file, "--room", "work:Unknown", "--for", "nobody-here"); code == exit.OK || !strings.Contains(errOut, "No user named") {
		t.Errorf("an unknown name: code %d, %s", code, errOut)
	}
	if events, activities := counts("Unknown"); events+activities != 0 {
		t.Errorf("something was stored for an unknown name: %d events, %d activities", events, activities)
	}
}

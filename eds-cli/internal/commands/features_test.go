package commands

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/e2e"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n/rune"
)

// result decodes the result of a command for one room.
func result(t *testing.T, out string) map[string]any {
	t.Helper()
	list := results(t, out)
	if len(list) != 1 || !list[0].OK {
		t.Fatalf("the result: %s", out)
	}
	value, _ := list[0].Result.(map[string]any)
	return value
}

// The features of a stone and of a room, with Rune's words.
func TestFeaturesOfStoneAndRoom(t *testing.T) {
	work, _ := world(t)
	out := must(t, "", "stone", "features")
	for _, word := range []string{"Chat", "Calendar", "Plans", "Location", "offered, version 1"} {
		if !strings.Contains(out, word) {
			t.Errorf("the features of the stone lack %q:\n%s", word, out)
		}
	}
	must(t, "", "stone", "features", "withdraw", "location")
	if out := must(t, "", "stone", "features"); !strings.Contains(out, "not offered") {
		t.Errorf("after withdrawing: %s", out)
	}
	// A feature the stone doesn't offer is offered by its Stone Administrator
	// when it is first switched on.
	must(t, "", "features", "on", "location", "--room", "work:Projects")
	if out := must(t, "", "features", "--room", "work:Projects"); !strings.Contains(out, "Location") || !strings.Contains(out, "Chat") {
		t.Errorf("the features of the room: %s", out)
	}
	must(t, "", "features", "readonly", "chat", "--room", "work:Projects")
	if code, _, errOut := run("hello\n", "chat", "--plain", "--room", "work:Projects"); code == exit.OK || !strings.Contains(errOut, "closed") {
		t.Errorf("a closed chat: code %d, %s", code, errOut)
	}
	must(t, "", "features", "on", "chat", "--room", "work:Projects")
	must(t, "", "chat", "--plain", "--room", "work:Projects", "-m", "kept?")
	must(t, "", "features", "remove", "chat", "--room", "work:Projects", "--yes")
	if len(work.Messages("Projects")) != 0 {
		t.Error("removing a feature kept its entries")
	}
	if code, _, _ := run("", "features", "on", "nothing", "--room", "work:Projects"); code == exit.OK {
		t.Error("a feature nobody knows was switched on")
	}
	// Who isn't the Stone Administrator can't offer, and is told who can.
	must(t, "birgit secret\n", "register", "stone", "birgit", "--url", work.URL(), "--account", "birgit", "--passphrase-stdin")
	if code, _, _ := run("", "stone", "features", "offer", "chat", "--stone", "birgit"); code == exit.OK {
		t.Error("someone else offered a feature")
	}
}

// The calendar, the plans and the location from the command line, by two
// people in a chamber: what Rune shows in its panes.
func TestFeaturesInAChamber(t *testing.T) {
	work, _ := world(t)
	dir := t.TempDir()
	must(t, "", "room", "new", "work:Vault", "--chamber", "--features", "chat,calendar,plans,location")
	must(t, "birgit secret\n", "register", "stone", "birgit", "--url", work.URL(), "--account", "birgit", "--passphrase-stdin")
	must(t, "", "key", "create", "birgit")
	must(t, "", "add", "birgit", "--room", "work:Vault", "--access", "write")

	// The calendar: an event, a repeating one, seen by the other.
	added := result(t, must(t, "", "calendar", "add", "Dinner", "--room", "work:Vault", "--start", "2026-12-04 19:00", "--end", "2026-12-04 21:00", "--place", "Hearth", "--zone", "Europe/Berlin", "--output", "json"))
	dinner, _ := added["id"].(string)
	must(t, "", "calendar", "add", "Choir", "--room", "birgit:Vault", "--start", "2026-11-02 18:00", "--repeat", "weekly", "--zone", "Europe/Berlin")
	listed := result(t, must(t, "", "calendar", "--room", "birgit:Vault", "--from", "2026-12-01", "--to", "2026-12-07", "--output", "json"))
	var seen []string
	for _, e := range listed["events"].([]any) {
		event := e.(map[string]any)
		seen = append(seen, event["title"].(string)+" "+event["start"].(string))
	}
	if strings.Join(seen, "; ") != "Dinner 2026-12-04T18:00:00Z; Choir 2026-12-07T17:00:00Z" {
		t.Errorf("birgit sees %v", seen)
	}
	for _, stored := range work.Stored("Vault", "calendar", "event") {
		if !e2e.IsProtected(stored) {
			t.Errorf("the stone can read an event: %q", stored)
		}
	}
	// birgit may write but did not make the dinner, so she can't move it (an
	// event is changed by its author and the administrators); admin moves it,
	// and in birgit's list it is on the next day.
	if code, _, errOut := run("", "calendar", "change", dinner, "--room", "birgit:Vault", "--start", "2026-12-05 19:00"); code == exit.OK || !strings.Contains(errOut, "Only the author of an event and the administrators") {
		t.Errorf("birgit changed an event of admin: code %d, %s", code, errOut)
	}
	must(t, "", "calendar", "change", dinner, "--room", "work:Vault", "--start", "2026-12-05 19:00")
	if out := must(t, "", "calendar", "--room", "birgit:Vault", "--from", "2026-12-05", "--to", "2026-12-05"); !strings.Contains(out, "Dinner") || !strings.Contains(out, "Hearth") {
		t.Errorf("after the change: %s", out)
	}
	// Out as .ics and in again: nothing doubles.
	file := filepath.Join(dir, "vault.ics")
	must(t, "", "calendar", "export", "--room", "work:Vault", "-o", file)
	if ics, _ := os.ReadFile(file); !strings.Contains(string(ics), "SUMMARY:Dinner") || !strings.Contains(string(ics), "RRULE:FREQ=WEEKLY") {
		t.Errorf("the .ics: %s", ics)
	}
	must(t, "", "calendar", "import", file, "--room", "work:Vault")
	if again := result(t, must(t, "", "entry", "list", "calendar", "--room", "work:Vault", "--output", "json")); len(again["entries"].([]any)) != 2 {
		t.Errorf("after bringing the same events in: %v", again)
	}
	must(t, "", "calendar", "remove", dinner, "--room", "work:Vault")

	// A plan: costs shared by three, a correction, payments, a confirmation.
	plan := result(t, must(t, "", "plan", "new", "Weekend", "--room", "work:Vault", "--from", "2026-12-04", "--to", "2026-12-06", "--people", "admin,birgit,Dana", "--output", "json"))
	planID, _ := plan["id"].(string)
	must(t, "", "plan", "item", "Weekend", "Book the cabin", "--room", "work:Vault", "--who", "birgit")
	cabin := result(t, must(t, "", "plan", "expense", "Weekend", "90", "Cabin", "--room", "birgit:Vault", "--output", "json"))
	must(t, "", "plan", "expense", "Weekend", "30.00", "Food", "--room", "work:Vault", "--split", "admin,birgit")
	dues := func(stone string) string {
		shown := result(t, must(t, "", "plan", "show", planID, "--room", stone+":Vault", "--output", "json"))
		var list []string
		for _, due := range shown["settle"].(map[string]any)["EUR"].([]any) {
			d := due.(map[string]any)
			list = append(list, d["from"].(string)+" pays "+d["to"].(string)+" "+d["amount"].(string))
		}
		return strings.Join(list, "; ")
	}
	if got := dues("work"); got != "Dana (guest) pays birgit 30.00; admin pays birgit 15.00" {
		t.Errorf("who owes whom: %s", got)
	}
	if dues("birgit") != dues("work") {
		t.Error("the two work out different things")
	}
	if code, _, _ := run("", "plan", "correct", "Weekend", cabin["id"].(string), "--amount", "1", "--room", "work:Vault"); code == exit.OK {
		t.Error("an expense was corrected by someone else")
	}
	// A correction which Rune would show as damaged is refused: shared by nobody, a share above the greatest.
	for _, split := range []string{",", "birgit:2000000"} {
		if code, _, errOut := run("", "plan", "correct", "Weekend", cabin["id"].(string), "--split", split, "--room", "birgit:Vault"); code != exit.Usage || !strings.Contains(errOut, "hare") {
			t.Errorf("tolk plan correct --split %s: code %d, %s", split, code, errOut)
		}
	}
	must(t, "", "plan", "correct", "Weekend", cabin["id"].(string), "--amount", "120", "--room", "birgit:Vault")
	if got := dues("work"); got != "Dana (guest) pays birgit 40.00; admin pays birgit 25.00" {
		t.Errorf("after the correction: %s", got)
	}
	paid := result(t, must(t, "", "plan", "pay", "Weekend", "25", "birgit", "--room", "work:Vault", "--output", "json"))
	must(t, "", "plan", "pay", "Weekend", "40", "birgit", "--paid-by", "Dana", "--room", "birgit:Vault")
	must(t, "", "plan", "confirm", "Weekend", paid["id"].(string), "--room", "birgit:Vault")
	shown := must(t, "", "plan", "show", "Weekend", "--room", "work:Vault")
	for _, word := range []string{"Book the cabin", "Cabin", "settled, nobody owes anything", "admin paid birgit", "confirmed", "Dana (guest) paid birgit"} {
		if !strings.Contains(shown, word) {
			t.Errorf("the plan lacks %q:\n%s", word, shown)
		}
	}
	must(t, "", "plan", "close", "Weekend", "--room", "work:Vault")
	if code, _, _ := run("", "plan", "item", "Weekend", "too late", "--room", "birgit:Vault"); code == exit.OK {
		t.Error("something was added to a closed plan")
	}
	for _, stored := range work.Stored("Vault", "plans", "expense") {
		if !e2e.IsProtected(stored) {
			t.Errorf("the stone can read an expense: %q", stored)
		}
	}

	// Where people are: reported by one, shown to the other; one position
	// per member is kept.
	must(t, "", "location", "report", "52.52", "13.405", "--room", "birgit:Vault", "--accuracy", "12")
	must(t, "", "location", "report", "53.5511", "9.9937", "--room", "birgit:Vault", "--track", "--note", "at the harbour")
	must(t, "", "location", "report", "52.52", "13.405", "--room", "work:Vault")
	where := result(t, must(t, "", "location", "--room", "work:Vault", "--output", "json"))
	persons := where["people"].([]any)
	if len(persons) != 2 {
		t.Fatalf("who was seen: %v", where)
	}
	for _, p := range persons {
		person := p.(map[string]any)
		if person["name"] == "birgit" {
			position := person["position"].(map[string]any)
			if position["lat"] != 53.5511 || person["geo"] != "geo:53.5511,9.9937" || person["distance"].(float64) < 250000 || len(person["track"].([]any)) != 1 {
				t.Errorf("birgit is seen as %v", person)
			}
		}
	}
	if out := must(t, "", "location", "--room", "work:Vault"); !strings.Contains(out, "km from you") || !strings.Contains(out, "at the harbour") {
		t.Errorf("as a person reads it: %s", out)
	}
	must(t, "", "location", "report", "1", "2", "--room", "birgit:Vault", "--passing")
	must(t, "", "location", "remove", "--room", "birgit:Vault")
	if left := result(t, must(t, "", "location", "--room", "work:Vault", "--output", "json")); len(left["people"].([]any)) != 1 {
		t.Errorf("after birgit removed hers: %v", left)
	}
	if code, _, _ := run("", "location", "report", "95", "0", "--room", "work:Vault"); code != exit.Usage {
		t.Error("a place which isn't one was reported")
	}

	// The general command, for a feature Tolk needn't know: the content is
	// JSON as its people read it, and encrypted on the stone.
	entry := result(t, must(t, "", "entry", "add", "plans", "plan", "--room", "work:Vault", "--content", `{"v":1,"title":"By a script","currency":"EUR","people":[]}`, "--output", "json"))
	if content, _ := json.Marshal(entry["content"]); !strings.Contains(string(content), "By a script") {
		t.Errorf("the entry: %v", entry)
	}
	list := result(t, must(t, "", "entry", "list", "plans", "--kind", "plan", "--room", "birgit:Vault", "--output", "json"))
	if len(list["entries"].([]any)) != 2 {
		t.Errorf("the plans as entries: %v", list)
	}
	must(t, `{"v":1,"title":"Changed by a script","currency":"EUR","people":[]}`, "entry", "change", "plans", entry["id"].(string), "--room", "work:Vault")
	if out := must(t, "", "plan", "--room", "birgit:Vault"); !strings.Contains(out, "Changed by a script") || !strings.Contains(out, "Closed") {
		t.Errorf("the plans: %s", out)
	}
	must(t, "", "entry", "remove", "plans", entry["id"].(string), "--room", "work:Vault")
}

// A stone which names another room for an entry gets no reading of it: plans,
// the calendar and 'tolk entry' open an entry in the room asked for, and refuse
// one which names another.
func TestAnEntryOfAnotherRoomIsNotRead(t *testing.T) {
	work, _ := world(t)
	must(t, "", "room", "new", "work:Vault", "--chamber", "--features", "chat,calendar,plans")
	must(t, "", "plan", "new", "Weekend", "--room", "work:Vault", "--from", "2026-12-04", "--to", "2026-12-06", "--people", "admin")
	must(t, "", "plan", "item", "Weekend", "Book the cabin", "--room", "work:Vault")
	must(t, "", "calendar", "add", "Dinner", "--room", "work:Vault", "--start", "2026-12-04 19:00", "--zone", "Europe/Berlin")
	plans := func() []any {
		return result(t, must(t, "", "plan", "list", "--room", "work:Vault", "--output", "json"))["plans"].([]any)
	}
	events := func() []any {
		return result(t, must(t, "", "calendar", "--room", "work:Vault", "--from", "2026-12-01", "--to", "2026-12-07", "--output", "json"))["events"].([]any)
	}
	if len(plans()) != 1 || len(events()) != 1 {
		t.Fatalf("before the stone lies: %d plans, %d events", len(plans()), len(events()))
	}

	if work.NameAnotherRoom("Vault", "plans", "plan", "another-room") != 1 || work.NameAnotherRoom("Vault", "calendar", "event", "another-room") != 1 {
		t.Fatal("no entry was changed")
	}
	if got := len(plans()); got != 0 {
		t.Errorf("a plan which names another room was read: %d plans", got)
	}
	if got := len(events()); got != 0 {
		t.Errorf("an event which names another room was read: %d events", got)
	}
	listed := result(t, must(t, "", "entry", "list", "plans", "--kind", "plan", "--room", "work:Vault", "--output", "json"))["entries"].([]any)
	if len(listed) != 1 {
		t.Fatalf("the entries: %v", listed)
	}
	entry := listed[0].(map[string]any)
	if _, read := entry["content"]; read || entry["unreadable"] == nil {
		t.Errorf("an entry which names another room was shown: %v", entry)
	}
}

// The two kinds of the calendar: what Tolk adds is an event about oneself; an
// event for others is an activity, which only an administrator adds, and which
// only administrators change and remove. Both kinds are read.
func TestCalendarKinds(t *testing.T) {
	work, _ := world(t)
	dir := t.TempDir()
	must(t, "", "room", "new", "work:Vault", "--chamber", "--features", "calendar")
	must(t, "birgit secret\n", "register", "stone", "birgit", "--url", work.URL(), "--account", "birgit", "--passphrase-stdin")
	must(t, "", "key", "create", "birgit")
	must(t, "", "add", "birgit", "--room", "work:Vault", "--access", "write")

	// An event for someone else, in an .ics file as Rune writes it.
	other := filepath.Join(dir, "for-others.ics")
	ics := "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:outing@rune\r\nDTSTART;VALUE=DATE:20261212\r\nDTEND;VALUE=DATE:20261213\r\nSUMMARY:Outing\r\nX-EDS-FOR:somebody-else\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
	if err := os.WriteFile(other, []byte(ics), 0o600); err != nil {
		t.Fatal(err)
	}
	// birgit may write, but not make events for others: the stone says so, and Tolk says it plainly.
	if code, _, errOut := run("", "calendar", "import", other, "--room", "birgit:Vault"); code == exit.OK || !strings.Contains(errOut, "Only administrators of this room make events for others") {
		t.Errorf("birgit made an event for others: code %d, %s", code, errOut)
	}
	// admin makes it: an activity; and the events Tolk adds for oneself are events.
	must(t, "", "calendar", "import", other, "--room", "work:Vault")
	must(t, "", "calendar", "add", "Dinner", "--room", "birgit:Vault", "--start", "2026-12-12 19:00", "--zone", "Europe/Berlin")
	if len(work.Stored("Vault", "calendar", "activity")) != 1 || len(work.Stored("Vault", "calendar", "event")) != 1 {
		t.Errorf("stored: %d activities, %d events", len(work.Stored("Vault", "calendar", "activity")), len(work.Stored("Vault", "calendar", "event")))
	}
	// Both kinds are listed, for admin and for birgit.
	for _, stone := range []string{"work", "birgit"} {
		out := must(t, "", "calendar", "--room", stone+":Vault", "--from", "2026-12-12", "--to", "2026-12-12")
		if !strings.Contains(out, "Outing") || !strings.Contains(out, "Dinner") {
			t.Errorf("%s sees: %s", stone, out)
		}
	}
	// birgit can neither change nor remove the activity; admin changes it and the event of birgit.
	if code, _, errOut := run("", "calendar", "change", "outing@rune", "--room", "birgit:Vault", "--title", "Mine now"); code == exit.OK || !strings.Contains(errOut, "Only the author of an event and the administrators") {
		t.Errorf("birgit changed an activity: code %d, %s", code, errOut)
	}
	if code, _, _ := run("", "calendar", "remove", "outing@rune", "--room", "birgit:Vault"); code == exit.OK {
		t.Error("birgit removed an activity")
	}
	must(t, "", "calendar", "change", "outing@rune", "--room", "work:Vault", "--title", "Family outing")
	if out := must(t, "", "calendar", "--room", "birgit:Vault", "--from", "2026-12-12", "--to", "2026-12-12"); !strings.Contains(out, "Family outing") {
		t.Errorf("after admin changed the activity: %s", out)
	}
	must(t, "", "calendar", "remove", "outing@rune", "--room", "work:Vault")
}

// One share of an expense Tolk writes is a whole number from 1 to 1,000,000, within what Rune's form check takes
// (the shared examples), and an expense is shared by somebody.
func TestSplitShares(t *testing.T) {
	var doc struct {
		Shares []struct {
			Share int  `json:"share"`
			OK    bool `json:"ok"`
		} `json:"shares"`
	}
	if err := json.Unmarshal(rune.ShareExamples, &doc); err != nil {
		t.Fatal(err)
	}
	if len(doc.Shares) < 5 {
		t.Fatalf("only %d examples", len(doc.Shares))
	}
	nobody := &people{byName: map[string]string{}, names: map[string]string{}}
	for _, example := range doc.Shares {
		shares, err := split(fmt.Sprintf("bo:%d", example.Share), nobody)
		if (err == nil) != example.OK {
			t.Errorf("a share of %d: refused is %v, want %v", example.Share, err != nil, !example.OK)
		} else if err == nil && (len(shares) != 1 || shares[0].Share != example.Share) {
			t.Errorf("a share of %d is read as %v", example.Share, shares)
		}
	}
	for _, text := range []string{"", ",", " , ,"} {
		if _, err := split(text, nobody); err == nil {
			t.Errorf("%q shares an expense by nobody and was taken", text)
		}
	}
}

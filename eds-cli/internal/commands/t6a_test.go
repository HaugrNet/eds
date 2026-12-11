package commands

import (
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
)

// T6a: a file is named by the room it lies in, as a read-only prefix. A name and an ID which name
// two different objects are refused with exit 2 (R9-TOLK-1), and no verb makes a room.

// writesOf returns the requests which change something: on the data or the rooms of the stone.
func writesOf(log []string) []string {
	var out []string
	for _, request := range log {
		if strings.HasPrefix(request, "GET ") {
			continue
		}
		if strings.Contains(request, "/api/v1/data") || strings.Contains(request, "/api/v1/circles") {
			out = append(out, request)
		}
	}
	return out
}

// decoyWorld is the world with a second room named like the ID of Archive: the name "<id>" is the
// decoy's, the ID "<id>" is Archive's.
func decoyWorld(t *testing.T) (work *fakestone.Stone, archiveID, decoyID string) {
	t.Helper()
	work, _ = world(t)
	archiveID = work.RoomID("Archive")
	decoyID = work.AddRoom(archiveID, "admin", "ADMIN")
	return work, archiveID, decoyID
}

// refusedAsAmbiguous checks the answer of a command: exit 2, the text names the name, both IDs and
// says ID; nothing was written.
func refusedAsAmbiguous(t *testing.T, what string, code int, errOut string, work *fakestone.Stone, before int, parts ...string) {
	t.Helper()
	if code != exit.Usage {
		t.Errorf("%s: exit code %d, want %d (%s)", what, code, exit.Usage, errOut)
	}
	for _, part := range append(parts, "ID") {
		if !strings.Contains(errOut, part) {
			t.Errorf("%s: the text lacks %q: %s", what, part, errOut)
		}
	}
	if w := writesOf(work.Requests()[before:]); len(w) > 0 {
		t.Errorf("%s: the stone was written to: %v", what, w)
	}
}

// a1: through every verb, a room named like another room's ID is refused.
func TestARoomNamedLikeAnotherRoomsIDIsRefusedByTheVerbs(t *testing.T) {
	work, archiveID, decoyID := decoyWorld(t)
	src := localFile(t, "f.txt", "content")
	work.PutFile("Archive", "old.txt", []byte("old"))
	work.PutFile("Projects", "p.txt", []byte("p"))
	verbs := map[string][]string{
		"ls":    {"ls", archiveID},
		"send":  {"send", src, archiveID},
		"get":   {"get", archiveID + "/old.txt", "-o", "-"},
		"rm":    {"rm", archiveID + "/old.txt"},
		"mkdir": {"mkdir", archiveID + "/new"},
		"cp":    {"cp", "Projects/p.txt", archiveID + "/"},
		"mv":    {"mv", archiveID + "/old.txt", "Projects/"},
	}
	for name, args := range verbs {
		before := len(work.Requests())
		code, _, errOut := run("", args...)
		refusedAsAmbiguous(t, name, code, errOut, work, before, archiveID, decoyID)
	}
	if _, ok := work.File("Archive", "old.txt"); !ok {
		t.Error("the file of Archive is gone")
	}
	if _, ok := work.File(archiveID, "f.txt"); ok {
		t.Error("the file landed in the room named like the ID")
	}
	// In JSON the error code is 2 as well, and the others of the command still run.
	code, out, _ := run("", "ls", archiveID, "Projects", "--output", "json")
	got := results(t, out)
	if code != exit.Usage || len(got) != 2 || got[0].Error == nil || got[0].Error.Code != exit.Usage || !got[1].OK {
		t.Errorf("json: exit code %d, %+v", code, got)
	}
}

// a2, a2b: an entry named like another entry's ID is refused, also as the destination of a send,
// with --replace, and of cp and mv; nothing is written. Where only the name matches, --replace works.
func TestAnEntryNamedLikeAnotherEntrysIDIsRefusedByTheVerbs(t *testing.T) {
	work, _ := world(t)
	src := localFile(t, "f.txt", "content")
	firstID := work.PutFile("Projects", "first.txt", []byte("first"))
	work.PutFile("Projects", firstID, []byte("decoy"))
	work.PutFile("Archive", "keep.txt", []byte("keep"))
	// The name is the decoy's and the ID is first.txt's.
	verbs := map[string][]string{
		"get":               {"get", "Projects/" + firstID, "-o", "-"},
		"rm":                {"rm", "Projects/" + firstID},
		"rename":            {"rename", "Projects/" + firstID, "other.txt"},
		"mv source":         {"mv", "Projects/" + firstID, "Archive/"},
		"cp source":         {"cp", "Projects/" + firstID, "Archive/"},
		"send":              {"send", src, "Projects/" + firstID},
		"send --replace":    {"send", src, "Projects/" + firstID, "--replace"},
		"send -p":           {"send", src, "Projects/" + firstID, "--replace", "-p"},
		"cp target":         {"cp", "Archive/keep.txt", "Projects/" + firstID},
		"cp target replace": {"cp", "Archive/keep.txt", "Projects/" + firstID, "--replace"},
		"mv target":         {"mv", "Archive/keep.txt", "Projects/" + firstID},
	}
	for name, args := range verbs {
		before := len(work.Requests())
		code, _, errOut := run("", args...)
		refusedAsAmbiguous(t, name, code, errOut, work, before, firstID)
	}
	if got, ok := work.File("Projects", "first.txt"); !ok || string(got) != "first" {
		t.Error("the first file was changed")
	}
	if got, ok := work.File("Projects", firstID); !ok || string(got) != "decoy" {
		t.Error("the decoy was changed")
	}

	// Only the name matches: --replace replaces, as before.
	work.PutFile("Projects", "solo.txt", []byte("solo"))
	must(t, "", "send", src, "Projects/solo.txt", "--replace")
	if got, _ := work.File("Projects", "solo.txt"); string(got) != "content" {
		t.Errorf("solo.txt: %q", got)
	}
}

// a3: no verb makes a room for an address which names none.
func TestNoVerbMakesARoom(t *testing.T) {
	work, _ := world(t)
	src := localFile(t, "f.txt", "content")
	work.PutFile("Projects", "f.txt", []byte("f"))
	before := len(work.Requests())
	for name, args := range map[string][]string{
		"send":      {"send", src, "Nowhere/x.txt"},
		"send -p":   {"send", src, "Nowhere/a/b.txt", "-p"},
		"mkdir -p":  {"mkdir", "-p", "Nowhere/a/b"},
		"mkdir":     {"mkdir", "Nowhere/a"},
		"cp -p":     {"cp", "-p", "Projects/f.txt", "Nowhere/a/"},
		"send star": {"send", src, "work:Nowhere"},
	} {
		code, _, errOut := run("", args...)
		if code != exit.NotFound || !strings.Contains(errOut, "No room named") {
			t.Errorf("%s: exit code %d, %s", name, code, errOut)
		}
	}
	if w := writesOf(work.Requests()[before:]); len(w) > 0 {
		t.Errorf("writes: %v", w)
	}
	if id := work.RoomID("Nowhere"); id != "" {
		t.Errorf("a room was made: %s", id)
	}
}

// a7: an unknown room is exit 4 for each verb; an unknown stone too; a Windows path is exit 2.
func TestUnknownRoomIsExit4ForEveryVerb(t *testing.T) {
	work, _ := world(t)
	work.PutFile("Projects", "f.txt", []byte("f"))
	src := localFile(t, "f.txt", "content")
	verbs := map[string][]string{
		"ls":        {"ls", "Nowhere"},
		"send":      {"send", src, "Nowhere"},
		"get":       {"get", "Nowhere/f.txt", "-o", "-"},
		"cp source": {"cp", "Nowhere/f.txt", "Projects/"},
		"cp target": {"cp", "Projects/f.txt", "Nowhere/"},
		"mv source": {"mv", "Nowhere/f.txt", "Projects/"},
		"mv target": {"mv", "Projects/f.txt", "Nowhere/"},
		"mkdir":     {"mkdir", "Nowhere/d"},
		"rm":        {"rm", "Nowhere/f.txt"},
		"rename":    {"rename", "Nowhere/f.txt", "g.txt"},
	}
	for name, args := range verbs {
		code, _, errOut := run("", args...)
		if code != exit.NotFound || !strings.Contains(errOut, "No room named") {
			t.Errorf("%s: exit code %d, %s", name, code, errOut)
		}
	}
	_, out, _ := run("", "ls", "Nowhere", "--output", "json")
	if got := results(t, out); len(got) != 1 || got[0].Error == nil || got[0].Error.Code != exit.NotFound {
		t.Errorf("json: %s", out)
	}
	if code, _, errOut := run("", "ls", "nosuch:Projects"); code != exit.NotFound || !strings.Contains(errOut, "No stone named") {
		t.Errorf("unknown stone: exit code %d, %s", code, errOut)
	}
	for _, in := range []string{`C:\dir`, `work\dir`} {
		code, _, errOut := run("", "ls", in)
		if code != exit.Usage || !strings.Contains(errOut, `\\`) {
			t.Errorf("%s: exit code %d, %s", in, code, errOut)
		}
	}
}

// a4: every form of an address reaches the same lookup and the same room.
func TestEveryAddressFormReachesTheSameRoom(t *testing.T) {
	work, _ := world(t)
	projectsID := work.RoomID("Projects")
	folderID := work.PutFolder("Projects", "docs")
	work.PutFile("Projects", "top.txt", []byte("top"))
	must(t, "x", "send", "-", "Projects/docs/in.txt")
	must(t, "", "group", "set", "pair", "Projects", "work:Projects/")

	labels := func(args ...string) []string {
		out := must(t, "", append(args, "--output", "json")...)
		var l []string
		for _, r := range results(t, out) {
			if !r.OK {
				t.Errorf("%v: %+v", args, r)
			}
			l = append(l, r.Target)
		}
		return l
	}
	same := func(got []string, want ...string) {
		t.Helper()
		if strings.Join(got, "|") != strings.Join(want, "|") {
			t.Errorf("targets %v, want %v", got, want)
		}
	}
	same(labels("ls", "Projects"), "work:Projects")
	same(labels("ls", "work:Projects"), "work:Projects")
	same(labels("ls", "work:Projects/"), "work:Projects")
	same(labels("ls", "work:Projects/docs/in.txt"), "work:Projects/docs/in.txt")
	same(labels("ls", "work:Projects/docs/"), "work:Projects/docs/")
	same(labels("ls", "@pair"), "work:Projects", "work:Projects")
	same(labels("ls", projectsID), "work:"+projectsID)
	same(labels("ls", "work:"+projectsID+"/"+folderID+"/"), "work:"+projectsID+"/"+folderID+"/")
	same(labels("ls", "work:*"), "work:Archive", "work:Projects")
	// The same listing for the name and the ID of the room, and of the folder.
	byName := must(t, "", "ls", "Projects/docs/")
	if byID := must(t, "", "ls", projectsID+"/"+folderID+"/"); byID != byName {
		t.Errorf("by ID:\n%s\nby name:\n%s", byID, byName)
	}
}

// a5: names with special characters are found, written with the escapes.
func TestSpecialRoomNamesAreFound(t *testing.T) {
	work, _ := world(t)
	names := []string{"a:b", "x/y", `back\slash`, "Ärger Straße", "日本語", "with space", "100%"}
	for _, name := range names {
		work.AddRoom(name, "admin", "ADMIN")
		work.PutFile(name, "f.txt", []byte("in "+name))
	}
	escape := strings.NewReplacer(`\`, `\\`, `:`, `\:`, `/`, `\/`)
	for _, name := range names {
		out := must(t, "", "ls", escape.Replace(name)+"/f.txt")
		if !strings.Contains(out, "f.txt") {
			t.Errorf("ls %q:\n%s", name, out)
		}
		must(t, "more", "send", "-", "work:"+escape.Replace(name)+"/g.txt")
		if got, ok := work.File(name, "g.txt"); !ok || string(got) != "more" {
			t.Errorf("send to %q: %q, %v", name, got, ok)
		}
	}
	// A room named "*" is reached by its ID only.
	starID := work.AddRoom("*", "admin", "ADMIN")
	out := must(t, "", "ls", starID, "--output", "json")
	if got := results(t, out); len(got) != 1 || got[0].Target != "work:"+starID {
		t.Errorf("the room * by its ID: %s", out)
	}
	if code, _, _ := run("", "ls", `\*`); code != exit.Usage {
		t.Errorf(`\*: exit code %d, want 2`, code)
	}
	// An exact comparison: the same name in another normal form is no room.
	work.AddRoom("\u00e9cole", "admin", "ADMIN")
	if code, _, _ := run("", "ls", "\u00e9cole"); code != exit.OK {
		t.Errorf("the room as stored: exit code %d", code)
	}
	if code, _, _ := run("", "ls", "e\u0301cole"); code != exit.NotFound {
		t.Errorf("the NFD form: exit code %d, want 4", code)
	}
	// An entry name keeps the spaces the listing shows: two spaces are not one.
	work.PutFile("Projects", "a b", []byte("x"))
	must(t, "", "ls", "Projects/a b")
	if code, _, _ := run("", "ls", "Projects/a  b"); code != exit.NotFound {
		t.Errorf("two spaces: exit code %d, want 4", code)
	}
}

// a6: a chamber is refused for every form of an address.
func TestChamberRefusedForEveryAddressForm(t *testing.T) {
	work, vaultID := vaultWorld(t)
	src := localFile(t, "tax.pdf", "numbers")
	must(t, "", "group", "set", "vaults", "Vault", "work:Vault/docs/")
	forms := map[string]string{
		"name":      "Vault",
		"stone":     "work:Vault",
		"slash":     "work:Vault/",
		"ID":        vaultID,
		"group":     "@vaults",
		"folder":    "work:Vault/docs/",
		"file path": "work:Vault/docs/" + taxReturn,
	}
	for name, form := range forms {
		for _, verb := range []string{"ls", "send"} {
			args := []string{"ls", form}
			if verb == "send" {
				args = []string{"send", src, form, "--name", taxReturn}
			}
			before := len(work.Requests())
			code, out, errOut := run("", append(args, "--output", "json")...)
			if code != exit.Refused {
				t.Errorf("%s %s: exit code %d, %s", verb, name, code, errOut)
			}
			if !strings.Contains(out, `"reason": "chamber"`) {
				t.Errorf("%s %s: no chamber reason: %s", verb, name, out)
			}
			untouched(t, work.Requests()[before:], vaultID, taxReturn)
		}
	}
	// stone:* refuses the chamber, goes on with the other rooms and ends with exit 7.
	before := len(work.Requests())
	code, out, _ := run("", "ls", "work:*", "--output", "json")
	ok, refused := 0, 0
	for _, r := range results(t, out) {
		switch {
		case r.OK:
			ok++
		case r.Error != nil && r.Error.Reason == "chamber" && r.Target == "work:Vault":
			refused++
		}
	}
	if code != exit.Refused || ok < 2 || refused != 1 {
		t.Errorf("work:*: exit code %d, %d rooms listed, %d chambers refused: %s", code, ok, refused, out)
	}
	untouched(t, work.Requests()[before:], vaultID, "")
}

// a8: the refusal is exit 2 beside other failures: the common code, or 1 when they differ.
func TestAmbiguousRoomInAMixedCommand(t *testing.T) {
	_, archiveID, _ := decoyWorld(t)
	if code, _, _ := run("", "ls", archiveID, "Projects"); code != exit.Usage {
		t.Errorf("ambiguous and fine: exit code %d, want 2", code)
	}
	if code, _, _ := run("", "ls", archiveID, "Nowhere"); code != exit.Other {
		t.Errorf("ambiguous and unknown: exit code %d, want 1", code)
	}
}

// a12: the help topic says what a name which is also an ID does, and that names are exact, in both languages.
func TestAddressesHelpTellsTheLookup(t *testing.T) {
	setup(t)
	for lang, parts := range map[string][]string{
		"en": {"refuses it with exit code 2", "compared exactly", "C:\\dir is no address"},
		"de": {"Exit-Code 2 ab", "genau verglichen", "C:\\dir ist also keine Adresse"},
	} {
		// The help wraps its lines: compare the words.
		out := strings.Join(strings.Fields(must(t, "", "help", "addresses", "--lang", lang)), " ")
		for _, part := range parts {
			if !strings.Contains(out, part) {
				t.Errorf("help addresses (%s) lacks %q", lang, part)
			}
		}
	}
}

// A name the stone supplies passes clean in the refusal: an ESC in a room name never reaches the terminal.
func TestTheRefusalShowsNoRawEscape(t *testing.T) {
	work, _ := world(t)
	hostile := work.AddRoom("Ar\x1b[31mchive", "admin", "ADMIN")
	work.AddRoom(hostile, "admin", "ADMIN")
	code, out, errOut := run("", "ls", hostile)
	if code != exit.Usage || strings.ContainsRune(out+errOut, 0x1b) {
		t.Errorf("exit code %d, raw ESC in %q", code, out+errOut)
	}
	// The stone's names are cleaned on the way in; the refusal shows the room, whatever the cleaning made of it.
	if !strings.Contains(errOut, "Ar") || !strings.Contains(errOut, "chive") {
		t.Errorf("the room is not named: %q", errOut)
	}
}

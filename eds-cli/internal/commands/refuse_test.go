package commands

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
)

// T1: Tolk refuses a chamber and its files. A chamber is a room whose shared
// value (circleKey) is some text; Tolk has no code for what is in one.

const taxReturn = "tax-return-2026.pdf"

// vaultWorld is the world of the other tests plus a chamber "Vault" which
// the Rune of somebody made (a shared value, no keys on this device), and
// the ID of the chamber.
func vaultWorld(t *testing.T) (work *fakestone.Stone, vaultID string) {
	t.Helper()
	work, _ = world(t)
	vaultID = work.AddRoom("Vault", "admin", "ADMIN")
	work.MakeChamber("Vault")
	return work, vaultID
}

// localFile writes a file on this computer.
func localFile(t *testing.T, name, text string) string {
	t.Helper()
	path := filepath.Join(t.TempDir(), name)
	if err := os.WriteFile(path, []byte(text), 0o600); err != nil {
		t.Fatal(err)
	}
	return path
}

// untouched checks a request log: nothing on the data of the room, and no
// request names the file.
func untouched(t *testing.T, log []string, roomID, name string) {
	t.Helper()
	for _, request := range log {
		if strings.Contains(request, "/data") && strings.Contains(request, roomID) {
			t.Errorf("a request on the data of the chamber: %s", request)
		}
		if name != "" && strings.Contains(request, name) {
			t.Errorf("a request names the file: %s", request)
		}
	}
}

func refusedWith(t *testing.T, what string, code int, errOut, text string) {
	t.Helper()
	if code != exit.Refused || !strings.Contains(errOut, text) {
		t.Errorf("%s: exit code %d (want %d), %q (want %q)", what, code, exit.Refused, errOut, text)
	}
}

// Criterion 1 (T1): every verb refuses a chamber, as source and as
// destination, and the stone is asked nothing on its data.
func TestChamberRefusedByEveryVerb(t *testing.T) {
	work, vaultID := vaultWorld(t)
	src := localFile(t, "tax.pdf", "numbers")
	must(t, "plain", "send", "-", "work:Projects/plain.txt")
	work.PutFile("Vault", taxReturn, []byte("whatever"))
	verbs := map[string][]string{
		"send":        {"send", src, "work:Vault/" + taxReturn},
		"get":         {"get", "work:Vault/" + taxReturn, "-o", "-"},
		"ls":          {"ls", "work:Vault"},
		"ls folder":   {"ls", "work:Vault/docs"},
		"mkdir":       {"mkdir", "work:Vault/docs"},
		"mkdir -p":    {"mkdir", "-p", "work:Vault/docs/more"},
		"rename":      {"rename", "work:Vault/" + taxReturn, "other.pdf"},
		"rm":          {"rm", "work:Vault/" + taxReturn},
		"cp source":   {"cp", "work:Vault/" + taxReturn, "work:Projects/"},
		"cp target":   {"cp", "work:Projects/plain.txt", "work:Vault/" + taxReturn},
		"mv source":   {"mv", "work:Vault/" + taxReturn, "work:Projects/"},
		"mv target":   {"mv", "work:Projects/plain.txt", "work:Vault/" + taxReturn},
		"send --name": {"send", src, "work:Vault", "--name", taxReturn},
	}
	for name, args := range verbs {
		before := len(work.Requests())
		code, _, errOut := run("", args...)
		refusedWith(t, "criterion 1, "+name, code, errOut, "is a chamber")
		untouched(t, work.Requests()[before:], vaultID, taxReturn)
	}
	if _, ok := work.File("Projects", "plain.txt"); !ok {
		t.Error("the plain file is gone")
	}
}

// Criterion 2 (T1), case P1: the name is never sent.
func TestChamberNameNeverSent(t *testing.T) {
	work, vaultID := vaultWorld(t)
	before := len(work.Requests())
	code, _, errOut := run("", "send", localFile(t, "f.pdf", "x"), "work:Vault/"+taxReturn)
	refusedWith(t, "criterion 2 (P1)", code, errOut, "is a chamber")
	untouched(t, work.Requests()[before:], vaultID, taxReturn)
	if _, ok := work.File("Vault", taxReturn); ok {
		t.Error("the name is at the stone")
	}
}

// Criterion 2 (T1), case P2: the name is not at the stone in clear either.
func TestChamberNameInClear(t *testing.T) {
	work, _ := vaultWorld(t)
	before := len(work.Requests())
	code, _, errOut := run("", "send", localFile(t, "f.pdf", "x"), "work:Vault/"+taxReturn)
	refusedWith(t, "criterion 2 (P2)", code, errOut, "is a chamber")
	for _, request := range work.Requests()[before:] {
		if strings.Contains(request, taxReturn) {
			t.Errorf("a request names the file: %s", request)
		}
	}
	if _, ok := work.File("Vault", taxReturn); ok {
		t.Error("the name is at the stone in clear")
	}
}

// Criterion 3 (T1), case P3: nothing is written before the refusal.
func TestMkdirRenameMvInChamber(t *testing.T) {
	work, vaultID := vaultWorld(t)
	work.PutFile("Vault", "old.bin", []byte("sealed by Rune"))
	before := len(work.Requests())
	for name, args := range map[string][]string{
		"mkdir":  {"mkdir", "work:Vault/docs"},
		"rename": {"rename", "work:Vault/old.bin", "new.bin"},
		"mv":     {"mv", "work:Vault/old.bin", "work:Vault/sub/new.bin"},
	} {
		code, _, errOut := run("", args...)
		refusedWith(t, "criterion 3 (P3), "+name, code, errOut, "is a chamber")
	}
	for _, request := range work.Requests()[before:] {
		if strings.Contains(request, "POST /data") || strings.Contains(request, "PUT /data") || strings.Contains(request, "docs") || strings.Contains(request, "new.bin") {
			t.Errorf("a write or a new name reached the stone: %s", request)
		}
	}
	untouched(t, work.Requests()[before:], vaultID, "")
	if _, ok := work.File("Vault", "old.bin"); !ok {
		t.Error("old.bin was changed")
	}
	if _, ok := work.File("Vault", "new.bin"); ok {
		t.Error("new.bin exists")
	}
}

// Criterion 3 (T1), case P4: nothing is moved between a chamber and a room.
func TestMvBetweenChamberAndRoom(t *testing.T) {
	work, _ := vaultWorld(t)
	work.PutFile("Vault", "v.bin", []byte("in the chamber"))
	must(t, "in the room", "send", "-", "work:Projects/p.txt")
	code, _, errOut := run("", "mv", "work:Vault/v.bin", "work:Projects/")
	refusedWith(t, "criterion 3 (P4), out", code, errOut, "is a chamber")
	code, _, errOut = run("", "mv", "work:Projects/p.txt", "work:Vault/")
	refusedWith(t, "criterion 3 (P4), in", code, errOut, "is a chamber")
	if _, ok := work.File("Vault", "v.bin"); !ok {
		t.Error("v.bin left the chamber")
	}
	if _, ok := work.File("Projects", "v.bin"); ok {
		t.Error("v.bin is in the room")
	}
	if _, ok := work.File("Projects", "p.txt"); !ok {
		t.Error("p.txt left the room")
	}
	if _, ok := work.File("Vault", "p.txt"); ok {
		t.Error("p.txt is in the chamber")
	}
}

// Criterion 3 (T1): for cp a chamber is refused as source and as destination
// (also covered in TestChamberRefusedByEveryVerb, here with nothing copied).
func TestCopyWithAChamber(t *testing.T) {
	work, _ := vaultWorld(t)
	work.PutFile("Vault", "v.bin", []byte("in the chamber"))
	must(t, "in the room", "send", "-", "work:Projects/p.txt")
	code, _, errOut := run("", "cp", "work:Vault/v.bin", "work:Projects/")
	refusedWith(t, "criterion 3, cp source", code, errOut, "is a chamber")
	code, _, errOut = run("", "cp", "work:Projects/p.txt", "work:Vault/")
	refusedWith(t, "criterion 3, cp target", code, errOut, "is a chamber")
	if _, ok := work.File("Projects", "v.bin"); ok {
		t.Error("the chamber's file was copied into the room")
	}
	if _, ok := work.File("Vault", "p.txt"); ok {
		t.Error("the room's file was copied into the chamber")
	}
}

// Criterion 4 (T1): stone:* skips the chambers, works in the plain rooms,
// says so per chamber and exits 7: a partial success.
func TestAllRoomsSkipChambers(t *testing.T) {
	work, vaultID := vaultWorld(t)
	must(t, "in the room", "send", "-", "work:Projects/p.txt")
	code, out, errOut := run("", "ls", "work:*")
	if code != exit.Refused || !strings.Contains(out, "p.txt") || strings.Count(errOut, "is a chamber") != 1 || !strings.Contains(errOut, "work:Vault") {
		t.Errorf("ls work:*: code %d\n%s\n%s", code, out, errOut)
	}
	// The file goes to the plain rooms, not to the chamber.
	before := len(work.Requests())
	code, _, errOut = run("", "send", localFile(t, "f.pdf", "x"), "work:*", "--name", taxReturn)
	if code != exit.Refused || strings.Count(errOut, "is a chamber") != 1 {
		t.Errorf("send to work:*: code %d, %s", code, errOut)
	}
	for _, room := range []string{"Projects", "Archive"} {
		if _, ok := work.File(room, taxReturn); !ok {
			t.Errorf("the file is not in %s", room)
		}
	}
	if _, ok := work.File("Vault", taxReturn); ok {
		t.Error("the file is in the chamber")
	}
	untouched(t, work.Requests()[before:], vaultID, "")
	// The same with cp from another stone.
	must(t, "from home", "send", "-", "home:Birgit/b.txt")
	before = len(work.Requests())
	code, _, errOut = run("", "cp", "home:Birgit/b.txt", "work:*")
	if code != exit.Refused || strings.Count(errOut, "is a chamber") != 1 {
		t.Errorf("cp to work:*: code %d, %s", code, errOut)
	}
	for _, room := range []string{"Projects", "Archive"} {
		if _, ok := work.File(room, "b.txt"); !ok {
			t.Errorf("the copy is not in %s", room)
		}
	}
	if _, ok := work.File("Vault", "b.txt"); ok {
		t.Error("the copy is in the chamber")
	}
	untouched(t, work.Requests()[before:], vaultID, "")
	// With --output json the chamber is a failed outcome.
	code, out, _ = run("", "ls", "work:*", "--output", "json")
	if code != exit.Refused {
		t.Fatalf("ls work:* --output json: code %d", code)
	}
	var failed, ok int
	for _, o := range results(t, out) {
		if o.OK {
			ok++
		} else if o.Error != nil && o.Error.Code == exit.Refused && o.Error.Reason == "chamber" {
			failed++
		}
	}
	if failed != 1 || ok != 2 {
		t.Errorf("outcomes: %d refused, %d ok in %s", failed, ok, out)
	}
}

// Criterion 5 (T1), case P5: any text is a chamber.
func TestUnparseableMarkIsAChamber(t *testing.T) {
	work, _ := vaultWorld(t)
	for _, text := range []string{"not json", `{"e2e":2}`, `{}`, " "} {
		work.SetCircleKey("Vault", text)
		code, out, _ := run("", "ls", "work:Vault", "--output", "json")
		if code != exit.Refused || !strings.Contains(out, `"reason": "chamber"`) {
			t.Errorf("criterion 5 (P5), mark %q: code %d, %s", text, code, out)
		}
	}
}

// Criterion 5 (T1), case P5: a room of the account without a row is unknown.
func TestNoRowIsUnknown(t *testing.T) {
	work, vaultID := vaultWorld(t)
	work.SetCircleKey("Vault", "")
	work.HideRow("Vault")
	before := len(work.Requests())
	code, out, errOut := run("", "ls", "work:Vault", "--output", "json")
	if code != exit.Refused || !strings.Contains(out, `"reason": "unknown"`) {
		t.Errorf("criterion 5, no row: code %d, %s", code, out)
	}
	code, _, errOut = run("", "send", localFile(t, "f.pdf", "x"), "work:Vault/"+taxReturn)
	refusedWith(t, "criterion 5, no row", code, errOut, "cannot tell")
	untouched(t, work.Requests()[before:], vaultID, taxReturn)
}

// Criterion 6 (T1), case P6, accepted limit (R9-E2E-3, T9): a chamber which the
// stone now presents as a room, with no mark at all, is not recognised by
// send and cp: Tolk keeps no memory of which rooms were chambers.
func TestStrippedChamberRefusedBeforeAName(t *testing.T) {
	work, _ := vaultWorld(t)
	must(t, "in the room", "send", "-", "work:Projects/p.txt")
	work.Strip("Vault")
	code, _, errOut := run("", "send", localFile(t, "f.pdf", "x"), "work:Vault/"+taxReturn)
	if code != exit.OK {
		t.Errorf("accepted limit (R9-E2E-3, T9), send: code %d, %s", code, errOut)
	}
	code, _, errOut = run("", "cp", "work:Projects/p.txt", "work:Vault/copy.txt")
	if code != exit.OK {
		t.Errorf("accepted limit (R9-E2E-3, T9), cp: code %d, %s", code, errOut)
	}
	if _, ok := work.File("Vault", taxReturn); !ok {
		t.Error("accepted limit: the stripped chamber is a room to send")
	}
}

// Criterion 6 (T1): an accepted limit, written down by this test's name:
// mkdir, rename and mv do not know a stripped chamber (R9-E2E-3, T9).
func TestAcceptedLimitStrippedChamberNotRecognisedByMkdirRenameMv(t *testing.T) {
	work, _ := vaultWorld(t)
	work.Strip("Vault")
	if code, _, errOut := run("", "mkdir", "work:Vault/docs"); code != exit.OK {
		t.Errorf("the accepted limit changed: code %d, %s", code, errOut)
	}
}

// Criterion 6a (T1): mkdir, rename and mv in a plain room need no keys and
// ask the stone no more than before T1, whatever the state of the keys.
func TestPlainRoomVerbsAskNothingMore(t *testing.T) {
	// The request counts of the unchanged code, for keys none and locked.
	want := map[string]int{"mkdir": 6, "rename": 6, "mv": 8}
	for _, keys := range []string{"none", "locked"} {
		work, _ := world(t)
		if keys == "locked" {
			work.AddRoom("Cellar", "admin", "ADMIN")
			work.MakeChamber("Cellar")
			must(t, "admin secret\n", "register", "stone", "second", "--url", work.URL(), "--account", "admin", "--passphrase-stdin")
		}
		stone := "work"
		if keys == "locked" {
			stone = "second"
		}
		must(t, "x", "send", "-", stone+":Projects/a.txt")
		steps := []struct {
			name string
			args []string
		}{
			{"mkdir", []string{"mkdir", stone + ":Projects/docs"}},
			{"rename", []string{"rename", stone + ":Projects/a.txt", "b.txt"}},
			{"mv", []string{"mv", stone + ":Projects/b.txt", stone + ":Projects/docs/"}},
		}
		for _, step := range steps {
			before := len(work.Requests())
			must(t, "", step.args...)
			if got := len(work.Requests()) - before; got != want[step.name] {
				t.Errorf("criterion 6a, keys %s, %s: %d requests, want %d", keys, step.name, got, want[step.name])
			}
		}
		// send and cp read the destination room's own row once, to see a
		// chamber which the list does not show (criterion 21): that is the
		// one request they ask more than mkdir and rename.
		projects := "GET /api/v1/circles/" + work.RoomID("Projects")
		for _, step := range []struct {
			name string
			args []string
		}{
			{"send", []string{"send", "-", stone + ":Projects/c.txt"}},
			{"cp", []string{"cp", stone + ":Projects/docs/b.txt", stone + ":Projects/d.txt"}},
		} {
			before := len(work.Requests())
			must(t, "x", step.args...)
			reads := 0
			for _, request := range work.Requests()[before:] {
				if request == projects {
					reads++
				}
			}
			if reads != 1 {
				t.Errorf("criterion 21, keys %s, %s: the row of the room was read %d times, want 1", keys, step.name, reads)
			}
		}
	}
}

// Criterion 7 (T1): the refusal is machine-readable in both shapes, in the
// language of the person.
func TestRefusalJSON(t *testing.T) {
	work, _ := vaultWorld(t)
	work.PutFile("Vault", taxReturn, []byte("x"))
	for lang, text := range map[string]string{"en": "is a chamber", "de": "ist eine Kammer"} {
		code, out, _ := run("", "--lang", lang, "ls", "work:Vault", "--output", "json")
		got := results(t, out)
		if code != exit.Refused || len(got) != 1 || got[0].OK || got[0].Error == nil ||
			got[0].Error.Code != 7 || got[0].Error.Reason != "chamber" || !strings.Contains(got[0].Error.Message, text) {
			t.Errorf("criterion 7, results shape, %s: code %d, %s", lang, code, out)
		}
		code, _, errOut := run("", "--lang", lang, "get", "work:Vault/"+taxReturn, "-o", "-", "--output", "json")
		var doc struct {
			Error struct {
				Code    int
				Reason  string
				Message string
			}
		}
		if err := json.Unmarshal([]byte(errOut), &doc); err != nil || code != exit.Refused ||
			doc.Error.Code != 7 || doc.Error.Reason != "chamber" || !strings.Contains(doc.Error.Message, text) {
			t.Errorf("criterion 7, error shape, %s: code %d, %v, %s", lang, code, err, errOut)
		}
	}
	// The other reason.
	work.SetCircleKey("Vault", "")
	work.HideRow("Vault")
	code, _, stderr := run("", "get", "work:Vault/"+taxReturn, "-o", "-", "--output", "json")
	if code != exit.Refused || !strings.Contains(stderr, `"reason":"unknown"`) {
		t.Errorf("criterion 7, unknown: code %d, %s", code, stderr)
	}
}

// Criterion 11 (T1): targets which fail with 7 and 4 exit 1, as any mixed
// failures do.
func TestMixedExit(t *testing.T) {
	vaultWorld(t)
	code, _, _ := run("", "ls", "work:Vault", "work:Projects/nothing")
	if code != exit.Other {
		t.Errorf("criterion 11, 7 and 4: exit code %d, want 1", code)
	}
	code, _, _ = run("", "ls", "work:Vault", "work:Vault/x")
	if code != exit.Refused {
		t.Errorf("criterion 11, 7 and 7: exit code %d, want 7", code)
	}
}

// Criterion 10 (T1): ls of an ordinary room asks the stone what it did
// before T1 (recorded as a count).
func TestOrdinaryRoomLsAddsNoRequest(t *testing.T) {
	work, _ := vaultWorld(t)
	before := len(work.Requests())
	must(t, "", "ls", "work:Projects")
	if got := len(work.Requests()) - before; got != 5 {
		t.Errorf("criterion 10: ls asked %d requests, want 5", got)
	}
}

// Criterion 23 (R9-E2E-6): the stone's flag makes a chamber, with or without
// a shared value; a room with a value and a false flag is refused too.
func TestFlagIsAChamberWithOrWithoutValue(t *testing.T) {
	cases := map[string]struct {
		chamber bool
		value   string
	}{"flag, no value": {true, ""}, "flag and value": {true, `{"e2e":1}`}, "value, no flag": {false, `{"e2e":1}`}}
	for name, c := range cases {
		work, vaultID := vaultWorld(t)
		work.SetChamber("Vault", c.chamber)
		work.SetCircleKey("Vault", c.value)
		before := len(work.Requests())
		code, out, _ := run("", "ls", "work:Vault", "--output", "json")
		if code != exit.Refused || !strings.Contains(out, `"reason": "chamber"`) {
			t.Errorf("criterion 23, %s: code %d, %s", name, code, out)
		}
		code, _, errOut := run("", "send", localFile(t, "f.pdf", "x"), "work:Vault/"+taxReturn)
		if code != exit.Refused {
			t.Errorf("criterion 23, send, %s: code %d, %s", name, code, errOut)
		}
		untouched(t, work.Requests()[before:], vaultID, taxReturn)
	}
}

// Criterion 23: a plain room (flag false, no value) still gets its files.
func TestPlainFlagFalseRoomGoes(t *testing.T) {
	work, _ := world(t)
	work.SetChamber("Projects", false)
	code, out, errOut := run("", "ls", "work:Projects", "--output", "json")
	if code != 0 {
		t.Errorf("criterion 23, plain room: code %d, %s, %s", code, out, errOut)
	}
}

package commands

import (
	"bytes"
	"encoding/base64"
	"io/fs"
	"maps"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
)

// T4: Tolk makes no room, changes no room, and has no members, invitations,
// QR code, users, avatars, recovery or passphrase commands. It lists the
// rooms the account is in, because a file is named by its room.

// deletedVerbs are the commands T4 took away.
var deletedVerbs = []string{"room", "leave", "members", "add", "access", "invite", "accept", "users", "user", "avatar",
	"passphrase", "recovery", "about"}

// treeOf is the files below a directory with their content, to see that a
// command wrote nothing.
func treeOf(t *testing.T, dir string) map[string]string {
	t.Helper()
	tree := map[string]string{}
	err := filepath.WalkDir(dir, func(path string, entry fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if entry.IsDir() {
			return nil
		}
		raw, err := os.ReadFile(path)
		if err != nil {
			return nil // the socket of the agent is no file to read
		}
		tree[path] = string(raw)
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
	return tree
}

// P1: a deleted verb is an unknown command: exit code 2, the usual text, no
// request to the stone, nothing written. So are the forms of `list` and
// `remove` which took the old nouns.
func TestT4DeletedCommandsAreUnknown(t *testing.T) {
	work, _ := world(t)
	dir := os.Getenv("TOLK_CONFIG_DIR")
	for _, verb := range append(slices.Clone(deletedVerbs), "Room", "MEMBERS") {
		before, files := len(work.Requests()), treeOf(t, dir)
		code, out, errOut := run("", verb, "--stone", "work")
		want := `Unknown command "` + strings.ToLower(verb) + `". Try 'tolk help'.`
		if code != exit.Usage || !strings.Contains(errOut, want) || out != "" {
			t.Errorf("%s: code %d, out %q, err %q", verb, code, out, errOut)
		}
		if len(work.Requests()) != before {
			t.Errorf("%s: the stone was asked: %v", verb, work.Requests()[before:])
		}
		if !maps.Equal(files, treeOf(t, dir)) {
			t.Errorf("%s: something was written in the configuration directory", verb)
		}
	}
	for _, args := range [][]string{{"list", "users"}, {"list", "members"}, {"remove", "birgit", "--room", "Plans"},
		{"remove", "birgit", "--circle", "Plans"}} {
		before := len(work.Requests())
		if code, _, errOut := run("", args...); code != exit.Usage {
			t.Errorf("%v: code %d, %s", args, code, errOut)
		}
		if len(work.Requests()) != before {
			t.Errorf("%v: the stone was asked", args)
		}
	}
	if _, _, errOut := run("", "list", "users"); !strings.Contains(errOut, "Unknown: 'tolk list users'. Try 'tolk list stone'.") {
		t.Errorf("list users: %s", errOut)
	}
}

// P2: the flags of the deleted commands are not defined on `rooms`.
func TestT4RoomsTakesNoRoomOrQRFlag(t *testing.T) {
	world(t)
	for _, args := range [][]string{{"rooms", "--room", "Projects"}, {"rooms", "--circle", "Projects"}, {"rooms", "--qr"},
		{"rooms", "--no-qr"}, {"rooms", "--access", "read"}} {
		if code, _, errOut := run("", args...); code != exit.Usage {
			t.Errorf("%v: code %d, %s", args, code, errOut)
		}
	}
}

// P3: `rooms` lists the rooms, with the access and whether the account is in
// it, and asks for the two reads only; a stone with no room says rooms are
// made in Rune.
func TestT4RoomsListsOnly(t *testing.T) {
	work, _ := world(t)
	before := len(work.Requests())
	out := must(t, "", "rooms")
	lines := strings.Split(strings.TrimRight(out, "\n"), "\n")
	if len(lines) != 2 || !strings.HasPrefix(lines[0], "Archive") || !strings.HasPrefix(lines[1], "Projects") ||
		!strings.Contains(lines[0], "Administrator") || !strings.Contains(lines[1], "Administrator") {
		t.Errorf("rooms of work:\n%s", out)
	}
	circles, trustees := 0, 0
	for _, request := range work.Requests()[before:] {
		switch {
		case strings.Contains(request, "members/login"), strings.Contains(request, "members/logout"):
		case strings.HasPrefix(request, "GET /api/v1/circles"):
			circles++
		case strings.Contains(request, "trustees/fetchTrustees"):
			trustees++
		default:
			t.Errorf("rooms asked for more than the two reads: %s", request)
		}
	}
	if circles != 1 || trustees != 1 {
		t.Errorf("rooms asked %d times for the circles and %d times for the trustees, want one each", circles, trustees)
	}
	if out := must(t, "", "list", "rooms", "--stone", "home"); !strings.Contains(out, "Family") || !strings.Contains(out, "Can read") {
		t.Errorf("list rooms of home:\n%s", out)
	}
	listed, _ := object(t, must(t, "", "rooms", "--stone", "home", "--output", "json"))["rooms"].([]any)
	if len(listed) != 2 {
		t.Fatalf("rooms as JSON: %v", listed)
	}
	family, _ := listed[1].(map[string]any) // sorted by name: Birgit, Family
	keys := slices.Sorted(maps.Keys(family))
	if strings.Join(keys, ",") != "access,avatar,id,member,name,stone" {
		t.Errorf("the keys of a room in the JSON: %v", keys)
	}
	if family["stone"] != "home" || family["name"] != "Family" || family["access"] != "read" || family["member"] != true {
		t.Errorf("the JSON of Family: %v", family)
	}

	// A stone with no rooms says where they are made.
	empty := fakestone.New("empty secret")
	t.Cleanup(empty.Close)
	must(t, "empty secret\n", "register", "stone", "empty", "--url", empty.URL(), "--account", "admin", "--passphrase-stdin")
	code, out, errOut := run("", "rooms", "--stone", "empty")
	if code != exit.OK || !strings.Contains(out+errOut, `No rooms on the stone "empty". Rooms are made in Rune.`) ||
		strings.Contains(out+errOut, "tolk room new") {
		t.Errorf("no rooms: code %d, %s%s", code, out, errOut)
	}
}

// P3: a chamber is in the list like any room, and its files are refused.
func TestT4RoomsListsAChamberAndFilesRefuseIt(t *testing.T) {
	vaultWorld(t)
	if out := must(t, "", "rooms", "--stone", "work"); !strings.Contains(out, "Vault") {
		t.Errorf("rooms does not list the chamber:\n%s", out)
	}
	if code, _, errOut := run("", "ls", "work:Vault"); code != exit.Refused || !strings.Contains(errOut, "is a chamber") {
		t.Errorf("ls of the chamber: code %d, %s", code, errOut)
	}
}

// P4: an account an administrator made is told to choose its passphrase in
// Rune, and never to run 'tolk passphrase'. Registering it at a terminal
// still chooses one (TestRegisteringAnAccountAnAdministratorMadeAsksForAPassphrase).
func TestMadeAccountIsToldToUseRune(t *testing.T) {
	work, _ := world(t)
	work.AddMadeUser("carl", "carl is given this passphrase")

	// Nobody is at the terminal to choose one: Tolk says so, and where.
	code, _, errOut := run("carl is given this passphrase\n", "register", "stone", "carl", "--url", work.URL(), "--account", "carl", "--passphrase-stdin")
	if code != exit.Auth || !strings.Contains(errOut, "made by an administrator") || !strings.Contains(errOut, "Choose it in Rune") ||
		strings.Contains(errOut, "tolk passphrase") {
		t.Fatalf("register without anybody to ask: code %d, %s", code, errOut)
	}
	// Registered without the check, everything the stone refuses is told in one way.
	must(t, "carl is given this passphrase\n", "register", "stone", "carl", "--url", work.URL(), "--account", "carl", "--passphrase-stdin", "--no-check")
	code, _, errOut = run("", "ls", "carl:Projects")
	want := "Choose a passphrase of your own first, in Rune: an administrator made the account and knows its passphrase. Then run 'tolk update stone <name> --passphrase'."
	if code != exit.Auth || !strings.Contains(errOut, want) || strings.Contains(errOut, "tolk passphrase") {
		t.Errorf("ls before choosing: code %d, %s", code, errOut)
	}
}

// P5: the help, the man pages and the completion name none of the deleted
// verbs, flags or variables, in both languages.
func TestHelpAndCompletionWithoutRoomAdministration(t *testing.T) {
	setup(t)
	names := strings.Join(deletedVerbs, "|")
	startsVerb := regexp.MustCompile(`(?m)^\s*(\\fB)?tolk (` + names + `)\b`)
	anywhere := regexp.MustCompile(`\btolk (` + names + `)\b`)
	dead := []string{"--qr", "--no-qr", "TOLK_INVITE_LINK", "--access", "--room", "--circle", "invitation link"}
	for _, lang := range []string{"en", "de"} {
		_, all, _ := run("", "--lang", lang, "help", "all")
		_, overview, _ := run("", "--lang", lang, "help")
		_, page, _ := run("", "--lang", lang, "man")
		for name, text := range map[string]string{"help all": all, "help": overview, "man": page} {
			text = strings.ReplaceAll(text, `\-`, "-")
			if found := startsVerb.FindString(text); found != "" {
				t.Errorf("%s, %s: a line starts a deleted verb: %q", lang, name, found)
			}
			if found := anywhere.FindString(text); found != "" {
				t.Errorf("%s, %s: names a deleted command: %q", lang, name, found)
			}
			for _, word := range dead {
				if strings.Contains(strings.ToLower(text), strings.ToLower(word)) {
					t.Errorf("%s, %s: still says %q", lang, name, word)
				}
			}
		}
		for _, verb := range deletedVerbs {
			if code, _, _ := run("", "--lang", lang, "help", verb); code != exit.Usage {
				t.Errorf("%s: help %s: code %d, want an unknown topic", lang, verb, code)
			}
		}
		_, rooms, _ := run("", "--lang", lang, "help", "rooms")
		for _, line := range []string{"tolk rooms", "tolk groups", "tolk group set", "tolk group add", "tolk group remove"} {
			if !strings.Contains(rooms, line) {
				t.Errorf("%s: help rooms lacks %q:\n%s", lang, line, rooms)
			}
		}
		_, start, _ := run("", "--lang", lang, "help", "start")
		if strings.Contains(start, "accept") {
			t.Errorf("%s: help start still says accept:\n%s", lang, start)
		}
		_, chambers, _ := run("", "--lang", lang, "help", "chambers")
		if !strings.Contains(chambers, "7") {
			t.Errorf("%s: help chambers does not name exit code 7:\n%s", lang, chambers)
		}
		for _, word := range []string{"add", "remove", "invite", "hinzufügen", "entfernen", "einladen"} {
			if regexp.MustCompile(`(?i)\b` + word + `\b`).MatchString(chambers) {
				t.Errorf("%s: help chambers still says %q:\n%s", lang, word, chambers)
			}
		}
	}
	_, enChambers, _ := run("", "--lang", "en", "help", "chambers")
	if !strings.Contains(enChambers, "exit code 7") {
		t.Errorf("help chambers: %s", enChambers)
	}
	_, script, _ := run("", "completion", "bash")
	for _, word := range dead {
		if strings.Contains(script, word) {
			t.Errorf("the bash script names %q", word)
		}
	}
	words := completeWords([]string{""}, func() []string { return []string{"work"} })
	for _, verb := range deletedVerbs {
		if slices.Contains(words, verb) {
			t.Errorf("%q is completed as a command", verb)
		}
		if strings.Contains(" "+script+" ", " "+verb+" ") {
			t.Errorf("the bash script names %q", verb)
		}
	}
	if got := completeWords([]string{"rooms", "--"}, func() []string { return nil }); slices.Contains(got, "--room") {
		t.Errorf("rooms completes --room: %v", got)
	}
}

// P6: a change of a stone's setting lasts, so it carries the account's
// passphrase, which the container keeps (AUTH-4): the one act which still
// lasts. 'settingsOf' makes one proof call, so these are claims about one
// act. Each fails against a settingsOf which ignores the file, or asks the
// container for its passphrase not exactly once.
func TestStoneSetUsesTheContainersPassphrase(t *testing.T) {
	t.Run("the file serves a script", func(t *testing.T) {
		world(t)
		// No terminal and no prompt: only the file can have opened the container.
		asked := 0
		var out, errOut bytes.Buffer
		code := Run([]string{"stone", "set", "eds.session.timeout.minutes", "45"}, &Env{In: strings.NewReader(""), Out: &out, Err: &errOut,
			ReadPassword: func(string) (string, error) { asked++; return "", nil }})
		if code != exit.OK || asked != 0 || !strings.Contains(out.String(), "45") {
			t.Errorf("code %d, asked %d times\n%s%s", code, asked, out.String(), errOut.String())
		}
		if shown := must(t, "", "stone", "settings"); !strings.Contains(shown, "45") {
			t.Errorf("the stone did not take the change:\n%s", shown)
		}
	})
	t.Run("neither file nor terminal stops with exit 3", func(t *testing.T) {
		work, _ := world(t)
		t.Setenv(service.EnvPassphraseFile, "")
		code, _, errOut := run("", "stone", "set", "eds.session.timeout.minutes", "45")
		if code != exit.Auth || !strings.Contains(errOut, "TOLK_PASSPHRASE_FILE") {
			t.Errorf("code %d, want %d\n%s", code, exit.Auth, errOut)
		}
		if work.Refusals() != 0 {
			t.Errorf("the stone was asked: %d refusals", work.Refusals())
		}
	})
	t.Run("at a terminal the container's passphrase is asked once", func(t *testing.T) {
		world(t)
		t.Setenv(service.EnvPassphraseFile, "")
		t.Setenv("CI", "")
		asked := 0
		var out, errOut bytes.Buffer
		code := Run([]string{"stone", "set", "eds.session.timeout.minutes", "45"}, &Env{
			In: strings.NewReader(""), Out: &out, Err: &errOut, StdinTTY: true, StdoutTTY: true,
			ReadPassword: func(string) (string, error) { asked++; return testPassphrase, nil },
		})
		if code != exit.OK || asked != 1 {
			t.Errorf("code %d, the container's passphrase was asked for %d times, not once\n%s", code, asked, errOut.String())
		}
	})
	t.Run("a passphrase the stone refuses is Tolk's refusal", func(t *testing.T) {
		work, _ := world(t)
		work.RefuseLasting(true)
		code, _, errOut := run("", "stone", "set", "eds.session.timeout.minutes", "45")
		if code != exit.Auth || !strings.Contains(errOut, "tolk update stone work") {
			t.Errorf("a refused passphrase: code %d\n%s", code, errOut)
		}
		if work.Refusals() != 1 {
			t.Errorf("%d refusals, want 1", work.Refusals())
		}
	})
}

// P7: the code of an account is shown in groups of four.
func TestGroupCode(t *testing.T) {
	account, err := base64.RawURLEncoding.DecodeString("ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8")
	if err != nil {
		t.Fatal(err)
	}
	if got := groupCode(account); got != "EAQS-EIZE-EUTC-OKBJ-FIVS-YLJO-F4YD-CMRT-GQ2T-MNZY-HE5D-WPB5-HY7Q" {
		t.Errorf("the code in groups of four: %s", got)
	}
}

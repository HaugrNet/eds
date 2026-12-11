package commands

import (
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
)

// T2: Tolk has no chamber code. What is left of chambers is the refusal of
// T1; these tests are the commands which T2 added it to, and what went.

// object decodes the JSON object a command printed.
func object(t *testing.T, out string) map[string]any {
	t.Helper()
	var value map[string]any
	if err := json.Unmarshal([]byte(out), &value); err != nil {
		t.Fatalf("%v in %s", err, out)
	}
	return value
}

// asksNothingOf checks that no request after `before` reads or changes what a
// chamber holds: its feature entries, its data, its members, an invitation.
func asksNothingOf(t *testing.T, work *fakestone.Stone, before int, roomID, what string) {
	t.Helper()
	for _, request := range work.Requests()[before:] {
		touches := strings.Contains(request, roomID) && (strings.Contains(request, "/features") || strings.Contains(request, "/data") || strings.Contains(request, "/trustees"))
		if touches || strings.Contains(request, "inviteMember") || strings.Contains(request, "addTrustee") || strings.Contains(request, "removeTrustee") {
			t.Errorf("%s: a request on the chamber: %s", what, request)
		}
	}
}

// P1: the chat of a chamber is refused (exit code 7), and the stone is asked
// nothing of its entries. Before T2 the chat sealed and sent.
func TestChatInAChamberRefused(t *testing.T) {
	work, vaultID := vaultWorld(t)
	before := len(work.Requests())
	code, _, errOut := run("", "chat", "--plain", "-m", "hello", "--room", "work:Vault")
	refusedWith(t, "chat", code, errOut, "is a chamber")
	asksNothingOf(t, work, before, vaultID, "chat")
	if got := len(work.Stored("Vault", "chat", "message")); got != 0 {
		t.Errorf("%d messages were stored in the chamber", got)
	}
}

// P2: the calendar, the plans, the location and 'tolk entry' refuse a
// chamber, and the stone is asked nothing of it.
func TestFeaturesInAChamberRefused(t *testing.T) {
	work, vaultID := vaultWorld(t)
	for name, args := range map[string][]string{
		"calendar add":    {"calendar", "add", "Dinner", "--room", "work:Vault", "--start", "2026-12-04 19:00", "--zone", "Europe/Berlin"},
		"calendar":        {"calendar", "--room", "work:Vault", "--from", "2026-12-01", "--to", "2026-12-07"},
		"plan new":        {"plan", "new", "Weekend", "--room", "work:Vault", "--from", "2026-12-04", "--to", "2026-12-06", "--people", "admin"},
		"plan list":       {"plan", "list", "--room", "work:Vault"},
		"location report": {"location", "report", "52.52", "13.405", "--room", "work:Vault"},
		"location":        {"location", "--room", "work:Vault"},
		"entry add":       {"entry", "add", "calendar", "event", "--room", "work:Vault", "--content", `{"v":1}`},
		"entry list":      {"entry", "list", "calendar", "--room", "work:Vault"},
	} {
		before := len(work.Requests())
		code, _, errOut := run("", args...)
		refusedWith(t, name, code, errOut, "is a chamber")
		asksNothingOf(t, work, before, vaultID, name)
	}
}

// P3: nobody is added to, removed from or invited into a chamber: Tolk can
// neither give a newcomer a key nor change the key after a removal.
func TestAddRemoveInviteInAChamberRefused(t *testing.T) {
	work, vaultID := vaultWorld(t)
	for name, args := range map[string][]string{
		"add":    {"add", "birgit", "--room", "work:Vault"},
		"remove": {"remove", "birgit", "--room", "work:Vault"},
		"invite": {"invite", "newcomer", "--room", "work:Vault"},
	} {
		before := len(work.Requests())
		code, _, errOut := run("", args...)
		refusedWith(t, name, code, errOut, "is a chamber")
		asksNothingOf(t, work, before, vaultID, name)
	}
	if code, _, errOut := run("", "add", "nosuchuser", "--room", "work:Vault"); code != exit.Refused {
		t.Errorf("add of an unknown user to a chamber: code %d, %s", code, errOut)
	}
	// The members are listed as for a room, and a chamber is told as one.
	out := must(t, "", "members", "--room", "work:Vault", "--output", "json")
	got := results(t, out)
	if len(got) != 1 || !got[0].OK {
		t.Fatalf("members: %s", out)
	}
	members, _ := got[0].Result.(map[string]any)
	if members["chamber"] != true {
		t.Errorf("members does not say it is a chamber: %s", out)
	}
	for _, member := range members["members"].([]any) {
		for _, word := range []string{"fingerprint", "key", "keyChanged"} {
			if _, ok := member.(map[string]any)[word]; ok {
				t.Errorf("a member has %q: %v", word, member)
			}
		}
	}
	// What changes no one's key and nothing in it is not refused.
	must(t, "", "access", "birgit", "read", "--room", "work:Projects")
	must(t, "", "room", "rename", "work:Vault", "Vault two")
}

// P5 (criterion 4): there is no chamber to make and no key verb.
func TestRoomNewChamberFlagIsUnknown(t *testing.T) {
	work, _ := world(t)
	before := len(work.Requests())
	for name, args := range map[string][]string{
		"room new --chamber": {"room", "new", "work:Vault", "--chamber"},
		"key show":           {"key", "show"},
		"key create":         {"key", "create"},
		"key unlock":         {"key", "unlock"},
		"key accept":         {"key", "accept"},
		"key recovery":       {"key", "recovery"},
		"key link":           {"key", "link"},
		"keys":               {"keys"},
	} {
		if code, _, errOut := run("", args...); code != exit.Usage {
			t.Errorf("%s: exit code %d, want 2: %s", name, code, errOut)
		}
	}
	for _, request := range work.Requests()[before:] {
		if strings.Contains(request, "Vault") {
			t.Errorf("a request names the chamber: %s", request)
		}
	}
	// The status keys of a stone are another thing, and stay.
	must(t, "", "stone", "key", "create", "ops")
	must(t, "", "stone", "keys")
	// A new room is a room.
	made := object(t, must(t, "", "room", "new", "work:Cellar", "--output", "json"))
	if made["chamber"] != false || made["recoveryKey"] != nil {
		t.Errorf("room new: %v", made)
	}
}

// chamberLink turns the link of an invitation into one for a chamber: the
// payload gets the invite secret ("k") as Rune writes it.
func chamberLink(t *testing.T, link string) string {
	t.Helper()
	root, payload, found := strings.Cut(link, invitePrefix)
	if !found {
		t.Fatalf("no invitation: %s", link)
	}
	raw, err := base64.RawURLEncoding.DecodeString(payload)
	if err != nil {
		t.Fatal(err)
	}
	var doc map[string]string
	if err := json.Unmarshal(raw, &doc); err != nil {
		t.Fatal(err)
	}
	doc["k"] = base64.RawURLEncoding.EncodeToString(make([]byte, 32))
	raw, _ = json.Marshal(doc)
	return root + invitePrefix + base64.RawURLEncoding.EncodeToString(raw)
}

// P6 (criterion 10, 9): a link of a chamber registers the account, makes no
// keys and shows no recovery key, ignores the secret and says so; the
// container holds no account key.
func TestAcceptChamberLink(t *testing.T) {
	world(t)
	dir := os.Getenv("TOLK_CONFIG_DIR")
	link := chamberLink(t, strings.TrimSpace(must(t, "", "invite", "jørgen", "--room", "Projects", "--access", "read")))
	code, out, errOut := run("a new passphrase\n", "accept", link, "--stone", "j", "--passphrase-stdin")
	if code != exit.OK {
		t.Fatalf("accept: code %d, %s", code, errOut)
	}
	if strings.Contains(out+errOut, "recovery key") && !strings.Contains(errOut, "It is not the recovery key of a chamber") {
		t.Errorf("a recovery key is shown: %s", errOut)
	}
	if !strings.Contains(errOut, "This link is for a chamber; Tolk does not work with chambers.") {
		t.Errorf("no note about the chamber: %s", errOut)
	}
	other := chamberLink(t, strings.TrimSpace(must(t, "", "invite", "lars", "--room", "Projects", "--access", "read")))
	out = must(t, "a new passphrase\n", "accept", other, "--stone", "l", "--passphrase-stdin", "--output", "json")
	if got := object(t, out); got["recoveryKey"] != nil || got["account"] != "lars" {
		t.Errorf("the JSON of accept: %v", got)
	}
	raw, _ := os.ReadFile(filepath.Join(dir, "config.json"))
	if strings.Contains(string(raw), "accountKey") {
		t.Errorf("the container holds an account key")
	}
	// A plain link has no such note.
	plain := strings.TrimSpace(must(t, "", "invite", "kari", "--room", "Projects", "--access", "read"))
	if _, _, errOut := run("a new passphrase\n", "accept", plain, "--stone", "k", "--passphrase-stdin"); strings.Contains(errOut, "This link is for a chamber") {
		t.Errorf("a note about a chamber for a plain link: %s", errOut)
	}
}

// P7 (criterion 10): the invitation fragment and the grouping of a code,
// with the vectors the deleted e2e package was tested with.
func TestInviteFragmentAndGroupCode(t *testing.T) {
	const link = "#invite=eyJuIjoiR3Vlc3Qgb2YgdGhlIENoYW1iZXIiLCJ0IjoiZEc5clpXNHRiMll0ZEdobExYTjBiMjVsIiwiayI6Im9LR2lvNlNscHFlb3FhcXJySzJ1cjdDeHNyTzB0YmEzdUxtNnU3eTl2cjgifQ"
	read := parseInviteFragment(link)
	if read == nil || read.Name != "Guest of the Chamber" || read.Token != "dG9rZW4tb2YtdGhlLXN0b25l" || !read.Chamber {
		t.Errorf("the link of a chamber: %+v", read)
	}
	// A link of a room, with a name of other letters.
	plain := service.InvitationLink("https://eds.example.com/api/v1", "Åsa <&>", "t")
	if again := parseInviteFragment(plain[strings.Index(plain, invitePrefix):]); again == nil || again.Name != "Åsa <&>" || again.Token != "t" || again.Chamber {
		t.Errorf("a link of a room: %+v", again)
	}
	for _, text := range []string{"#device=abc", "#invite=!!!", "#invite=" + base64.RawURLEncoding.EncodeToString([]byte(`{"n":"x"}`))} {
		if parseInviteFragment(text) != nil {
			t.Errorf("%q was read as an invitation", text)
		}
	}
	account, err := base64.RawURLEncoding.DecodeString("ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8")
	if err != nil {
		t.Fatal(err)
	}
	if got := groupCode(account); got != "EAQS-EIZE-EUTC-OKBJ-FIVS-YLJO-F4YD-CMRT-GQ2T-MNZY-HE5D-WPB5-HY7Q" {
		t.Errorf("the code in groups of four: %s", got)
	}
}

// Criterion 11: the file of a plain room is as it was sent, byte for byte,
// in both directions, and nothing says it is not protected.
func TestPlainRoomContentByteForByte(t *testing.T) {
	world(t)
	content := make([]byte, 3<<20+17)
	for i := range content {
		content[i] = byte(i*31 + i>>8)
	}
	src := filepath.Join(t.TempDir(), "binary.bin")
	if err := os.WriteFile(src, content, 0o600); err != nil {
		t.Fatal(err)
	}
	code, _, errOut := run("", "send", src, "work:Projects/binary.bin")
	if code != exit.OK || strings.Contains(errOut, "not protected") {
		t.Fatalf("send: %d %s", code, errOut)
	}
	out := filepath.Join(t.TempDir(), "back.bin")
	code, _, errOut = run("", "get", "work:Projects/binary.bin", "-o", out)
	if code != exit.OK || strings.Contains(errOut, "not protected") {
		t.Fatalf("get: %d %s", code, errOut)
	}
	back, err := os.ReadFile(out)
	if err != nil || sha256.Sum256(back) != sha256.Sum256(content) {
		t.Errorf("the file came back different: %v, %d bytes of %d", err, len(back), len(content))
	}
	listed := must(t, "", "ls", "work:Projects", "--output", "json")
	if !strings.Contains(listed, `"size": 3145745`) && !strings.Contains(listed, `"size":3145745`) {
		t.Errorf("the size is not that of the content: %s", listed)
	}
}

// Criterion 5 and 13: the help, the man page and the completion say nothing
// of keys of chambers or of making a chamber; the topic on chambers is one
// paragraph which names exit code 7; every verb the help completes is a
// command of run.go; and 'stone key' is still found by the word key.
func TestHelpAndCompletionWithoutChamberKeys(t *testing.T) {
	world(t)
	for _, lang := range []string{"en", "de"} {
		_, all, _ := run("", "--lang", lang, "help", "all")
		_, page, _ := run("", "--lang", lang, "man")
		for name, text := range map[string]string{"help": all, "man": page} {
			for _, word := range []string{"--chamber", "fingerprint", "Fingerabdr", "tolk key", "recovery key of a chamber", "e2e"} {
				if strings.Contains(strings.ToLower(text), strings.ToLower(word)) {
					t.Errorf("%s, %s, still says %q", lang, name, word)
				}
			}
			if !strings.Contains(text, "tolk stone key") {
				t.Errorf("%s, %s: the stone key item is gone", lang, name)
			}
		}
	}
	_, script, _ := run("", "completion", "bash")
	if strings.Contains(script, "--chamber") || strings.Contains(script, "fingerprint") {
		t.Errorf("the completion script names a chamber flag")
	}

	topic := topicOf(helpTopics(), "chambers")
	if topic == nil || len(topic.sections) != 1 || len(topic.sections[0].items) != 1 || topic.sections[0].items[0].kind != helpText ||
		!strings.Contains(topic.sections[0].items[0].text, "exit code 7") {
		t.Errorf("the topic on chambers is not one paragraph with the exit code: %+v", topic)
	}
	if found := topicOf(helpTopics(), "key"); found == nil || found.name != "status" {
		t.Errorf("the word key does not lead to the stone key item: %+v", found)
	}
	if topicOf(helpTopics(), "fingerprint") != nil || topicOf(helpTopics(), "e2e") != nil {
		t.Error("a word of the deleted key help still leads to a topic")
	}

	source, err := os.ReadFile("run.go")
	if err != nil {
		t.Fatal(err)
	}
	verbs := map[string]bool{}
	for _, p := range helpPatterns() {
		for _, verb := range p.positionals[0].literals {
			verbs[verb] = true
		}
	}
	for verb := range verbs {
		if !strings.Contains(string(source), `"`+verb+`"`) {
			t.Errorf("the help completes %q, which run.go does not dispatch", verb)
		}
	}
	for _, word := range []string{"key", "keys"} {
		if verbs[word] {
			t.Errorf("%q is completed as a command", word)
		}
	}
	if verbAliases["keys"] != "" {
		t.Error("the alias keys is still there")
	}
	// Both forms of the status keys work.
	must(t, "", "stone", "key")
	must(t, "", "stone", "keys")
}

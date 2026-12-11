package commands

import (
	"crypto/sha256"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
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

// P5 (criterion 4): there is no key verb (T4 took `room new --chamber` away with `room`).
func TestKeyVerbsAreUnknown(t *testing.T) {
	work, _ := world(t)
	before := len(work.Requests())
	for name, args := range map[string][]string{
		"key show":     {"key", "show"},
		"key create":   {"key", "create"},
		"key unlock":   {"key", "unlock"},
		"key accept":   {"key", "accept"},
		"key recovery": {"key", "recovery"},
		"key link":     {"key", "link"},
		"keys":         {"keys"},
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

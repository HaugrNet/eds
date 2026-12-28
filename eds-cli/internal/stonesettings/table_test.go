package stonesettings

import (
	"encoding/json"
	"os"
	"regexp"
	"sort"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
)

// The documents the table and the hints are kept in step with: the real files of the repository.
const (
	contractPath   = "../../../eds-api/src/main/resources/openapi.json"
	runningPath    = "../../../RUNNING.md"
	propertiesPath = "../../../eds-quarkus/src/main/resources/application.properties"
	poolSizePath   = "../../../eds-core/src/main/java/net/haugr/eds/core/stream/PoolSize.java"
)

func read(t *testing.T, path string) string {
	t.Helper()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	return string(data)
}

// contractSettings are the key and default of every row of "Standard settings" in the description of the /settings operation of the
// contract, which is JSON-parsed first. An empty default is written as two backticks and read as the empty string.
func contractSettings(t *testing.T) map[string]string {
	t.Helper()
	var contract struct {
		Paths map[string]map[string]struct {
			Description string `json:"description"`
		} `json:"paths"`
	}
	if err := json.Unmarshal([]byte(read(t, contractPath)), &contract); err != nil {
		t.Fatal(err)
	}
	description := contract.Paths["/settings"]["post"].Description
	_, after, found := strings.Cut(description, "**Standard settings:**")
	if !found {
		t.Fatal("the contract has no table of standard settings")
	}
	rows := regexp.MustCompile("^\\| `([^`]+)` \\| `([^`]*)` \\|")
	out := map[string]string{}
	for _, line := range strings.Split(after, "\n") {
		if m := rows.FindStringSubmatch(line); m != nil {
			out[m[1]] = m[2]
		}
		if strings.HasPrefix(line, "**") {
			break
		}
	}
	return out
}

// 1: the keys of the table, with eds.is.ready, are the keys of the contract, and every default is the contract's.
func TestSettingsTableMatchesTheContract(t *testing.T) {
	contract := contractSettings(t)
	if len(contract) < 40 {
		t.Fatalf("only %d rows read from the contract: the parsing is broken", len(contract))
	}
	table := map[string]string{isReady: contract[isReady]}
	for _, s := range Table() {
		if _, dup := table[s.Key]; dup {
			t.Errorf("%s is twice in the table", s.Key)
		}
		table[s.Key] = s.Default
		want, ok := contract[s.Key]
		if !ok {
			t.Errorf("%s is in the table but not in the contract", s.Key)
		} else if want != s.Default {
			t.Errorf("%s: the table has the default %q, the contract %q", s.Key, s.Default, want)
		}
	}
	for key := range contract {
		if _, ok := table[key]; !ok {
			t.Errorf("%s is in the contract and not in the table: add a row (Tolk shows it read-only meanwhile)", key)
		}
	}
	if _, ok := Find(isReady); ok || !IsInternal(isReady) {
		t.Error("eds.is.ready is in the table, or is not internal")
	}
}

// 2: every row has a kind, an effect and a group; the enums are the four algorithms; the rows of effect new are those the contract text
// names as counting later.
func TestTableRows(t *testing.T) {
	kinds := map[Kind]bool{Int: true, Bool: true, Enum: true, Text: true}
	effects := map[Effect]bool{Live: true, New: true}
	groups := map[Group]bool{Crypto: true, Sessions: true, Logins: true, Invitations: true, Streams: true, Data: true, Status: true, Other: true}
	var enums, later []string
	for _, s := range Table() {
		if !kinds[s.Kind] || !effects[s.Effect] || !groups[s.Group] {
			t.Errorf("%s: kind %q, effect %q, group %q", s.Key, s.Kind, s.Effect, s.Group)
		}
		if s.Kind == Enum {
			enums = append(enums, s.Key)
		}
		if s.Effect == New {
			later = append(later, s.Key)
		}
	}
	wantEnums := []string{"eds.crypto.asymmetric.algorithm", "eds.crypto.hash.algorithm", "eds.crypto.pbe.algorithm", "eds.crypto.symmetric.algorithm", "eds.sanity.check.frequency"}
	sort.Strings(enums)
	if strings.Join(enums, " ") != strings.Join(wantEnums, " ") {
		t.Errorf("the enums: %v", enums)
	}
	// The contract's own words: "used for content written after a change" (the read batch), "applies from a Circle's next rotation
	// on", "only to a passphrase chosen afterwards" (the floors), "Iterations for deriving keys from new passphrases", and the
	// algorithms for what is made after the change.
	wantLater := []string{
		"eds.circle.secret.rotation.days", "eds.crypto.asymmetric.algorithm", "eds.crypto.hash.algorithm", "eds.crypto.pbe.algorithm",
		"eds.crypto.pbe.iterations", "eds.crypto.symmetric.algorithm", "eds.passphrase.min.entropy.bits", "eds.passphrase.min.length",
		"eds.stream.read.batch.size",
	}
	sort.Strings(later)
	if strings.Join(later, " ") != strings.Join(wantLater, " ") {
		t.Errorf("the rows of effect new: %v", later)
	}
}

// 11: the care marks are rows of the table; only the name and the CORS origins may be empty.
func TestCareMarksAndEmpty(t *testing.T) {
	for _, c := range []struct {
		key, value string
		care       Care
	}{
		{"eds.show.trustees", "true", Weakens}, {"eds.show.trustees", "false", NoCare},
		{"eds.show.all.circles", "true", Weakens}, {"eds.auth.max.failed.attempts", "0", Weakens}, {"eds.auth.max.failed.attempts", "5", NoCare},
		{"eds.auth.delay.base.millis", "0", Weakens}, {"eds.recovery.enabled", "false", Weakens}, {"eds.recovery.enabled", "true", NoCare},
		{"eds.auth.passphrase.wait.millis", "0", Lockout}, {"eds.auth.concurrent.passphrases", "1", Lockout}, {"eds.auth.concurrent.passphrases", "0", Lockout},
		{"eds.auth.concurrent.passphrases", "4", NoCare}, {"eds.stream.max.downloads", "0", NoCare}, {"eds.unknown", "0", NoCare},
	} {
		if got := CareOf(c.key, c.value); got != c.care {
			t.Errorf("CareOf(%s, %s) = %q, want %q", c.key, c.value, got, c.care)
		}
	}
	for _, s := range Table() {
		got := Valid(s.Key, "", nil)
		if empty := AllowsEmpty(s.Key); empty != (got == "") {
			t.Errorf("%s: AllowsEmpty %v but the empty value gives %q", s.Key, empty, got)
		}
	}
	if !AllowsEmpty("eds.stone.name") || !AllowsEmpty("eds.cors.value") {
		t.Error("the name and the CORS origins can not be cleared")
	}
}

// 16: a value is checked by its kind, and by what the stone offers; the range is not checked here.
func TestValid(t *testing.T) {
	i18n.Set("en")
	algorithms := []string{"SHA_384", "SHA_512"}
	for _, c := range []struct {
		what, key, value string
		allowed          []string
		fine             bool
	}{
		{"a number", "eds.stream.max.downloads", "23", nil, true},
		{"a number out of any range", "eds.stream.max.downloads", "1001", nil, true},
		{"a letter in a number", "eds.stream.max.downloads", "2x", nil, false},
		{"a sign in a number", "eds.stream.max.downloads", "-1", nil, false},
		{"true", "eds.recovery.enabled", "true", nil, true},
		{"maybe", "eds.recovery.enabled", "maybe", nil, false},
		{"one of the offered", "eds.crypto.hash.algorithm", "SHA_384", algorithms, true},
		{"not one of the offered", "eds.crypto.hash.algorithm", "MD5", algorithms, false},
		{"a text", "eds.stone.name", "flow-stone", nil, true},
		{"256 characters", "eds.stone.name", strings.Repeat("ä", 256), nil, true},
		{"257 characters", "eds.stone.name", strings.Repeat("ä", 257), nil, false},
		{"empty name", "eds.stone.name", "", nil, true},
		{"empty number", "eds.stream.max.downloads", "", nil, false},
		{"a custom key", "my.own", "anything", nil, true},
	} {
		if got := Valid(c.key, c.value, c.allowed); (got == "") != c.fine {
			t.Errorf("%s: %q", c.what, got)
		}
	}
}

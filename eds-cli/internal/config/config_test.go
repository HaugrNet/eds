package config

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
)

func TestSealOpen(t *testing.T) {
	defer UseIterationsForTests(1000)()
	c := NewContainer()
	c.Default = "work"
	c.Stones["work"] = Stone{URL: "https://eds.example.com/api/v1", Account: "kim", Passphrase: "correct horse battery staple"}
	c.Groups["announce"] = []string{"work:general"}

	sealed, err := Seal(c, "container passphrase", 1000)
	if err != nil {
		t.Fatal(err)
	}
	got, err := Open(sealed, "container passphrase")
	if err != nil {
		t.Fatal(err)
	}
	if !reflect.DeepEqual(got, c) {
		t.Errorf("got %+v, want %+v", got, c)
	}
	if _, err := Open(sealed, "wrong"); !errors.Is(err, ErrPassphrase) {
		t.Errorf("wrong passphrase: got %v, want ErrPassphrase", err)
	}
	sealed.Data[0] ^= 1
	if _, err := Open(sealed, "container passphrase"); !errors.Is(err, ErrPassphrase) {
		t.Errorf("tampered data: got %v, want ErrPassphrase", err)
	}
	if _, err := Open(nil, "x"); !errors.Is(err, ErrNoContainer) {
		t.Errorf("no container: got %v", err)
	}
}

func TestLoadSave(t *testing.T) {
	defer UseIterationsForTests(1000)()
	t.Setenv(EnvDir, t.TempDir())
	f, err := Load()
	if err != nil {
		t.Fatal(err)
	}
	if !reflect.DeepEqual(f.UI, DefaultUI()) || f.Container != nil {
		t.Errorf("defaults: %+v", f)
	}
	f.UI.Language = "de"
	f.Container, _ = Seal(NewContainer(), "p", 1000)
	if err := Save(f); err != nil {
		t.Fatal(err)
	}
	path, _ := Path()
	info, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	if info.Mode().Perm() != 0o600 {
		t.Errorf("mode %v, want 0600", info.Mode().Perm())
	}
	g, err := Load()
	if err != nil {
		t.Fatal(err)
	}
	if g.UI.Language != "de" || g.Container == nil {
		t.Errorf("loaded %+v", g)
	}
	data, _ := os.ReadFile(path)
	if string(data) == "" || containsAny(string(data), "example.com", "passphrase\"") {
		t.Errorf("config leaks: %s", data)
	}
}

// P5: a config written by a Tolk with an interactive mode holds the settings
// of its panes: it loads, and they are gone at the next save.
func TestOldContainerWithPaneSettingsLoads(t *testing.T) {
	t.Setenv(EnvDir, t.TempDir())
	path, err := Path()
	if err != nil {
		t.Fatal(err)
	}
	old := `{"ui": {"language": "de", "bell": true, "present": false, "layout": "chat-only",
		"layoutTree": {"pane": "chat"}, "layoutAway": {"files": {"pane": "files"}}}}`
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, []byte(old), 0o600); err != nil {
		t.Fatal(err)
	}
	loaded, err := Load()
	if err != nil || loaded.UI.Language != "de" {
		t.Fatalf("a config with the settings of the panes: %+v, %v", loaded, err)
	}
	if err := Save(loaded); err != nil {
		t.Fatal(err)
	}
	saved, _ := os.ReadFile(path)
	for _, word := range []string{"bell", "present", "layout"} {
		if strings.Contains(string(saved), word) {
			t.Errorf("the config still holds %q after a save: %s", word, saved)
		}
	}
}

func TestIterationsFloor(t *testing.T) {
	// The other tests lower the count; here the real rule applies.
	defer UseIterationsForTests(Iterations)()
	if NewIterations() != Iterations {
		t.Fatalf("a new container gets %d iterations", NewIterations())
	}
	if _, err := Seal(NewContainer(), "p", 1000); !errors.Is(err, ErrWeakKDF) {
		t.Errorf("sealing with 1000 iterations: %v", err)
	}
	// A container which a weaker count made isn't opened: its file could have
	// been changed to make guessing cheap, or it was made by a test build.
	weak := &Sealed{Version: 1, KDF: kdfName, Iterations: 1, Salt: make([]byte, 16), Nonce: make([]byte, 12), Data: []byte("x")}
	if _, err := Open(weak, "p"); !errors.Is(err, ErrWeakKDF) {
		t.Errorf("opening with 1 iteration: %v", err)
	}
	// An environment variable doesn't change the count.
	t.Setenv("TOLK_KDF_ITERATIONS", "1")
	if NewIterations() != Iterations {
		t.Error("the environment lowered the iteration count")
	}
	restore := UseIterationsForTests(10)
	if NewIterations() != 10 {
		t.Error("the test hook didn't lower the count")
	}
	restore()
	if NewIterations() != Iterations {
		t.Error("the test hook wasn't undone")
	}
}

// R9-TOLK-5 c: the container file is writable by whoever writes the config
// directory. A nonce of another length than 12 made gcm.Open panic, and a huge
// iteration count made every command spin on the key derivation.
func TestOpenRefusesWhatTheFileCannotBeTrusted(t *testing.T) {
	defer UseIterationsForTests(1000)()
	sealed, err := Seal(NewContainer(), "p", 1000)
	if err != nil {
		t.Fatal(err)
	}
	for _, n := range []int{0, 11, 13, 16} {
		bad := *sealed
		bad.Nonce = make([]byte, n)
		got, err := Open(&bad, "p")
		if err == nil || got != nil || errors.Is(err, ErrPassphrase) {
			t.Errorf("a nonce of %d bytes: %v", n, err)
		}
	}
	bad := *sealed
	bad.Nonce = nil
	if _, err := Open(&bad, "p"); err == nil {
		t.Error("a missing nonce opened")
	}
	// The ceiling is checked before the key is derived: this returns at once.
	for _, n := range []int{MaxIterations + 1, 1 << 40} {
		huge := *sealed
		huge.Iterations = n
		if _, err := Open(&huge, "p"); !errors.Is(err, ErrCostlyKDF) || errors.Is(err, ErrWeakKDF) {
			t.Errorf("%d iterations: %v", n, err)
		}
	}
	if MaxIterations != 10_000_000 || MaxIterations < 10*Iterations {
		t.Errorf("the ceiling %d is not well above what a product writes, %d", MaxIterations, Iterations)
	}
}

// R9-TOLK-5 c, T6h3: the container format is unchanged: what Seal writes has a
// 12 byte nonce and the version 1 fields, goes through JSON and opens.
func TestSealedFormatIsUnchanged(t *testing.T) {
	defer UseIterationsForTests(1000)()
	sealed, err := Seal(NewContainer(), "p", 1000)
	if err != nil {
		t.Fatal(err)
	}
	raw, err := json.Marshal(sealed)
	if err != nil {
		t.Fatal(err)
	}
	var again Sealed
	if err := json.Unmarshal(raw, &again); err != nil {
		t.Fatal(err)
	}
	if len(again.Nonce) != 12 || again.Iterations != 1000 {
		t.Fatalf("the format changed: %s", raw)
	}
	if _, err := Open(&again, "p"); err != nil {
		t.Errorf("a container of the old format: %v", err)
	}
}

func containsAny(s string, subs ...string) bool {
	for _, sub := range subs {
		for i := 0; i+len(sub) <= len(s); i++ {
			if s[i:i+len(sub)] == sub {
				return true
			}
		}
	}
	return false
}

// Criterion 9 (T2): a container which an earlier Tolk wrote, with the account
// key for chambers in a stone's entry, still opens, and what is written of it
// again has no account key.
func TestOldAccountKeyIsDropped(t *testing.T) {
	defer UseIterationsForTests(1000)()
	plain := `{"default":"work","stones":{"work":{"url":"https://eds.example.com/api/v1","account":"kim","passphrase":"p","accountKey":"c2VjcmV0LWFjY291bnQta2V5LW9mLW9sZA=="}},"groups":{}}`
	salt, nonce := make([]byte, 16), make([]byte, 12)
	gcm, err := newGCM("container passphrase", salt, 1000)
	if err != nil {
		t.Fatal(err)
	}
	sealed := &Sealed{Version: 1, KDF: kdfName, Iterations: 1000, Salt: salt, Nonce: nonce, Data: gcm.Seal(nil, nonce, []byte(plain), []byte(aad))}
	opened, err := Open(sealed, "container passphrase")
	if err != nil || opened.Stones["work"].Account != "kim" {
		t.Fatalf("the old container: %v, %+v", err, opened)
	}
	again, err := json.Marshal(opened)
	if err != nil || strings.Contains(string(again), "accountKey") || strings.Contains(string(again), "c2VjcmV0") {
		t.Errorf("the account key is still written: %v, %s", err, again)
	}
}

package config

import (
	"encoding/json"
	"errors"
	"os"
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
	// A config from before a setting existed keeps the setting's default:
	// the person is shown as online, unless they chose not to be.
	if err := os.WriteFile(path, []byte(`{"ui": {"language": "de"}}`), 0o600); err != nil {
		t.Fatal(err)
	}
	if old, err := Load(); err != nil || !old.UI.Present || old.UI.Language != "de" {
		t.Errorf("a config without \"present\": %+v, %v", old, err)
	}
	g.UI.Present = false
	if err := Save(g); err != nil {
		t.Fatal(err)
	}
	if chosen, err := Load(); err != nil || chosen.UI.Present {
		t.Errorf("\"present\" switched off: %+v, %v", chosen, err)
	}
	data, _ := os.ReadFile(path)
	if string(data) == "" || containsAny(string(data), "example.com", "passphrase\"") {
		t.Errorf("config leaks: %s", data)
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

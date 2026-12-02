package strength

import (
	"bytes"
	"math"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
)

func violations(r Result) []Violation { return r.Violations }

func TestEmpty(t *testing.T) {
	if r := Default().Verify(nil); !slices.Equal(violations(r), []Violation{Empty}) {
		t.Errorf("nil: %v", r)
	}
	if r := Check(""); r.Acceptable() {
		t.Error("an empty passphrase is accepted")
	}
}

func TestRejected(t *testing.T) {
	for _, c := range []struct {
		secret string
		has    []Violation
		below  float64
	}{
		{"q7#Lm2!xZp9@", []Violation{TooShort}, 128},
		{"password", []Violation{Blocklisted}, 16},
		{"P@ssW0rd", []Violation{Blocklisted}, 20},
		{"a", []Violation{TooShort, LowEntropy}, 10},
		{"Password123456!!!!", []Violation{LowEntropy}, 50},
		{"abcXYZ123abcXYZ123abcXYZ123abcXYZ123", []Violation{LowEntropy}, 60},
		{"abcdefghijklmnopqrstuvwxyz0123456789", []Violation{LowEntropy}, 40},
		{"qwertzuiopasdfghjklmnbvcxy", []Violation{LowEntropy}, 50},
		{"llabtooffenihsnus", []Violation{LowEntropy}, 30},
		{"sunflowerpianos", []Violation{LowEntropy}, 128},
		{"tolktolktolktolktolk", []Violation{LowEntropy}, 128},
	} {
		r := Check(c.secret)
		if r.Acceptable() || r.Bits >= c.below {
			t.Errorf("%q: acceptable %v, %.1f bits (below %.0f expected)", c.secret, r.Acceptable(), r.Bits, c.below)
		}
		for _, want := range c.has {
			if !slices.Contains(r.Violations, want) {
				t.Errorf("%q: %v lacks %q", c.secret, r.Violations, want)
			}
		}
	}
}

func TestAccepted(t *testing.T) {
	for _, secret := range []string{
		"Ferry-Lantern-Quietly-Orbits-Vintage-Pebble",
		"Grüße aus Kopenhagen, wo Möwen über Hafenkränen kreisen",
		"q7#Lm2!xZp9@Rk4$wV8&nB5^",
	} {
		if r := Check(secret); !r.Acceptable() || r.Binary {
			t.Errorf("%q: %v, %.1f bits", secret, r.Violations, r.Bits)
		}
	}
}

func TestBinary(t *testing.T) {
	zero := Default().Verify(make([]byte, 64))
	if !zero.Binary || zero.Acceptable() || zero.Bits >= 20 {
		t.Errorf("zero key: %+v", zero)
	}
	key := make([]byte, 32)
	for i := range key {
		key[i] = byte(i*7 + 3)
	}
	key[0], key[1] = 0x00, 0xff // not UTF-8, and a control character
	if r := Default().Verify(key); !r.Binary {
		t.Errorf("a key with a control character is text: %+v", r)
	}
	control := Default().Verify([]byte("Ferry-Lantern\x01Quietly-Orbits-Vintage"))
	if !control.Binary {
		t.Error("text with a control character is read as text")
	}
}

func TestContext(t *testing.T) {
	secret := []byte("KimJensenKimJensen2026")
	without := Default().Verify(secret)
	with := Default().Verify(secret, "kim", "jensen", " ", "x")
	if with.Bits >= without.Bits || with.Bits >= 50 {
		t.Errorf("context: %.1f with, %.1f without", with.Bits, without.Bits)
	}
	if r := Default().Verify([]byte("Account.Name.Example"), "account.name.example"); !slices.Contains(r.Violations, Blocklisted) {
		t.Errorf("the whole context term: %v", r.Violations)
	}
}

func TestCapitalsAndBlocklist(t *testing.T) {
	custom := New([]string{"rumpelstilzchen", "# comment", " ", "ab"})
	first := custom.Verify([]byte("Rumpelstilzchen")).Bits
	within := custom.Verify([]byte("rumpelStilzchen")).Bits
	two := custom.Verify([]byte("RumpelStilzchen")).Bits
	if within <= first || two <= first {
		t.Errorf("capitals: %.2f, %.2f, %.2f", first, within, two)
	}
	if all := custom.Verify([]byte("RUMPELSTILZCHEN")).Bits; math.Abs(all-first) > 1e-6 {
		t.Errorf("all capitals: %.2f against %.2f", all, first)
	}
	if custom.Verify([]byte("rumpelstilz")).Bits <= custom.Verify([]byte("rumpelstilzchen")).Bits {
		t.Error("a part of an entry is as cheap as the entry")
	}
	if r := custom.Verify([]byte("password")); slices.Contains(r.Violations, Blocklisted) {
		t.Error("a custom blocklist still holds the bundled entries")
	}
	if r := Check("ZXQJVKWPBGMFHDY"); !slices.Equal(r.Violations, violations(Check("zxqjvkwpbgmfhdy"))) {
		t.Errorf("upper case: %v", r)
	}
}

func TestLongInputIsRatedByItsPrefix(t *testing.T) {
	long := strings.Repeat("a", 2000) + "q7#Lm2!xZp9@Rk4$wV8&nB5^"
	if r := Check(long); r.Acceptable() {
		t.Errorf("a long secret with a weak start: %v", r)
	}
}

func TestInputIsNotModified(t *testing.T) {
	secret := []byte("Ferry-Lantern-Quietly-Orbits-Vintage-Pebble")
	copied := bytes.Clone(secret)
	Default().Verify(secret)
	if !bytes.Equal(copied, secret) {
		t.Error("the secret was changed")
	}
}

// The blocklist is a copy of the stone's; they must say the same.
func TestBlocklistIsTheStones(t *testing.T) {
	stone, err := os.ReadFile(filepath.Join("..", "..", "..", "eds-core", "src", "main", "resources",
		"net", "haugr", "eds", "core", "jce", "entropy-blocklist.txt"))
	if err != nil {
		t.Skipf("the stone's blocklist isn't here: %v", err)
	}
	if string(stone) != bundledBlocklist {
		t.Error("strength/blocklist.txt differs from eds-core's entropy-blocklist.txt: copy it again")
	}
}

// The default bars are the stone's defaults, and the stone's MasterKey source
// keeps its 128 bits; the Java constants and the settings say so, and this
// keeps the Go port in step with them.
func TestBarsAreTheStones(t *testing.T) {
	root := filepath.Join("..", "..", "..", "eds-core", "src", "main", "java", "net", "haugr", "eds", "core")
	setting, err := os.ReadFile(filepath.Join(root, "enums", "StandardSetting.java"))
	if err != nil {
		t.Skipf("the stone's settings aren't here: %v", err)
	}
	if !strings.Contains(string(setting), `("eds.passphrase.min.length", "15")`) || MinimumLength != 15 {
		t.Errorf("the default minimum length of the stone is not %d", MinimumLength)
	}
	if !strings.Contains(string(setting), `("eds.passphrase.min.entropy.bits", "64")`) || MinimumBits != 64.0 {
		t.Errorf("the default minimum entropy of the stone is not %.0f", MinimumBits)
	}
	verifier, err := os.ReadFile(filepath.Join(root, "jce", "EntropyVerifier.java"))
	if err != nil {
		t.Skipf("the stone's verifier isn't here: %v", err)
	}
	if !strings.Contains(string(verifier), "MINIMUM_LENGTH = 15;") || !strings.Contains(string(verifier), "MINIMUM_ENTROPY_BITS = 128.0;") {
		t.Error("the MasterKey bars of the stone's EntropyVerifier are not 15 and 128 any more")
	}
}

func TestTheFloorOfAnAccount(t *testing.T) {
	const fifteen = "hdkxzvbmtpjwrfy"
	if r := Check(fifteen); !r.Acceptable() {
		t.Errorf("15 random letters: %v, %.1f bits", r.Violations, r.Bits)
	}
	if r := Check(fifteen[1:]); !slices.Equal(r.Violations, []Violation{TooShort}) {
		t.Errorf("14 random letters: %v", r.Violations)
	}
	if r := Default().VerifyWith([]byte(fifteen), 15, 128); !slices.Equal(r.Violations, []Violation{LowEntropy}) {
		t.Errorf("15 random letters at 128 bits: %v", r.Violations)
	}
	if r := Default().VerifyWith([]byte(fifteen), 16, 64); !slices.Equal(r.Violations, []Violation{TooShort}) {
		t.Errorf("15 random letters at 16 symbols: %v", r.Violations)
	}
}

// Invisible characters and marks count for nothing, neither for the length
// nor for the estimate, as on the stone.
func TestOnlyTheVisibleSymbolsCount(t *testing.T) {
	for _, secret := range []string{
		"p\u034Fa\u034Fs\u034Fs\u034Fw\u034Fo\u034Fr\u034Fd\u034F",
		"x\u200By\u200Bz\u200Bw\u200Bq\u200Bp\u200Br\u200Bs",
		"h\uFE0Fd\uFE0Fk\uFE0Fx\uFE0Fz\uFE0Fv\uFE0Fb\uFE0Fm",
		"hdkxzvb\u2800\u2800\u2800\u2800\u2800\u2800\u2800\u2800\u3164",
		"p\u0303a\u0303s\u0303s\u0303w\u0303o\u0303r\u0303d\u0303",
		"hdkxzvbm\u20DD\u20DD\u20DD\u20DD\u20DD\u20DD\u20DD",
	} {
		r := Check(secret)
		if !slices.Contains(r.Violations, TooShort) || !slices.Contains(r.Violations, LowEntropy) {
			t.Errorf("%q: %v, %.1f bits", secret, r.Violations, r.Bits)
		}
	}
	if r := Default().VerifyWith([]byte("p\u034Fa\u034Fs\u034Fs\u034Fw\u034Fo\u034Fr\u034Fd"), 15, 128); !slices.Contains(r.Violations, Blocklisted) {
		t.Errorf("a word with invisible characters is the word: %v", r.Violations)
	}
}

// Walks from key to touching key, and parts which repeat another a key to the side.
func TestKeyboardWalks(t *testing.T) {
	for _, secret := range []string{"1q2w3e4r5t6y7u8i9o0p", "q1w2e3r4t5y6u7i8o9p0", "1qaz2wsx3edc4rfv5tgb", "zaq12wsxcde34rfvbgt5",
		"!QAZ2wsx#EDC4rfv%TGB", "1qazxsw23edcvfr45tgb", "qazwsxedcrfvtgbyhnujm", "poiuytrewqlkjhgfdsamnbvc"} {
		if r := Check(secret); !slices.Contains(r.Violations, LowEntropy) {
			t.Errorf("%q: %v, %.1f bits", secret, r.Violations, r.Bits)
		}
	}
}

// One part said again counts as long as the part.
func TestARepeatedPartCountsAsThePart(t *testing.T) {
	for _, secret := range []string{"Tr0ub4dor&3Tr0ub4dor&3", "hdkxzvbmhdkxzvbmhdk", "q7#Lm2!xZp9@q7#Lm2!xZp9@q7#Lm2!xZp9@"} {
		if r := Check(secret); !slices.Contains(r.Violations, TooShort) {
			t.Errorf("%q: %v", secret, r.Violations)
		}
	}
	const fifteen = "hdkxzvbmtpjwrfy"
	if r := Check(fifteen + fifteen); slices.Contains(r.Violations, TooShort) {
		t.Errorf("a long part twice: %v", r.Violations)
	}
	if r := Check(fifteen + "hd"); slices.Contains(r.Violations, TooShort) {
		t.Errorf("the end repeats the start: %v", r.Violations)
	}
}

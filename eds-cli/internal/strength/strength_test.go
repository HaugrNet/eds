package strength

import (
	"bytes"
	"math"
	"math/rand/v2"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"testing"
	"time"
	"unicode/utf8"
)

// The fixed Unicode data is a copy of the stone's; they must say the same.
func TestFixedUnicodeIsTheStones(t *testing.T) {
	stone, err := os.ReadFile(filepath.Join("..", "..", "..", "eds-core", "src", "main", "resources",
		"net", "haugr", "eds", "core", "jce", "fixed-unicode.txt"))
	if err != nil {
		t.Fatalf("the stone's fixed Unicode data isn't here: %v", err)
	}
	if string(stone) != fixedUnicode {
		t.Error("strength/fixed-unicode.txt differs from eds-core's fixed-unicode.txt: copy it again")
	}
}

// The test vectors of the stone: Tolk rates each as the stone does.
func TestTheVectorsOfTheStone(t *testing.T) {
	data, err := os.ReadFile(filepath.Join("..", "..", "..", "eds-core", "src", "test", "resources",
		"net", "haugr", "eds", "core", "jce", "entropy-vectors.txt"))
	if err != nil {
		t.Fatalf("the stone's test vectors aren't here: %v", err)
	}
	names := map[Violation]string{Empty: "EMPTY", TooShort: "TOO_SHORT", TooFewDistinct: "TOO_FEW_DISTINCT",
		Blocklisted: "BLOCKLISTED", LowEntropy: "INSUFFICIENT_ENTROPY"}
	order := []Violation{Empty, TooShort, TooFewDistinct, Blocklisted, LowEntropy}
	vectors := 0
	for _, line := range strings.Split(string(data), "\n") {
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		columns := strings.Split(line, "\t")
		if len(columns) != 6 {
			t.Fatalf("a vector has %d columns: %q", len(columns), line)
		}
		minLength, _ := strconv.Atoi(columns[2])
		minBits, _ := strconv.ParseFloat(columns[3], 64)
		bits, _ := strconv.ParseFloat(columns[4], 64)
		var context []string
		if columns[1] != "-" {
			context = strings.Split(columns[1], "|")
		}
		r := Default().VerifyWith(unescape(t, columns[0]), minLength, minBits, context...)
		var found []string
		for _, v := range order {
			if slices.Contains(r.Violations, v) {
				found = append(found, names[v])
			}
		}
		got := strings.Join(found, ",")
		if got == "" {
			got = "-"
		}
		if math.Abs(r.Bits-bits) > 0.0001 || got != columns[5] {
			t.Errorf("%q: %.4f bits, %s; the stone: %s bits, %s", columns[0], r.Bits, got, columns[4], columns[5])
		}
		vectors++
	}
	if vectors < 50 {
		t.Errorf("only %d vectors", vectors)
	}
}

// unescape reads a secret of the vectors: \u{hex} a code point, \x{hex} a raw
// byte, \\ a backslash.
func unescape(t *testing.T, escaped string) []byte {
	var out []byte
	for i := 0; i < len(escaped); {
		switch {
		case strings.HasPrefix(escaped[i:], `\\`):
			out = append(out, '\\')
			i += 2
		case strings.HasPrefix(escaped[i:], `\u{`) || strings.HasPrefix(escaped[i:], `\x{`):
			end := i + strings.IndexByte(escaped[i:], '}')
			value, err := strconv.ParseUint(escaped[i+3:end], 16, 32)
			if err != nil {
				t.Fatalf("a bad escape in %q", escaped)
			}
			if escaped[i+1] == 'x' {
				out = append(out, byte(value))
			} else {
				out = utf8.AppendRune(out, rune(value))
			}
			i = end + 1
		default:
			out = append(out, escaped[i])
			i++
		}
	}
	return out
}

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
	// Valid UTF-8 is text, and its control characters count for nothing.
	zero := Default().Verify(make([]byte, 64))
	if zero.Binary || zero.Acceptable() || zero.Bits >= 20 {
		t.Errorf("zero key: %+v", zero)
	}
	key := make([]byte, 32)
	for i := range key {
		key[i] = byte(i*7 + 3)
	}
	key[0], key[1] = 0x00, 0xff // not UTF-8
	if r := Default().Verify(key); !r.Binary {
		t.Errorf("a key which is no UTF-8 is text: %+v", r)
	}
	for _, weak := range []string{"qwertyuiopasdfghjkl\t", "monkeydragonshadow\n", "1qaz2wsx3edc4rfv\r\n"} {
		if r := Check(weak); r.Binary || r.Acceptable() {
			t.Errorf("%q: a control character changed the rating: %+v", weak, r)
		}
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

// Capitals at random in a part which repeats: every part, of any length, pays
// for its capitals.
func TestTheLongestTextInRandomCaseIsFast(t *testing.T) {
	for _, text := range []string{
		strings.Repeat("a", maxAnalysed),
		strings.Repeat("rt", maxAnalysed),
		"-_-_.." + strings.Repeat("df", maxAnalysed),
	} {
		random := rand.New(rand.NewPCG(11, 0)) // the same capitals in every run
		secret := []byte(text[:maxAnalysed])
		for i := range secret {
			if random.IntN(2) == 1 {
				secret[i] = bytes.ToUpper(secret[i : i+1])[0]
			}
		}
		start := time.Now()
		Default().Verify(secret)
		if spent := time.Since(start); spent > 2*time.Second {
			t.Errorf("%q...: the estimate took %v", text[:8], spent)
		}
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

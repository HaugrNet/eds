// Package strength decides whether a secret which a person chose is strong
// enough, by the floor the stone sets for the passphrase of an account: by
// default at least 15 symbols and an estimated 64 bits of entropy (a Stone
// Administrator may raise both; the MasterKey source of a stone needs 128
// bits, which a person's passphrase here does not), the estimate being a
// conservative one (the cheapest way an attacker who knows the common
// patterns would guess it: repeats, sequences, keyboard runs, dictionary
// words with their capitals and leetspeak, else the symbols one by one). It
// is a port of EDS's EntropyVerifier and rates the same secrets the same way;
// the blocklist is a copy of the stone's, which a test keeps in step.
//
// A passed check doesn't prove a secret random; it only rejects the secrets
// which are demonstrably weak.
package strength

import (
	_ "embed"
	"math"
	"strings"
	"unicode"
	"unicode/utf8"
)

const (
	// MinimumLength is the default least number of symbols (NIST SP 800-63B),
	// the stone's eds.passphrase.min.length.
	MinimumLength = 15
	// MinimumBits is the default least estimated entropy, the stone's
	// eds.passphrase.min.entropy.bits.
	MinimumBits = 64.0
	// maxAnalysed bounds the cost: only the first symbols are analysed, so a
	// secret is never rated higher than its prefix warrants.
	maxAnalysed = 512

	minPattern  = 3
	minKeyboard = 4
	minWord     = 4
	maxStep     = 2

	reversedBits = 1.0
	leetBits     = 1.0

	poolLower    = 26
	poolUpper    = 26
	poolDigits   = 10
	poolSymbols  = 33
	poolNonASCII = 32
)

//go:embed blocklist.txt
var bundledBlocklist string

// Violation is a reason why a secret is refused.
type Violation string

// The reasons.
const (
	Empty       Violation = "empty"
	TooShort    Violation = "too short"
	Blocklisted Violation = "blocklisted"
	LowEntropy  Violation = "insufficient entropy"
)

// keyboardRows are the rows of a US, a German and a French keyboard.
const keyboardRows = "1234567890 qwertyuiop asdfghjkl zxcvbnm qwertzuiop yxcvbnm azertyuiop qsdfghjklm wxcvbn"

// Result is what a check found.
type Result struct {
	Bits       float64
	Binary     bool
	Violations []Violation
}

// Acceptable reports whether the secret meets every rule.
func (r Result) Acceptable() bool { return len(r.Violations) == 0 }

var leet = map[rune]rune{
	'4': 'a', '@': 'a', '8': 'b', '(': 'c', '3': 'e', '6': 'g', '1': 'i', '!': 'i',
	'0': 'o', '5': 's', '$': 's', '7': 't', '+': 't', '2': 'z',
}

type node struct {
	children map[rune]*node
	terminal bool
}

type trie struct {
	root *node
	size int
}

func newTrie() *trie { return &trie{root: &node{children: map[rune]*node{}}} }

func (t *trie) add(word []rune) bool {
	n := t.root
	for _, r := range word {
		next := n.children[r]
		if next == nil {
			next = &node{children: map[rune]*node{}}
			n.children[r] = next
		}
		n = next
	}
	added := !n.terminal
	n.terminal = true
	if added {
		t.size++
	}
	return added
}

func (t *trie) contains(word []rune) bool {
	n := t.root
	for i := 0; i < len(word) && n != nil; i++ {
		n = n.children[word[i]]
	}
	return n != nil && n.terminal
}

// Verifier checks secrets against a blocklist.
type Verifier struct {
	words, reversed *trie
	count           int
}

var (
	keyboardPatterns [][]rune
	keyboardBitsCost float64
	sequenceBits     = log2(2*maxStep + 1)
	bundled          = New(strings.Split(bundledBlocklist, "\n"))
)

func init() {
	symbols := 0
	for _, row := range strings.Fields(keyboardRows) {
		forward := []rune(row)
		keyboardPatterns = append(keyboardPatterns, forward, reverse(forward))
		symbols += 2 * len(forward)
	}
	keyboardBitsCost = log2(float64(symbols))
}

// Default is the verifier with the blocklist bundled with Tolk.
func Default() *Verifier { return bundled }

// New makes a verifier with the given blocklist: one entry per line, empty
// lines and lines starting with '#' ignored. Entries are compared without
// regard to case and with leetspeak substitutions; those shorter than four
// symbols are ignored.
func New(entries []string) *Verifier {
	v := &Verifier{words: newTrie(), reversed: newTrie()}
	for _, entry := range entries {
		entry = strings.TrimSpace(entry)
		if entry == "" || strings.HasPrefix(entry, "#") {
			continue
		}
		normalised := normalise([]rune(entry))
		if len(normalised) >= minWord && v.words.add(normalised) {
			v.reversed.add(reverse(normalised))
			v.count++
		}
	}
	return v
}

// Verify checks a secret, as UTF-8 text or as binary data. The context terms
// are what an attacker can guess from where the secret is used.
func (v *Verifier) Verify(secret []byte, context ...string) Result {
	return v.VerifyWith(secret, MinimumLength, MinimumBits, context...)
}

// VerifyWith is Verify against the given bars instead of the default floor.
func (v *Verifier) VerifyWith(secret []byte, minLength int, minBits float64, context ...string) Result {
	if len(secret) == 0 {
		return Result{Violations: []Violation{Empty}}
	}
	symbols, binary := decode(secret)
	defer clear(symbols)
	return v.analyse(symbols, binary, buildContext(context), minLength, minBits)
}

// Check is Verify with the default blocklist, for a passphrase.
func Check(passphrase string, context ...string) Result {
	secret := []byte(passphrase)
	defer clear(secret)
	return Default().Verify(secret, context...)
}

func (v *Verifier) analyse(all []rune, binary bool, context *trie, minLength int, minBits float64) Result {
	length := min(len(all), maxAnalysed)
	original := append([]rune{}, all[:length]...)
	defer clear(original)
	lowered, normalised := original, original
	if !binary {
		lowered, normalised = lowerCase(original), normalise(original)
		defer clear(lowered)
		defer clear(normalised)
	}

	literal := 0.0
	if binary {
		literal = log2(float64(max(2, countDistinct(original))))
	} else {
		literal = log2(float64(textPool(original)))
	}
	dictionary := log2(float64(max(2, v.count+context.size)))
	cost := make([]float64, length+1)
	for i := 1; i <= length; i++ {
		cost[i] = math.Inf(1)
	}
	for i := 0; i < length; i++ {
		relax(cost, i, 1, literal)
		addRepeats(cost, original, i)
		addSequences(cost, original, i, literal)
		if !binary {
			addKeyboard(cost, lowered, i)
			addWords(cost, original, lowered, normalised, i, v.words, dictionary)
			addWords(cost, original, lowered, normalised, i, v.reversed, dictionary+reversedBits)
			addWords(cost, original, lowered, normalised, i, context, dictionary)
		}
	}

	var violations []Violation
	if len(all) < minLength {
		violations = append(violations, TooShort)
	}
	if !binary && len(all) == length && (v.words.contains(normalised) || context.contains(normalised)) {
		violations = append(violations, Blocklisted)
	}
	if cost[length] < minBits {
		violations = append(violations, LowEntropy)
	}
	return Result{Bits: cost[length], Binary: binary, Violations: violations}
}

func relax(cost []float64, from, length int, bits float64) {
	if to := from + length; cost[from]+bits < cost[to] {
		cost[to] = cost[from] + bits
	}
}

// addRepeats: a part which repeats an earlier one costs the place of the
// earlier one and the length, as in Lempel-Ziv compression.
func addRepeats(cost []float64, symbols []rune, i int) {
	longest := 0
	for j := 0; j < i; j++ {
		matched := 0
		for i+matched < len(symbols) && symbols[j+matched] == symbols[i+matched] {
			matched++
		}
		longest = max(longest, matched)
	}
	for length := minPattern; length <= longest; length++ {
		relax(cost, i, length, 1.0+log2(float64(i))+log2(float64(length)))
	}
}

// addSequences: a sequence costs its first symbol, the step and the length.
func addSequences(cost []float64, symbols []rune, i int, literal float64) {
	if i+1 >= len(symbols) {
		return
	}
	step := int(symbols[i+1]) - int(symbols[i])
	if step < -maxStep || step > maxStep {
		return
	}
	length := 2
	for i+length < len(symbols) && int(symbols[i+length])-int(symbols[i+length-1]) == step {
		length++
	}
	for l := minPattern; l <= length; l++ {
		relax(cost, i, l, literal+sequenceBits+log2(float64(l)))
	}
}

// addKeyboard: a keyboard run costs the choice of the first key and
// direction, and the length.
func addKeyboard(cost []float64, lowered []rune, i int) {
	for _, row := range keyboardPatterns {
		for p := range row {
			length := 0
			for p+length < len(row) && i+length < len(lowered) && row[p+length] == lowered[i+length] {
				length++
			}
			for l := minKeyboard; l <= length; l++ {
				relax(cost, i, l, keyboardBitsCost+log2(float64(l)))
			}
		}
	}
}

// addWords: a dictionary word costs the choice of the word, its capitals
// and its leetspeak.
func addWords(cost []float64, original, lowered, normalised []rune, i int, words *trie, wordBits float64) {
	n := words.root
	for k := i; k < len(normalised) && n != nil; k++ {
		n = n.children[normalised[k]]
		if n != nil && n.terminal {
			length := k - i + 1
			relax(cost, i, length, wordBits+caseBits(original, i, length)+leetCost(lowered, normalised, i, length))
		}
	}
}

func caseBits(original []rune, from, length int) float64 {
	upper := 0
	for k := from; k < from+length; k++ {
		if unicode.IsUpper(original[k]) {
			upper++
		}
	}
	switch {
	case upper == 0:
		return 0.0
	case upper == length || (upper == 1 && unicode.IsUpper(original[from])):
		return 1.0
	}
	// The number of ways to place the upper (or lower) case letters.
	variants := 0.0
	for k := 1; k <= min(upper, length-upper); k++ {
		variants += binomial(length, k)
	}
	return log2(variants)
}

func leetCost(lowered, normalised []rune, from, length int) float64 {
	for k := from; k < from+length; k++ {
		if lowered[k] != normalised[k] {
			return leetBits
		}
	}
	return 0.0
}

func textPool(symbols []rune) int {
	var lower, upper, digit, symbol, nonASCII bool
	for _, r := range symbols {
		switch {
		case r >= 'a' && r <= 'z':
			lower = true
		case r >= 'A' && r <= 'Z':
			upper = true
		case r >= '0' && r <= '9':
			digit = true
		case r < 0x80:
			symbol = true
		default:
			nonASCII = true
		}
	}
	pool := 0
	for _, part := range []struct {
		used bool
		size int
	}{{lower, poolLower}, {upper, poolUpper}, {digit, poolDigits}, {symbol, poolSymbols}, {nonASCII, poolNonASCII}} {
		if part.used {
			pool += part.size
		}
	}
	return pool
}

func countDistinct(symbols []rune) int {
	seen := map[rune]bool{}
	for _, r := range symbols {
		seen[r] = true
	}
	return len(seen)
}

// decode reads the secret as strict UTF-8 text without control characters;
// anything else is binary, and is read as bytes.
func decode(secret []byte) (symbols []rune, binary bool) {
	if utf8.Valid(secret) {
		text := []rune(string(secret))
		control := false
		for _, r := range text {
			if r <= 0x1f || (r >= 0x7f && r <= 0x9f) {
				control = true
				break
			}
		}
		if !control {
			return text, false
		}
	}
	symbols = make([]rune, len(secret))
	for i, b := range secret {
		symbols[i] = rune(b)
	}
	return symbols, true
}

func lowerCase(symbols []rune) []rune {
	out := make([]rune, len(symbols))
	for i, r := range symbols {
		out[i] = unicode.ToLower(r)
	}
	return out
}

func normalise(symbols []rune) []rune {
	out := lowerCase(symbols)
	for i, r := range out {
		if replaced, ok := leet[r]; ok {
			out[i] = replaced
		}
	}
	return out
}

func reverse(symbols []rune) []rune {
	out := make([]rune, len(symbols))
	for i, r := range symbols {
		out[len(symbols)-1-i] = r
	}
	return out
}

func buildContext(terms []string) *trie {
	t := newTrie()
	for _, term := range terms {
		if normalised := normalise([]rune(strings.TrimSpace(term))); len(normalised) >= minPattern {
			t.add(normalised)
		}
	}
	return t
}

func binomial(n, k int) float64 {
	result := 1.0
	for i := 1; i <= k; i++ {
		result = result * float64(n-k+i) / float64(i)
	}
	return result
}

func log2(value float64) float64 { return math.Log(value) / math.Log(2.0) }

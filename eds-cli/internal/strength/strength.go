// Package strength decides whether a secret which a person chose is strong
// enough, by the floor the stone sets for the passphrase of an account: by
// default at least 15 symbols, 8 different ones and an estimated 64 bits of
// entropy (a Stone Administrator may raise the length and the bits; the
// MasterKey source of a stone needs 128 bits, which a person's passphrase here
// does not).
//
// It is a port of the stone's EntropyVerifier (eds-core, net.haugr.eds.core.jce),
// whose Javadoc describes the estimate, and rates every secret the same: it
// uses no Unicode table of Go, only the fixed Unicode data of the stone
// (fixed-unicode.txt, a copy of the stone's FixedUnicode data), and the tests
// of both check the same table of test vectors (eds-core's
// entropy-vectors.txt). The blocklist is a copy of the stone's as well, which a
// test keeps in step.
//
// In short: of a text only the symbols which count are read (no format
// characters, variation selectors, non-spacing or enclosing marks, unassigned
// code points), each with its plain form (without compatibility form, accent
// and case, a Cyrillic, Greek or Armenian look-alike made Latin). The estimate
// is the cheapest way to write the symbols as literals, repeats, sequences
// (also two interleaved), keyboard runs and walks and dictionary words, of the
// secret as it is and of the secret without its most regular symbols or its
// ASCII punctuation, which then pay for their choice and their places.
//
// A passed check doesn't prove a secret random; it only rejects the secrets
// which are demonstrably weak.
package strength

import (
	_ "embed"
	"fmt"
	"math"
	"slices"
	"strconv"
	"strings"
	"sync"
)

const (
	// MinimumLength is the default least number of symbols (NIST SP 800-63B),
	// the stone's eds.passphrase.min.length.
	MinimumLength = 15
	// MinimumBits is the default least estimated entropy, the stone's
	// eds.passphrase.min.entropy.bits.
	MinimumBits = 64.0
	// MinimumDistinct is the least number of different symbols.
	MinimumDistinct = 8
	// maxAnalysed bounds the cost: only the first symbols are analysed, so a
	// secret is never rated higher than its prefix warrants.
	maxAnalysed = 512
	// denseBits is the cost of a letter of a script with a large alphabet.
	denseBits = 10.0
	// denseWeight is what such a letter counts for the length and the different symbols.
	denseWeight = 2
	// gapBits is the literal of a distance of a separator's place from the one before.
	gapBits = 4.0
	// maxDistance is the longest distance which is told from a longer one.
	maxDistance = 16
	// maxSeparators is the number of the most regular symbols tried as separators.
	maxSeparators = 3
	// maxStreams is the most streams a secret is taken apart into.
	maxStreams = 3

	minPattern     = 3
	minKeyboard    = 4
	minWord        = 4
	minInterleaved = 6
	maxStep        = 2

	reversedBits = 1.0
	leetBits     = 1.0
	space        = ' '

	poolLower    = 26
	poolUpper    = 26
	poolDigits   = 10
	poolSymbols  = 33
	poolNonASCII = 32
	ascii        = 0x80
)

//go:embed blocklist.txt
var bundledBlocklist string

//go:embed fixed-unicode.txt
var fixedUnicode string

// Violation is a reason why a secret is refused.
type Violation string

// The reasons.
const (
	Empty          Violation = "empty"
	TooShort       Violation = "too short"
	TooFewDistinct Violation = "too few different symbols"
	Blocklisted    Violation = "blocklisted"
	LowEntropy     Violation = "insufficient entropy"
)

// keyboardRows are the ordered runs, as the stone's KEYBOARD_ROWS: keyboard
// rows, alphabets and other lists said in their order, matched forwards and
// backwards by their plain forms.
var keyboardRows = []string{
	// Digits
	"1234567890",
	// US / UK keyboard
	"qwertyuiop",
	"asdfghjkl",
	"zxcvbnm",
	// German keyboard
	"qwertzuiop",
	"yxcvbnm",
	// French keyboard
	"azertyuiop",
	"qsdfghjklm",
	"wxcvbn",
	// Dvorak and Colemak keyboards
	"pyfgcrl",
	"aoeuidhtns",
	"qjkxbmwvz",
	"qwfpgjluy",
	"arstdhneio",
	// Russian alphabet and keyboard
	"\u0430\u0431\u0432\u0433\u0434\u0435\u0451\u0436\u0437\u0438\u0439\u043A\u043B\u043C\u043D\u043E\u043F\u0440\u0441\u0442\u0443\u0444\u0445\u0446\u0447\u0448\u0449\u044A\u044B\u044C\u044D\u044E\u044F",
	"\u0439\u0446\u0443\u043A\u0435\u043D\u0433\u0448\u0449\u0437\u0445\u044A",
	"\u0444\u044B\u0432\u0430\u043F\u0440\u043E\u043B\u0434\u0436\u044D",
	"\u044F\u0447\u0441\u043C\u0438\u0442\u044C\u0431\u044E",
	// Greek alphabet
	"\u03B1\u03B2\u03B3\u03B4\u03B5\u03B6\u03B7\u03B8\u03B9\u03BA\u03BB\u03BC\u03BD\u03BE\u03BF\u03C0\u03C1\u03C3\u03C4\u03C5\u03C6\u03C7\u03C8\u03C9",
	// Hebrew and Arabic alphabets
	"\u05D0\u05D1\u05D2\u05D3\u05D4\u05D5\u05D6\u05D7\u05D8\u05D9\u05DB\u05DC\u05DE\u05E0\u05E1\u05E2\u05E4\u05E6\u05E7\u05E8\u05E9\u05EA",
	"\u0627\u0628\u062A\u062B\u062C\u062D\u062E\u062F\u0630\u0631\u0632\u0633\u0634\u0635\u0636\u0637\u0638\u0639\u063A\u0641\u0642\u0643\u0644\u0645\u0646\u0647\u0648\u064A",
	// Hangul: the syllables in order, the letters, the keyboard, the numbers
	"\uAC00\uB098\uB2E4\uB77C\uB9C8\uBC14\uC0AC\uC544\uC790\uCC28\uCE74\uD0C0\uD30C\uD558",
	"\u3131\u3134\u3137\u3139\u3141\u3142\u3145\u3147\u3148\u314A\u314B\u314C\u314D\u314E",
	"\u3142\u3148\u3137\u3131\u3145\u315B\u3155\u3151\u3150\u3154",
	"\u3141\u3134\u3147\u3139\u314E\u3157\u3153\u314F\u3163",
	"\u314B\u314C\u314A\u314D\u3160\u315C\u3161",
	"\uC77C\uC774\uC0BC\uC0AC\uC624\uC721\uCE60\uD314\uAD6C\uC2ED\uBC31\uCC9C\uB9CC",
	"\uD558\uB098\uB458\uC14B\uB137\uB2E4\uC12F\uC5EC\uC12F\uC77C\uACF1\uC5EC\uB35F\uC544\uD649\uC5F4",
	// Chinese and Japanese numbers, the heavenly stems, the earthly branches
	"\u96F6\u4E00\u4E8C\u4E09\u56DB\u4E94\u516D\u4E03\u516B\u4E5D\u5341\u767E\u5343\u4E07\u5104",
	"\u3007\u4E00\u4E8C\u4E09\u56DB\u4E94\u516D\u4E03\u516B\u4E5D\u5341",
	"\u58F9\u8D30\u53C1\u8086\u4F0D\u9646\u67D2\u634C\u7396\u62FE",
	"\u7532\u4E59\u4E19\u4E01\u620A\u5DF1\u5E9A\u8F9B\u58EC\u7678",
	"\u5B50\u4E11\u5BC5\u536F\u8FB0\u5DF3\u5348\u672A\u7533\u9149\u620C\u4EA5",
	// Kana in the order of the syllabary and of the iroha
	"\u3042\u3044\u3046\u3048\u304A\u304B\u304D\u304F\u3051\u3053\u3055\u3057\u3059\u305B\u305D\u305F\u3061\u3064\u3066\u3068\u306A\u306B\u306C\u306D\u306E\u306F\u3072\u3075\u3078\u307B\u307E\u307F\u3080\u3081\u3082\u3084\u3086\u3088\u3089\u308A\u308B\u308C\u308D\u308F\u3092\u3093",
	"\u30A2\u30A4\u30A6\u30A8\u30AA\u30AB\u30AD\u30AF\u30B1\u30B3\u30B5\u30B7\u30B9\u30BB\u30BD\u30BF\u30C1\u30C4\u30C6\u30C8\u30CA\u30CB\u30CC\u30CD\u30CE\u30CF\u30D2\u30D5\u30D8\u30DB\u30DE\u30DF\u30E0\u30E1\u30E2\u30E4\u30E6\u30E8\u30E9\u30EA\u30EB\u30EC\u30ED\u30EF\u30F2\u30F3",
	"\u3044\u308D\u306F\u306B\u307B\u3078\u3068\u3061\u308A\u306C\u308B\u3092\u308F\u304B\u3088\u305F\u308C\u305D\u3064\u306D\u306A\u3089\u3080\u3046\u3090\u306E\u304A\u304F\u3084\u307E\u3051\u3075\u3053\u3048\u3066\u3042\u3055\u304D\u3086\u3081\u307F\u3057\u3091\u3072\u3082\u305B\u3059",
}

// keyboards are the keyboards of the walks from key to touching key, row by
// row, each row half a key to the right of the one above: a key touches the
// keys beside it, the one above and the one above to the right, the one below
// and the one below to the left.
var keyboards = [][]string{
	{"1234567890-=", "qwertyuiop[]", "asdfghjkl;'", "zxcvbnm,./"},
	{"1234567890ß", "qwertzuiopü+", "asdfghjklöä#", "yxcvbnm,.-"},
	{"1234567890", "azertyuiop", "qsdfghjklmù", "wxcvbn,;:!"},
}

const (
	// shifted are the shifted keys of a US keyboard, unshifted the keys they are on.
	shifted   = `!@#$%^&*()_+{}|:"<>?`
	unshifted = `1234567890-=[]\;',./`
	// directions a step from key to touching key can take.
	directions = 6
	// maxWalkPeriod is the most steps of the pattern a walk repeats.
	maxWalkPeriod = 3
	minWalk       = 4
	// rowWidth: a row has fewer keys, so a place is the row times it plus the column.
	rowWidth = 16
)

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

// ranges are sorted ranges of code points of one kind of the fixed Unicode data.
type ranges struct {
	first, last, target, step []rune
}

func (r *ranges) find(c rune) int {
	low, high := 0, len(r.first)-1
	for low <= high {
		middle := int(uint(low+high) >> 1)
		switch {
		case c < r.first[middle]:
			high = middle - 1
		case c > r.last[middle]:
			low = middle + 1
		default:
			return middle
		}
	}
	return -1
}

func (r *ranges) mapped(c rune) rune {
	if i := r.find(c); i >= 0 {
		return r.target[i] + r.step[i]*(c-r.first[i])
	}
	return c
}

var ignored, dense, folds = parseRanges("ignore"), parseRanges("dense"), parseRanges("fold")

// parseRanges reads the ranges of one kind of the fixed Unicode data.
func parseRanges(kind string) *ranges {
	type row struct{ first, last, target, step rune }
	var rows []row
	for _, line := range strings.Split(fixedUnicode, "\n") {
		parts := strings.Fields(line)
		if len(parts) == 0 || parts[0] != kind {
			continue
		}
		if len(parts) != 3 && len(parts) != 5 {
			panic(fmt.Sprintf("strength: a line of fixed-unicode.txt has the wrong form: %q", line))
		}
		values := make([]rune, 4)
		for i := 1; i < len(parts); i++ {
			value, err := strconv.ParseInt(parts[i], 16, 32)
			if err != nil {
				panic(fmt.Sprintf("strength: a line of fixed-unicode.txt has the wrong form: %q", line))
			}
			values[i-1] = rune(value)
		}
		rows = append(rows, row{values[0], values[1], values[2], values[3]})
	}
	slices.SortFunc(rows, func(a, b row) int { return int(a.first - b.first) })
	r := &ranges{}
	for _, x := range rows {
		r.first, r.last, r.target, r.step = append(r.first, x.first), append(r.last, x.last), append(r.target, x.target), append(r.step, x.step)
	}
	return r
}

func isIgnored(c rune) bool { return ignored.find(c) >= 0 }
func isDense(c rune) bool   { return dense.find(c) >= 0 }
func fold(c rune) rune      { return folds.mapped(c) }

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
	walkKeyBits      = log2(float64(countKeys()))
	walkStepBits     = log2(directions)
	shiftBits        = log2(float64(2 * len(keyboards)))
	bundled          *Verifier
)

func init() {
	symbols := 0
	for _, row := range keyboardRows {
		forward := foldAll([]rune(row))
		keyboardPatterns = append(keyboardPatterns, forward, reverse(forward))
		symbols += 2 * len(forward)
	}
	keyboardBitsCost = log2(float64(symbols))
	bundled = New(strings.Split(bundledBlocklist, "\n"))
}

// Default is the verifier with the blocklist bundled with Tolk.
func Default() *Verifier { return bundled }

// New makes a verifier with the given blocklist: one entry per line, empty
// lines and lines starting with '#' ignored. Entries are compared by their
// plain forms and with leetspeak substitutions, an entry with spaces also
// without them; those shorter than four symbols are ignored.
func New(entries []string) *Verifier {
	v := &Verifier{words: newTrie(), reversed: newTrie()}
	for _, entry := range entries {
		entry = strings.TrimSpace(entry)
		if entry == "" || strings.HasPrefix(entry, "#") {
			continue
		}
		for _, word := range termForms(entry) {
			if len(word) >= minWord && v.words.add(word) {
				v.reversed.add(reverse(word))
				v.count++
			}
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
	binary := !isText(secret)
	var symbols []rune
	if binary {
		symbols = make([]rune, len(secret))
		for i, b := range secret {
			symbols[i] = rune(b)
		}
	} else {
		symbols = visibleCodePoints(secret)
	}
	found := len(symbols)
	all := newView(append([]rune{}, symbols[:min(found, maxAnalysed)]...), binary)
	clear(symbols)
	defer all.clear()
	return v.analyse(all, found, buildContext(context), minLength, minBits)
}

// Check is Verify with the default blocklist, for a passphrase.
func Check(passphrase string, context ...string) Result {
	secret := []byte(passphrase)
	defer clear(secret)
	return Default().Verify(secret, context...)
}

func (v *Verifier) analyse(all *view, found int, context *trie, minLength int, minBits float64) Result {
	complete := found == len(all.original)
	dictionary := log2(float64(max(2, v.count+context.size)))
	estimate := v.cost(all, context, dictionary)
	blocklisted := complete && v.isTerm(all, context)
	for _, removed := range removals(all) {
		rest := all.without(removed)
		bits := v.cost(rest, context, dictionary) + v.separatorBits(all, removed, context)
		estimate = math.Min(estimate, bits)
		blocklisted = blocklisted || (complete && v.isTerm(rest, context))
		rest.clear()
	}
	for streams := 2; streams <= maxStreams; streams++ {
		bits := log2(float64(streams))
		for offset := 0; offset < streams; offset++ {
			stream := all.stream(streams, offset)
			bits += v.cost(stream, context, dictionary)
			blocklisted = blocklisted || (complete && v.isTerm(stream, context))
			stream.clear()
		}
		estimate = math.Min(estimate, bits)
		if once := all.saidOnce(streams); once != nil {
			estimate = math.Min(estimate, v.cost(once, context, dictionary)+log2(float64(streams)))
			blocklisted = blocklisted || (complete && v.isTerm(once, context))
			once.clear()
		}
	}

	var violations []Violation
	if countedLength(all) < minLength {
		violations = append(violations, TooShort)
	}
	if distinct(all) < MinimumDistinct {
		violations = append(violations, TooFewDistinct)
	}
	if blocklisted {
		violations = append(violations, Blocklisted)
	}
	if estimate < minBits {
		violations = append(violations, LowEntropy)
	}
	return Result{Bits: estimate, Binary: all.binary, Violations: violations}
}

func (v *Verifier) isTerm(w *view, context *trie) bool {
	return !w.binary && (v.words.contains(w.normalised) || context.contains(w.normalised))
}

// cost is the cheapest way to write the symbols of the view as parts (a
// shortest path in a DAG).
func (v *Verifier) cost(w *view, context *trie, dictionary float64) float64 {
	length := len(w.original)
	cost := make([]float64, length+1)
	for i := 1; i <= length; i++ {
		cost[i] = math.Inf(1)
	}
	for i := 0; i < length; i++ {
		relax(cost, i, 1, w.literal[i])
		addRepeats(cost, w, i)
		addSequences(cost, w, i)
		addInterleaved(cost, w, i)
		if !w.binary {
			addKeyboard(cost, w, i)
			addWalks(cost, w, i)
			addShiftedRepeats(cost, w, i)
			addWords(cost, w, i, v.words.root, dictionary)
			addWords(cost, w, i, v.reversed.root, dictionary+reversedBits)
			addWords(cost, w, i, context.root, dictionary)
		}
	}
	return cost[length]
}

func relax(cost []float64, from, length int, bits float64) {
	if to := from + length; cost[from]+bits < cost[to] {
		cost[to] = cost[from] + bits
	}
}

// addRepeats: a part which repeats an earlier one costs the place of the
// earlier one and the length, as in Lempel-Ziv compression; a part which
// repeats it only by plain form pays for its variation too.
func addRepeats(cost []float64, w *view, i int) {
	exact := w.exactRepeats()[i]
	plain := w.plainRepeats()[i]
	for length := minPattern; length <= plain; length++ {
		variation := 0.0
		if length > exact {
			variation = w.variation(i, length)
		}
		relax(cost, i, length, 1.0+log2(float64(i))+log2(float64(length))+variation)
	}
}

// longestRepeats are, for each place, the longest part from it which also
// starts at an earlier place: the longest common prefix of the two suffixes,
// row by row from the end.
func longestRepeats(symbols []rune) []int {
	n := len(symbols)
	longest := make([]int, n)
	next, row := make([]int, n+1), make([]int, n+1)
	for i := n - 1; i >= 0; i-- {
		for j := 0; j < i; j++ {
			row[j] = 0
			if symbols[i] == symbols[j] {
				row[j] = next[j+1] + 1
			}
			longest[i] = max(longest[i], row[j])
		}
		next, row = row, next
		clear(row)
	}
	return longest
}

// addSequences: a sequence costs its first symbol, the step and the length; it
// is found in the symbols as they are and in their plain forms, which pay for
// their variation.
func addSequences(cost []float64, w *view, i int) {
	addSequencesOf(cost, w, i, w.original, false)
	addSequencesOf(cost, w, i, w.folded, true)
}

func addSequencesOf(cost []float64, w *view, i int, symbols []rune, varied bool) {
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
		relax(cost, i, l, w.literal[i]+sequenceBits+log2(float64(l))+w.variationIf(varied, i, l))
	}
}

// addInterleaved: two sequences which take turns (a1b2c3) cost the first
// symbol and the step of each, and the length.
func addInterleaved(cost []float64, w *view, i int) {
	addInterleavedOf(cost, w, i, w.original, false)
	addInterleavedOf(cost, w, i, w.folded, true)
}

func addInterleavedOf(cost []float64, w *view, i int, symbols []rune, varied bool) {
	if i+minInterleaved > len(symbols) {
		return
	}
	even := int(symbols[i+2]) - int(symbols[i])
	odd := int(symbols[i+3]) - int(symbols[i+1])
	if even < -maxStep || even > maxStep || odd < -maxStep || odd > maxStep {
		return
	}
	length := 4
	for i+length < len(symbols) {
		step := odd
		if length%2 == 0 {
			step = even
		}
		if int(symbols[i+length])-int(symbols[i+length-2]) != step {
			break
		}
		length++
	}
	start := w.literal[i] + w.literal[i+1] + 2.0*sequenceBits
	for l := minInterleaved; l <= length; l++ {
		relax(cost, i, l, start+log2(float64(l))+w.variationIf(varied, i, l))
	}
}

// addKeyboard: a keyboard run costs the choice of the first key and
// direction, and the length.
func addKeyboard(cost []float64, w *view, i int) {
	symbols := w.folded
	for _, row := range keyboardPatterns {
		for p := range row {
			length := 0
			for p+length < len(row) && i+length < len(symbols) && row[p+length] == symbols[i+length] {
				length++
			}
			for l := minKeyboard; l <= length; l++ {
				relax(cost, i, l, keyboardBitsCost+log2(float64(l))+w.variation(i, l))
			}
		}
	}
}

// addWalks: a walk from key to touching key costs the choice of the first key,
// the steps of the pattern it repeats (each one of six directions; a line
// repeats one, a zig-zag such as 1q2w3e two), and the length. A walk which
// repeats no pattern pays for each step.
func addWalks(cost []float64, w *view, i int) {
	for _, places := range w.places() {
		steps := walkDirections(places, i)
		for period := 1; period <= maxWalkPeriod; period++ {
			n := 0
			for n < len(steps) && (n < period || steps[n] == steps[n-period]) {
				n++
			}
			for length := minWalk; length <= n+1; length++ {
				relax(cost, i, length, walkKeyBits+float64(period)*walkStepBits+log2(float64(length))+w.variation(i, length))
			}
		}
		clear(steps)
	}
}

// addShiftedRepeats: a part which repeats an earlier one a key to the right or
// the left (wsx after qaz, 2w after 1q) costs as a repeat, and the choice of
// keyboard and side.
func addShiftedRepeats(cost []float64, w *view, i int) {
	longest := 0
	for _, places := range w.places() {
		for j := 0; j < i; j++ {
			longest = max(longest, shiftedLength(places, j, i, 1), shiftedLength(places, j, i, -1))
		}
	}
	for length := minPattern; length <= longest; length++ {
		relax(cost, i, length, 1.0+shiftBits+log2(float64(i))+log2(float64(length))+w.variation(i, length))
	}
}

// shiftedLength: both symbols of a pair must be on a key, as the place to the
// left of the first key is -1, as is the one of a symbol which is on none.
func shiftedLength(places []int, j, i, shift int) int {
	matched := 0
	for i+matched < len(places) && places[j+matched] >= 0 && places[i+matched] >= 0 && places[i+matched] == places[j+matched]+shift {
		matched++
	}
	return matched
}

// walkDirections are the directions of the steps from the key at i on, as long
// as each goes to a touching key.
func walkDirections(places []int, i int) []int {
	var steps []int
	for k := i; k+1 < len(places); k++ {
		d := direction(places[k], places[k+1])
		if d < 0 {
			break
		}
		steps = append(steps, d)
	}
	return steps
}

// direction from one key to a touching one, 0 to 5, or -1.
func direction(from, to int) int {
	if from < 0 || to < 0 {
		return -1
	}
	rows := to/rowWidth - from/rowWidth
	columns := to%rowWidth - from%rowWidth
	switch {
	case rows == 0 && (columns == 1 || columns == -1):
		if columns > 0 {
			return 0
		}
		return 1
	case rows == -1 && (columns == 0 || columns == 1):
		return 2 + columns
	case rows == 1 && (columns == -1 || columns == 0):
		return 5 + columns
	}
	return -1
}

func place(keyboard []string, r rune) int {
	if i := strings.IndexRune(shifted, r); i >= 0 {
		r = rune(unshifted[i])
	}
	for row, keys := range keyboard {
		column := 0
		for _, key := range keys {
			if key == r {
				return row*rowWidth + column
			}
			column++
		}
	}
	return -1
}

func countKeys() int {
	count := 0
	for _, keyboard := range keyboards {
		for _, row := range keyboard {
			count += len([]rune(row))
		}
	}
	return count
}

// addWords: a dictionary word costs the choice of the word, its variation
// and its leetspeak.
func addWords(cost []float64, w *view, i int, root *node, wordBits float64) {
	n := root
	for k := i; k < len(w.normalised) && n != nil; k++ {
		n = n.children[w.normalised[k]]
		if n != nil && n.terminal {
			length := k - i + 1
			relax(cost, i, length, wordBits+w.variation(i, length)+w.leetCost(i, length))
		}
	}
}

// removals are the sets of symbols left out for an estimate without them: the
// one, two and three most regular symbols, and, of a text, every space and
// ASCII symbol which is neither a letter nor a digit.
func removals(all *view) [][]rune {
	var out [][]rune
	separators := separators(all.folded)
	for k := 1; k <= len(separators); k++ {
		out = append(out, append([]rune{}, separators[:k]...))
	}
	if !all.binary {
		var punctuation []rune
		for _, r := range all.folded {
			if isASCIIPunctuation(r) && !slices.Contains(punctuation, r) {
				punctuation = append(punctuation, r)
			}
		}
		if len(punctuation) > 0 {
			out = append(out, punctuation)
		}
	}
	return out
}

func isASCIIPunctuation(r rune) bool {
	return r < ascii && !((r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9'))
}

// separators are the symbols tried as separators, at most maxSeparators: those
// which occur at least twice, the most regular first (the most runs of them
// which start as far from the run before as that one from its own), of two as
// regular the more frequent, of two as frequent the earlier.
func separators(folded []rune) []rune {
	type stats struct {
		symbol                                             rune
		count, first, last, runStart, distance, regularity int
	}
	seen := map[rune]*stats{}
	var candidates []*stats
	for i, r := range folded {
		s := seen[r]
		if s == nil {
			s = &stats{symbol: r, count: 1, first: i, last: i, runStart: i, distance: -1}
			seen[r] = s
			candidates = append(candidates, s)
			continue
		}
		s.count++
		if i != s.last+1 {
			distance := i - s.runStart
			if distance == s.distance {
				s.regularity++
			}
			s.distance = distance
			s.runStart = i
		}
		s.last = i
	}
	var ranked []*stats
	for _, s := range candidates {
		if s.count >= 2 {
			ranked = append(ranked, s)
		}
	}
	slices.SortFunc(ranked, func(a, b *stats) int {
		switch {
		case a.regularity != b.regularity:
			return b.regularity - a.regularity
		case a.count != b.count:
			return b.count - a.count
		}
		return a.first - b.first
	})
	out := make([]rune, min(maxSeparators, len(ranked)))
	for k := range out {
		out[k] = ranked[k].symbol
	}
	return out
}

// separatorLiteral is the choice of a separator: log2 of the pool of its
// class, the cap for a dense letter.
func separatorLiteral(all *view, i int) float64 {
	r := all.folded[i]
	switch {
	case all.binary || isDense(all.original[i]):
		return all.literal[i]
	case r >= 'a' && r <= 'z':
		return log2(poolLower)
	case r >= '0' && r <= '9':
		return log2(poolDigits)
	case r < ascii:
		return log2(poolSymbols)
	}
	return log2(poolNonASCII)
}

// separatorBits is what the symbols which are left out cost: the literal of
// each once, and their places: for each place, the distance from the place
// before (at most maxDistance) and which of the symbols is there, rated as a
// binary secret of their own whose literals cost gapBits and the choice.
func (v *Verifier) separatorBits(all *view, removed []rune, context *trie) float64 {
	places := make([]rune, 0, len(all.original))
	literals := make([]float64, len(removed))
	before := -1
	for i, r := range all.folded {
		which := slices.Index(removed, r)
		if which < 0 {
			continue
		}
		literals[which] = separatorLiteral(all, i)
		places = append(places, rune(min(i-before, maxDistance)*len(removed)+which))
		before = i
	}
	w := newView(places, true)
	for i := range w.literal {
		w.literal[i] = gapBits + log2(float64(len(removed)))
	}
	defer w.clear()
	bits := v.cost(w, context, 0.0)
	for _, literal := range literals {
		bits += literal
	}
	return bits
}

// countedLength is the length the floor counts: the symbols, a dense letter
// counting as denseWeight, without the end of the secret which says its start
// again (the longest proper prefix which is also a suffix, by plain form, of
// at least three symbols).
func countedLength(all *view) int {
	symbols := all.folded
	n := len(symbols)
	counted := 0
	for _, weight := range all.weight {
		counted += weight
	}
	if n == 0 {
		return 0
	}
	border := make([]int, n)
	for k := 1; k < n; k++ {
		b := border[k-1]
		for b > 0 && symbols[k] != symbols[b] {
			b = border[b-1]
		}
		if symbols[k] == symbols[b] {
			b++
		}
		border[k] = b
	}
	if border[n-1] >= minPattern {
		for i := n - border[n-1]; i < n; i++ {
			counted -= all.weight[i]
		}
	}
	return counted
}

// distinct is the number of different symbols, by plain form, a dense letter
// counting as denseWeight.
func distinct(all *view) int {
	seen := map[rune]bool{}
	count := 0
	for i, r := range all.folded {
		if !seen[r] {
			seen[r] = true
			count += all.weight[i]
		}
	}
	return count
}

// isText tells valid UTF-8. A control character in it counts for nothing, as
// the other ignored code points.
func isText(secret []byte) bool {
	for i := 0; i < len(secret); {
		length := sequenceLength(secret, i)
		if length == 0 {
			return false
		}
		i += length
	}
	return true
}

// sequenceLength is the length of the valid UTF-8 sequence at i, 0 if there is
// none (strict: no overlong form, no surrogate, at most U+10FFFF).
func sequenceLength(b []byte, i int) int {
	lead := int(b[i])
	var length int
	var least rune
	switch {
	case lead < 0x80:
		length, least = 1, 0
	case lead >= 0xC2 && lead <= 0xDF:
		length, least = 2, 0x80
	case lead >= 0xE0 && lead <= 0xEF:
		length, least = 3, 0x800
	case lead >= 0xF0 && lead <= 0xF4:
		length, least = 4, 0x10000
	default:
		return 0
	}
	if i+length > len(b) {
		return 0
	}
	for k := 1; k < length; k++ {
		if b[i+k]&0xC0 != 0x80 {
			return 0
		}
	}
	r := decodeAt(b, i, length)
	if r < least || r > 0x10FFFF || (r >= 0xD800 && r <= 0xDFFF) {
		return 0
	}
	return length
}

func decodeAt(b []byte, i, length int) rune {
	r := rune(b[i])
	if length > 1 {
		r = rune(b[i]) & (0xFF >> (length + 1))
	}
	for k := 1; k < length; k++ {
		r = r<<6 | rune(b[i+k]&0x3F)
	}
	return r
}

// visibleCodePoints are the code points of valid UTF-8 text but those which
// count for nothing.
func visibleCodePoints(secret []byte) []rune {
	kept := make([]rune, 0, len(secret))
	for i := 0; i < len(secret); {
		length := sequenceLength(secret, i)
		if length > 0 {
			if r := decodeAt(secret, i, length); !isIgnored(r) {
				kept = append(kept, r)
			}
		}
		i += max(length, 1)
	}
	return kept
}

func foldAll(symbols []rune) []rune {
	out := make([]rune, len(symbols))
	for i, r := range symbols {
		out[i] = fold(r)
	}
	return out
}

func leetOf(folded []rune) []rune {
	out := make([]rune, len(folded))
	for i, r := range folded {
		if replaced, ok := leet[r]; ok {
			out[i] = replaced
		} else {
			out[i] = r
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

// termForms are the forms of a term of the blocklist or the context which are
// words: its plain form with leetspeak (without the spaces around it, any space
// having the plain form U+0020), and the same without spaces if it has any.
func termForms(term string) [][]rune {
	plain := leetOf(foldAll(visibleCodePoints([]byte(term))))
	start, end := 0, len(plain)
	for start < end && plain[start] == space {
		start++
	}
	for end > start && plain[end-1] == space {
		end--
	}
	word := plain[start:end]
	forms := [][]rune{word}
	spaceless := slices.DeleteFunc(slices.Clone(word), func(r rune) bool { return r == space })
	if len(spaceless) != len(word) {
		forms = append(forms, spaceless)
	}
	return forms
}

func buildContext(terms []string) *trie {
	t := newTrie()
	for _, term := range terms {
		for _, word := range termForms(term) {
			if len(word) >= minPattern {
				t.add(word)
			}
		}
	}
	return t
}

// mixedBits is what a part costs in which some symbols differ from their plain
// form and some do not, by its length and by the smaller of the two numbers:
// the log2 of the number of ways to choose from one up to so many of its
// symbols, summed from one upwards: another order gives other last bits. It is
// the same for every secret, so it holds nothing of any. It is made when it is
// first asked for, as most commands of Tolk rate nothing.
var mixedBits = sync.OnceValue(func() [][]float64 {
	bits := make([][]float64, maxAnalysed+1)
	for length := range bits {
		bits[length] = make([]float64, length/2+1)
		variants := 0.0
		for k := 1; k <= length/2; k++ {
			variants += binomial(length, k)
			bits[length][k] = log2(variants)
		}
	}
	return bits
})

func binomial(n, k int) float64 {
	result := 1.0
	for i := 1; i <= k; i++ {
		result = result * float64(n-k+i) / float64(i)
	}
	return result
}

func log2(value float64) float64 { return math.Log(value) / math.Log(2.0) }

// view is the symbols of a secret, or of a secret without its separators,
// with what the estimate needs of each.
type view struct {
	binary                       bool
	original, folded, normalised []rune
	weight                       []int
	literal                      []float64
	varied                       []int
	keyboardPlaces               [][]int
	exact, plain                 []int
}

// newView takes the given symbols.
func newView(original []rune, binary bool) *view {
	w := &view{binary: binary, original: original}
	if binary {
		w.folded, w.normalised = slices.Clone(original), slices.Clone(original)
	} else {
		w.folded = foldAll(original)
		w.normalised = leetOf(w.folded)
	}
	w.weight = make([]int, len(original))
	w.literal = make([]float64, len(original))
	w.varied = make([]int, len(original)+1)
	for i := range original {
		w.varied[i+1] = w.varied[i]
		if original[i] != w.folded[i] {
			w.varied[i+1]++
		}
	}
	var pool float64
	if binary {
		pool = log2(float64(max(2, distinctSymbols(original))))
	} else {
		pool = log2(float64(max(2, textPool(original))))
	}
	for i, r := range original {
		if !binary && isDense(r) {
			w.weight[i], w.literal[i] = denseWeight, denseBits
		} else {
			w.weight[i], w.literal[i] = 1, pool
		}
	}
	return w
}

// stream is every streams-th symbol from offset on, each keeping the literal of
// the whole secret.
func (w *view) stream(streams, offset int) *view {
	var kept []rune
	var literals []float64
	for i := offset; i < len(w.original); i += streams {
		kept = append(kept, w.original[i])
		literals = append(literals, w.literal[i])
	}
	s := newView(kept, w.binary)
	copy(s.literal, literals)
	return s
}

// saidOnce is the view with each run of a symbol (by plain form) cut to a
// times-th of its length, if every run is said a multiple of times, else nil.
func (w *view) saidOnce(times int) *view {
	var kept []rune
	var literals []float64
	if len(w.original) == 0 {
		return nil
	}
	for i := 0; i < len(w.original); {
		end := i
		for end < len(w.original) && w.folded[end] == w.folded[i] {
			end++
		}
		if (end-i)%times != 0 {
			clear(kept)
			return nil
		}
		for k := i; k < end; k += times {
			kept = append(kept, w.original[k])
			literals = append(literals, w.literal[k])
		}
		i = end
	}
	s := newView(kept, w.binary)
	copy(s.literal, literals)
	return s
}

// variationIf is the variation of a part, or none when it isn't asked for.
func (w *view) variationIf(varied bool, from, length int) float64 {
	if !varied {
		return 0.0
	}
	return w.variation(from, length)
}

func (w *view) exactRepeats() []int {
	if w.exact == nil {
		w.exact = longestRepeats(w.original)
	}
	return w.exact
}

func (w *view) plainRepeats() []int {
	if w.plain == nil {
		w.plain = longestRepeats(w.folded)
	}
	return w.plain
}

// without is the view without the given symbols (by plain form).
func (w *view) without(removed []rune) *view {
	kept := make([]rune, 0, len(w.original))
	for i, r := range w.original {
		if !slices.Contains(removed, w.folded[i]) {
			kept = append(kept, r)
		}
	}
	return newView(kept, w.binary)
}

// variation is what the symbols of a part which differ from their plain form
// cost: none if none differ; 1 bit if all differ, or only the first; else the
// number of ways to choose them (or the others, if fewer), read from mixedBits.
func (w *view) variation(from, length int) float64 {
	varied := w.varied[from+length] - w.varied[from]
	switch {
	case varied == 0:
		return 0.0
	case varied == length || (varied == 1 && w.original[from] != w.folded[from]):
		return 1.0
	}
	return mixedBits()[length][min(varied, length-varied)]
}

func (w *view) leetCost(from, length int) float64 {
	for k := from; k < from+length; k++ {
		if w.folded[k] != w.normalised[k] {
			return leetBits
		}
	}
	return 0.0
}

// places are where each symbol is on each keyboard: its row times rowWidth
// plus its column, a shifted symbol on the key it is on; -1 for none.
func (w *view) places() [][]int {
	if w.keyboardPlaces == nil {
		w.keyboardPlaces = make([][]int, len(keyboards))
		for k, keyboard := range keyboards {
			w.keyboardPlaces[k] = make([]int, len(w.folded))
			for s, r := range w.folded {
				w.keyboardPlaces[k][s] = place(keyboard, r)
			}
		}
	}
	return w.keyboardPlaces
}

func (w *view) clear() {
	clear(w.original)
	clear(w.folded)
	clear(w.normalised)
	for _, k := range w.keyboardPlaces {
		clear(k)
	}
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
		case r < ascii:
			symbol = true
		case !isDense(r):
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

func distinctSymbols(symbols []rune) int {
	seen := map[rune]bool{}
	for _, r := range symbols {
		seen[r] = true
	}
	return len(seen)
}

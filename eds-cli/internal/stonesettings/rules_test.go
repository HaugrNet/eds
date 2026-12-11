package stonesettings

import (
	"reflect"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/status"
)

// 4: the pool functions give the values of the design and keep the promise PoolFor makes.
func TestPoolFunctions(t *testing.T) {
	for pool, want := range map[int][2]int{30: {6, 24}, 40: {8, 32}, 60: {12, 48}, 4: {4, 1}, 1: {4, 1}, 5: {4, 1}, 100: {20, 80}} {
		if Reserve(pool) != want[0] || Budget(pool) != want[1] {
			t.Errorf("pool %d: reserve %d budget %d, want %v", pool, Reserve(pool), Budget(pool), want)
		}
	}
	if Budget(30)-1 != 23 || PoolFor(23) != 30 || PoolFor(24) != 32 || PoolFor(40) != 52 {
		t.Errorf("PoolFor: 23 -> %d, 24 -> %d, 40 -> %d", PoolFor(23), PoolFor(24), PoolFor(40))
	}
	for n := 1; n <= 120; n++ {
		pool := PoolFor(n)
		if Budget(pool) < n+1 {
			t.Errorf("Budget(PoolFor(%d)) = %d", n, Budget(pool))
		}
		if pool > 1 && Budget(pool-1) >= n+1 {
			t.Errorf("PoolFor(%d) = %d is not the smallest: %d has a budget of %d", n, pool, pool-1, Budget(pool-1))
		}
	}
}

// in is an input of one stone with settings read.
func in(pool Pool, pairs ...string) Input {
	settings := map[string]string{}
	for i := 0; i+1 < len(pairs); i += 2 {
		settings[pairs[i]] = pairs[i+1]
	}
	return Input{Stone: "alpha", Settings: settings, Pool: pool}
}

// finding is the finding of a rule, or nil.
func finding(t *testing.T, input Input, rule string) *Finding {
	t.Helper()
	i18n.Set("en")
	var found *Finding
	for _, f := range Check(input) {
		if f.Rule == rule {
			if found != nil {
				t.Fatalf("%s found twice", rule)
			}
			f := f
			found = &f
		}
	}
	return found
}

// 5: the limit of streams against the budget of the pool: at the budget, and 0, it flags; below it does not; the key missing flags
// nothing; the level depends on whether the pool was stated.
func TestStreamsPool(t *testing.T) {
	const key = "eds.stream.max.downloads"
	assumed, stated := Assumed(), Pool{Size: 50, Stated: true}
	if f := finding(t, in(assumed, key, "24"), StreamsPool); f == nil || f.Level != status.Watch || f.Stone != "alpha" || len(f.Fixes) != 1 ||
		f.Fixes[0] != (Change{key, "23"}) || f.Variable != "EDS_DB_POOL_SIZE" || f.VariableValue != "32" || !strings.Contains(f.Message, "assumed") {
		t.Errorf("24 at the assumed pool: %+v", f)
	}
	if f := finding(t, in(assumed, key, "23"), StreamsPool); f != nil {
		t.Errorf("23 at the assumed pool flags: %+v", f)
	}
	if f := finding(t, in(assumed, key, "0"), StreamsPool); f == nil || f.Level != status.Watch || f.Variable != "" || len(f.Fixes) != 1 {
		t.Errorf("0 flags, with the setting as the only fix: %+v", f)
	}
	if f := finding(t, in(assumed), StreamsPool); f != nil {
		t.Errorf("the key missing flags: %+v", f)
	}
	for _, text := range []string{"many", "", "-3", "99999999999999999999"} {
		if f := finding(t, in(assumed, key, text), StreamsPool); f != nil {
			t.Errorf("%q is no number and flags: %+v", text, f)
		}
	}
	// Stated as 50: the budget is 40.
	if f := finding(t, in(stated, key, "40"), StreamsPool); f == nil || f.Level != status.Near || f.Fixes[0].Value != "39" || !strings.Contains(f.Message, "stated") {
		t.Errorf("40 at the stated pool of 50: %+v", f)
	}
	if f := finding(t, in(stated, key, "39"), StreamsPool); f != nil {
		t.Errorf("39 at the stated pool of 50 flags: %+v", f)
	}
	// A pool of 4 or less allows 1 write: nothing is safe, so no setting is offered (0 would mean no limit).
	if f := finding(t, in(Pool{Size: 3, Stated: true}, key, "5"), StreamsPool); f == nil || len(f.Fixes) != 0 {
		t.Errorf("a pool of 3: %+v", f)
	}
	// A pool which is not set at all is the assumed one.
	if f := finding(t, in(Pool{}, key, "24"), StreamsPool); f == nil || f.Level != status.Watch {
		t.Errorf("no pool: %+v", f)
	}
}

// 7: the ceiling of all content below the inline size.
func TestTotalInline(t *testing.T) {
	const total, inline = "eds.data.max.total.size", "eds.data.max.inline.size"
	if f := finding(t, in(Assumed(), total, "1000", inline, "2000"), TotalInline); f == nil || f.Level != status.Near ||
		len(f.Fixes) != 2 || f.Fixes[0] != (Change{total, "0"}) || f.Fixes[1] != (Change{inline, "1000"}) || len(f.Keys) != 2 {
		t.Errorf("1000 against 2000: %+v", f)
	}
	for what, input := range map[string]Input{
		"total 0":       in(Assumed(), total, "0", inline, "2000"),
		"equal":         in(Assumed(), total, "2000", inline, "2000"),
		"above":         in(Assumed(), total, "3000", inline, "2000"),
		"no inline":     in(Assumed(), total, "1000"),
		"no total":      in(Assumed(), inline, "2000"),
		"no number":     in(Assumed(), total, "a lot", inline, "2000"),
		"not read":      {Stone: "alpha"},
		"inline no num": in(Assumed(), total, "1000", inline, "big"),
	} {
		if f := finding(t, input, TotalInline); f != nil {
			t.Errorf("%s flags: %+v", what, f)
		}
	}
}

// 8: no load gathered.
func TestLoadOff(t *testing.T) {
	const key = "eds.status.load.interval.seconds"
	if f := finding(t, in(Assumed(), key, "0"), LoadOff); f == nil || f.Level != status.Watch || f.Fixes[0] != (Change{key, "5"}) {
		t.Errorf("0: %+v", f)
	}
	for what, input := range map[string]Input{"5": in(Assumed(), key, "5"), "no number": in(Assumed(), key, "off"), "missing": in(Assumed()), "empty": in(Assumed(), key, "")} {
		if f := finding(t, input, LoadOff); f != nil {
			t.Errorf("%s flags: %+v", what, f)
		}
	}
}

// 9: the in-memory database is found from the status alone; true or absent is not.
func TestInMemory(t *testing.T) {
	no, yes := false, true
	if f := finding(t, Input{Stone: "alpha", Persistent: &no}, InMemory); f == nil || f.Level != status.Watch || len(f.Fixes) != 0 {
		t.Errorf("persistent false, no settings: %+v", f)
	}
	for what, input := range map[string]Input{"true": {Stone: "alpha", Persistent: &yes}, "absent": {Stone: "alpha"}} {
		if f := finding(t, input, InMemory); f != nil {
			t.Errorf("%s flags: %+v", what, f)
		}
	}
	// Without settings the rules which need them say nothing: unknown is not 0.
	if got := Check(Input{Stone: "alpha", Persistent: &no}); len(got) != 1 {
		t.Errorf("not read: %d findings", len(got))
	}
}

// 10: the rules look at one stone, and the list of the rule ids is the four of the design: one added without a test and a review fails.
func TestOnlyOneStoneAndFourRules(t *testing.T) {
	check := reflect.TypeOf(Check)
	if check.NumIn() != 1 || check.In(0) != reflect.TypeOf(Input{}) {
		t.Errorf("Check takes %v", check)
	}
	input := reflect.TypeOf(Input{})
	for i := 0; i < input.NumField(); i++ {
		f := input.Field(i)
		// A string name, one map of settings, one pointer: nothing which can hold a second stone.
		if f.Type.Kind() == reflect.Slice || (f.Type.Kind() == reflect.Map && f.Name != "Settings") {
			t.Errorf("Input.%s is %v: can it hold several stones?", f.Name, f.Type)
		}
	}
	if got := strings.Join(Rules(), " "); got != "STREAMS-POOL TOTAL-INLINE LOAD-OFF IN-MEMORY" {
		t.Errorf("the rules: %s", got)
	}
	// Every rule has a test above: the ids a finding can carry are exactly these.
	no := false
	all := Check(Input{Stone: "alpha", Persistent: &no, Pool: Assumed(), Settings: map[string]string{
		"eds.stream.max.downloads": "0", "eds.data.max.total.size": "1", "eds.data.max.inline.size": "2", "eds.status.load.interval.seconds": "0",
	}})
	var ids []string
	for _, f := range all {
		ids = append(ids, f.Rule)
	}
	if strings.Join(ids, " ") != strings.Join(Rules(), " ") {
		t.Errorf("Check gives %v, the rules are %v", ids, Rules())
	}
}

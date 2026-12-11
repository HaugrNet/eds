package stonesettings

import (
	"strconv"

	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/status"
)

// The pool of database connections of the stone is not reported by it, so the view takes the default as the pool of every stone and
// lets the person state another. These are the functions of the stone's own PoolSize.java (a test compares the constants).
const (
	// DefaultPool is the pool of a stone which has not been set.
	DefaultPool = 30
	// MinimumReserve is the least number of connections kept for what is no write or stream.
	MinimumReserve = 4
	// LargestPool is the largest pool the stone reads.
	LargestPool = 100000
)

// MaxStreams is the stone's own cap of the stream limits (Settings.MAX_STREAMS).
const MaxStreams = 1000

// Reserve is the connections kept for what is no write: a fifth of the pool, rounded up, and at least MinimumReserve.
func Reserve(pool int) int { return max(MinimumReserve, (pool+4)/5) }

// Budget is what the writes and the streams may take together: the pool less the reserve, never less than 1.
func Budget(pool int) int { return max(1, pool-Reserve(pool)) }

// PoolFor is the smallest pool whose budget lets a limit of n streams leave room for a write: the stone refuses a write when the
// writes and the streams in use are not fewer than the budget, so the budget must be at least n+1.
func PoolFor(n int) int {
	n = min(n, MaxStreams) // the stone takes no larger limit; a hostile value must not make the loop long
	pool := 1
	for Budget(pool) < n+1 {
		pool++
	}
	return pool
}

// Pool is the pool of connections a rule works with, and whether the person stated it or it is only assumed.
type Pool struct {
	Size   int
	Stated bool
}

// Assumed is the pool of a stone about which nothing was said.
func Assumed() Pool { return Pool{Size: DefaultPool} }

// Change is a setting to a value.
type Change struct{ Key, Value string }

// Finding is what a rule found in the settings of one stone.
type Finding struct {
	Rule    string
	Level   string // status.Watch or status.Near
	Stone   string
	Keys    []string
	Message string
	// Fixes are changes of settings which end the finding, the first the one to offer; Variable is the environment variable of the
	// container with the value to set, when that is a way too. Both may be empty.
	Fixes         []Change
	Variable      string
	VariableValue string
}

// Input is everything the rules look at: ONE stone. Settings is nil until they have been read; Persistent is nil when the status
// does not say. Nothing is compared between stones (the database mark and the MasterKey version are samples which differ without a
// fault, so a rule on them would flag healthy stones).
type Input struct {
	Stone      string
	Settings   map[string]string
	Persistent *bool
	Pool       Pool
}

// The rules, in the order Check gives their findings.
const (
	StreamsPool = "STREAMS-POOL"
	TotalInline = "TOTAL-INLINE"
	LoadOff     = "LOAD-OFF"
	InMemory    = "IN-MEMORY"
)

// Rules lists the rule ids; a test fails when one is added without its tests.
func Rules() []string { return []string{StreamsPool, TotalInline, LoadOff, InMemory} }

// number reads a setting which is a whole number; false when it is missing or no number: unknown is not 0.
func number(settings map[string]string, key string) (int, bool) {
	text, ok := settings[key]
	if !ok {
		return 0, false
	}
	n, err := strconv.Atoi(text)
	return n, err == nil && n >= 0
}

// Check runs every rule on one stone.
func Check(in Input) []Finding {
	var out []Finding
	for _, rule := range []func(Input) *Finding{streamsPool, totalInline, loadOff, inMemory} {
		if found := rule(in); found != nil {
			found.Stone = in.Stone
			out = append(out, *found)
		}
	}
	return out
}

// streamsPool: the limit of streams is 0, or not below the budget of the pool, so that streams alone can starve every write.
func streamsPool(in Input) *Finding {
	const key = "eds.stream.max.downloads"
	limit, ok := number(in.Settings, key)
	pool := in.Pool
	if pool.Size < 1 {
		pool = Assumed()
	}
	budget := Budget(pool.Size)
	if !ok || (limit != 0 && limit < budget) {
		return nil
	}
	level, how := status.Near, i18n.T("pool %d, stated", pool.Size)
	if !pool.Stated {
		level, how = status.Watch, i18n.T("pool %d, assumed", pool.Size)
	}
	found := &Finding{Rule: StreamsPool, Level: level, Keys: []string{key}}
	if limit == 0 {
		found.Message = i18n.T("No limit of streams: enough slow clients take every connection of the database and no write goes through (%s).", how)
	} else {
		found.Message = i18n.T("%d streams at once are not below the %d connections the writes and streams may take (%s): the writes starve.", limit, budget, how)
	}
	if budget > 1 {
		found.Fixes = []Change{{Key: key, Value: strconv.Itoa(budget - 1)}}
	}
	if limit > 0 {
		found.Variable, found.VariableValue = "EDS_DB_POOL_SIZE", strconv.Itoa(PoolFor(limit))
	}
	return found
}

// totalInline: the ceiling of all content is below the largest inline content, which the stone does not check; content is then refused.
func totalInline(in Input) *Finding {
	const total, inline = "eds.data.max.total.size", "eds.data.max.inline.size"
	ceiling, okTotal := number(in.Settings, total)
	size, okInline := number(in.Settings, inline)
	if !okTotal || !okInline || ceiling == 0 || ceiling >= size {
		return nil
	}
	return &Finding{
		Rule: TotalInline, Level: status.Near, Keys: []string{total, inline},
		Message: i18n.T("The ceiling for all content (%d bytes) is below the largest inline content (%d bytes): content is refused. Set the ceiling to 0, or the inline size to the ceiling.", ceiling, size),
		Fixes:   []Change{{Key: total, Value: "0"}, {Key: inline, Value: strconv.Itoa(ceiling)}},
	}
}

// loadOff: the stone gathers no load, so the screen has no curves for it.
func loadOff(in Input) *Finding {
	const key = "eds.status.load.interval.seconds"
	if n, ok := number(in.Settings, key); !ok || n != 0 {
		return nil
	}
	return &Finding{Rule: LoadOff, Level: status.Watch, Keys: []string{key},
		Message: i18n.T("The stone gathers no load (the interval is 0): this screen has no curves for it."),
		Fixes:   []Change{{Key: key, Value: "5"}}}
}

// inMemory: the stone is on the in-memory database and loses everything when it stops. It needs the status only.
func inMemory(in Input) *Finding {
	if in.Persistent == nil || *in.Persistent {
		return nil
	}
	return &Finding{Rule: InMemory, Level: status.Watch,
		Message: i18n.T("The stone is on the in-memory database: everything is lost when it stops.")}
}

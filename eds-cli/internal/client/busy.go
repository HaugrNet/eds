package client

import (
	"context"
	"encoding/json"
	"errors"
	"math/rand/v2"
	"reflect"
	"regexp"
	"sync"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n/rune"
)

// A busy stone (SERVICE_BUSY, 503) has done nothing and asks to be asked
// again shortly. The client asks again, twice at most, for the requests of
// the table busy.json (shared with Rune): reads, a delete and the
// replacement of a thumbnail, which have the same effect when sent twice.
// Every other write is shown to its user with the stone's text, as are the
// acts which carry a passphrase: the user is there and sends it again. A
// 503 without a return code is a gateway's, not the stone's: it is not
// repeated. A HEAD has no body to tell them apart, so its 503 is taken as
// the stone's.

type busyRow struct {
	Method  string `json:"method"`
	Path    string `json:"path"`
	Repeats int    `json:"repeats"`
}

type busyTable struct {
	Repeats int       `json:"repeats"`
	BaseMs  int       `json:"baseMs"`
	Rows    []busyRow `json:"rows"`
}

// table reads busy.json once. A file which can't be read repeats nothing.
var table = sync.OnceValue(func() busyTable {
	var t busyTable
	if json.Unmarshal(rune.Busy, &t) != nil {
		return busyTable{}
	}
	return t
})

var idInPath = regexp.MustCompile(`\{[^/}]*\}`)

// repeatDelay is the pause before the repeat (1, 2, ...): the base doubled
// each time, times a unit of 0.5 to 1.5 (unit is 0 to 1, plus 0.5).
func repeatDelay(repeat int, unit float64) time.Duration {
	ms := float64(table().BaseMs) * float64(int(1)<<(repeat-1)) * (0.5 + unit)
	return time.Duration(ms+0.5) * time.Millisecond
}

// repeatable is how often a busy answer to the operation is repeated at
// most; 0 if it is not.
func repeatable(op Operation) int {
	path := idInPath.ReplaceAllString(op.Path, "{}")
	for _, row := range table().Rows {
		if row.Method == op.Method && (row.Path == "*" || row.Path == path) {
			if row.Repeats > 0 {
				return row.Repeats
			}
			return table().Repeats
		}
	}
	return 0
}

// isBusy tells the busy answer of the stone: its own return code is 503.
func isBusy(err error) bool {
	var e *exit.Error
	return errors.As(err, &e) && e.ReturnCode == 503
}

// repeating runs try, and again after a pause while the stone is busy, as
// often as the table says for the operation. After the last try the busy
// error goes to the caller as it is, and so does it when the pause is cut
// short by the context.
func (c *Client) repeating(ctx context.Context, op Operation, try func() error) error {
	repeats := repeatable(op)
	err := try()
	for repeat := 1; repeat <= repeats && isBusy(err); repeat++ {
		if c.pause(ctx, repeatDelay(repeat, c.spread())) != nil {
			return err
		}
		err = try()
	}
	return err
}

// spread is the random unit of the pause: a jitter to spread the repeats of many requests, not a security value.
func (c *Client) spread() float64 {
	if c.Spread != nil {
		return c.Spread()
	}
	return rand.Float64()
}

// pause waits, or ends with the error of the context.
func (c *Client) pause(ctx context.Context, d time.Duration) error {
	if c.Pause != nil {
		return c.Pause(ctx, d)
	}
	timer := time.NewTimer(d)
	defer timer.Stop()
	select {
	case <-timer.C:
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

// forget empties what a try has decoded into, as Go decodes into what is
// there: nothing of a busy answer stays in the result of the next try.
func forget(out any, env *Envelope) {
	if v := reflect.ValueOf(out); v.Kind() == reflect.Pointer && !v.IsNil() {
		v.Elem().SetZero()
	}
	*env = Envelope{}
}

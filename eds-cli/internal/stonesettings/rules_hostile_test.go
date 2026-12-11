package stonesettings

import (
	"math"
	"testing"
)

// A limit which the stone supplies is untrusted: PoolFor does not loop over it, it takes the stone's own cap.
func TestPoolForHostileLimit(t *testing.T) {
	want := PoolFor(MaxStreams)
	for _, n := range []int{MaxStreams + 1, 1 << 40, math.MaxInt} {
		if got := PoolFor(n); got != want {
			t.Errorf("PoolFor(%d) = %d, want %d", n, got, want)
		}
	}
	if PoolFor(-5) != PoolFor(0) {
		t.Errorf("a negative limit: %d", PoolFor(-5))
	}
}

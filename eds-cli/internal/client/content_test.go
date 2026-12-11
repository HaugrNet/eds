package client

import "testing"

func TestContentRangeStartAndTotal(t *testing.T) {
	for _, c := range []struct {
		header       string
		total, start int64
	}{
		{"bytes 20000-49999/50000", 50000, 20000},
		{"bytes 0-49999/50000", 50000, 0},
		{"bytes 5-9/*", -1, 5},
		{"bytes */50000", 50000, -1},
		{"", -1, -1},
		{"items 5-9/10", -1, -1},
		{"bytes 5-9", -1, -1},
		{"bytes -5-9/10", 10, -1},
		{"bytes x-9/10", 10, -1},
		{"bytes 5-9/-10", -1, 5},
	} {
		if total, start := contentRange(c.header); total != c.total || start != c.start {
			t.Errorf("%q: total %d, start %d; want %d and %d", c.header, total, start, c.total, c.start)
		}
	}
}

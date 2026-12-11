package tui

import (
	"math"
	"testing"
)

func TestResample(t *testing.T) {
	nan := math.NaN()
	same := func(what string, got, want []float64) {
		t.Helper()
		if len(got) != len(want) {
			t.Fatalf("%s: %v, want %v", what, got, want)
		}
		for i := range got {
			if (math.IsNaN(got[i]) != math.IsNaN(want[i])) || (!math.IsNaN(want[i]) && got[i] != want[i]) {
				t.Fatalf("%s: %v, want %v", what, got, want)
			}
		}
	}
	same("fewer values stand at the right", resample([]float64{1, 2}, 4, false), []float64{nan, nan, 1, 2})
	same("more values: the last", resample([]float64{1, 2, 3, 4, 5}, 3, false), []float64{3, 4, 5})
	same("more values binned: the mean of each bin", resample([]float64{1, 3, 5, 7}, 2, true), []float64{2, 6})
	same("a bin of what is unknown is unknown", resample([]float64{nan, nan, 4, nan}, 2, true), []float64{nan, 4})
	same("no values", resample(nil, 2, true), []float64{nan, nan})
	same("no width", resample([]float64{1}, 0, true), []float64{})
}

func TestGraph(t *testing.T) {
	nan := math.NaN()
	for _, c := range []struct {
		what    string
		values  []float64
		cells   int
		lines   int
		top     float64
		unicode bool
		want    []string
	}{
		{"full braille", []float64{1, 1}, 1, 1, 1, true, []string{"⣿"}},
		{"half braille", []float64{0.5, 0.5}, 1, 1, 1, true, []string{"⣶"}},
		{"zero is the lowest dot, unknown is empty", []float64{0, nan}, 1, 1, 1, true, []string{"⡀"}},
		{"two lines: the upper is empty below half", []float64{0.5, 0.5}, 1, 2, 1, true, []string{"⣀", "⣿"}},
		{"top of 0 takes the largest", []float64{2, 4}, 1, 1, 0, true, []string{"⣾"}},
		{"ASCII", []float64{1, 0.5, nan}, 3, 1, 1, false, []string{"#= "}},
		{"nothing known", []float64{nan, nan}, 2, 1, 0, false, []string{"  "}},
		{"a value above the top is the top", []float64{9}, 1, 1, 1, false, []string{"#"}},
	} {
		got := graph(c.values, c.cells, c.lines, c.top, c.unicode, false)
		if len(got) != len(c.want) {
			t.Errorf("%s: %q", c.what, got)
			continue
		}
		for i := range got {
			if got[i] != c.want[i] {
				t.Errorf("%s: %q, want %q", c.what, got, c.want)
				break
			}
		}
	}
	if graph([]float64{1}, 0, 1, 1, true, false) != nil || graph([]float64{1}, 1, 0, 1, true, false) != nil {
		t.Error("a graph without room")
	}
}

package status

import (
	"context"
	"encoding/json"
	"errors"
	"math"
	"testing"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
)

func sample(sequence int64, at string, values map[string]float64) client.StatusSample {
	if at == "" {
		at = "2026-11-15T10:00:00"
	}
	return client.StatusSample{Sequence: sequence, Time: at, Values: values}
}

func sequences(samples []client.StatusSample) []int64 {
	out := []int64{}
	for _, s := range samples {
		out = append(out, s.Sequence)
	}
	return out
}

func same(t *testing.T, what string, got, want any) {
	t.Helper()
	g, _ := json.Marshal(got)
	w, _ := json.Marshal(want)
	if string(g) != string(w) {
		t.Errorf("%s: got %s, want %s", what, g, w)
	}
}

// The same cases as Rune's test of src/status.ts.
func TestStatus(t *testing.T) {
	one, two, three := sample(1, "", nil), sample(2, "", nil), sample(3, "", nil)
	same(t, "new samples are added without doubles", sequences(Merge([]client.StatusSample{one, two}, []client.StatusSample{two, three})), []int64{1, 2, 3})
	same(t, "a stone which started anew begins again", sequences(Merge([]client.StatusSample{sample(100, "", nil), sample(101, "", nil)}, []client.StatusSample{one, two})), []int64{1, 2})
	same(t, "nothing new", sequences(Merge([]client.StatusSample{one}, nil)), []int64{1})
	if value, ok := Latest([]client.StatusSample{sample(1, "", map[string]float64{"a": 1}), sample(2, "", map[string]float64{"b": 2})}, "a"); !ok || value != 1 {
		t.Errorf("the latest value told: %v, %v", value, ok)
	}
	if _, ok := Latest([]client.StatusSample{one}, "a"); ok {
		t.Error("a value the stone doesn't tell")
	}
	filling := []client.StatusSample{
		sample(1, "2026-11-15T10:00:00", map[string]float64{"storageUsed": 100, "storageCeiling": 1000}),
		sample(2, "2026-11-15T13:00:00", map[string]float64{"storageUsed": 400, "storageCeiling": 1000}),
	}
	if full, ok := FullAt(filling); !ok || full.UTC().Format(time.RFC3339) != "2026-11-15T19:00:00Z" {
		t.Errorf("full in six hours if it fills as it did: %v, %v", full, ok)
	}
	if _, ok := FullAt([]client.StatusSample{filling[1], filling[0]}); ok {
		t.Error("an estimate for a stone which isn't filling")
	}
	if _, ok := FullAt(filling[:1]); ok {
		t.Error("an estimate from one inventory")
	}
	same(t, "how near a limit", []string{Level(0.5, true, 0.7, 0.9), Level(0.8, true, 0.7, 0.9), Level(0.95, true, 0.7, 0.9), Level(0.95, false, 0.7, 0.9)}, []string{Fine, Watch, Near, Fine})
	same(t, "how busy", []float64{
		Busy([]client.StatusSample{sample(1, "", map[string]float64{"processShare": 0.25, "systemLoad": 8, "processors": 4})}),
		Busy([]client.StatusSample{sample(1, "", map[string]float64{"systemLoad": 2, "processors": 4})}), Busy(nil)}, []float64{0.25, 0.5, 0})
	same(t, "a small curve", []string{Spark([]float64{0, 5, 10}, 10, 0), Spark([]float64{1, 2, 3, 4}, 2, 4), Spark(nil, 5, 0), Spark([]float64{0, 0}, 5, 0)}, []string{"▁▅█", "▆█", "", "▁▁"})
	same(t, "a bar", []string{Bar(0.5, 8), Bar(0, 4), Bar(2, 4)}, []string{"████░░░░", "░░░░", "████"})
	if at, ok := Time("2026-11-15T15:33:12.579426614"); !ok || at.UTC().Hour() != 15 {
		t.Errorf("a time of the stone: %v, %v", at, ok)
	}
}

// An unknown measure is NaN in a series for a graph, never 0 (T7, 5); Values, which the live
// view of 'tolk status --watch' draws, still says 0.
func TestSeriesKeepsWhatIsUnknown(t *testing.T) {
	samples := []client.StatusSample{
		sample(1, "", map[string]float64{"a": 1}), sample(2, "", map[string]float64{"b": 2}), sample(3, "", map[string]float64{"a": 0}),
	}
	got := Series(samples, "a")
	if len(got) != 3 || got[0] != 1 || !math.IsNaN(got[1]) || got[2] != 0 {
		t.Errorf("series: %v", got)
	}
	if values := Values(samples, "a"); values[1] != 0 {
		t.Errorf("values: %v", values)
	}
	if got := Series(nil, "a"); len(got) != 0 {
		t.Errorf("no samples: %v", got)
	}
}

func answering(responses ...*client.StatusResponse) (Asker, *[]int64) {
	var sinces []int64
	next := 0
	return func(_ context.Context, _ string, since int64, _ bool) (*client.StatusResponse, error) {
		sinces = append(sinces, since)
		got := responses[min(next, len(responses)-1)]
		next++
		return got, nil
	}, &sinces
}

func seriesOf(samples ...client.StatusSample) *client.StatusSeries {
	return &client.StatusSeries{Interval: 5, Samples: samples}
}

// The view keeps the day, counts the asks in a row which failed, and begins again
// with a stone which started anew (T7, 7, 19).
func TestViewKeepsDayFailsAndRestarts(t *testing.T) {
	w := &View{Name: "work"}
	day := seriesOf(sample(1, "", map[string]float64{"requests": 5}), sample(2, "", map[string]float64{"requests": 6}))
	first := &client.StatusResponse{Load: seriesOf(sample(100, "", map[string]float64{"requests": 1}), sample(101, "", map[string]float64{"requests": 2})), Day: day}
	reborn := &client.StatusResponse{Load: seriesOf(sample(1, "", map[string]float64{"requests": 9}), sample(2, "", map[string]float64{"requests": 8}))}
	ask, sinces := answering(first, reborn)

	w.Ask(context.Background(), ask, true)
	if len(w.Day) != 2 || len(w.Load) != 2 || w.Fails != 0 {
		t.Fatalf("the first answer: day %d, load %d, fails %d", len(w.Day), len(w.Load), w.Fails)
	}
	// Asked without history, the day stays as it was.
	w.Ask(context.Background(), ask, false)
	if len(w.Day) != 2 {
		t.Errorf("the day was lost: %d", len(w.Day))
	}
	same(t, "sequences after a restart: only the new life", sequences(w.Load), []int64{1, 2})
	same(t, "since", *sinces, []int64{0, 101})

	broken := func(context.Context, string, int64, bool) (*client.StatusResponse, error) {
		return nil, errors.New("boom")
	}
	w.Ask(context.Background(), broken, false)
	w.Ask(context.Background(), broken, false)
	if w.Fails != 2 || w.Problem != "boom" || len(w.Load) != 2 || w.Status == nil {
		t.Errorf("two failures: fails %d, problem %q, load %d", w.Fails, w.Problem, len(w.Load))
	}
	w.Ask(context.Background(), ask, false)
	if w.Fails != 0 || w.Problem != "" {
		t.Errorf("recovered: fails %d, problem %q", w.Fails, w.Problem)
	}
}

// The level of a stone is the worst of its measures; what it does not tell is fine.
func TestViewLevel(t *testing.T) {
	level := func(load, inventory map[string]float64) string {
		w := &View{Load: []client.StatusSample{sample(1, "", load)}, Inventory: []client.StatusSample{sample(1, "", inventory)}}
		return w.Level()
	}
	same(t, "nothing told", level(nil, nil), Fine)
	same(t, "all fine", level(map[string]float64{"processShare": 0.1, "memoryUsed": 10, "memoryMax": 100}, map[string]float64{"storageUsed": 10, "storageCeiling": 100}), Fine)
	same(t, "storage watch", level(nil, map[string]float64{"storageUsed": 85, "storageCeiling": 100}), Watch)
	same(t, "storage near beats cpu watch", level(map[string]float64{"processShare": 0.75}, map[string]float64{"storageUsed": 96, "storageCeiling": 100}), Near)
	same(t, "host load near", level(map[string]float64{"systemLoad": 8, "processors": 4}, nil), Near)
	same(t, "slow requests watch", level(map[string]float64{"requestMillis": 600}, nil), Watch)
	same(t, "storage without a ceiling", level(nil, map[string]float64{"storageUsed": 85}), Fine)
	same(t, "a stone with nothing", (&View{}).Level(), Fine)
}

package fakestone

import (
	"context"
	"testing"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
)

func ask(t *testing.T, s *Stone, key string, since int64, history bool) (*client.StatusResponse, error) {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	return client.New(s.URL()).Status(ctx, key, since, history)
}

func TestKnobsShapeTheStatus(t *testing.T) {
	s := New("admin-passphrase")
	defer s.Close()
	key := s.AddStatusKey("ops")
	s.Load(10, 0.4)

	// Without a knob: the stone's own three samples, one inventory, a day of one step.
	got, err := ask(t, s, key, 0, true)
	if err != nil || len(got.Load.Samples) != 3 || len(got.Inventory.Samples) != 1 || len(got.Day.Samples) != 1 || got.Load.Interval != 5 {
		t.Fatalf("the stone's own status: %v, %+v", err, got)
	}

	s.Samples(20, 288, 4)
	s.Interval(2)
	s.Without("processShare", "systemLoad", "databaseMillis")
	got, err = ask(t, s, key, 0, true)
	if err != nil {
		t.Fatal(err)
	}
	if len(got.Load.Samples) != 20 || len(got.Day.Samples) != 288 || len(got.Inventory.Samples) != 4 || got.Load.Interval != 2 {
		t.Errorf("counts: load %d, day %d, inventory %d, interval %d", len(got.Load.Samples), len(got.Day.Samples), len(got.Inventory.Samples), got.Load.Interval)
	}
	for _, series := range [][]client.StatusSample{got.Load.Samples, got.Day.Samples} {
		for _, sample := range series {
			for _, name := range []string{"processShare", "systemLoad", "databaseMillis"} {
				if _, ok := sample.Values[name]; ok {
					t.Fatalf("%s is there in %v", name, sample)
				}
			}
			if _, ok := sample.Values["requests"]; !ok {
				t.Fatalf("requests is missing in %v", sample)
			}
		}
	}
	// The times are fixed: the same answer twice.
	again, _ := ask(t, s, key, 0, true)
	if again.Day.Samples[7].Time != got.Day.Samples[7].Time || got.Day.Samples[0].Time != "2026-12-01T10:05:00.000000" {
		t.Errorf("times: %s, %s", got.Day.Samples[0].Time, got.Day.Samples[7].Time)
	}
	// Without history: the latest inventory only, no day; and only what is after since.
	got, _ = ask(t, s, key, 15, false)
	if len(got.Inventory.Samples) != 1 || got.Day != nil || len(got.Load.Samples) != 5 {
		t.Errorf("without history: inventory %d, day %v, load %d", len(got.Inventory.Samples), got.Day, len(got.Load.Samples))
	}
}

func TestKnobsDelayAndHang(t *testing.T) {
	s := New("admin-passphrase")
	key := s.AddStatusKey("ops")
	s.Delay(150 * time.Millisecond)
	start := time.Now()
	if _, err := ask(t, s, key, 0, false); err != nil || time.Since(start) < 150*time.Millisecond {
		t.Errorf("a delayed answer: %v after %v", err, time.Since(start))
	}
	s.Delay(0)

	// A stone which hangs is asked with a deadline, and does not answer.
	s.Hang(true)
	ctx, cancel := context.WithTimeout(context.Background(), 100*time.Millisecond)
	defer cancel()
	if _, err := client.New(s.URL()).Status(ctx, key, 0, false); err == nil {
		t.Error("a stone which hangs answered")
	}
	// Hang(false) lets it answer again.
	s.Hang(false)
	if _, err := ask(t, s, key, 0, false); err != nil {
		t.Errorf("after the hang: %v", err)
	}
	// Close lets go of a request which hangs, or it would block for ever.
	s.Hang(true)
	done := make(chan struct{})
	go func() {
		_, _ = ask(t, s, key, 0, false)
		close(done)
	}()
	time.Sleep(50 * time.Millisecond)
	closed := make(chan struct{})
	go func() { s.Close(); close(closed) }()
	select {
	case <-closed:
	case <-time.After(5 * time.Second):
		t.Fatal("Close blocks while a request hangs")
	}
	<-done
}

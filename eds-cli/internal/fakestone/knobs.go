package fakestone

import (
	"context"
	"sync"
	"time"
)

// The knobs of the status (T7): a stone which answers late or never, which
// leaves a measure out, and which tells more samples than its three, at fixed
// times so that a test can compare what it draws.

// knobs are set by the test while the stone runs.
type knobs struct {
	mu       sync.Mutex
	delay    time.Duration
	hang     chan struct{} // open while the stone hangs
	without  map[string]bool
	samples  [3]int // load, day, inventory; 0 for the stone's own
	interval int
}

// wait holds a request for the status: while the stone hangs, and for the
// delay; it lets go when the request is cancelled.
func (k *knobs) wait(ctx context.Context) {
	k.mu.Lock()
	hang, delay := k.hang, k.delay
	k.mu.Unlock()
	if hang != nil {
		select {
		case <-hang:
		case <-ctx.Done():
			return
		}
	}
	if delay > 0 {
		select {
		case <-time.After(delay):
		case <-ctx.Done():
		}
	}
}

// settings returns the knobs for one answer.
func (k *knobs) settings() (samples [3]int, interval int, without map[string]bool) {
	k.mu.Lock()
	defer k.mu.Unlock()
	interval = k.interval
	if interval <= 0 {
		interval = 5
	}
	without = map[string]bool{}
	for name := range k.without {
		without[name] = true
	}
	return k.samples, interval, without
}

// Delay makes the stone answer the status after d.
func (s *Stone) Delay(d time.Duration) {
	s.knobs.mu.Lock()
	defer s.knobs.mu.Unlock()
	s.knobs.delay = d
}

// Hang makes the stone hold the requests for the status until Hang(false) or
// Close; Close lets go of them, or the server could not be closed.
func (s *Stone) Hang(hang bool) {
	s.knobs.mu.Lock()
	defer s.knobs.mu.Unlock()
	switch {
	case hang && s.knobs.hang == nil:
		s.knobs.hang = make(chan struct{})
	case !hang && s.knobs.hang != nil:
		close(s.knobs.hang)
		s.knobs.hang = nil
	}
}

// Without makes the stone leave measures out of every sample, as one does
// which doesn't know them (processShare, systemLoad, databaseMillis).
func (s *Stone) Without(names ...string) {
	s.knobs.mu.Lock()
	defer s.knobs.mu.Unlock()
	s.knobs.without = map[string]bool{}
	for _, name := range names {
		s.knobs.without[name] = true
	}
}

// Samples makes the stone tell that many samples of its load, its day and its
// inventory (0 keeps its own), with fixed times and values which differ from
// one sample to the next.
func (s *Stone) Samples(load, day, inventory int) {
	s.knobs.mu.Lock()
	defer s.knobs.mu.Unlock()
	s.knobs.samples = [3]int{load, day, inventory}
}

// Interval sets the seconds between two samples of the load which the stone
// tells (5 until set).
func (s *Stone) Interval(seconds int) {
	s.knobs.mu.Lock()
	defer s.knobs.mu.Unlock()
	s.knobs.interval = seconds
}

// fixed is the time of the sample 0 of the fixed samples.
var fixed = time.Date(2026, 12, 1, 10, 0, 0, 0, time.UTC)

func at(step, seconds int) string {
	return fixed.Add(time.Duration(step*seconds) * time.Second).Format("2006-01-02T15:04:05.000000")
}

// fixedLoad are n samples of the load which end at the sequence last, those
// after since.
func fixedLoad(n int, last, since int64, interval int, requests, share float64) []response {
	out := []response{}
	for sequence := max(1, last-int64(n)+1); sequence <= last; sequence++ {
		if sequence <= since {
			continue
		}
		step := int(sequence)
		out = append(out, response{"sequence": sequence, "time": at(step, interval), "values": response{
			"requests": requests + float64(step%5), "failed": float64(step % 3), "requestMillis": 4.5 + float64(step%4), "requestMillisMax": 12,
			"databaseMillis": 0.8 + float64(step%2)/2, "accounts": float64(1 + step%4), "connections": float64(step % 3),
			"processShare": min(1, share+float64(step%5)/100), "systemLoad": 1.5 + float64(step%3)/2, "processors": 4,
			"memoryUsed": float64((64 + step%8) << 20), "memoryMax": 1 << 30, "threads": 30,
		}})
	}
	return out
}

func fixedDay(n int, requests, share float64) []response {
	out := []response{}
	for step := 1; step <= n; step++ {
		out = append(out, response{"sequence": step, "time": at(step, 300), "values": response{
			"requests": requests * 300 * (1 + float64(step%7)/7), "failed": float64(step % 5), "requestMillis": 4.5 + float64(step%6),
			"databaseMillis": 1.0, "accounts": float64(1 + step%5), "connections": float64(step % 4),
			"processShare": min(1, share+float64(step%9)/100), "systemLoad": 1.5, "processors": 4,
			"memoryUsed": float64((64 + step%16) << 20), "memoryMax": 1 << 30, "samples": 60,
		}})
	}
	return out
}

func fixedInventory(n, stored int) []response {
	out := []response{}
	for step := 1; step <= n; step++ {
		out = append(out, response{"sequence": step, "time": at(step, 3600), "values": response{
			"storageUsed": float64(stored + step<<20), "storageCeiling": 2 << 30, "accounts": 3, "circles": 2, "files": step, "entries": 0, "sessions": 1,
		}})
	}
	return out
}

// leave takes the measures out of samples.
func leave(samples []response, without map[string]bool) {
	for _, sample := range samples {
		values := sample["values"].(response)
		for name := range without {
			delete(values, name)
		}
	}
}

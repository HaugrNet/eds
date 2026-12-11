package fakestone

import (
	"net/http"
	"strconv"
	"sync"
)

// The knobs of a continued download (T6c): a log of the Range the stone was
// asked for, a stone which answers it with a part which starts elsewhere or
// says nowhere where it starts, and a signal for a body the client gave up.

type rangeKnobs struct {
	mu        sync.Mutex
	asked     []string
	lie       bool
	start     int
	headerOff bool
	abandoned chan struct{}
}

func (k *rangeKnobs) note(r *http.Request) {
	if r.Method != http.MethodGet || r.Header.Get("Range") == "" {
		return
	}
	k.mu.Lock()
	defer k.mu.Unlock()
	k.asked = append(k.asked, "Range: "+r.Header.Get("Range")+"; If-Range: "+r.Header.Get("If-Range"))
}

// answer says how a request for a range is answered when the stone lies: the
// byte the part starts at, and whether the Content-Range says so at all.
func (k *rangeKnobs) answer() (lie bool, start int, headerOff bool) {
	k.mu.Lock()
	defer k.mu.Unlock()
	return k.lie, k.start, k.headerOff
}

func (k *rangeKnobs) abandon() {
	select {
	case k.abandoned <- struct{}{}:
	default:
	}
}

// RangeRequests returns, for every download which asked for a range, the
// Range and the If-Range it sent ("Range: bytes=4-; If-Range: ..."); the
// requests of a whole file are not in it.
func (s *Stone) RangeRequests() []string {
	s.ranges.mu.Lock()
	defer s.ranges.mu.Unlock()
	return append([]string(nil), s.ranges.asked...)
}

// AnswerRangesFrom makes the stone answer every request for a range with a 206
// whose part starts at the byte start of the content, whatever was asked for
// (with the Content-Range saying so, or, with headerOff, saying nothing).
// AnswerRangesHonestly puts it right again.
func (s *Stone) AnswerRangesFrom(start int, headerOff bool) {
	s.ranges.mu.Lock()
	defer s.ranges.mu.Unlock()
	s.ranges.lie, s.ranges.start, s.ranges.headerOff = true, start, headerOff
}

// AnswerRangesHonestly is the stone's own answer to a range again.
func (s *Stone) AnswerRangesHonestly() {
	s.ranges.mu.Lock()
	defer s.ranges.mu.Unlock()
	s.ranges.lie = false
}

// Abandoned receives once for every body of a download which the client closed
// before the stone had written it all.
func (s *Stone) Abandoned() <-chan struct{} { return s.ranges.abandoned }

func rangeHeader(start, end, total int) string {
	return "bytes " + strconv.Itoa(start) + "-" + strconv.Itoa(end) + "/" + strconv.Itoa(total)
}

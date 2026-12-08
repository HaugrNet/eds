package client

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n/rune"
)

// answer is what a test stone says to one request: a status and a body.
type answer struct {
	status int
	body   string
}

const (
	busyBody = `{"returnCode":503,"returnMessage":"You have as many changes under way as are allowed at once; nothing was done, repeat the request after a second."}`
	okBody   = `{"returnCode":200,"returnMessage":"Ok"}`
)

// busyStone answers the requests one after the other with the answers it was
// given (the last one again and again), and counts them.
type busyStone struct {
	mu      sync.Mutex
	answers []answer
	paths   []string
}

func (s *busyStone) hits() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return len(s.paths)
}

func (s *busyStone) start(t *testing.T) *Client {
	t.Helper()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		s.mu.Lock()
		s.paths = append(s.paths, r.Method+" "+r.URL.Path)
		next := s.answers[min(len(s.paths), len(s.answers))-1]
		s.mu.Unlock()
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(next.status)
		if r.Method != http.MethodHead {
			_, _ = w.Write([]byte(next.body))
		}
	}))
	t.Cleanup(srv.Close)
	return New(srv.URL + "/api/v1")
}

// pausing makes the client record its pauses instead of waiting, with the spread at a fixed place.
func pausing(c *Client, spread float64) *[]time.Duration {
	var pauses []time.Duration
	c.Spread = func() float64 { return spread }
	c.Pause = func(_ context.Context, d time.Duration) error {
		pauses = append(pauses, d)
		return nil
	}
	return &pauses
}

func busyAsExit(t *testing.T, err error) *exit.Error {
	t.Helper()
	var e *exit.Error
	if !errors.As(err, &e) {
		t.Fatalf("the error is %v", err)
	}
	return e
}

// The removal of a registered Data Object after a failed upload is a request which can be sent twice with the same effect: a busy answer is repeated.
func TestBusyAnswerIsRepeatedForTheCleanup(t *testing.T) {
	stone := &busyStone{answers: []answer{{503, busyBody}, {503, busyBody}, {200, okBody}}}
	c := stone.start(t)
	pauses := pausing(c, 0)
	if err := c.DeleteData(context.Background(), "token", "x"); err != nil {
		t.Fatalf("the delete failed: %v", err)
	}
	if stone.hits() != 3 || len(*pauses) != 2 || (*pauses)[0] != 500*time.Millisecond || (*pauses)[1] != time.Second {
		t.Errorf("%d requests, pauses %v", stone.hits(), *pauses)
	}
}

func TestRepeatDelayDoublesAndIsSpread(t *testing.T) {
	got := []time.Duration{repeatDelay(1, 0), repeatDelay(1, 1), repeatDelay(2, 0), repeatDelay(2, 1), repeatDelay(1, 0.999), repeatDelay(2, 0.999)}
	want := []time.Duration{500, 1500, 1000, 3000, 1499, 2998}
	for i := range want {
		if got[i] != want[i]*time.Millisecond {
			t.Errorf("pause %d is %v, not %v", i, got[i], want[i]*time.Millisecond)
		}
	}
}

// A write which is not safe to send twice is shown to its user, who sends it again: the table does not hold it.
func TestBusyIsNotRepeatedForAWrite(t *testing.T) {
	inA200 := answer{200, busyBody}
	for name, run := range map[string]struct {
		first answer
		do    func(c *Client) error
	}{
		"add data": {answer{503, busyBody}, func(c *Client) error {
			_, err := c.AddData(context.Background(), "t", ProcessDataRequest{})
			return err
		}},
		"update data": {answer{503, busyBody}, func(c *Client) error { return c.UpdateData(context.Background(), "t", "x", ProcessDataRequest{}) }},
		"change settings": {inA200, func(c *Client) error {
			_, err := c.ChangeSettings(context.Background(), Proof{Account: "a", Passphrase: "p"}, map[string]string{"k": "v"})
			return err
		}},
		"create member": {inA200, func(c *Client) error {
			_, err := c.CreateMember(context.Background(), Proof{Account: "a", Passphrase: "p"}, "n", "pw", RoleStandard)
			return err
		}},
		"upload": {answer{503, busyBody}, func(c *Client) error {
			_, err := c.Upload(context.Background(), "t", "x", strings.NewReader("data"), 4)
			return err
		}},
	} {
		stone := &busyStone{answers: []answer{run.first, {200, okBody}}}
		c := stone.start(t)
		pauses := pausing(c, 0)
		err := run.do(c)
		if e := busyAsExit(t, err); e.ReturnCode != 503 {
			t.Errorf("%s: the error is %+v", name, e)
		}
		if stone.hits() != 1 || len(*pauses) != 0 {
			t.Errorf("%s: %d requests, pauses %v", name, stone.hits(), *pauses)
		}
	}
}

func TestBusyStopsAtTheCapAndTheLastAnswerIsTheError(t *testing.T) {
	stone := &busyStone{answers: []answer{{503, busyBody}}}
	c := stone.start(t)
	pauses := pausing(c, 1)
	err := c.DeleteData(context.Background(), "token", "x")
	if e := busyAsExit(t, err); e.ReturnCode != 503 || !strings.Contains(e.ReturnMessage, "repeat the request after a second") {
		t.Errorf("the error is %+v", e)
	}
	if stone.hits() != 3 || len(*pauses) != 2 || (*pauses)[0] != 1500*time.Millisecond || (*pauses)[1] != 3*time.Second {
		t.Errorf("%d requests, pauses %v", stone.hits(), *pauses)
	}
}

// The JSON read of the trustees is answered with HTTP 200 and the busy code in the body.
func TestBusyReadInA200(t *testing.T) {
	stone := &busyStone{answers: []answer{{200, busyBody}, {200, `{"returnCode":200,"returnMessage":"Ok","trustees":[{"circleId":"c1"}]}`}}}
	c := stone.start(t)
	pausing(c, 0)
	trustees, err := c.MyTrustees(context.Background(), "token")
	if err != nil || len(trustees) != 1 || stone.hits() != 2 {
		t.Errorf("%v, %v, %d requests", trustees, err, stone.hits())
	}
}

// The answer of a busy try does not stay in what the caller gets: Go decodes into what is there.
func TestBusyTryLeavesNothingInTheResult(t *testing.T) {
	stone := &busyStone{answers: []answer{{503, busyBody}, {200, `{"returnCode":200}`}}}
	c := stone.start(t)
	pausing(c, 0)
	out := &ProcessDataResponse{}
	if err := c.callAt(context.Background(), OpDeleteData, "/data/x", "t", nil, out, &out.Envelope); err != nil {
		t.Fatal(err)
	}
	if out.ReturnMessage != "" || out.ReturnCode != 200 {
		t.Errorf("the result holds %+v", out.Envelope)
	}
}

func TestBusyPauseEndsWithTheContext(t *testing.T) {
	stone := &busyStone{answers: []answer{{503, busyBody}, {200, okBody}}}
	c := stone.start(t)
	ctx, cancel := context.WithCancel(context.Background())
	c.Pause = func(ctx context.Context, _ time.Duration) error {
		cancel()
		return ctx.Err()
	}
	err := c.DeleteData(ctx, "token", "x")
	if e := busyAsExit(t, err); e.ReturnCode != 503 {
		t.Errorf("the error is %+v", e)
	}
	if stone.hits() != 1 {
		t.Errorf("%d requests", stone.hits())
	}
}

// The real pause is a timer which the context ends.
func TestTheRealPauseHonoursTheContext(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if err := (&Client{}).pause(ctx, time.Hour); !errors.Is(err, context.Canceled) {
		t.Errorf("the pause ended with %v", err)
	}
}

func TestDownloadAnswersBusyOnceThenWorks(t *testing.T) {
	stone := &busyStone{answers: []answer{{503, busyBody}, {200, "hello"}}}
	c := stone.start(t)
	pausing(c, 0)
	content, err := c.Download(context.Background(), "token", "x", 0, "")
	if err != nil {
		t.Fatal(err)
	}
	data, _ := io.ReadAll(content.Body)
	content.Body.Close()
	if string(data) != "hello" || stone.hits() != 2 {
		t.Errorf("%q after %d requests", data, stone.hits())
	}
}

// A HEAD has no body: the status is all there is, so a 503 is taken as the stone's.
func TestHeadAnswersBusyOnceThenWorks(t *testing.T) {
	stone := &busyStone{answers: []answer{{503, ""}, {200, ""}}}
	c := stone.start(t)
	pausing(c, 0)
	if _, err := c.Head(context.Background(), "token", "x"); err != nil || stone.hits() != 2 {
		t.Errorf("%v after %d requests", err, stone.hits())
	}
}

// A 503 of a gateway has no return code: it is not the stone's, and is not repeated.
func TestAGatewayAnswerIsNotRepeated(t *testing.T) {
	stone := &busyStone{answers: []answer{{503, "<html>Bad gateway</html>"}, {200, "hello"}}}
	c := stone.start(t)
	pauses := pausing(c, 0)
	if _, err := c.Download(context.Background(), "token", "x", 0, ""); err == nil || stone.hits() != 1 || len(*pauses) != 0 {
		t.Errorf("%v after %d requests, pauses %v", err, stone.hits(), *pauses)
	}
}

// A row of busy.json repeats at least once, and so does the general number: Rune reads a missing number as the general one, and so must Tolk, which can't tell a missing number from a 0.
func TestEveryRowRepeatsAtLeastOnce(t *testing.T) {
	var raw struct {
		Repeats int `json:"repeats"`
		Rows    []struct {
			Method  string `json:"method"`
			Path    string `json:"path"`
			Repeats *int   `json:"repeats"`
		} `json:"rows"`
	}
	if err := json.Unmarshal(rune.Busy, &raw); err != nil || raw.Repeats < 1 || len(raw.Rows) == 0 {
		t.Fatalf("the table: %v, %d, %d rows", err, raw.Repeats, len(raw.Rows))
	}
	for _, row := range raw.Rows {
		if row.Repeats != nil && *row.Repeats < 1 {
			t.Errorf("%s %s repeats %d times", row.Method, row.Path, *row.Repeats)
		}
	}
}

// What is repeated is the table of busy.json, which Rune reads too: its vectors, and every operation of the client decided.
func TestRepeatableTableMatchesTheSharedVectors(t *testing.T) {
	var shared struct {
		Vectors []struct {
			Method  string `json:"method"`
			Path    string `json:"path"`
			Repeats int    `json:"repeats"`
		} `json:"vectors"`
	}
	if err := json.Unmarshal(rune.Busy, &shared); err != nil || len(shared.Vectors) < 10 {
		t.Fatalf("the vectors: %v, %d", err, len(shared.Vectors))
	}
	for _, v := range shared.Vectors {
		if got := repeatable(Operation{Method: v.Method, Path: v.Path}); got != v.Repeats {
			t.Errorf("%s %s is repeated %d times, the table says %d", v.Method, v.Path, got, v.Repeats)
		}
	}
	// A new operation must be decided here: only a read, a delete of a Data Object and the JSON read of the trustees are repeated.
	for _, op := range Operations {
		want := 0
		if op.Method == "GET" || op.Method == "HEAD" || op == OpDeleteData || op == OpMyTrustees {
			want = 2
		}
		if got := repeatable(op); got != want {
			t.Errorf("%s %s is repeated %d times, not %d", op.Method, op.Path, got, want)
		}
	}
}

package service

import (
	"context"
	"errors"
	"strconv"
	"strings"
	"sync"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
)

// roomsWorld is a stone with the plain room "Plain" and the chamber
// "Vault" (a mark by the stone, no keys: Tolk has none), and the Stone object
// of the administrator on it.
func roomsWorld(t *testing.T) (*fakestone.Stone, *Stone) {
	t.Helper()
	stone := fakestone.New("admin secret")
	t.Cleanup(stone.Close)
	stone.AddRoom("Plain", "admin", "ADMIN")
	stone.AddRoom("Vault", "admin", "ADMIN")
	stone.MakeChamber("Vault")
	container := &config.Container{Default: "work", Stones: map[string]config.Stone{
		"work": {URL: stone.URL(), Account: "admin", Passphrase: "admin secret"}}}
	access := Direct(container)
	t.Cleanup(access.Close)
	svc := NewService(access)
	t.Cleanup(svc.Close)
	st, err := svc.Stone(context.Background(), "work")
	if err != nil {
		t.Fatal(err)
	}
	return stone, st
}

func refusedAs(t *testing.T, what string, err error, reason string) {
	t.Helper()
	var e *exit.Error
	if !errors.As(err, &e) || e.Code != exit.Refused || e.Reason != reason {
		t.Errorf("%s: %v (want exit code 7, reason %q)", what, err, reason)
	}
}

// After ForgetRooms the list is read again, and under many goroutines which
// forget and read the list (and renew the session token) the answer is always
// the same. Run with -race for this package once by hand: the project's gate
// has no such step.
func TestRoomsAfterForgetAndConcurrent(t *testing.T) {
	_, st := roomsWorld(t)
	ctx := context.Background()
	if _, err := st.Rooms(ctx); err != nil {
		t.Fatal(err)
	}
	st.ForgetRooms()
	rooms, err := st.Rooms(ctx)
	if err != nil || len(rooms) != 2 {
		t.Fatalf("after ForgetRooms: %d rooms, %v", len(rooms), err)
	}

	// The same answer every time: two rooms, "Vault" the chamber.
	check := func(list []Room, err error) string {
		if err != nil || len(list) != 2 {
			return "the list: " + errText(err)
		}
		chambers := 0
		for _, room := range list {
			if room.Chamber() {
				chambers++
				if room.Name != "Vault" {
					return "a chamber which is not Vault: " + room.Name
				}
			}
		}
		if chambers != 1 {
			return "chambers in the list: " + strconv.Itoa(chambers)
		}
		return ""
	}
	var group sync.WaitGroup
	failures := make(chan string, 1000)
	fail := func(text string) {
		select {
		case failures <- text:
		default:
		}
	}
	for i := 0; i < 8; i++ {
		group.Add(4)
		go func() {
			defer group.Done()
			for n := 0; n < 20; n++ {
				_ = st.Token()
				_ = st.Do(ctx, func(string) error { return &exit.Error{ReturnCode: 401} })
			}
		}()
		go func() {
			defer group.Done()
			for n := 0; n < 20; n++ {
				st.ForgetRooms()
			}
		}()
		for range 2 {
			go func() {
				defer group.Done()
				for n := 0; n < 20; n++ {
					if text := check(st.Rooms(ctx)); text != "" {
						fail(text)
					}
				}
			}()
		}
	}
	group.Wait()
	close(failures)
	for text := range failures {
		t.Error(text)
		break
	}
}

func errText(err error) string {
	if err == nil {
		return "no error"
	}
	return err.Error()
}

// Criterion 21 (service level): the list says the room is plain; the stone
// then makes it a chamber; the destination check reads the room's own row
// once and refuses, before any request names a file.
func TestCheckDestinationReadsTheFreshMark(t *testing.T) {
	stone, st := roomsWorld(t)
	ctx := context.Background()
	room, err := st.Room(ctx, "Plain")
	if err != nil {
		t.Fatal(err)
	}
	// Plain in the list and at the stone: one read of the row.
	before := len(stone.Requests())
	if err := st.CheckDestination(ctx, room); err != nil {
		t.Fatalf("a plain room: %v", err)
	}
	rows := 0
	for _, request := range stone.Requests()[before:] {
		if strings.HasPrefix(request, "GET /api/v1/circles/"+room.ID) {
			rows++
		} else {
			t.Errorf("an unexpected request: %s", request)
		}
	}
	if rows != 1 {
		t.Errorf("the check read the row %d times, want 1", rows)
	}
	// The list is now stale.
	stone.MakeChamber("Plain")
	refusedAs(t, "a room which became a chamber", st.CheckDestination(ctx, room), exit.ReasonChamber)
	// Read-only: the check asks nothing more.
	reader := *room
	reader.Trust = "READ"
	before = len(stone.Requests())
	if err := st.CheckDestination(ctx, &reader); err != nil {
		t.Errorf("a room to read only: %v", err)
	}
	if got := len(stone.Requests()) - before; got != 0 {
		t.Errorf("a room to read only asked %d requests", got)
	}
}

// Criterion 23: the check of the destination reads the flag too: a room
// which became a chamber with no shared value is refused.
func TestCheckDestinationFlagWithoutValue(t *testing.T) {
	stone, st := roomsWorld(t)
	ctx := context.Background()
	room, err := st.Room(ctx, "Plain")
	if err != nil {
		t.Fatal(err)
	}
	stone.SetChamber("Plain", true)
	refusedAs(t, "flag, no value", st.CheckDestination(ctx, room), exit.ReasonChamber)
}

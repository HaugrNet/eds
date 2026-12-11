package service

import (
	"context"
	"errors"
	"strings"
	"sync"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
)

// sealerWorld is a stone with the plain room "Plain" and the chamber
// "Vault" (a mark by the stone, no keys: Tolk has none), and the Stone object
// of the administrator on it.
func sealerWorld(t *testing.T) (*fakestone.Stone, *Stone) {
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

// Criterion 6 and 7: the seam passes the bytes of a plain room and refuses
// a chamber; a room with no row, and the zero room, is unknown.
func TestUnknownRoomSealerRefuses(t *testing.T) {
	stone, st := sealerWorld(t)
	ctx := context.Background()
	plain := stone.RoomID("Plain")
	got, err := st.Protect(ctx, plain, "chat|message", []byte("hello"))
	if err != nil || string(got) != "hello" {
		t.Errorf("Protect in a plain room: %q, %v", got, err)
	}
	got, err = st.Reveal(ctx, plain, "chat|message", []byte("hello"))
	if err != nil || string(got) != "hello" {
		t.Errorf("Reveal in a plain room: %q, %v", got, err)
	}
	vault := stone.RoomID("Vault")
	_, err = st.Protect(ctx, vault, "chat|message", []byte("secret"))
	refusedAs(t, "Protect in a chamber", err, exit.ReasonChamber)
	_, err = st.Reveal(ctx, vault, "chat|message", []byte("secret"))
	refusedAs(t, "Reveal in a chamber", err, exit.ReasonChamber)
	_, err = st.Protect(ctx, "no-such-room", "chat|message", []byte("x"))
	refusedAs(t, "Protect in a room with no row", err, exit.ReasonUnknown)
	_, err = st.Reveal(ctx, "", "chat|message", []byte("x"))
	refusedAs(t, "Reveal in the zero room", err, exit.ReasonUnknown)
}

// Criterion 23 (a) and (b): after ForgetRooms the seam reloads the list (a
// plain room does not become unknown), and under many goroutines which
// forget and read the list the result is always the same. Run with
// -race for this package once by hand: the project's gate has no such step.
func TestSealerAfterForgetAndConcurrent(t *testing.T) {
	stone, st := sealerWorld(t)
	ctx := context.Background()
	plain, vault := stone.RoomID("Plain"), stone.RoomID("Vault")
	if _, err := st.Rooms(ctx); err != nil {
		t.Fatal(err)
	}
	st.ForgetRooms()
	if got, err := st.Reveal(ctx, plain, "", []byte("x")); err != nil || string(got) != "x" {
		t.Errorf("after ForgetRooms a plain room: %q, %v", got, err)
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
		group.Add(3)
		// The session token is read by Reveal (through Rooms and Do) while
		// others renew and read it.
		group.Add(1)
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
				if got, err := st.Reveal(ctx, plain, "", []byte("x")); err != nil || string(got) != "x" {
					fail("a plain room did not pass: " + errText(err))
				}
				var e *exit.Error
				if _, err := st.Protect(ctx, vault, "", []byte("x")); !errors.As(err, &e) || e.Reason != exit.ReasonChamber {
					fail("a chamber was not refused: " + errText(err))
				}
			}
		}()
		go func() {
			defer group.Done()
			for n := 0; n < 20; n++ {
				st.ForgetRooms()
			}
		}()
		go func() {
			defer group.Done()
			for n := 0; n < 20; n++ {
				if rooms, err := st.Rooms(ctx); err != nil || len(rooms) != 2 {
					fail("the list: " + errText(err))
				}
			}
		}()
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
	stone, st := sealerWorld(t)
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

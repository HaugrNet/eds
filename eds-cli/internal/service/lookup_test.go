package service

import (
	"context"
	"errors"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// T6a: a name and an ID are both tried; when they name two different objects the lookup is
// refused (R9-TOLK-1), and when they name one object, or only one matches, nothing changes.

// usageError checks an error is exit 2 and its text holds all the parts.
func usageError(t *testing.T, what string, err error, parts ...string) {
	t.Helper()
	var e *exit.Error
	if !errors.As(err, &e) || e.Code != exit.Usage {
		t.Errorf("%s: %v (want exit code %d)", what, err, exit.Usage)
		return
	}
	for _, part := range parts {
		if !strings.Contains(e.Message, part) {
			t.Errorf("%s: the text %q lacks %q", what, e.Message, part)
		}
	}
}

func TestRoomNamedLikeTheIDOfAnotherRoomIsRefused(t *testing.T) {
	fake, st := roomsWorld(t)
	ctx := context.Background()
	plainID := fake.RoomID("Plain")
	decoyID := fake.AddRoom(plainID, "admin", "ADMIN")

	room, err := st.Room(ctx, plainID)
	if room != nil {
		t.Errorf("the lookup of %q gave the room %q", plainID, room.Name)
	}
	usageError(t, "name and ID of two rooms", err, plainID, decoyID, "ID")

	// Each object is still reachable: the one which the name hid by its ID is not reachable by that
	// string, but the room named like the ID is reached by the ID of its own, and Plain by its name.
	if room, err := st.Room(ctx, "Plain"); err != nil || room.ID != plainID {
		t.Errorf("Plain by its name: %v", err)
	}
	if room, err := st.Room(ctx, decoyID); err != nil || room.Name != plainID {
		t.Errorf("the decoy by its own ID: %v", err)
	}
}

func TestRoomLookupWhichIsNotAmbiguousStaysAsItWas(t *testing.T) {
	fake, st := roomsWorld(t)
	ctx := context.Background()
	plainID := fake.RoomID("Plain")
	for _, nameOrID := range []string{"Plain", plainID} {
		if room, err := st.Room(ctx, nameOrID); err != nil || room.ID != plainID {
			t.Errorf("Room(%q): %v", nameOrID, err)
		}
	}
	// A name which matches no room and no ID.
	_, err := st.Room(ctx, "Nowhere")
	var e *exit.Error
	if !errors.As(err, &e) || e.Code != exit.NotFound {
		t.Errorf("an unknown room: %v (want exit code 4)", err)
	}
}

// entriesWorld puts a file "report" (ID in the first result) and a second entry named like that ID
// at the top of Plain: the name and the ID of two objects.
func entriesWorld(t *testing.T, folder bool) (st *Stone, room *Room, reportID, decoyID string) {
	t.Helper()
	fake, st := roomsWorld(t)
	reportID = fake.PutFile("Plain", "report", []byte("report"))
	if folder {
		decoyID = fake.PutFolder("Plain", reportID)
	} else {
		decoyID = fake.PutFile("Plain", reportID, []byte("decoy"))
	}
	room, err := st.Room(context.Background(), "Plain")
	if err != nil {
		t.Fatal(err)
	}
	return st, room, reportID, decoyID
}

func TestEntryNamedLikeTheIDOfAnotherEntryIsRefused(t *testing.T) {
	ctx := context.Background()
	for _, folder := range []bool{false, true} {
		st, room, reportID, decoyID := entriesWorld(t, folder)
		path := []string{reportID}
		parts := []string{reportID, decoyID, "ID"}

		_, err := st.Find(ctx, room, path)
		usageError(t, "Find", err, parts...)
		_, err = st.File(ctx, room, path)
		usageError(t, "File", err, parts...)
		_, err = st.Folder(ctx, room, path)
		usageError(t, "Folder", err, parts...)
		_, err = st.MakeFolders(ctx, room, path)
		usageError(t, "MakeFolders", err, parts...)
		// In the middle of a path as well.
		_, err = st.Find(ctx, room, []string{reportID, "x"})
		usageError(t, "Find on the way", err, parts...)
	}
}

func TestEntryLookupWhichIsNotAmbiguousStaysAsItWas(t *testing.T) {
	ctx := context.Background()
	fake, st := roomsWorld(t)
	reportID := fake.PutFile("Plain", "report", []byte("report"))
	folderID := fake.PutFolder("Plain", "docs")
	room, err := st.Room(ctx, "Plain")
	if err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"report", reportID} {
		if entry, err := st.File(ctx, room, []string{name}); err != nil || entry.DataID != reportID {
			t.Errorf("File(%q): %v", name, err)
		}
	}
	// The last name of a destination which matches only an ID is still that folder.
	for _, name := range []string{"docs", folderID} {
		if id, err := st.Folder(ctx, room, []string{name}); err != nil || id != folderID {
			t.Errorf("Folder(%q): %q, %v", name, id, err)
		}
	}
	// Names compare exactly: no folding of case, and the spaces are kept as given.
	if _, err := st.File(ctx, room, []string{"Report"}); err == nil {
		t.Error("File(Report) found report")
	}
}

// lookup itself: the same object by name and by ID is not an ambiguity.
func TestLookupOfOneObjectByNameAndID(t *testing.T) {
	same := []Entry{{DataID: "x", DataName: "x"}, {DataID: "y", DataName: "y"}}
	entry, err := lookup(same, "x")
	if err != nil || entry == nil || entry.DataID != "x" {
		t.Errorf("a name equal to its own ID: %v, %v", entry, err)
	}
	none, err := lookup(same, "z")
	if err != nil || none != nil {
		t.Errorf("no match: %v, %v", none, err)
	}
	apart := []Entry{{DataID: "x", DataName: "a"}, {DataID: "y", DataName: "x"}}
	if _, err := lookup(apart, "x"); err == nil {
		t.Error("two objects by name and ID: no error")
	}
}

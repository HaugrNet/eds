package fakestone

import "testing"

// The fake stone, like the stone, moves an entry only under a folder: not under
// a Data Object, a thumbnail or an entry, and not under nothing.
func TestAnEntryIsMovedOnlyUnderAFolder(t *testing.T) {
	s := &Stone{entries: map[string]*Entry{
		"f1": {ID: "f1", RoomID: "room", Folder: true},
		"d1": {ID: "d1", RoomID: "room"},
	}}
	if code, message := s.folderTarget("room", "room"); code != 0 {
		t.Fatalf("the root of the room is a folder, got %d %s", code, message)
	}
	if code, message := s.folderTarget("room", "f1"); code != 0 {
		t.Fatalf("a folder is a target, got %d %s", code, message)
	}
	if code, _ := s.folderTarget("room", "d1"); code != 404 {
		t.Fatalf("a Data Object is no folder: want 404, got %d", code)
	}
	if code, _ := s.folderTarget("room", "nothing"); code != 409 {
		t.Fatalf("a target which does not exist: want 409, got %d", code)
	}
}

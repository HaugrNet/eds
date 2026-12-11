package service

import (
	"context"
	"errors"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// Criterion 5 (T1): a Room built by hand, with no mark, fails closed: every
// file method refuses it with exit code 7 and the reason "unknown", before
// any request (the Stone here has no client at all).
func TestRoomZeroValueRefuses(t *testing.T) {
	room := &Room{ID: "c-1", Name: "Hand", Trust: "ADMIN"}
	check := func(what string, err error) {
		t.Helper()
		var e *exit.Error
		if !errors.As(err, &e) || e.Code != exit.Refused || e.Reason != exit.ReasonUnknown {
			t.Errorf("%s: %v", what, err)
		}
	}
	st := &Stone{}
	ctx := context.Background()
	_, err := st.List(ctx, room, "")
	check("List", err)
	_, err = st.Find(ctx, room, []string{"a"})
	check("Find", err)
	_, err = st.Folder(ctx, room, []string{"a"})
	check("Folder", err)
	_, err = st.File(ctx, room, []string{"a"})
	check("File", err)
	_, err = st.MakeFolders(ctx, room, []string{"a"})
	check("MakeFolders", err)
	if room.Refusal() == nil {
		t.Error("Refusal of the zero mark is nil")
	}
}

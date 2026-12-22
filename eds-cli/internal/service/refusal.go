package service

import (
	"context"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
)

// Tolk does not work with chambers (it has no code for what is in one): it
// neither reads nor changes anything in a chamber, and sends the stone no
// request which names one. A room is marked where the list of rooms is read
// (Rooms); every method which would touch a room's content asks the mark
// first (Refusal).

// roomMark is what the list of rooms says of a room. Its zero value is
// unknown, so a Room built by hand fails closed.
type roomMark int

const (
	markUnknown roomMark = iota // no row of the stone for it, or no mark at all
	markPlain                   // a row with the flag false and no shared value
	markChamber                 // a row with the flag true, or with any shared value (only the row of one room has it): not only a parsable one
)

// markOf is the mark of a room from its row in the stone's list of rooms:
// the stone's flag or a shared value makes a chamber, whichever is present
// (a false flag with a value is refused too). The stone's list of rooms
// carries the flag only: the shared value is in the answer for one room, so
// for a row of the list the flag decides.
func markOf(row client.Circle) roomMark {
	if !row.Chamber && row.CircleKey == "" {
		return markPlain
	}
	return markChamber
}

// Chamber says whether the stone marks the room as a chamber.
func (r Room) Chamber() bool { return r.mark == markChamber }

// Refusal is why Tolk does not touch the files of the room; nil for an
// ordinary room.
func (r Room) Refusal() *exit.Error {
	switch r.mark {
	case markPlain:
		return nil
	case markChamber:
		return chamberRefusal(r.Name)
	}
	return &exit.Error{Code: exit.Refused, Reason: exit.ReasonUnknown, Message: i18n.T("Tolk cannot tell whether the room %q is a chamber (the stone gave no answer for it). It does not touch the files of a room it cannot tell about, and nothing was sent.", r.Name)}
}

// CheckDestination is the guard before a file is written to a room by send
// or cp: the mark of the list, and, for a room the account may write in, the
// room's own row read once more, so that a room which became a chamber after
// the list was read is refused too, before any name is sent. A failed read
// fails closed. (A chamber which the stone presents with no mark is not
// recognised: an accepted limit; TOLK.md, "End-to-end", item "Known limits".)
func (st *Stone) CheckDestination(ctx context.Context, room *Room) error {
	if refusal := room.Refusal(); refusal != nil {
		return refusal
	}
	if !room.CanWrite() {
		return nil
	}
	return st.freshMark(ctx, room)
}

// freshMark reads the row of the room and refuses it unless it is plain.
func (st *Stone) freshMark(ctx context.Context, room *Room) error {
	var row *client.Circle
	if err := st.Do(ctx, func(token string) error {
		var err error
		row, err = st.Client.Circle(ctx, token, room.ID)
		return err
	}); err != nil {
		return err
	}
	if markOf(*row) != markPlain {
		return chamberRefusal(room.Name)
	}
	return nil
}

func chamberRefusal(name string) *exit.Error {
	return &exit.Error{Code: exit.Refused, Reason: exit.ReasonChamber, Message: i18n.T("The room %q is a chamber (end-to-end encrypted). Tolk does not work with chambers: it neither reads nor changes anything in it, and nothing was sent. Use Rune for a chamber.", name)}
}

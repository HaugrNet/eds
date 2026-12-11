package service

import (
	"context"
)

// The seam of chat and features. Tolk does not work with chambers, and has
// no code for their encrypted form; what chat and the features still hand
// content to (the Sealer of both packages) passes the bytes of an ordinary
// room through and refuses every other room, so nothing of a chamber is
// written in clear or read as if it were plain. T3 deletes this file with
// the callers.

// markOfID is the room, with its mark, from the list the stone object holds
// (loaded when ForgetRooms emptied it); a room with no row is unknown.
func (st *Stone) markOfID(ctx context.Context, circleID string) (Room, error) {
	rooms, err := st.Rooms(ctx)
	if err != nil {
		return Room{}, err
	}
	for _, room := range rooms {
		if room.ID == circleID {
			return room, nil
		}
	}
	return Room{ID: circleID}, nil
}

// Protect is what goes to the stone for a content of a room which is in
// memory: the content itself, for an ordinary room; a refusal (exit code 7)
// for a chamber or a room Tolk can't tell about. what is not used.
func (st *Stone) Protect(ctx context.Context, circleID, what string, plain []byte) ([]byte, error) {
	room, err := st.markOfID(ctx, circleID)
	if err != nil {
		return nil, err
	}
	if refusal := room.Refusal(); refusal != nil {
		return nil, refusal
	}
	return plain, nil
}

// Reveal is a content of a room as it came from the stone: as it is for an
// ordinary room; a refusal (exit code 7) for any other.
func (st *Stone) Reveal(ctx context.Context, circleID, what string, stored []byte) ([]byte, error) {
	room, err := st.markOfID(ctx, circleID)
	if err != nil {
		return nil, err
	}
	if refusal := room.Refusal(); refusal != nil {
		return nil, refusal
	}
	return stored, nil
}

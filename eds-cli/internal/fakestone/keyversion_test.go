package fakestone

import (
	"context"
	"errors"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// R2.5: the fake stone, like the stone, sets secrets for a key version only
// if the room is at it, and takes a new key of that version or the next.
func TestSecretsAreSetOnlyForTheKeyVersionTheRequestStandsOn(t *testing.T) {
	stone := New("admin secret")
	defer stone.Close()
	stone.AddUser("alice", "alice secret")
	stone.AddUser("bob", "bob secret")
	stone.AddRoom("Vault", "alice", "ADMIN", "bob", "READ")
	room := stone.RoomID("Vault")

	ctx := context.Background()
	c := client.New(stone.URL())
	token, alice, err := c.LoginAs(ctx, "alice", "alice secret")
	if err != nil {
		t.Fatal(err)
	}
	_, bob, err := c.LoginAs(ctx, "bob", "bob secret")
	if err != nil {
		t.Fatal(err)
	}
	version := func(n int) *string {
		value := `{"e2e":1,"version":` + string(rune('0'+n)) + `}`
		return &value
	}
	set := func(keyVersion int, key *string, member, secret string) error {
		return c.SetSecrets(ctx, token, room, keyVersion, []client.TrusteeSecret{{MemberID: member, Secret: secret}}, key)
	}
	refused := func(err error) bool {
		var e *exit.Error
		return errors.As(err, &e) && e.ReturnCode == 412
	}

	if err := set(0, version(1), alice, "first"); err != nil {
		t.Fatalf("the first key: %v", err)
	}
	if err := set(1, version(2), alice, "second"); err != nil {
		t.Fatalf("the key changed from version 1: %v", err)
	}
	// A device which still has version 1.
	if err := set(1, nil, bob, "the old key for bob"); !refused(err) {
		t.Errorf("a repair on version 1 was not refused: %v", err)
	}
	if got := stone.Secret("Vault", "bob"); got != "" {
		t.Errorf("bob was given %q by a refused request", got)
	}
	if err := set(1, version(2), alice, "from the stale one"); !refused(err) {
		t.Errorf("a key change from version 1 was not refused: %v", err)
	}
	if err := set(2, nil, bob, "the key of version 2"); err != nil {
		t.Errorf("a repair on version 2: %v", err)
	}
	if err := set(2, version(1), alice, "back"); !refused(err) {
		t.Errorf("a key which goes down was not refused: %v", err)
	}
	if err := set(2, version(4), alice, "far"); !refused(err) {
		t.Errorf("a key which skips a version was not refused: %v", err)
	}
}

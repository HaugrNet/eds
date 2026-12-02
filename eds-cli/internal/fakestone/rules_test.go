package fakestone

import "testing"

// The fake stone, like the stone, lets the author of an entry change it only
// while the author may still add entries of its kind.
func TestTheAuthorWritesOnlyWhileItMayAddTheKind(t *testing.T) {
	event := kindRule{Add: "WRITE", Change: []string{"author", "administrators"}}
	if !may(event.Change, event, "WRITE", true) {
		t.Fatal("an author who may write must change its entry")
	}
	if may(event.Change, event, "READ", true) {
		t.Fatal("an author given READ must not change its entry")
	}
	if !may(event.Change, event, "ADMIN", false) {
		t.Fatal("an administrator must change any entry")
	}
	receipt := kindRule{Add: "READ", Change: []string{"author"}}
	if !may(receipt.Change, receipt, "READ", true) {
		t.Fatal("an author must change its entry of a kind everyone may add")
	}
}

package commands

import (
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// The features a stone offers, with Rune's words: listed, withdrawn, offered
// again, and as JSON.
func TestFeaturesOfStone(t *testing.T) {
	work, _ := world(t)
	out := must(t, "", "stone", "features")
	for _, word := range []string{"Chat", "Calendar", "Plans", "Location", "offered, version 1"} {
		if !strings.Contains(out, word) {
			t.Errorf("the features of the stone lack %q:\n%s", word, out)
		}
	}
	must(t, "", "stone", "features", "withdraw", "location")
	if out := must(t, "", "stone", "features"); !strings.Contains(out, "not offered") {
		t.Errorf("after withdrawing: %s", out)
	}
	must(t, "", "stone", "features", "offer", "location")
	if out := must(t, "", "stone", "features"); strings.Contains(out, "not offered") {
		t.Errorf("after offering again: %s", out)
	}
	listed := object(t, must(t, "", "stone", "features", "--output", "json"))
	if list, _ := listed["features"].([]any); len(list) != 5 {
		t.Errorf("the features as JSON: %v", listed)
	}
	if code, _, _ := run("", "stone", "features", "offer", "nothing"); code != exit.Usage {
		t.Errorf("a feature nobody knows was offered: code %d", code)
	}
	// Who isn't the Stone Administrator can't offer, and is told who can.
	must(t, "birgit secret\n", "register", "stone", "birgit", "--url", work.URL(), "--account", "birgit", "--passphrase-stdin")
	if code, _, _ := run("", "stone", "features", "offer", "chat", "--stone", "birgit"); code == exit.OK {
		t.Error("someone else offered a feature")
	}
}

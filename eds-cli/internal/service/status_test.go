package service

import (
	"context"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/agent"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// keyless is an Access with one stone of the container which has neither a status key nor an account.
type keyless struct{ fakeAccess }

func (keyless) Stones() ([]agent.StoneInfo, map[string][]string, error) {
	return []agent.StoneInfo{{Name: "gate", URL: "http://stone/api/v1"}}, nil, nil
}

// A stone without a key and without an account can not be asked, and says so in a few words
// (T7, 16); it is not asked to log in.
func TestStatusOfAStoneWithoutKeyOrAccount(t *testing.T) {
	access := &keyless{}
	_, err := NewService(access).Status(context.Background(), "gate", 0, false)
	e, ok := err.(*exit.Error)
	if !ok || e.Code != exit.Usage || !strings.Contains(e.Message, "no status key") {
		t.Errorf("the status of a stone without a key: %v", err)
	}
	if access.logins != 0 {
		t.Errorf("logged in %d times", access.logins)
	}
}

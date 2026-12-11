package commands

import (
	"bytes"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// At a terminal, registering an account which an administrator made asks
// for the new passphrase at once, and keeps it.
func TestRegisteringAnAccountAnAdministratorMadeAsksForAPassphrase(t *testing.T) {
	work, _ := world(t)
	work.AddMadeUser("dina", "dina is given this passphrase")
	t.Setenv("CI", "")

	answers := []string{"dina is given this passphrase", "dina chooses this one", "dina chooses this one"}
	var out, errOut bytes.Buffer
	env := &Env{In: strings.NewReader(""), Out: &out, Err: &errOut, StdinTTY: true, StdoutTTY: true,
		ReadPassword: func(string) (string, error) {
			next := answers[0]
			answers = answers[1:]
			return next, nil
		}}
	if code := Run([]string{"register", "stone", "dina", "--url", work.URL(), "--account", "dina"}, env); code != exit.OK {
		t.Fatalf("register: code %d, %s", code, errOut.String())
	}
	if len(answers) != 0 || !strings.Contains(errOut.String()+out.String(), "Choose a passphrase of your own") {
		t.Errorf("not asked for the new passphrase: %d answers left\n%s%s", len(answers), out.String(), errOut.String())
	}
	// The container has the new one: nothing more is asked.
	must(t, "", "rooms", "--stone", "dina")
}

package commands

import (
	"bytes"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// An account which an administrator made has the passphrase the
// administrator knows, so its Member chooses their own first: the stone
// allows nothing else until then.
func TestAnAccountAnAdministratorMadeChoosesItsPassphrase(t *testing.T) {
	work, _ := world(t)
	work.AddMadeUser("carl", "carl is given this passphrase")

	// Nobody is at the terminal to choose one: Tolk says so, and how to go on.
	code, _, errOut := run("carl is given this passphrase\n", "register", "stone", "carl", "--url", work.URL(), "--account", "carl", "--passphrase-stdin")
	if code != exit.Auth || !strings.Contains(errOut, "made by an administrator") || !strings.Contains(errOut, "tolk passphrase --passphrase-stdin") {
		t.Fatalf("register without anybody to ask: code %d, %s", code, errOut)
	}

	// Registered without the check, everything the stone refuses is told in
	// one way, and the way out.
	must(t, "carl is given this passphrase\n", "register", "stone", "carl", "--url", work.URL(), "--account", "carl", "--passphrase-stdin", "--no-check")
	code, _, errOut = run("", "rooms", "--stone", "carl")
	if code != exit.Auth || !strings.Contains(errOut, "Choose a passphrase of your own first: run 'tolk passphrase'") {
		t.Fatalf("a room list before choosing: code %d, %s", code, errOut)
	}

	// The passphrase the account was made with is no choice.
	if code, _, errOut = run("carl is given this passphrase\n", "passphrase", "--stone", "carl", "--passphrase-stdin"); code == exit.OK || !strings.Contains(errOut, "other than the one you were given") {
		t.Fatalf("the same passphrase: code %d, %s", code, errOut)
	}
	must(t, "carl chose this one himself\n", "passphrase", "--stone", "carl", "--passphrase-stdin")
	must(t, "", "rooms", "--stone", "carl")
}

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

// What Tolk makes for another person is told to need their own choice.
func TestAUserMadeByTolkIsToldToChoose(t *testing.T) {
	world(t)
	out := must(t, "some made passphrase\n", "user", "new", "erik", "--passphrase-stdin")
	_, _, errOut := run("some made passphrase\n", "user", "new", "frida", "--passphrase-stdin")
	if !strings.Contains(out+errOut, "must choose a passphrase of their own") {
		t.Errorf("the choice isn't told:\n%s%s", out, errOut)
	}
}

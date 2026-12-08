package commands

import (
	"bytes"
	"os"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
)

// The acts which last carry the account's passphrase, which the container keeps (AUTH-4). Without a passphrase file, Tolk asks for
// the container's passphrase once, at the terminal, and uses it for the act too: not a second time.
func TestAnActWhichLastsAsksTheContainersPassphraseOnce(t *testing.T) {
	world(t)
	file := os.Getenv(service.EnvPassphraseFile)
	t.Setenv(service.EnvPassphraseFile, "")
	t.Setenv("CI", "")
	asked := 0
	var out, errOut bytes.Buffer
	code := Run([]string{"user", "new", "olaf", "--passphrase-stdin"}, &Env{
		In: strings.NewReader("some passphrase\n"), Out: &out, Err: &errOut, StdinTTY: true, StdoutTTY: true,
		ReadPassword: func(label string) (string, error) {
			asked++
			return testPassphrase, nil
		},
	})
	if code != exit.OK {
		t.Fatalf("exit code %d\n%s", code, errOut.String())
	}
	if asked != 1 {
		t.Errorf("the container's passphrase was asked for %d times, not once", asked)
	}
	t.Setenv(service.EnvPassphraseFile, file)
	if users := must(t, "", "users"); !strings.Contains(users, "olaf") {
		t.Errorf("olaf was not made:\n%s", users)
	}
}

// A script gives the container's passphrase in the file; every act which lasts uses it, several rooms with one opening.
func TestActsWhichLastUseThePassphraseFile(t *testing.T) {
	work, _ := world(t)
	work.AddUser("olaf", "olaf secret")
	work.AddRoom("Garden", "admin", "ADMIN")
	out := must(t, "", "add", "olaf", "--room", "Garden", "--room", "Archive", "--access", "read", "--output", "json")
	if got := results(t, out); len(got) != 2 || !got[0].OK || !got[1].OK {
		t.Errorf("add to two rooms: %+v", got)
	}
	must(t, "", "access", "olaf", "admin", "--room", "Garden")
	if out = must(t, "", "members", "--room", "Garden"); !strings.Contains(out, "olaf") {
		t.Errorf("members:\n%s", out)
	}
}

// With neither the passphrase file nor a terminal, an act which lasts stops with exit code 3 and says what is missing; the stone
// was not asked for anything.
func TestAnActWhichLastsStopsWithoutAFileOrATerminal(t *testing.T) {
	work, _ := world(t)
	t.Setenv(service.EnvPassphraseFile, "")
	code, _, errOut := run("some passphrase\n", "user", "new", "olaf", "--passphrase-stdin")
	if code != exit.Auth {
		t.Errorf("exit code %d, want %d\n%s", code, exit.Auth, errOut)
	}
	if !strings.Contains(errOut, "TOLK_PASSPHRASE_FILE") {
		t.Errorf("the refusal does not say what is missing:\n%s", errOut)
	}
	if work.Refusals() != 0 {
		t.Errorf("the stone was asked: %d refusals", work.Refusals())
	}
}

// A stone which does not take the passphrase the container keeps is a refusal in the words of Tolk (exit code 3, the name of the
// stone and the remedy), and with several rooms it is asked once: the other rooms get the same refusal, so the wrong passphrase
// counts once against the account.
func TestAWrongPassphraseOfAnActWhichLastsCountsOnce(t *testing.T) {
	work, _ := world(t)
	work.AddUser("olaf", "olaf secret")
	work.RefuseLasting(true)

	code, _, errOut := run("some passphrase\n", "user", "new", "dora", "--passphrase-stdin")
	if code != exit.Auth || !strings.Contains(errOut, "tolk update stone work") {
		t.Errorf("a refused passphrase: exit code %d\n%s", code, errOut)
	}
	if work.Refusals() != 1 {
		t.Errorf("one act: %d refusals, want 1", work.Refusals())
	}

	code, out, _ := run("", "add", "olaf", "--room", "Projects", "--room", "Archive", "--access", "read", "--output", "json")
	if code == exit.OK {
		t.Errorf("add with a refused passphrase succeeded:\n%s", out)
	}
	if got := results(t, out); len(got) != 2 || got[0].OK || got[1].OK {
		t.Errorf("add to two rooms: %+v", got)
	}
	if work.Refusals() != 2 {
		t.Errorf("add to two rooms: %d refusals in all, want 2 (one for this command)", work.Refusals())
	}
}

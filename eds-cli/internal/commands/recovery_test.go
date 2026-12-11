package commands

import (
	"bytes"
	"encoding/base64"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
)

// shownCode is the account recovery code of the fake stones as Tolk shows it.
func shownCode(t *testing.T) string {
	t.Helper()
	raw, err := base64.StdEncoding.DecodeString(fakestone.RecoveryCode)
	if err != nil || len(raw) != 32 {
		t.Fatalf("the fake code: %v", err)
	}
	return groupCode(raw)
}

// notKept fails if the container's file holds the code in any form.
func notKept(t *testing.T, dir string) {
	t.Helper()
	raw, _ := os.ReadFile(filepath.Join(dir, "config.json"))
	if strings.Contains(string(raw), fakestone.RecoveryCode) || strings.Contains(string(raw), shownCode(t)) {
		t.Errorf("config.json holds the account recovery code")
	}
}

// The claim code comes from standard input, before the passphrase, and the
// account recovery code of the claim is shown once and never kept.
func TestTheClaimShowsTheAccountRecoveryCode(t *testing.T) {
	dir := setup(t)
	t.Setenv(EnvClaimCode, "")
	srv := freshStone(t, "ABCD-EFGH-IJKL-MNOP")
	must(t, "", "init")

	code, out, errOut := run("ABCD-EFGH-IJKL-MNOP\nsecret\n", "register", "stone", "new", "--url", srv.URL, "--account", "admin", "--passphrase-stdin", "--claim-code-stdin")
	if code != exit.OK {
		t.Fatalf("with --claim-code-stdin: code %d, %s", code, errOut)
	}
	if !strings.Contains(errOut, shownCode(t)) || !strings.Contains(errOut, "account recovery code") || strings.Contains(out, shownCode(t)) {
		t.Errorf("the code is not shown on standard error:\n%s\n%s", out, errOut)
	}
	if strings.Contains(errOut, "Warning: the claim code") {
		t.Errorf("warned without an argument: %s", errOut)
	}
	notKept(t, dir)

	// As JSON, the code is in the data and nowhere else.
	code, out, errOut = run("ABCD-EFGH-IJKL-MNOP\nsecret\n", "register", "stone", "json", "--url", srv.URL, "--account", "admin", "--passphrase-stdin", "--claim-code-stdin", "--output", "json")
	if code != exit.OK || object(t, out)["accountRecoveryCode"] != shownCode(t) || strings.Contains(errOut, shownCode(t)) {
		t.Errorf("as JSON: code %d\n%s\n%s", code, out, errOut)
	}
	notKept(t, dir)
}

// A claim code as an argument works, with a warning; both ways at once, or
// none on standard input, are refused before anything is sent.
func TestTheClaimCodeAsAnArgumentIsWarnedAbout(t *testing.T) {
	setup(t)
	t.Setenv(EnvClaimCode, "")
	srv := freshStone(t, "ABCD-EFGH-IJKL-MNOP")
	must(t, "", "init")

	code, _, errOut := run("secret\n", "register", "stone", "flag", "--url", srv.URL, "--account", "admin", "--passphrase-stdin", "--claim-code", "ABCD-EFGH-IJKL-MNOP")
	if code != exit.OK || !strings.Contains(errOut, "Warning: the claim code is in the command line") {
		t.Errorf("with --claim-code: code %d, %s", code, errOut)
	}
	code, _, errOut = run("ABCD-EFGH-IJKL-MNOP\nsecret\n", "register", "stone", "both", "--url", srv.URL, "--account", "admin", "--passphrase-stdin", "--claim-code-stdin", "--claim-code", "x")
	if code != exit.Usage || !strings.Contains(errOut, "not both") {
		t.Errorf("both: code %d, %s", code, errOut)
	}
	code, _, errOut = run("", "update", "stone", "flag", "--account", "admin", "--claim-code-stdin")
	if code != exit.Usage || !strings.Contains(errOut, "No claim code on standard input") {
		t.Errorf("nothing on standard input: code %d, %s", code, errOut)
	}
}

// An account an administrator made chooses its passphrase at register, at a terminal: the code the stone then issues is shown once on
// standard error and never kept (checkAndChoose).
func TestRegisteringAMadeAccountShowsTheAccountRecoveryCode(t *testing.T) {
	work, _ := world(t)
	dir := os.Getenv("TOLK_CONFIG_DIR")
	work.AddMadeUser("carl", "carl is given this passphrase")
	t.Setenv("CI", "")
	answers := []string{"carl is given this passphrase", "carl chose this one himself", "carl chose this one himself"}
	var out, errOut bytes.Buffer
	env := &Env{In: strings.NewReader(""), Out: &out, Err: &errOut, StdinTTY: true, StdoutTTY: true,
		ReadPassword: func(string) (string, error) {
			next := answers[0]
			answers = answers[1:]
			return next, nil
		}}
	code := Run([]string{"register", "stone", "carl", "--url", work.URL(), "--account", "carl"}, env)
	if code != exit.OK || !strings.Contains(errOut.String(), shownCode(t)) || strings.Contains(out.String(), shownCode(t)) {
		t.Errorf("register: code %d\n%s\n%s", code, out.String(), errOut.String())
	}
	notKept(t, dir)
}

// What isn't a code of 32 bytes is shown as it came.
func TestAnOddCodeIsShownAsItCame(t *testing.T) {
	if got := accountRecoveryCode("bm90IDMyIGJ5dGVz"); got != "bm90IDMyIGJ5dGVz" {
		t.Errorf("odd code: %q", got)
	}
}

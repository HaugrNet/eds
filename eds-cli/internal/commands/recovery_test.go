package commands

import (
	"bytes"
	"encoding/base64"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/e2e"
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
	return e2e.RecoveryKey(raw)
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

// The first passphrase a Member chooses for an account an administrator
// made gets a code: shown by 'tolk passphrase', in its JSON as well.
func TestChoosingThePassphraseShowsTheAccountRecoveryCode(t *testing.T) {
	work, _ := world(t)
	dir := os.Getenv("TOLK_CONFIG_DIR")
	work.AddMadeUser("carl", "carl is given this passphrase")
	work.AddMadeUser("cora", "cora is given this passphrase")
	must(t, "carl is given this passphrase\n", "register", "stone", "carl", "--url", work.URL(), "--account", "carl", "--passphrase-stdin", "--no-check")
	must(t, "cora is given this passphrase\n", "register", "stone", "cora", "--url", work.URL(), "--account", "cora", "--passphrase-stdin", "--no-check")

	code, _, errOut := run("carl chose this one himself\n", "passphrase", "--stone", "carl", "--passphrase-stdin")
	if code != exit.OK || !strings.Contains(errOut, shownCode(t)) {
		t.Errorf("passphrase: code %d, %s", code, errOut)
	}
	// A later change gets none from the stone, and none is shown.
	if _, _, errOut = run("carl changed it again\n", "passphrase", "--stone", "carl", "--passphrase-stdin"); strings.Contains(errOut, "account recovery code") {
		t.Errorf("a code shown that the stone did not give: %s", errOut)
	}
	out := must(t, "cora chose this one herself\n", "passphrase", "--stone", "cora", "--passphrase-stdin", "--output", "json")
	if object(t, out)["accountRecoveryCode"] != shownCode(t) {
		t.Errorf("passphrase as JSON: %s", out)
	}
	notKept(t, dir)
}

// An accepted invitation shows the code; at a terminal Tolk waits until it
// is written down.
func TestAcceptingShowsTheAccountRecoveryCode(t *testing.T) {
	world(t)
	link := strings.TrimSpace(must(t, "", "invite", "jørgen", "--room", "Projects", "--access", "read"))
	code, _, errOut := run("a new passphrase\n", "accept", link, "--stone", "j", "--passphrase-stdin")
	if code != exit.OK || !strings.Contains(errOut, shownCode(t)) || strings.Contains(errOut, "nobody can recover") {
		t.Errorf("accept: code %d, %s", code, errOut)
	}

	link = strings.TrimSpace(must(t, "", "invite", "kari", "--room", "Projects", "--access", "read"))
	t.Setenv("CI", "")
	t.Setenv(EnvInviteLink, link)
	var out, errBuf bytes.Buffer
	asked := []string{}
	env := &Env{In: strings.NewReader(""), Out: &out, Err: &errBuf, StdinTTY: true, StdoutTTY: true,
		ReadPassword: func(string) (string, error) { return "kari's new passphrase", nil },
		ReadLine: func(label string) (string, error) {
			asked = append(asked, label)
			return "", nil
		}}
	if code := Run([]string{"accept", "--stone", "k"}, env); code != exit.OK {
		t.Fatalf("accept at a terminal: code %d, %s", code, errBuf.String())
	}
	if !strings.Contains(errBuf.String(), shownCode(t)) || len(asked) == 0 || !strings.Contains(asked[len(asked)-1], "written the account recovery code down") {
		t.Errorf("not waited for: %q\n%s", asked, errBuf.String())
	}
}

// What isn't a code of 32 bytes is shown as it came.
func TestAnOddCodeIsShownAsItCame(t *testing.T) {
	if got := accountRecoveryCode("bm90IDMyIGJ5dGVz"); got != "bm90IDMyIGJ5dGVz" {
		t.Errorf("odd code: %q", got)
	}
}

// A new account recovery code is made with the passphrase Tolk keeps, shown
// once and never kept; removing it gives none.
func TestRecoveryCodeIsRenewedAndRemoved(t *testing.T) {
	world(t)
	dir := os.Getenv(config.EnvDir)
	code, out, errOut := run("", "recovery", "--stone", "work")
	if code != exit.OK || !strings.Contains(errOut, shownCode(t)) || strings.Contains(out, shownCode(t)) {
		t.Fatalf("a new code: %d\n%s\n%s", code, out, errOut)
	}
	notKept(t, dir)
	code, out, errOut = run("", "recovery", "--stone", "work", "--output", "json")
	if code != exit.OK || object(t, out)["accountRecoveryCode"] != shownCode(t) || strings.Contains(errOut, shownCode(t)) {
		t.Errorf("as JSON: %d\n%s\n%s", code, out, errOut)
	}
	code, out, errOut = run("", "recovery", "--stone", "work", "--remove", "--yes")
	if code != exit.OK || strings.Contains(errOut, shownCode(t)) || !strings.Contains(errOut+out, "is removed") {
		t.Errorf("removed: %d\n%s\n%s", code, out, errOut)
	}
	if code, _, _ = run("", "recovery", "--stone", "nowhere"); code != exit.NotFound {
		t.Errorf("an unknown stone: %d", code)
	}
	if code, _, _ = run("", "recovery", "extra"); code != exit.Usage {
		t.Errorf("an argument: %d", code)
	}
}

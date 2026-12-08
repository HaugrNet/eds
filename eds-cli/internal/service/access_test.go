package service

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/agent"
	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
)

// fakeAccess counts logins; each renewal gives a new token.
type fakeAccess struct {
	logins int
	fail   error
}

func (f *fakeAccess) Stones() ([]agent.StoneInfo, map[string][]string, error) { return nil, nil, nil }
func (f *fakeAccess) Secrets(string) (string, string, string, error)          { return "", "", "", nil }
func (f *fakeAccess) Close()                                                  {}
func (f *fakeAccess) Session(_ context.Context, _ string, renew bool) (string, string, error) {
	if f.logins == 0 || renew {
		if f.fail != nil && f.logins > 0 {
			return "", "", f.fail
		}
		f.logins++
	}
	return "http://stone/api/v1", []string{"", "first", "second"}[f.logins], nil
}

func expired() error {
	return &exit.Error{Code: exit.Auth, ReturnCode: 401, Message: "The Session has expired.", ReturnMessage: "The Session has expired."}
}

// stoneWith makes a stone that has logged in once.
func stoneWith(access *fakeAccess) *Stone {
	_, token, _ := access.Session(context.Background(), "", false)
	return &Stone{Name: "work", access: access, token: token}
}

func TestDoRenewsAnExpiredSession(t *testing.T) {
	access := &fakeAccess{}
	var tokens []string
	err := stoneWith(access).Do(context.Background(), func(token string) error {
		tokens = append(tokens, token)
		if token == "first" {
			return expired()
		}
		return nil
	})
	if err != nil || len(tokens) != 2 || tokens[1] != "second" {
		t.Fatalf("err %v, tokens %v", err, tokens)
	}
}

func TestDoRenewsOnlyOnce(t *testing.T) {
	access := &fakeAccess{}
	calls := 0
	err := stoneWith(access).Do(context.Background(), func(string) error {
		calls++
		return expired()
	})
	if err == nil || calls != 2 {
		t.Fatalf("err %v after %d calls", err, calls)
	}
}

func TestDoKeepsOtherErrors(t *testing.T) {
	access := &fakeAccess{}
	calls := 0
	denied := &exit.Error{Code: exit.NotPermitted, ReturnCode: 403, Message: "no"}
	err := stoneWith(access).Do(context.Background(), func(string) error {
		calls++
		return denied
	})
	if err != denied || calls != 1 || access.logins != 1 {
		t.Fatalf("err %v after %d calls, %d logins", err, calls, access.logins)
	}
}

func TestDoReportsAFailedRenewal(t *testing.T) {
	refused := &exit.Error{Code: exit.Auth, ReturnCode: 401, Message: "refused"}
	access := &fakeAccess{fail: refused}
	err := stoneWith(access).Do(context.Background(), func(string) error { return expired() })
	if err != refused {
		t.Fatalf("err %v", err)
	}
}

// The status of several stones is asked for at once, so the sessions of a
// command without an agent are taken from several goroutines.
func TestDirectSessionsAreTakenAtOnce(t *testing.T) {
	stone := fakestone.New("admin secret")
	t.Cleanup(stone.Close)
	container := &config.Container{Stones: map[string]config.Stone{}}
	for i := 0; i < 8; i++ {
		container.Stones[fmt.Sprintf("stone%d", i)] = config.Stone{URL: stone.URL(), Account: "admin", Passphrase: "admin secret"}
	}
	access := Direct(container)
	t.Cleanup(access.Close)

	var group sync.WaitGroup
	for round := 0; round < 4; round++ {
		for name := range container.Stones {
			group.Add(1)
			go func() {
				defer group.Done()
				if _, token, err := access.Session(context.Background(), name, false); err != nil || token == "" {
					t.Errorf("%s: %q, %v", name, token, err)
				}
				_, _, _ = access.Stones()
			}()
		}
	}
	group.Wait()
}

// A passphrase file which others can read is still read, with a warning;
// one only its owner can read is read without.
func TestAnExposedPassphraseFileIsWarnedOf(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("no mode bits")
	}
	var warned bytes.Buffer
	before := Warnings
	Warnings = &warned
	t.Cleanup(func() { Warnings = before })
	path := filepath.Join(t.TempDir(), "pass")
	if err := os.WriteFile(path, []byte("the passphrase\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	t.Setenv(EnvPassphraseFile, path)
	if got, err := ContainerPassphrase(nil); err != nil || got != "the passphrase" || warned.Len() != 0 {
		t.Fatalf("0600: %q %v, warned %q", got, err, warned.String())
	}
	for _, mode := range []os.FileMode{0o640, 0o604, 0o644} {
		warned.Reset()
		if err := os.Chmod(path, mode); err != nil {
			t.Fatal(err)
		}
		got, err := ContainerPassphrase(nil)
		if err != nil || got != "the passphrase" || !strings.Contains(warned.String(), "chmod 600") || !strings.Contains(warned.String(), fmt.Sprintf("%04o", mode)) {
			t.Errorf("%04o: %q %v, warned %q", mode, got, err, warned.String())
		}
	}
}

// An act which lasts (AUTH-4) carries the account and its passphrase, which the container keeps: with an agent running there is
// no open container, so without a passphrase file and without anybody to ask Tolk fails with exit code 3 and says why.
func TestAnActWhichLastsNeedsAWayToAskForThePassphrase(t *testing.T) {
	t.Setenv(EnvPassphraseFile, "")
	t.Setenv(config.EnvDir, t.TempDir())
	_, err := UnlockForProof(nil)
	var failed *exit.Error
	if !errors.As(err, &failed) || failed.Code != exit.Auth || !strings.Contains(failed.Message, "needs the passphrase of your account") {
		t.Fatalf("no file and nobody to ask: %v", err)
	}
	if strings.Contains(failed.Message, "container is locked") {
		t.Errorf("the text of a locked container does not fit an agent which has it open: %s", failed.Message)
	}
}

func TestTheProofIsTheAccountOfTheStoneAndItsPassphrase(t *testing.T) {
	container := &config.Container{Default: "work", Stones: map[string]config.Stone{
		"work":   {URL: "http://work/api/v1", Account: "kim", Passphrase: "work secret"},
		"home":   {URL: "http://home/api/v1", Account: "birgit", Passphrase: "home secret"},
		"status": {URL: "http://status/api/v1", StatusKey: "key"},
	}}
	if proof, err := ProofIn(container, ""); err != nil || proof.Account != "kim" || proof.Passphrase != "work secret" {
		t.Errorf("the default stone: %+v %v", proof, err)
	}
	if proof, err := ProofIn(container, "home"); err != nil || proof.Account != "birgit" || proof.Passphrase != "home secret" {
		t.Errorf("a named stone: %+v %v", proof, err)
	}
	var failed *exit.Error
	if _, err := ProofIn(container, "nowhere"); !errors.As(err, &failed) || failed.Code != exit.NotFound {
		t.Errorf("an unknown stone: %v", err)
	}
	if _, err := ProofIn(container, "status"); !errors.As(err, &failed) || failed.Code != exit.Usage {
		t.Errorf("a stone kept with a status key only has no account to prove: %v", err)
	}
}

// A 401 of an act which lasts is the passphrase (the container keeps another than the stone has), not an expired session: it is
// told as that, and any other answer passes.
func TestAWrongPassphraseOfAnActWhichLastsIsToldAsThat(t *testing.T) {
	wrong := &exit.Error{Code: exit.Auth, ReturnCode: 401, Message: "Cannot authenticate the Account from the given Credentials.", ReturnMessage: "Cannot authenticate the Account from the given Credentials."}
	var told *exit.Error
	if err := ProofRefused(wrong, "work"); !errors.As(err, &told) || told.Code != exit.Auth || !strings.Contains(told.Message, `"work"`) || !strings.Contains(told.Message, "tolk update stone work") {
		t.Errorf("a wrong passphrase: %v", err)
	}
	denied := &exit.Error{Code: exit.NotPermitted, ReturnCode: 403, Message: "no"}
	if err := ProofRefused(denied, "work"); err != error(denied) {
		t.Errorf("a refusal of the right: %v", err)
	}
	if err := ProofRefused(nil, "work"); err != nil {
		t.Errorf("no error: %v", err)
	}
}

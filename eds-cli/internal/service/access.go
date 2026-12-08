// Package service is the logic shared by Tolk's commands and, later, the
// TUI: getting at the stones and their sessions.
package service

import (
	"context"
	"errors"
	"fmt"
	"io"
	"os"
	"runtime"
	"sort"
	"strings"
	"sync"

	"github.com/HaugrNet/eds/eds-cli/internal/agent"
	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/secureurl"
)

// EnvPassphraseFile names a protected file with the container's passphrase,
// the explicit opt-in for unattended scripts.
const EnvPassphraseFile = "TOLK_PASSPHRASE_FILE"

// Warnings is where Tolk warns of a passphrase file which others can read.
var Warnings io.Writer = os.Stderr

// Access gives a command the stones and a session on each.
type Access interface {
	// Stones lists the stones, without passphrases, and the groups.
	Stones() ([]agent.StoneInfo, map[string][]string, error)
	// Session returns a stone's API root and a session token there. An
	// empty name means the default stone; renew asks for a fresh login.
	Session(ctx context.Context, stone string, renew bool) (url, token string, err error)
	// Secrets returns what a stone's entry keeps beside the passphrase: its
	// API root, the account key for chambers and the status key, each empty
	// if there is none.
	Secrets(stone string) (url, accountKey, statusKey string, err error)
	// Close ends what the command itself started.
	Close()
}

// Prompt asks a person for a passphrase; nil when nobody is at the terminal.
type Prompt func(label string) (string, error)

// Open finds the unlocked container: a running agent; the passphrase file,
// if the environment names one; a prompt, if a person is at the terminal;
// otherwise it fails with exit code 3.
func Open(prompt Prompt) (Access, error) {
	if agent.Running() {
		return agentAccess{}, nil
	}
	container, err := Unlock(prompt)
	if err != nil {
		return nil, err
	}
	return &directAccess{container: container, tokens: map[string]string{}}, nil
}

// Direct gives access to the stones of a container which is open already,
// without an agent: it logs in to the stones a command uses, and logs out
// at the end.
func Direct(container *config.Container) Access {
	secureurl.Allow(container.InsecureURLs()...)
	return &directAccess{container: container, tokens: map[string]string{}}
}

// Unlock opens the container from the config with the passphrase file or the
// prompt.
func Unlock(prompt Prompt) (*config.Container, error) {
	container, _, err := UnlockWithPassphrase(prompt)
	return container, err
}

// UnlockWithPassphrase also returns the passphrase, for sealing a change.
func UnlockWithPassphrase(prompt Prompt) (*config.Container, string, error) {
	file, err := containerFile()
	if err != nil {
		return nil, "", err
	}
	passphrase, err := ContainerPassphrase(prompt)
	if err != nil {
		return nil, "", err
	}
	container, err := openContainer(file, passphrase)
	if err != nil {
		return nil, "", err
	}
	return container, passphrase, nil
}

// OpenWith opens the container with a passphrase which was typed (the
// interactive mode asks for it in a window).
func OpenWith(passphrase string) (*config.Container, error) {
	file, err := containerFile()
	if err != nil {
		return nil, err
	}
	return openContainer(file, passphrase)
}

func containerFile() (*config.File, error) {
	file, err := config.Load()
	if err != nil {
		return nil, exit.New(exit.Other, "%v", err)
	}
	if file.Container == nil {
		return nil, exit.New(exit.Auth, "%s", i18n.T("There is no container yet. Run 'tolk init' first."))
	}
	return file, nil
}

func openContainer(file *config.File, passphrase string) (*config.Container, error) {
	container, err := config.Open(file.Container, passphrase)
	if errors.Is(err, config.ErrPassphrase) {
		return nil, exit.New(exit.Auth, "%s", i18n.T("Wrong passphrase for the container."))
	}
	if err != nil {
		return nil, exit.New(exit.Other, "%v", err)
	}
	secureurl.Allow(container.InsecureURLs()...)
	return container, nil
}

// UnlockForProof opens the container for an act which lasts (adding
// someone to a room, inviting, changing an access or a role, making or
// deleting an account, changing the stone's settings): the stone refuses a
// session for these, and wants the passphrase of the account, which the
// container keeps (ProofIn). The container is opened with the passphrase file
// or the prompt, as for 'tolk recovery'; an agent which is running has the
// session and the secrets, never the passphrase of an account. Without a file
// and without anybody to ask, it fails with exit code 3 and says why.
func UnlockForProof(prompt Prompt) (*config.Container, error) {
	if os.Getenv(EnvPassphraseFile) == "" && prompt == nil {
		return nil, exit.New(exit.Auth, "%s", i18n.T("This act needs the passphrase of your account, which Tolk keeps in the container, and nobody is at the terminal to ask for it. Run it at a terminal, or set TOLK_PASSPHRASE_FILE for unattended use."))
	}
	return Unlock(prompt)
}

// ProofIn is the proof of an act which lasts on a stone of an open container: its account and the passphrase kept for it. An empty
// name means the default stone.
func ProofIn(container *config.Container, stone string) (client.Proof, error) {
	if stone == "" {
		stone = container.Default
	}
	entry, ok := container.Stones[stone]
	if !ok {
		return client.Proof{}, exit.New(exit.NotFound, "%s", i18n.T("No stone named %q.", stone))
	}
	if entry.Account == "" {
		return client.Proof{}, exit.New(exit.Usage, "%s", i18n.T("The stone %q is kept with a status key only: 'tolk status' tells how it is, and nothing else can be done there.", stone))
	}
	return client.Proof{Account: entry.Account, Passphrase: entry.Passphrase}, nil
}

// ProofRefused words the refusal of an act which lasts when the stone did not
// take the passphrase (401): the container keeps another than the stone has,
// as after a change on another device. Other errors pass.
func ProofRefused(err error, stone string) error {
	var e *exit.Error
	if errors.As(err, &e) && e.ReturnCode == 401 {
		return &exit.Error{Code: exit.Auth, ReturnCode: 401, ReturnMessage: e.ReturnMessage,
			Message: i18n.T("The stone %q refused the account or the passphrase. Change them with 'tolk update stone %s'.", stone, stone)}
	}
	return err
}

// ContainerPassphrase gets the container's passphrase from the file named in
// the environment, or from the prompt.
func ContainerPassphrase(prompt Prompt) (string, error) {
	if path := os.Getenv(EnvPassphraseFile); path != "" {
		data, err := os.ReadFile(path)
		if err != nil {
			return "", exit.New(exit.Auth, "%s", i18n.T("Cannot read the passphrase file %s: %v", path, err))
		}
		warnIfExposed(path)
		return strings.TrimRight(string(data), "\r\n"), nil
	}
	if prompt == nil {
		return "", exit.New(exit.Auth, "%s", i18n.T("The container is locked. Run 'tolk login', or set TOLK_PASSPHRASE_FILE for unattended use."))
	}
	passphrase, err := prompt(i18n.T("Passphrase of the container"))
	if err != nil {
		return "", exit.New(exit.Auth, "%v", err)
	}
	return passphrase, nil
}

// warnIfExposed warns when the passphrase file can be read by others than
// its owner (group or others have any right to it), as the stone warns of
// its MasterKey file: with the container's file, the passphrase opens every
// stone's account. It is still read, so a script which works goes on
// working; Windows has no such mode bits.
func warnIfExposed(path string) {
	if runtime.GOOS == "windows" {
		return
	}
	info, err := os.Stat(path)
	if err != nil || info.Mode().Perm()&0o077 == 0 {
		return
	}
	fmt.Fprintln(Warnings, i18n.T("Warning: the passphrase file %s can be read by other users of this computer (mode %04o). Make it readable by you alone: chmod 600 %s", path, info.Mode().Perm(), path))
}

// ReadSecret reads one line from a reader, for passphrases given on standard
// input.
func ReadSecret(r io.Reader) (string, error) {
	var b strings.Builder
	buf := make([]byte, 1)
	for {
		n, err := r.Read(buf)
		if n == 1 {
			if buf[0] == '\n' {
				break
			}
			b.WriteByte(buf[0])
		}
		if err != nil {
			if b.Len() == 0 {
				return "", err
			}
			break
		}
	}
	return strings.TrimRight(b.String(), "\r"), nil
}

type agentAccess struct{}

func (agentAccess) Stones() ([]agent.StoneInfo, map[string][]string, error) {
	resp, err := agent.Ask(agent.Request{Op: "stones"})
	if err != nil {
		return nil, nil, err
	}
	return resp.Stones, resp.Groups, nil
}

func (agentAccess) Session(_ context.Context, stone string, renew bool) (string, string, error) {
	resp, err := agent.Ask(agent.Request{Op: "session", Stone: stone, Renew: renew, AllowHTTP: secureurl.EnvAllows()})
	if err != nil {
		return "", "", err
	}
	return resp.URL, resp.Token, nil
}

func (agentAccess) Secrets(stone string) (string, string, string, error) {
	resp, err := agent.Ask(agent.Request{Op: "secrets", Stone: stone})
	if err != nil {
		return "", "", "", err
	}
	return resp.URL, resp.AccountKey, resp.StatusKey, nil
}

func (agentAccess) Close() {}

// directAccess works without an agent: it logs in to the stones a command
// uses and logs out at the end.
type directAccess struct {
	container *config.Container
	// mu guards tokens: the status of several stones is asked for at once.
	mu     sync.Mutex
	tokens map[string]string
}

func (d *directAccess) Stones() ([]agent.StoneInfo, map[string][]string, error) {
	var stones []agent.StoneInfo
	d.mu.Lock()
	defer d.mu.Unlock()
	for name, stone := range d.container.Stones {
		_, in := d.tokens[name]
		stones = append(stones, agent.StoneInfo{Name: name, URL: stone.URL, Account: stone.Account, Default: name == d.container.Default, LoggedIn: in})
	}
	sort.Slice(stones, func(i, j int) bool { return stones[i].Name < stones[j].Name })
	groups := d.container.Groups
	if stones == nil {
		stones = []agent.StoneInfo{}
	}
	if groups == nil {
		groups = map[string][]string{}
	}
	return stones, groups, nil
}

func (d *directAccess) Session(ctx context.Context, name string, renew bool) (string, string, error) {
	if name == "" {
		name = d.container.Default
	}
	stone, ok := d.container.Stones[name]
	if !ok {
		return "", "", exit.New(exit.NotFound, "%s", i18n.T("No stone named %q.", name))
	}
	d.mu.Lock()
	token, have := d.tokens[name]
	d.mu.Unlock()
	if !have || renew {
		var err error
		token, err = client.New(stone.URL).Login(ctx, stone.Account, stone.Passphrase)
		if err != nil {
			return "", "", err
		}
		d.mu.Lock()
		d.tokens[name] = token
		d.mu.Unlock()
	}
	return stone.URL, token, nil
}

func (d *directAccess) Secrets(name string) (string, string, string, error) {
	if name == "" {
		name = d.container.Default
	}
	stone, ok := d.container.Stones[name]
	if !ok {
		return "", "", "", exit.New(exit.NotFound, "%s", i18n.T("No stone named %q.", name))
	}
	return stone.URL, stone.AccountKey, stone.StatusKey, nil
}

func (d *directAccess) Close() {
	d.mu.Lock()
	defer d.mu.Unlock()
	for name, token := range d.tokens {
		_ = client.New(d.container.Stones[name].URL).Logout(context.Background(), token)
	}
	d.tokens = map[string]string{}
}

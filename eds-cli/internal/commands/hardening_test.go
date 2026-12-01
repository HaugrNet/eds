package commands

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/http/httputil"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/agent"
	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/safefile"
	"github.com/HaugrNet/eds/eds-cli/internal/secureurl"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
)

// noEscapes fails if a terminal could obey something in what a command wrote.
func noEscapes(t *testing.T, what, text string) {
	t.Helper()
	for _, bad := range []string{"\x1b", "\x07", "\r", "\u202e", "\u009b", "\u009d", "PWNED", "evil.example"} {
		if strings.Contains(text, bad) {
			t.Errorf("%s: the output holds %q:\n%q", what, bad, text)
		}
	}
}

const (
	hostileRoom = "room\x1b[31mRED\x1b]0;PWNED-TITLE\x07\x1b[2J"
	hostileFile = "evil\x1b]0;FILEPWN\x07\x1b[31m\u202egnp.txt"
)

// What a member names a room or a file is printed without anything which a
// terminal would obey: no title, no colours, no clearing of the screen.
func TestHostileNamesInPlainOutput(t *testing.T) {
	work, _ := world(t)
	work.AddRoom(hostileRoom, "admin", "ADMIN")
	work.PutFile("Projects", hostileFile, []byte("content"))

	code, out, errOut := run("", "rooms")
	if code != exit.OK {
		t.Fatalf("rooms: %d %s", code, errOut)
	}
	noEscapes(t, "rooms", out+errOut)
	if !strings.Contains(out, "roomRED") {
		t.Errorf("the printable part of the room name is gone:\n%s", out)
	}
	code, out, errOut = run("", "ls", "Projects")
	if code != exit.OK {
		t.Fatalf("ls: %d %s", code, errOut)
	}
	noEscapes(t, "ls", out+errOut)
	if !strings.Contains(out, "evil") || !strings.Contains(out, "gnp.txt") {
		t.Errorf("the printable part of the file name is gone:\n%s", out)
	}
	// JSON is escaped by its encoder and keeps what the stone said.
	_, out, _ = run("", "rooms", "--output", "json")
	var doc map[string]any
	if err := json.Unmarshal([]byte(out), &doc); err != nil {
		t.Fatalf("rooms as JSON: %v", err)
	}
	if strings.ContainsRune(out, 0x1b) {
		t.Errorf("a raw escape in the JSON: %q", out)
	}

	// A download says what it did without the escapes, and the file is named safely.
	// The name to give is the one which is shown.
	dir := t.TempDir()
	code, out, errOut = run("", "get", "Projects/evilgnp.txt", "-o", dir+string(os.PathSeparator))
	noEscapes(t, "get", out+errOut)
	if code != exit.OK {
		t.Fatalf("get: %d %s", code, errOut)
	}
	files, _ := os.ReadDir(dir)
	if len(files) != 1 || strings.ContainsAny(files[0].Name(), "\x1b\x07\u202e") {
		t.Errorf("the downloaded file is named %v", files)
	}
}

// An error which a stone sends is shown without escapes, in the plain output
// of the error line.
func TestHostileErrorFromTheStone(t *testing.T) {
	setup(t)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte(`{"returnCode":500,"returnMessage":"gone \u001b]0;PWNED\u0007\u001b[2J \u001b]8;;http://evil.example/\u0007here\u001b]8;;\u0007"}`))
	}))
	defer srv.Close()
	must(t, "", "init")
	code, out, errOut := run("pass\n", "register", "stone", "evil", "--url", srv.URL, "--account", "a", "--passphrase-stdin", "--no-check")
	if code != exit.OK {
		t.Fatalf("register: %d %s", code, errOut)
	}
	code, out, errOut = run("", "stone", "info", "evil")
	if code == exit.OK {
		t.Fatalf("an error was expected: %s", out)
	}
	noEscapes(t, "the error", out+errOut)
	if !strings.Contains(errOut, "gone") || !strings.Contains(errOut, "here") {
		t.Errorf("the printable part of the error is gone: %q", errOut)
	}
}

func TestSayAndNoteMakeArgumentsSafe(t *testing.T) {
	var out, errOut bytes.Buffer
	c := &command{env: &Env{Out: &out, Err: &errOut}}
	c.say("%s|%v|%d", "a\x1b[31mb", errString("x\x1b]0;T\x07y"), 7)
	c.note("%s", "n\x1b[2Jn")
	c.sayText("line\x1b[31m one\nline two")
	got := out.String() + errOut.String()
	noEscapes(t, "say, note", got)
	if !strings.Contains(out.String(), "ab|xy|7\n") || !strings.Contains(out.String(), "line one\nline two") {
		t.Errorf("say: %q", out.String())
	}
}

type errString string

func (e errString) Error() string { return string(e) }

func TestPlainHTTPStonesAreRefused(t *testing.T) {
	setup(t)
	t.Setenv(secureurl.EnvAllow, "")
	t.Cleanup(secureurl.Reset)
	must(t, "", "init")
	code, _, errOut := run("pass\n", "register", "stone", "evil", "--url", "http://203.0.113.9", "--account", "a", "--passphrase-stdin", "--no-check")
	if code != exit.Usage || !strings.Contains(errOut, "plain http") || !strings.Contains(errOut, "--insecure-http") {
		t.Errorf("a plain http stone: code %d, %s", code, errOut)
	}
	// Also with the scheme only implied by a port, and in an invitation link.
	if code, _, _ := run("pass\n", "register", "stone", "evil", "--url", "http://stone.example.com:8080/api/v1", "--account", "a", "--passphrase-stdin", "--no-check"); code != exit.Usage {
		t.Errorf("a plain http stone with a port: code %d", code)
	}
	code, _, errOut = run("pass\n", "register", "stone", "evil", "--url", "https://203.0.113.9", "--account", "a", "--passphrase-stdin", "--no-check")
	if code != exit.OK {
		t.Errorf("https: code %d, %s", code, errOut)
	}
	for _, loopback := range []string{"http://localhost:18402", "http://127.0.0.1:18402", "http://[::1]:18402", "http://dev.localhost:8080"} {
		if code, _, errOut := run("pass\n", "register", "stone", "dev"+strings.NewReplacer(":", "", "/", "", "[", "", "]", "", ".", "").Replace(loopback), "--url", loopback, "--account", "a", "--passphrase-stdin", "--no-check"); code != exit.OK {
			t.Errorf("%s: code %d, %s", loopback, code, errOut)
		}
	}
	// A choice of the person: kept with the stone, warned about, and the
	// stone is then used without it being said again.
	code, _, errOut = run("pass\n", "register", "stone", "lan", "--url", "http://203.0.113.9", "--account", "a", "--passphrase-stdin", "--no-check", "--insecure-http")
	if code != exit.OK || !strings.Contains(errOut, "Warning") || !strings.Contains(errOut, "plain http") {
		t.Errorf("--insecure-http: code %d, %s", code, errOut)
	}
	file, err := config.Load()
	if err != nil {
		t.Fatal(err)
	}
	container, err := config.Open(file.Container, testPassphrase)
	if err != nil {
		t.Fatal(err)
	}
	if !container.Stones["lan"].InsecureHTTP || container.Stones["evil"].InsecureHTTP || container.Stones["devlocalhost18402"].InsecureHTTP {
		t.Errorf("the choice is kept for the wrong stones: %+v", container.Stones)
	}
	if urls := container.InsecureURLs(); len(urls) != 1 || urls[0] != "http://203.0.113.9/api/v1" {
		t.Errorf("the plain http addresses: %v", urls)
	}
	// Without the choice a change of the address is refused too; with the
	// environment variable it is allowed for the run.
	if code, _, _ := run("", "update", "stone", "evil", "--url", "http://198.51.100.7", "--no-check"); code != exit.Usage {
		t.Errorf("update to plain http: code %d", code)
	}
	t.Setenv(secureurl.EnvAllow, "true")
	if code, _, errOut := run("", "update", "stone", "evil", "--url", "http://198.51.100.7", "--no-check"); code != exit.OK {
		t.Errorf("update with TOLK_ALLOW_HTTP=true: code %d, %s", code, errOut)
	}
}

func TestInvitationLinkOnStdinAndInTheEnvironment(t *testing.T) {
	work, _ := world(t)
	link := strings.TrimSpace(must(t, "", "invite", "stdin-user", "--room", "Projects", "--access", "read"))
	// On standard input, with the passphrase on the next line: no warning.
	code, _, errOut := run(link+"\nthe passphrase of stdin\n", "accept", "--link-stdin", "--stone", "s1", "--passphrase-stdin")
	if code != exit.OK || strings.Contains(errOut, "Warning") {
		t.Fatalf("accept --link-stdin: code %d, %s", code, errOut)
	}
	if out := must(t, "", "rooms", "--stone", "s1"); !strings.Contains(out, "Projects") {
		t.Errorf("rooms after accepting:\n%s", out)
	}
	// From the environment.
	link = strings.TrimSpace(must(t, "", "invite", "env-user", "--room", "Projects", "--access", "read"))
	t.Setenv(EnvInviteLink, link)
	code, _, errOut = run("the passphrase of env\n", "accept", "--stone", "s2", "--passphrase-stdin")
	if code != exit.OK || strings.Contains(errOut, "Warning") {
		t.Fatalf("accept with TOLK_INVITE_LINK: code %d, %s", code, errOut)
	}
	t.Setenv(EnvInviteLink, "")
	// As an argument it still works, and the person is told why not to.
	link = strings.TrimSpace(must(t, "", "invite", "arg-user", "--room", "Projects", "--access", "read"))
	code, _, errOut = run("the passphrase of arg\n", "accept", link, "--stone", "s3", "--passphrase-stdin")
	if code != exit.OK || !strings.Contains(errOut, "process list") || !strings.Contains(errOut, "--link-stdin") {
		t.Errorf("accept with the link as an argument: code %d, %s", code, errOut)
	}
	// Nothing given and nobody to ask; an empty stdin; two links.
	if code, _, errOut := run("", "accept"); code != exit.Usage || !strings.Contains(errOut, "TOLK_INVITE_LINK") {
		t.Errorf("accept without a link: code %d, %s", code, errOut)
	}
	if code, _, _ := run("\n", "accept", "--link-stdin"); code != exit.Usage {
		t.Errorf("an empty stdin: code %d", code)
	}
	if code, _, _ := run("", "accept", "a", "b"); code != exit.Usage {
		t.Errorf("two links: code %d", code)
	}
	// A person at the terminal is asked, without the link echoing.
	var asked string
	var out, errBuf bytes.Buffer
	env := &Env{In: strings.NewReader(""), Out: &out, Err: &errBuf, StdinTTY: true, StdoutTTY: true,
		ReadPassword: func(label string) (string, error) { asked = label; return "", nil }}
	t.Setenv("CI", "")
	if code := Run([]string{"accept"}, env); code != exit.Usage || asked != "Invitation link" {
		t.Errorf("a person is asked %q: code %d", asked, code)
	}
	_ = work
}

func TestContainerPassphraseMustBeStrong(t *testing.T) {
	dir := setup(t)
	for _, weak := range []string{"a", "container passphrase", "password12345678", "qwertzuiopasdfghjkl", "aaaaaaaaaaaaaaaaaaaaaaaa", "tolktolktolktolktolk"} {
		if err := os.WriteFile(filepath.Join(dir, "pass"), []byte(weak+"\n"), 0o600); err != nil {
			t.Fatal(err)
		}
		code, _, errOut := run("", "init")
		if code != exit.Usage || !strings.Contains(errOut, "too weak") {
			t.Errorf("%q: code %d, %s", weak, code, errOut)
		}
		if file, _ := config.Load(); file.Container != nil {
			t.Errorf("%q: a container was made", weak)
		}
	}
	if err := os.WriteFile(filepath.Join(dir, "pass"), []byte(testPassphrase+"\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	if code, _, errOut := run("", "init"); code != exit.OK {
		t.Errorf("a strong passphrase: code %d, %s", code, errOut)
	}
}

// The environment can't lower what guessing the container's passphrase costs.
func TestKDFCostCannotBeLoweredFromTheEnvironment(t *testing.T) {
	dir := setup(t)
	restore := config.UseIterationsForTests(config.Iterations)
	defer restore()
	t.Setenv("TOLK_KDF_ITERATIONS", "1")
	if config.NewIterations() != config.Iterations {
		t.Fatal("the environment lowers the iterations")
	}
	// A container which was made with few iterations isn't opened.
	weak, err := func() (*config.Sealed, error) {
		defer config.UseIterationsForTests(1)()
		return config.Seal(config.NewContainer(), testPassphrase, 1)
	}()
	if err != nil {
		t.Fatal(err)
	}
	file := &config.File{UI: config.DefaultUI(), Container: weak}
	t.Setenv(config.EnvDir, dir)
	if err := config.Save(file); err != nil {
		t.Fatal(err)
	}
	t.Setenv(agent.EnvDir, filepath.Join(dir, "agent"))
	code, _, errOut := run("", "list", "stones")
	if code == exit.OK || !strings.Contains(errOut, "weaker than the minimum") {
		t.Errorf("a weak container: code %d, %s", code, errOut)
	}
	_ = service.EnvPassphraseFile
}

// A stone which sends on and on, without saying how much, is stopped at the
// limit; one which announces more than the limit isn't asked to send it.
func TestDownloadIsBounded(t *testing.T) {
	work, _ := world(t)
	content := bytes.Repeat([]byte("0123456789"), 5000)
	work.PutFile("Projects", "big.bin", content)
	dir := t.TempDir()
	target := filepath.Join(dir, "big.bin")

	code, _, errOut := run("", "get", "Projects/big.bin", "-o", target, "--max-size", "1000")
	if code != exit.Other || !strings.Contains(errOut, "larger than") {
		t.Errorf("announced larger than the limit: code %d, %s", code, errOut)
	}
	if code, _, _ := run("", "get", "Projects/big.bin", "-o", "-", "--max-size", "1KB"); code != exit.Other {
		t.Errorf("to standard output: code %d", code)
	}
	t.Setenv(safefile.EnvMaxDownload, "1KB")
	if code, _, _ := run("", "get", "Projects/big.bin", "-o", target); code != exit.Other {
		t.Errorf("with TOLK_MAX_DOWNLOAD: code %d", code)
	}
	t.Setenv(safefile.EnvMaxDownload, "huge")
	if code, _, errOut := run("", "get", "Projects/big.bin", "-o", target); code != exit.Usage || !strings.Contains(errOut, "TOLK_MAX_DOWNLOAD") {
		t.Errorf("a bad limit: code %d, %s", code, errOut)
	}
	t.Setenv(safefile.EnvMaxDownload, "")
	for _, name := range []string{target, target + ".eds-part", target + ".eds-part.etag"} {
		if _, err := os.Lstat(name); err == nil {
			t.Errorf("%s was written", name)
		}
	}
	// Exactly the size is fine, and 0 is no limit.
	must(t, "", "get", "Projects/big.bin", "-o", target, "--max-size", "50000")
	if got, _ := os.ReadFile(target); !bytes.Equal(got, content) {
		t.Error("the download of exactly the limit differs")
	}
	must(t, "", "get", "Projects/big.bin", "-o", target, "--max-size", "0", "--force")
}

func TestDownloadStopsAnEndlessStone(t *testing.T) {
	work, _ := world(t)
	work.PutFile("Projects", "endless.bin", []byte("small"))
	// A proxy in front of the stone which answers a download without end and
	// without a length.
	upstream, _ := url.Parse(work.Server.URL)
	proxy := httputil.NewSingleHostReverseProxy(upstream)
	front := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodGet && strings.HasSuffix(r.URL.Path, "/content") {
			w.Header().Set("Content-Type", "application/octet-stream")
			chunk := bytes.Repeat([]byte("x"), 8192)
			for i := 0; i < 4096; i++ {
				if _, err := w.Write(chunk); err != nil {
					return
				}
			}
			return
		}
		proxy.ServeHTTP(w, r)
	}))
	defer front.Close()
	must(t, "admin secret\n", "register", "stone", "front", "--url", front.URL, "--account", "admin", "--passphrase-stdin")

	dir := t.TempDir()
	target := filepath.Join(dir, "endless.bin")
	code, _, errOut := run("", "get", "front:Projects/endless.bin", "-o", target, "--max-size", "100KB")
	if code != exit.Other || !strings.Contains(errOut, "more of endless.bin than it announced") {
		t.Errorf("an endless download: code %d, %s", code, errOut)
	}
	entries, _ := os.ReadDir(dir)
	if len(entries) != 0 {
		t.Errorf("what was written is left: %v", entries)
	}
	var out bytes.Buffer
	var errBuf bytes.Buffer
	if code := Run([]string{"get", "front:Projects/endless.bin", "-o", "-", "--max-size", "100KB"}, &Env{In: strings.NewReader(""), Out: &out, Err: &errBuf}); code == exit.OK {
		t.Error("an endless download to standard output ended well")
	}
	if out.Len() > 100*1000 {
		t.Errorf("%d bytes were written to standard output", out.Len())
	}
}

// A symbolic link which somebody left where Tolk writes is not followed, and
// an existing file is not replaced without being told to.
func TestDownloadNeverWritesThroughALink(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("links need rights on Windows")
	}
	work, _ := world(t)
	content := bytes.Repeat([]byte("0123456789"), 5000)
	work.PutFile("Projects", "doc.bin", content)
	dir := t.TempDir()
	victim := filepath.Join(dir, "victim")
	if err := os.WriteFile(victim, []byte("precious"), 0o600); err != nil {
		t.Fatal(err)
	}
	target := filepath.Join(dir, "doc.bin")
	for _, planted := range []string{target + ".eds-part", target + ".eds-part.etag", target + ".eds-plain"} {
		if err := os.Symlink(victim, planted); err != nil {
			t.Fatal(err)
		}
	}
	must(t, "", "get", "Projects/doc.bin", "-o", target)
	if got, _ := os.ReadFile(victim); string(got) != "precious" {
		t.Errorf("the file behind a link was written: %q", got)
	}
	if got, _ := os.ReadFile(target); !bytes.Equal(got, content) {
		t.Error("the download differs")
	}
	// A link where the file goes: not followed, and not replaced without --force.
	link := filepath.Join(dir, "linked.bin")
	if err := os.Symlink(victim, link); err != nil {
		t.Fatal(err)
	}
	if code, _, errOut := run("", "get", "Projects/doc.bin", "-o", link); code != exit.Usage || !strings.Contains(errOut, "exists already") {
		t.Errorf("a link as the target: code %d, %s", code, errOut)
	}
	must(t, "", "get", "Projects/doc.bin", "-o", link, "--force")
	if got, _ := os.ReadFile(victim); string(got) != "precious" {
		t.Errorf("the file behind the target link was written: %q", got)
	}
	if info, err := os.Lstat(link); err != nil || info.Mode()&os.ModeSymlink != 0 {
		t.Errorf("the link was not replaced by the file: %v", err)
	}
	// An ordinary file is not replaced silently either.
	if code, _, _ := run("", "get", "Projects/doc.bin", "-o", target); code != exit.Usage {
		t.Errorf("an existing file: code %d", code)
	}
}

package safefile

import (
	"bytes"
	"errors"
	"io"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"unicode/utf8"
)

func TestName(t *testing.T) {
	for _, c := range []struct{ in, want string }{
		{"report.pdf", "report.pdf"},
		{"Blåbær 日本語.txt", "Blåbær 日本語.txt"},
		{"", Fallback},
		{".", Fallback},
		{"..", Fallback},
		{"...", Fallback},
		{"../../etc/passwd", "___.._etc_passwd"},
		{`..\..\Windows\win.ini`, "___.._Windows_win.ini"},
		{"/etc/passwd", "_etc_passwd"},
		{"ev\x1b]0;GETPWN\x07\x1b[31m.txt", "ev.txt"},
		{"a\x00b\nc\rd", "ab cd"},
		{"evil‮gnp.exe", "evilgnp.exe"},
		{".bashrc", "_bashrc"},
		{"..hidden", "__hidden"},
		{".ssh", "_ssh"},
		{"NUL", "_NUL"},
		{"nul.txt", "_nul.txt"},
		{"CON", "_CON"},
		{"com1.log", "_com1.log"},
		{"LPT9", "_LPT9"},
		{"COM0", "_COM0"},
		{"lpt0.txt", "_lpt0.txt"},
		{"COM¹.txt", "_COM¹.txt"},
		{"com².log", "_com².log"},
		{"LPT³", "_LPT³"},
		{"COM⁴", "COM⁴"},
		{"COM10", "COM10"},
		{"COMX", "COMX"},
		{"console", "console"},
		{"a:stream", "a_stream"},
		{"what?*<>|\"", "what______"},
		{"trailing.", "trailing"},
		{"trailing. . ", "trailing"},
		{"  lead", "lead"},
		{"x\xffy", "x�y"[:0] + "x_y"},
	} {
		if got := Name(c.in); got != c.want {
			t.Errorf("Name(%q) = %q, want %q", c.in, got, c.want)
		}
	}
}

func TestNameIsNeverUnsafe(t *testing.T) {
	for _, in := range []string{"a/b", `a\b`, "x\x1b[2J", "‮", "CON.", "aux .txt", strings.Repeat("ä", 500) + ".tar.gz"} {
		got := Name(in)
		if got == "" || got == "." || got == ".." || strings.ContainsAny(got, `/\:`) || strings.ContainsRune(got, 0x1b) {
			t.Errorf("Name(%q) = %q", in, got)
		}
		if len(got) > MaxName || !utf8.ValidString(got) {
			t.Errorf("Name(%q) is %d bytes, valid %v", in, len(got), utf8.ValidString(got))
		}
	}
	long := Name(strings.Repeat("ä", 500) + ".tar.gz")
	if !strings.HasSuffix(long, ".gz") {
		t.Errorf("the extension is lost: %q", long)
	}
	if long := Name(strings.Repeat("x", 300)); len(long) != MaxName {
		t.Errorf("a long name is %d bytes", len(long))
	}
}

func TestCreateRefusesWhatIsThere(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "file")
	file, err := Create(path)
	if err != nil {
		t.Fatal(err)
	}
	file.Close()
	if info, _ := os.Stat(path); info.Mode().Perm() != 0o600 && runtime.GOOS != "windows" {
		t.Errorf("mode %v", info.Mode().Perm())
	}
	if _, err := Create(path); err == nil {
		t.Error("an existing file was opened")
	}
}

func TestSymbolicLinksAreNotFollowed(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("links need rights on Windows")
	}
	dir := t.TempDir()
	victim := filepath.Join(dir, "victim")
	if err := os.WriteFile(victim, []byte("keep"), 0o600); err != nil {
		t.Fatal(err)
	}
	link := filepath.Join(dir, "name.eds-part")
	if err := os.Symlink(victim, link); err != nil {
		t.Fatal(err)
	}
	if _, err := Create(link); err == nil {
		t.Error("Create wrote through a link")
	}
	if _, err := Append(link); err == nil {
		t.Error("Append wrote through a link")
	}
	if _, err := Read(link, 10); err == nil {
		t.Error("Read followed a link")
	}
	if _, ok := Regular(link); ok {
		t.Error("a link is an ordinary file")
	}
	if !Exists(link) {
		t.Error("a link is not there")
	}
	dangling := filepath.Join(dir, "dangling")
	if err := os.Symlink(filepath.Join(dir, "nowhere"), dangling); err != nil {
		t.Fatal(err)
	}
	if !Exists(dangling) {
		t.Error("a dangling link is not there")
	}
	if _, err := Create(dangling); err == nil {
		t.Error("Create made the file a dangling link points to")
	}
	// Fresh takes the link away and makes a new file; the victim stays as it was.
	file, err := Fresh(link)
	if err != nil {
		t.Fatal(err)
	}
	_, _ = file.WriteString("new")
	file.Close()
	if got, _ := os.ReadFile(victim); string(got) != "keep" {
		t.Errorf("the file behind the link was changed: %q", got)
	}
	if got, _ := os.ReadFile(link); string(got) != "new" {
		t.Errorf("the new file: %q", got)
	}
}

func TestAppendReadRemove(t *testing.T) {
	path := filepath.Join(t.TempDir(), "part")
	if err := os.WriteFile(path, []byte("one"), 0o600); err != nil {
		t.Fatal(err)
	}
	file, err := Append(path)
	if err != nil {
		t.Fatal(err)
	}
	_, _ = file.WriteString("two")
	file.Close()
	if got, err := Read(path, 4); err != nil || string(got) != "onet" {
		t.Errorf("read: %q, %v", got, err)
	}
	if size, ok := Regular(path); !ok || size != 6 {
		t.Errorf("regular: %d, %v", size, ok)
	}
	if err := Remove(path); err != nil || Exists(path) {
		t.Errorf("remove: %v", err)
	}
	if err := Remove(path); err != nil {
		t.Errorf("removing what is not there: %v", err)
	}
	if _, err := Append(path); err == nil {
		t.Error("Append made a file")
	}
	if _, err := Read(path, 1); err == nil {
		t.Error("Read of nothing")
	}
	dir := t.TempDir()
	if _, err := Fresh(dir); err == nil {
		t.Error("a directory was made a file")
	}
}

func TestBound(t *testing.T) {
	data := bytes.Repeat([]byte("x"), 1000)
	if got, err := io.ReadAll(Bound(bytes.NewReader(data), 1000)); err != nil || len(got) != 1000 {
		t.Errorf("exactly the limit: %d, %v", len(got), err)
	}
	got, err := io.ReadAll(Bound(bytes.NewReader(data), 999))
	if !errors.Is(err, ErrTooLarge) || len(got) != 999 {
		t.Errorf("one more than the limit: %d, %v", len(got), err)
	}
	endless := io.LimitReader(zeros{}, 1<<30)
	got, err = io.ReadAll(Bound(endless, 4096))
	if !errors.Is(err, ErrTooLarge) || len(got) != 4096 {
		t.Errorf("an endless body: %d, %v", len(got), err)
	}
	if got, err := io.ReadAll(Bound(bytes.NewReader(data), -1)); err != nil || len(got) != 1000 {
		t.Errorf("no limit: %d, %v", len(got), err)
	}
	if got, err := io.ReadAll(Bound(bytes.NewReader(nil), 0)); err != nil || len(got) != 0 {
		t.Errorf("nothing allowed, nothing sent: %d, %v", len(got), err)
	}
}

type zeros struct{}

func (zeros) Read(p []byte) (int, error) { clear(p); return len(p), nil }

func TestParseSize(t *testing.T) {
	for in, want := range map[string]int64{
		"1000": 1000, "1kb": 1000, "1 KiB": 1024, "2MB": 2e6, "2mib": 2 << 20, "1.5GiB": 3 << 29, "3b": 3,
		"0": -1, "unlimited": -1, "None": -1, "1TB": 1e12,
	} {
		if got, err := ParseSize(in); err != nil || got != want {
			t.Errorf("ParseSize(%q) = %d, %v; want %d", in, got, err, want)
		}
	}
	for _, in := range []string{"", "abc", "-5", "1xb", "99999999999TiB", "nan", "NaN", "inf", "-1", "1e-5", "0.4", "0.0009kb"} {
		if _, err := ParseSize(in); err == nil {
			t.Errorf("ParseSize(%q) is accepted", in)
		}
	}
}

func TestMaxDownload(t *testing.T) {
	t.Setenv(EnvMaxDownload, "")
	if limit, _, err := MaxDownload(""); err != nil || limit != DefaultMaxDownload {
		t.Errorf("the default: %d, %v", limit, err)
	}
	t.Setenv(EnvMaxDownload, "2MB")
	if limit, from, err := MaxDownload(""); err != nil || limit != 2e6 || from != EnvMaxDownload {
		t.Errorf("the environment: %d, %s, %v", limit, from, err)
	}
	if limit, from, err := MaxDownload("1KiB"); err != nil || limit != 1024 || from != "--max-size" {
		t.Errorf("the flag wins: %d, %s, %v", limit, from, err)
	}
	if limit, _, err := MaxDownload("0"); err != nil || limit != -1 {
		t.Errorf("no limit: %d, %v", limit, err)
	}
	for _, bad := range []string{"nan", "1e-5"} {
		if _, from, err := MaxDownload(bad); err == nil || err.Error() != bad || from != "--max-size" {
			t.Errorf("%s: %s, %v", bad, from, err)
		}
		t.Setenv(EnvMaxDownload, bad)
		if _, from, err := MaxDownload(""); err == nil || from != EnvMaxDownload {
			t.Errorf("environment %s: %s, %v", bad, from, err)
		}
		t.Setenv(EnvMaxDownload, "")
	}
	if limit, _, err := MaxDownload("10MB"); err != nil || limit != 10e6 {
		t.Errorf("10MB: %d, %v", limit, err)
	}
	if _, from, err := MaxDownload("lots"); err == nil || err.Error() != "lots" || from != "--max-size" {
		t.Errorf("a bad value: %s, %v", from, err)
	}
}

func TestReadAndRemoveRefuseWhatIsNotAFile(t *testing.T) {
	dir := t.TempDir()
	if _, err := Read(dir, 10); err == nil {
		t.Error("a directory was read")
	}
	if err := Remove(dir); err == nil || !Exists(dir) {
		t.Errorf("a directory was removed: %v", err)
	}
	if err := Remove(filepath.Join(dir, "no", "such", "file")); err != nil {
		t.Errorf("a path below nothing: %v", err)
	}
}

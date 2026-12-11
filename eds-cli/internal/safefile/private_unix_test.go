//go:build unix

package safefile

import (
	"os"
	"path/filepath"
	"syscall"
	"testing"
)

// What is continued must be the work of this user alone: an ordinary file,
// which group and others can neither read nor write, with one name.
func TestWhatIsNotPrivateIsNotContinued(t *testing.T) {
	dir := t.TempDir()
	plant := func(name string, mode os.FileMode) string {
		t.Helper()
		path := filepath.Join(dir, name)
		if err := os.WriteFile(path, []byte("XXXX"), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := os.Chmod(path, mode); err != nil {
			t.Fatal(err)
		}
		return path
	}
	for _, mode := range []os.FileMode{0o644, 0o640, 0o604, 0o660, 0o602, 0o666} {
		path := plant("mode-"+mode.String(), mode)
		if file, err := Append(path); err == nil {
			file.Close()
			t.Errorf("Append continued a file of mode %v", mode)
		}
		if data, err := Read(path, 10); err == nil {
			t.Errorf("Read read a file of mode %v: %q", mode, data)
		}
	}
	for _, mode := range []os.FileMode{0o600, 0o400, 0o700} {
		path := plant("good-"+mode.String(), mode)
		if mode&0o200 != 0 {
			file, err := Append(path)
			if err != nil {
				t.Errorf("Append refused a file of mode %v: %v", mode, err)
				continue
			}
			file.Close()
		}
		if data, err := Read(path, 10); err != nil || string(data) != "XXXX" {
			t.Errorf("Read of a file of mode %v: %q, %v", mode, data, err)
		}
	}
}

func TestAFileWithTwoNamesIsNotContinued(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "part")
	other := filepath.Join(dir, "other")
	if err := os.WriteFile(path, []byte("XXXX"), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := os.Link(path, other); err != nil {
		t.Skipf("no hard links here: %v", err)
	}
	if file, err := Append(path); err == nil {
		file.Close()
		t.Error("Append continued a file with two links")
	}
	if data, err := Read(path, 10); err == nil {
		t.Errorf("Read read a file with two links: %q", data)
	}
	if got, _ := os.ReadFile(other); string(got) != "XXXX" {
		t.Errorf("the other link was changed: %q", got)
	}
}

// A named pipe in the place of the part is neither opened for writing (that
// would wait for a reader) nor read.
func TestAPipeIsNotContinued(t *testing.T) {
	path := filepath.Join(t.TempDir(), "part")
	if err := syscall.Mkfifo(path, 0o600); err != nil {
		t.Skipf("no named pipes here: %v", err)
	}
	if file, err := Append(path); err == nil {
		file.Close()
		t.Error("Append opened a named pipe")
	}
	if _, err := Read(path, 10); err == nil {
		t.Error("Read opened a named pipe")
	}
}

// stat is a file as the system tells it, with the owner and the links chosen
// by the test: what a file of another user looks like, which a test without
// the right to make one cannot make.
type stat struct {
	os.FileInfo
	sys syscall.Stat_t
}

func (s stat) Sys() any { return &s.sys }

// plain is a file whose Sys is not a Stat_t.
type plain struct{ os.FileInfo }

func (plain) Sys() any { return nil }

func TestPrivateToReadsOwnerLinksAndMode(t *testing.T) {
	path := filepath.Join(t.TempDir(), "part")
	if err := os.WriteFile(path, []byte("x"), 0o600); err != nil {
		t.Fatal(err)
	}
	info, err := os.Lstat(path)
	if err != nil {
		t.Fatal(err)
	}
	mine := os.Getuid()
	of := func(uid, links int) os.FileInfo {
		s := stat{FileInfo: info}
		s.sys.Uid = uint32(uid)
		s.sys.Nlink = 1
		for i := 1; i < links; i++ {
			s.sys.Nlink++
		}
		return s
	}
	if !privateTo(of(mine, 1), mine) {
		t.Error("a file of the user with one link is not private")
	}
	if privateTo(of(mine+1, 1), mine) {
		t.Error("a file of another user is private")
	}
	if privateTo(of(mine, 2), mine) {
		t.Error("a file with two links is private")
	}
	if privateTo(plain{info}, mine) {
		t.Error("a file which the system tells nothing of is private")
	}
}

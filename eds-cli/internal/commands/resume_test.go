package commands

import (
	"bytes"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
)

// T6c: a download is continued only into its own part. What a part has to be
// to be continued is in safefile; here is what a download does when it is not,
// and when the stone does not answer a range as asked.

const plainTag = "\"plain\"\n"

// resumeWorld is a stone with a file of 50000 bytes, and the target of its
// download in a directory of its own.
func resumeWorld(t *testing.T) (work *fakestone.Stone, content []byte, target string) {
	t.Helper()
	work, _ = world(t)
	content = bytes.Repeat([]byte("0123456789"), 5000)
	work.PutFile("Projects", "big.bin", content)
	return work, content, filepath.Join(t.TempDir(), "big.bin")
}

func plantPart(t *testing.T, path string, mode os.FileMode, data []byte) {
	t.Helper()
	if err := os.WriteFile(path, data, 0o600); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(path, mode); err != nil {
		t.Fatal(err)
	}
}

// A part or tag which is not the work of this user alone is not continued:
// the download starts over and the result is the stone's content, not the
// planted bytes and the rest.
func TestAPlantedPartIsNotContinued(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("modes and links mean something else on Windows")
	}
	planted := bytes.Repeat([]byte("X"), 20000)
	cases := []struct {
		name  string
		plant func(t *testing.T, part, tag string)
	}{
		{"part of mode 0644", func(t *testing.T, part, tag string) {
			plantPart(t, part, 0o644, planted)
			plantPart(t, tag, 0o600, []byte(plainTag))
		}},
		{"part writable by the group", func(t *testing.T, part, tag string) {
			plantPart(t, part, 0o660, planted)
			plantPart(t, tag, 0o600, []byte(plainTag))
		}},
		{"tag of mode 0644", func(t *testing.T, part, tag string) {
			plantPart(t, part, 0o600, planted)
			plantPart(t, tag, 0o644, []byte(plainTag))
		}},
		{"part with two links", func(t *testing.T, part, tag string) {
			plantPart(t, part, 0o600, planted)
			plantPart(t, tag, 0o600, []byte(plainTag))
			if err := os.Link(part, part+".other"); err != nil {
				t.Skipf("no hard links here: %v", err)
			}
		}},
		{"part which is a link", func(t *testing.T, part, tag string) {
			plantPart(t, part+".victim", 0o600, planted)
			plantPart(t, tag, 0o600, []byte(plainTag))
			if err := os.Symlink(part+".victim", part); err != nil {
				t.Fatal(err)
			}
		}},
		{"tag of a newline", func(t *testing.T, part, tag string) {
			plantPart(t, part, 0o600, planted)
			plantPart(t, tag, 0o600, []byte("\n"))
		}},
		{"tag of spaces", func(t *testing.T, part, tag string) {
			plantPart(t, part, 0o600, planted)
			plantPart(t, tag, 0o600, []byte("  \t\n"))
		}},
		{"no tag", func(t *testing.T, part, tag string) {
			plantPart(t, part, 0o600, planted)
		}},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			work, content, target := resumeWorld(t)
			c.plant(t, target+".eds-part", target+".eds-part.etag")
			out := must(t, "", "get", "Projects/big.bin", "-o", target, "--output", "json")
			if !strings.Contains(out, `"resumed": false`) {
				t.Errorf("continued: %s", out)
			}
			if got, _ := os.ReadFile(target); !bytes.Equal(got, content) {
				t.Errorf("the download is not the stone's content (%d bytes, starts %q)", len(got), got[:min(len(got), 8)])
			}
			if asked := work.RangeRequests(); len(asked) != 0 {
				t.Errorf("a range was asked for of a part which is not continued: %v", asked)
			}
			for _, link := range []string{target + ".eds-part.other", target + ".eds-part.victim"} {
				if got, err := os.ReadFile(link); err == nil && !bytes.Equal(got, planted) {
					t.Errorf("%s was written: %d bytes", link, len(got))
				}
			}
		})
	}
}

// A good part is continued with a range which carries the ETag, and what
// results is private.
func TestAContinuedDownloadIsPrivate(t *testing.T) {
	work, content, target := resumeWorld(t)
	plantPart(t, target+".eds-part", 0o600, content[:20000])
	plantPart(t, target+".eds-part.etag", 0o600, []byte(plainTag))
	out := must(t, "", "get", "Projects/big.bin", "-o", target, "--output", "json")
	if !strings.Contains(out, `"resumed": true`) {
		t.Fatalf("not continued: %s", out)
	}
	if got, _ := os.ReadFile(target); !bytes.Equal(got, content) {
		t.Error("the continued download differs")
	}
	if asked := work.RangeRequests(); len(asked) != 1 || asked[0] != "Range: bytes=20000-; If-Range: \"plain\"" {
		t.Errorf("the range asked for: %v", asked)
	}
	if info, err := os.Stat(target); err != nil {
		t.Error(err)
	} else if runtime.GOOS != "windows" && info.Mode().Perm() != 0o600 {
		t.Errorf("the file has mode %v", info.Mode().Perm())
	}
}

// A 206 which does not start where the part ends is not appended: the download
// starts again from the beginning, once, and the body of the wrong answer is
// given up. A 206 which starts where asked is continued.
func TestAWrongRangeStartRestartsOnce(t *testing.T) {
	cases := []struct {
		name      string
		start     int
		headerOff bool
	}{
		{"starts at 0", 0, false},
		{"starts elsewhere", 1000, false},
		{"has no Content-Range", 0, true},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			work, _ := world(t)
			// Larger than any socket buffer (64 MiB), so the stone is still writing when the client lets go.
			content := bytes.Repeat([]byte("0123456789abcdef"), 1<<22)
			work.PutFile("Projects", "big.bin", content)
			target := filepath.Join(t.TempDir(), "big.bin")
			plantPart(t, target+".eds-part", 0o600, content[:20000])
			plantPart(t, target+".eds-part.etag", 0o600, []byte(plainTag))
			work.AnswerRangesFrom(c.start, c.headerOff)

			// A body which is never closed leaves the stone's write unended and the
			// next request waiting for it: the get runs beside a bounded wait.
			type result struct {
				code     int
				out, err string
			}
			done := make(chan result, 1)
			go func() {
				code, out, errOut := run("", "get", "Projects/big.bin", "-o", target, "--output", "json")
				done <- result{code, out, errOut}
			}()
			var answer result
			select {
			case answer = <-done:
			case <-time.After(10 * time.Second):
				work.Server.CloseClientConnections() // lets the stone's write end, so the test can end
				t.Fatal("the get did not end: the body of the wrong answer was probably not closed")
			}
			if answer.code != 0 {
				t.Fatalf("exit code %d: %s", answer.code, answer.err)
			}
			if !strings.Contains(answer.out, `"resumed": false`) {
				t.Errorf("continued: %.200s", answer.out)
			}
			if got, _ := os.ReadFile(target); !bytes.Equal(got, content) {
				t.Errorf("the download is not the stone's content (%d bytes)", len(got))
			}
			if asked := work.RangeRequests(); len(asked) != 1 {
				t.Errorf("a range was asked for %d times, once and then a restart without it is right: %v", len(asked), asked)
			}
			select {
			case <-work.Abandoned():
			case <-time.After(10 * time.Second):
				t.Error("the body of the wrong answer was not closed")
			}
		})
	}
}

func TestARightRangeStartIsContinued(t *testing.T) {
	work, content, target := resumeWorld(t)
	plantPart(t, target+".eds-part", 0o600, content[:20000])
	plantPart(t, target+".eds-part.etag", 0o600, []byte(plainTag))
	work.AnswerRangesFrom(20000, false)
	out := must(t, "", "get", "Projects/big.bin", "-o", target, "--output", "json")
	if !strings.Contains(out, `"resumed": true`) {
		t.Errorf("not continued: %s", out)
	}
	if got, _ := os.ReadFile(target); !bytes.Equal(got, content) {
		t.Error("the continued download differs")
	}
}

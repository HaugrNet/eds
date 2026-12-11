package commands

import (
	"flag"
	"os"
	"path/filepath"
	"reflect"
	"sort"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/safefile"
)

// T6b: `--` ends the flags (R9-TOLK-6 b), the messages of the verbs print a name as it is
// (R9-TOLK-8 d), and a size which is not a number is refused (R9-TOLK-8 a).

// flagSetOf makes the flag set of a verb with the flags the verb defines (the common ones too).
func flagSetOf(verb string) *flag.FlagSet {
	fs := (&command{}).flags(verb)
	switch verb {
	case "send":
		fs.String("name", "", "")
		fs.String("type", "", "")
		fs.Bool("replace", false, "")
		parents := fs.Bool("parents", false, "")
		fs.BoolVar(parents, "p", false, "")
	case "get":
		output := fs.String("o", "", "")
		fs.StringVar(output, "out", "", "")
		fs.Bool("force", false, "")
		fs.String("max-size", "", "")
	case "rm":
		yes := fs.Bool("yes", false, "")
		fs.BoolVar(yes, "y", false, "")
	}
	return fs
}

// setFlags lists "name=value" of the flags which were set, sorted.
func setFlags(fs *flag.FlagSet) []string {
	var out []string
	fs.Visit(func(f *flag.Flag) { out = append(out, f.Name+"="+f.Value.String()) })
	sort.Strings(out)
	return out
}

// b1, b2: parse stops reading flags after a real `--`; a `--` which is the value of a flag is none.
func TestParseEndsTheFlagsAtTheTerminator(t *testing.T) {
	type tc struct {
		args  []string
		pos   []string
		flags []string
	}
	for verb, cases := range map[string][]tc{
		"send": {
			{[]string{"a", "--", "b"}, []string{"a", "b"}, nil},
			{[]string{"--", "a"}, []string{"a"}, nil},
			{[]string{"--name", "--", "a"}, []string{"a"}, []string{"name=--"}},
			{[]string{"--name", "--x", "--", "--y"}, []string{"--y"}, []string{"name=--x"}},
			{[]string{"--name", "--output", "--", "--y"}, []string{"--y"}, []string{"name=--output"}},
			{[]string{"a", "--name", "x", "b"}, []string{"a", "b"}, []string{"name=x"}},
			{[]string{"--name=x", "--", "-p"}, []string{"-p"}, []string{"name=x"}},
			{[]string{"--output=json", "--", "-x"}, []string{"-x"}, []string{"output=json"}},
			{[]string{"-", "--", "--replace"}, []string{"-", "--replace"}, nil},
			{[]string{"--"}, nil, nil},
			{[]string{"-"}, []string{"-"}, nil},
			{[]string{"a", "--", "--", "b"}, []string{"a", "--", "b"}, nil},
			{[]string{"-p", "a", "--", "-p"}, []string{"a", "-p"}, []string{"p=true"}},
		},
		"get": {
			{[]string{"a", "--", "b"}, []string{"a", "b"}, nil},
			{[]string{"-o", "--", "a"}, []string{"a"}, []string{"o=--"}},
			{[]string{"--max-size", "--x", "--", "--force"}, []string{"--force"}, []string{"max-size=--x"}},
			{[]string{"--", "--force"}, []string{"--force"}, nil},
			{[]string{"a", "-o", "x", "--", "-o"}, []string{"a", "-o"}, []string{"o=x"}},
			{[]string{"--output=json", "--", "-x"}, []string{"-x"}, []string{"output=json"}},
			{[]string{"-"}, []string{"-"}, nil},
			{[]string{"--"}, nil, nil},
		},
		"rm": {
			{[]string{"a", "--", "--yes"}, []string{"a", "--yes"}, nil},
			{[]string{"--", "a", "--yes", "-y"}, []string{"a", "--yes", "-y"}, nil},
			{[]string{"--yes", "--", "a"}, []string{"a"}, []string{"yes=true"}},
			{[]string{"--output=json", "--", "-x"}, []string{"-x"}, []string{"output=json"}},
			{[]string{"a", "--yes", "b"}, []string{"a", "b"}, []string{"yes=true"}},
			{[]string{"-"}, []string{"-"}, nil},
			{[]string{"--"}, nil, nil},
		},
	} {
		for _, c := range cases {
			fs := flagSetOf(verb)
			got, err := parse(fs, c.args)
			if err != nil {
				t.Errorf("%s %q: %v", verb, c.args, err)
				continue
			}
			if !reflect.DeepEqual(got, c.pos) {
				t.Errorf("%s %q: positional %q, want %q", verb, c.args, got, c.pos)
			}
			if set := setFlags(fs); !reflect.DeepEqual(set, c.flags) {
				t.Errorf("%s %q: flags set %q, want %q", verb, c.args, set, c.flags)
			}
		}
	}
}

// b1: through the command, `rm -- room/a --yes` names two targets; `--yes` is an address, not a flag.
func TestRmAfterTheTerminatorTakesFlagsAsNames(t *testing.T) {
	work, _ := world(t)
	work.PutFile("Projects", "a.txt", []byte("a"))
	code, out, errOut := run("", "rm", "--output", "json", "--", "Projects/a.txt", "--yes")
	got := results(t, out)
	if len(got) != 2 {
		t.Fatalf("exit code %d, results %+v, %s", code, got, errOut)
	}
	if !got[0].OK || got[1].Error == nil || got[1].Error.Code != exit.NotFound {
		t.Errorf("results: %+v", got)
	}
	if code != exit.NotFound {
		t.Errorf("exit code %d, want %d (one deleted, one not found)", code, exit.NotFound)
	}
	if _, ok := work.File("Projects", "a.txt"); ok {
		t.Error("the file was not deleted")
	}
}

// b3: a name with a percent sign is printed as it is by every verb which tells what it did, and a
// name which the stone supplies has no escape byte on the screen.
func TestNamesWithPercentSigns(t *testing.T) {
	work, _ := world(t)
	const name = "100%d %s"
	work.AddRoom(name, "admin", "ADMIN")
	src := localFile(t, "f.txt", "content")
	target := filepath.Join(t.TempDir(), "out.txt")
	room := name + "/"
	steps := []struct {
		what string
		args []string
		want string
	}{
		{"mkdir", []string{"mkdir", room + "100%d %s"}, "100%d %s"},
		{"rename", []string{"rename", room + "100%d %s", "50%d %s"}, "50%d %s"},
		{"send", []string{"send", src, room, "--name", "100%d %s.txt"}, "100%d %s"},
		{"get", []string{"get", room + "100%d %s.txt", "-o", target}, "100%d %s.txt"},
		{"cp", []string{"cp", room + "100%d %s.txt", room + "50%d %s/"}, "100%d %s"},
		{"mv", []string{"mv", room + "100%d %s.txt", "Archive/"}, "100%d %s"},
		{"rm", []string{"rm", room + "50%d %s/100%d %s.txt"}, "100%d %s"},
	}
	for _, s := range steps {
		code, _, errOut := run("", s.args...)
		if code != exit.OK {
			t.Fatalf("%s: exit code %d, %s", s.what, code, errOut)
		}
		if !strings.Contains(errOut, s.want) || strings.Contains(errOut, "%!") {
			t.Errorf("%s: the message is not the name as it is: %q", s.what, errOut)
		}
	}

	// Names which the stone supplies are cleaned of escape bytes.
	esc := "e\x1b[31mred"
	id := work.PutFile("Projects", esc, []byte("x"))
	code, _, errOut := run("", "get", "Projects/"+id, "-o", target, "--force")
	if code != exit.OK || strings.Contains(errOut, "\x1b") || !strings.Contains(errOut, "Downloaded") {
		t.Errorf("get: exit code %d, %q", code, errOut)
	}
	code, _, errOut = run("", "rm", "Projects/"+id)
	if code != exit.OK || strings.Contains(errOut, "\x1b") || !strings.Contains(errOut, "Deleted") {
		t.Errorf("rm: exit code %d, %q", code, errOut)
	}
}

// b4: a size which is not a number is refused; through the command too.
func TestMaxSizeRefusesWhatIsNotASize(t *testing.T) {
	work, _ := world(t)
	work.PutFile("Projects", "f.txt", []byte("0123456789"))
	dir := t.TempDir()
	target := filepath.Join(dir, "f.txt")
	for i, size := range []string{"nan", "NaN", "1e-5", "0.4"} {
		target := filepath.Join(dir, "refused", string(rune('a'+i)))
		code, _, errOut := run("", "get", "Projects/f.txt", "-o", target, "--max-size", size)
		if code != exit.Usage || !strings.Contains(errOut, "is not a size") {
			t.Errorf("--max-size %s: exit code %d, %s", size, code, errOut)
		}
		t.Setenv(safefile.EnvMaxDownload, size)
		code, _, errOut = run("", "get", "Projects/f.txt", "-o", target)
		if code != exit.Usage || !strings.Contains(errOut, "TOLK_MAX_DOWNLOAD") {
			t.Errorf("TOLK_MAX_DOWNLOAD=%s: exit code %d, %s", size, code, errOut)
		}
		t.Setenv(safefile.EnvMaxDownload, "")
	}
	if _, err := os.Lstat(filepath.Join(dir, "refused")); err == nil {
		t.Error("something was written")
	}
	for _, size := range []string{"10MB", "1.5GiB", "0", "10"} {
		if code, _, errOut := run("", "get", "Projects/f.txt", "-o", target, "--max-size", size, "--force"); code != exit.OK {
			t.Errorf("--max-size %s: exit code %d, %s", size, code, errOut)
		}
	}
}

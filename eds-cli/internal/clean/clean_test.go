package clean

import (
	"strings"
	"testing"
)

var hostile = []struct{ name, in, line, text string }{
	{"plain", "hello world", "hello world", "hello world"},
	{"unicode", "Blåbærgrød 日本語 👍", "Blåbærgrød 日本語 👍", "Blåbærgrød 日本語 👍"},
	{"sgr", "room\x1b[31mRED\x1b[0m", "roomRED", "roomRED"},
	{"title osc bel", "a\x1b]0;PWNED\x07b", "ab", "ab"},
	{"title osc st", "a\x1b]0;PWNED\x1b\\b", "ab", "ab"},
	{"osc 52 clipboard", "a\x1b]52;c;ZXZpbA==\x07b", "ab", "ab"},
	{"osc 8 link", "hello \x1b]8;;http://evil.example/\x07[click]\x1b]8;;\x07 end", "hello [click] end", "hello [click] end"},
	{"osc 8 link st", "x\x1b]8;;http://evil.example/\x1b\\[click]\x1b]8;;\x1b\\y", "x[click]y", "x[click]y"},
	{"clear screen", "a\x1b[2Jb\x1b[Hc", "abc", "abc"},
	{"dcs", "a\x1bP1$r0m\x1b\\b", "ab", "ab"},
	{"apc pm sos", "a\x1b_x\x07b\x1b^y\x07c\x1bXz\x07d", "abcd", "abcd"},
	{"charset and intermediates", "a\x1b(Bb\x1b#8c", "abc", "abc"},
	{"two character escape", "a\x1bcb\x1b7c", "abc", "abc"},
	{"lone escape", "a\x1b", "a", "a"},
	{"escape then escape", "a\x1b\x1b[31mb", "ab", "ab"},
	{"c1 csi", "a\u009b31mb", "ab", "ab"},
	{"c1 osc", "a\u009d0;PWNED\u009cb", "ab", "ab"},
	{"c1 osc bel", "a\u009d0;PWNED\x07b", "ab", "ab"},
	{"c1 dcs", "a\u0090q\u009cb", "ab", "ab"},
	{"c1 other", "a\u0085b\u0080c", "abc", "abc"},
	{"c0", "a\x00b\x01c\x07d\x08e\x7ff", "abcdef", "abcdef"},
	{"carriage return", "fake\rreal", "fakereal", "fakereal"},
	{"line feed", "a\nb\tc", "a b c", "a\nb\tc"},
	{"crlf", "a\r\nb", "a b", "a\nb"},
	{"line separators", "a b c", "a b c", "a b c"},
	{"bidi", "evil‮gnp.exe‬ ⁦x⁩ ‏", "evilgnp.exe x ", "evilgnp.exe x "},
	{"invisible", "a\ufeffb\u2060c\u00add\U000e0041", "abcd", "abcd"},
	{"unterminated osc stops at line", "a\x1b]0;never ends\nnext line", "a next line", "a\nnext line"},
	{"unterminated csi", "a\x1b[31", "a", "a"},
	{"invalid utf8", "a\xffb\x9bc", "a�b�c", "a�b�c"},
	{"csi interrupted", "a\x1b[3\x01b", "ab", "ab"},
}

func TestLineAndText(t *testing.T) {
	for _, c := range hostile {
		t.Run(c.name, func(t *testing.T) {
			if got := Line(c.in); got != c.line {
				t.Errorf("Line(%q) = %q, want %q", c.in, got, c.line)
			}
			if got := Text(c.in); got != c.text {
				t.Errorf("Text(%q) = %q, want %q", c.in, got, c.text)
			}
			for _, out := range []string{Line(c.in), Text(c.in)} {
				for _, r := range out {
					if r < 0x20 && r != '\n' && r != '\t' || r >= 0x7f && r <= 0x9f {
						t.Errorf("a control character %U is left in %q", r, out)
					}
				}
			}
		})
	}
}

func TestCleanIsIdempotent(t *testing.T) {
	for _, c := range hostile {
		if once := Text(c.in); Text(once) != once {
			t.Errorf("Text is not idempotent for %q", c.in)
		}
	}
}

type inner struct {
	Name string
	Tags []string
}

type sample struct {
	Name    string
	Body    string `clean:"multiline"`
	Inner   inner
	Ptr     *inner
	Nested  []inner
	Map     map[string]string
	Any     any
	Number  int
	Bytes   []byte
	private string
}

func TestWalk(t *testing.T) {
	evil := "x\x1b]0;T\x07y\nz"
	s := &sample{
		Name: evil, Body: evil, Inner: inner{Name: evil, Tags: []string{evil}}, Ptr: &inner{Name: evil},
		Nested: []inner{{Name: evil}}, Map: map[string]string{evil: evil}, Any: inner{Name: evil},
		Number: 7, Bytes: []byte(evil), private: evil,
	}
	Walk(s)
	const line = "xy z"
	if s.Name != line || s.Inner.Name != line || s.Inner.Tags[0] != line || s.Ptr.Name != line || s.Nested[0].Name != line {
		t.Errorf("a string is left: %+v", s)
	}
	if s.Body != "xy\nz" {
		t.Errorf("the multiline field is %q", s.Body)
	}
	if s.Map[line] != line || len(s.Map) != 1 {
		t.Errorf("the map is %v", s.Map)
	}
	if got, _ := s.Any.(inner); got.Name != line {
		t.Errorf("the interface holds %v", s.Any)
	}
	if s.Number != 7 || string(s.Bytes) != evil || s.private != evil {
		t.Errorf("what isn't text was changed: %+v", s)
	}
	Walk(nil)
	var none *sample
	Walk(none)
	Walk(&sample{})
	rows := []inner{{Name: evil}}
	Walk(rows)
	if rows[0].Name != line {
		t.Errorf("a slice passed by value isn't cleaned: %v", rows)
	}
}

func TestNoOutputKeepsAnAllocation(t *testing.T) {
	text := strings.Repeat("clean text ", 10)
	if Line(text) != text || Text(text) != text {
		t.Error("clean text changed")
	}
}

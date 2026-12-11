package address

import (
	"reflect"
	"strings"
	"testing"
)

// A backslash which escapes nothing is an error (T6a a9): "work\dir" is not the room "workdir", and a
// Windows path given as an address is refused before any stone is asked.
func TestParseRefusesABackslashWhichEscapesNothing(t *testing.T) {
	for _, in := range []string{`work\dir`, `C:\dir`, `home:room\`, `room\`, `a/b\c`, `\*`, `a\ b`} {
		if got, err := Parse(in); err == nil {
			t.Errorf("Parse(%q) = %+v, want an error", in, got)
		} else if !strings.Contains(err.Error(), `\\`) {
			t.Errorf("Parse(%q): the error %q does not name the escapes", in, err)
		}
	}
}

// R9-TOLK-8 j: "a\\/" is an escaped backslash and then a slash, so the folder "a\".
func TestParseAnEscapedBackslashBeforeTheLastSlash(t *testing.T) {
	got, err := Parse(`a\\/`)
	if err != nil {
		t.Fatal(err)
	}
	if want := (Address{Room: `a\`, Dir: true}); !reflect.DeepEqual(got, want) {
		t.Errorf("Parse = %+v, want %+v", got, want)
	}
	got, err = Parse(`r/x\\/`)
	if err != nil || got.Room != "r" || !reflect.DeepEqual(got.Path, []string{`x\`}) || !got.Dir {
		t.Errorf("Parse(r/x\\\\/) = %+v, %v", got, err)
	}
	// An escaped slash at the end is a name, not a folder mark.
	got, err = Parse(`r/x\/`)
	if err != nil || !reflect.DeepEqual(got.Path, []string{"x/"}) || got.Dir {
		t.Errorf("Parse(r/x\\/) = %+v, %v", got, err)
	}
}

// T6a a5: names with special characters, written with the escapes, come back as they were.
func TestParseRoundTripsSpecialNames(t *testing.T) {
	for _, name := range []string{"a:b", "x/y", `back\slash`, "Ärger Straße", "日本語", "with space", "100%", `a\\b`, "NFD-e\u0301"} {
		in := Address{Stone: "work", Room: name, Path: []string{name}}
		back, err := Parse(in.String())
		if err != nil || !reflect.DeepEqual(back, in) {
			t.Errorf("%q: %q parsed to %+v, %v", name, in.String(), back, err)
		}
	}
	// The room "*" cannot be written: "*" is every room, and "\*" is refused (a9). It is reached by its ID.
	if a, err := Parse("work:*"); err != nil || !a.AllRooms {
		t.Errorf("work:* = %+v, %v", a, err)
	}
	// The comparison is exact: a name written in another normal form is another name.
	nfc, _ := Parse("\u00e9")
	nfd, _ := Parse("e\u0301")
	if nfc.Room == nfd.Room {
		t.Error("Parse folds Unicode forms; a later change to fold is a decision, not an accident")
	}
}

func TestParse(t *testing.T) {
	cases := []struct {
		in   string
		want Address
	}{
		{"work:finance/reports/q3.pdf", Address{Stone: "work", Room: "finance", Path: []string{"reports", "q3.pdf"}}},
		{"finance/reports/", Address{Room: "finance", Path: []string{"reports"}, Dir: true}},
		{"work:general", Address{Stone: "work", Room: "general", Dir: true}},
		{"work:*", Address{Stone: "work", Room: "*", AllRooms: true, Dir: true}},
		{`work:a\:b/c\/d`, Address{Stone: "work", Room: "a:b", Path: []string{"c/d"}}},
		{`home:5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a/x`, Address{Stone: "home", Room: "5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a", Path: []string{"x"}}},
	}
	for _, c := range cases {
		got, err := Parse(c.in)
		if err != nil {
			t.Errorf("Parse(%q): %v", c.in, err)
			continue
		}
		if !reflect.DeepEqual(got, c.want) {
			t.Errorf("Parse(%q) = %+v, want %+v", c.in, got, c.want)
		}
		back, err := Parse(got.String())
		if err != nil || !reflect.DeepEqual(back, got) {
			t.Errorf("round trip of %q through %q failed: %+v, %v", c.in, got.String(), back, err)
		}
	}
}

func TestParseErrors(t *testing.T) {
	for _, in := range []string{"", ":room", "work:", "a:b:c", "work:room//x", "@group", "work:*/x"} {
		if _, err := Parse(in); err == nil {
			t.Errorf("Parse(%q) should fail", in)
		}
	}
}

func TestIsGroup(t *testing.T) {
	if name, ok := IsGroup("@announce"); !ok || name != "announce" {
		t.Errorf("IsGroup(@announce) = %q, %v", name, ok)
	}
	if _, ok := IsGroup("work:general"); ok {
		t.Error("work:general is not a group")
	}
}

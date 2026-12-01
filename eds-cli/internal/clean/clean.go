// Package clean makes text which comes from outside safe for a terminal: the
// names, messages, errors and entries which a stone or another member
// supplies. A terminal obeys control characters and escape sequences (it can
// set its title, clear the screen, write the clipboard, draw a link which
// hides its target), and bidirectional controls reorder what is read, so
// none of them may pass. What is printable stays.
package clean

import (
	"reflect"
	"strings"
	"unicode"
	"unicode/utf8"
)

const (
	esc = 0x1b
	bel = 0x07
	// The C1 controls which start a string or a sequence, and the one which ends it.
	c1DCS, c1SOS, c1CSI, c1ST, c1OSC, c1PM, c1APC = 0x90, 0x98, 0x9b, 0x9c, 0x9d, 0x9e, 0x9f
)

// Text removes everything a terminal could obey from s and keeps printable
// text, line feeds and tabs: C0 and C1 controls, escape sequences (CSI, OSC
// including OSC 8 links, DCS, SOS, PM and APC strings, and two-character
// escapes), bidirectional controls and the characters which are only
// there to hide others. A carriage return goes, as it overwrites a line.
func Text(s string) string { return clean(s, true) }

// Line is Text for a text which must stay on its own line: a name, a title,
// a table cell. Line feeds and tabs become a space.
func Line(s string) string { return clean(s, false) }

func clean(s string, multiline bool) string {
	if isClean(s, multiline) {
		return s
	}
	var b strings.Builder
	b.Grow(len(s))
	for i := 0; i < len(s); {
		r, size := utf8.DecodeRuneInString(s[i:])
		switch {
		case r == utf8.RuneError && size <= 1:
			b.WriteRune(unicode.ReplacementChar)
			i++
		case r == esc:
			i += escapeLength(s[i:])
		case r == c1CSI || r == c1OSC || r == c1DCS || r == c1SOS || r == c1PM || r == c1APC:
			i += sequenceLength(s[i:], r, size)
		default:
			i += size
			b.WriteString(plain(r, multiline))
		}
	}
	return b.String()
}

// plain is what a character becomes: itself, a space, or nothing.
func plain(r rune, multiline bool) string {
	switch {
	case r == '\n' || r == '\t':
		if multiline {
			return string(r)
		}
		return " "
	case r == ' ' || r == ' ':
		return " "
	case hidden(r):
		return ""
	}
	return string(r)
}

// isClean is the fast path: most texts need nothing done.
func isClean(s string, multiline bool) bool {
	if !utf8.ValidString(s) {
		return false
	}
	for _, r := range s {
		if r == '\n' || r == '\t' {
			if !multiline {
				return false
			}
			continue
		}
		if hidden(r) || r == ' ' || r == ' ' {
			return false
		}
	}
	return true
}

// hidden reports characters which are never shown as text: controls (C0, DEL
// and C1; a line feed and a tab are decided by the caller), the bidirectional
// controls, and characters which only hide or reorder others.
func hidden(r rune) bool {
	switch {
	case r == '\n' || r == '\t':
		return false
	case r < 0x20 || (r >= 0x7f && r <= 0x9f):
		return true
	case r == 0x061c || r == 0x200e || r == 0x200f: // Arabic letter mark, LRM, RLM
		return true
	case r >= 0x202a && r <= 0x202e, r >= 0x2066 && r <= 0x2069: // embeddings, overrides, isolates
		return true
	case r == 0xfeff || r == 0x2060 || r == 0x00ad: // BOM, word joiner, soft hyphen
		return true
	case r >= 0xe0000 && r <= 0xe007f: // tag characters
		return true
	case r >= 0xfff9 && r <= 0xfffb: // interlinear annotation
		return true
	}
	return false
}

// escapeLength is how many bytes the escape at the start of s takes up; s
// starts with ESC.
func escapeLength(s string) int {
	if len(s) < 2 {
		return 1
	}
	switch s[1] {
	case '[':
		return 2 + csiLength(s[2:])
	case ']', 'P', 'X', '^', '_': // OSC, DCS, SOS, PM, APC: a string up to BEL or ST
		return 2 + stringLength(s[2:])
	}
	// Two-character escapes, and those with intermediates (ESC ( B, ESC # 8).
	i := 1
	for i < len(s) && s[i] >= 0x20 && s[i] <= 0x2f {
		i++
	}
	if i < len(s) && s[i] < utf8.RuneSelf && s[i] >= 0x30 {
		return i + 1
	}
	return i
}

// csiLength is how many bytes of a control sequence s holds, after its
// introducer: up to and with the final byte (0x40..0x7e). A byte which can't
// be part of it ends it, and is text again.
func csiLength(s string) int {
	for i := 0; i < len(s); i++ {
		if s[i] >= 0x40 && s[i] <= 0x7e {
			return i + 1
		}
		if s[i] < 0x20 || s[i] > 0x3f {
			return i
		}
	}
	return len(s)
}

// sequenceLength is how many bytes the C1 control at the start of s takes up.
func sequenceLength(s string, r rune, size int) int {
	if r == c1CSI {
		return size + csiLength(s[size:])
	}
	return size + stringLength(s[size:])
}

// stringLength is how many bytes of a control string (OSC and its kind) s
// holds, with its terminator: BEL, ESC \ or the C1 ST. It ends at a line
// feed too, which no terminal takes as part of the string, so that an
// unterminated string doesn't swallow the lines after it.
func stringLength(s string) int {
	for i := 0; i < len(s); i++ {
		switch s[i] {
		case bel:
			return i + 1
		case '\n':
			return i
		case esc:
			if i+1 < len(s) && s[i+1] == '\\' {
				return i + 2
			}
			return i
		case 0xc2:
			if i+1 < len(s) && s[i+1] == c1ST {
				return i + 2
			}
		}
	}
	return len(s)
}

// Walk makes every string of what v points to safe: with Line, except a
// string field tagged `clean:"multiline"`, which is made safe with Text, and
// a field tagged `clean:"skip"`, which is left (it is made safe where it is
// read).
// Structs, slices, arrays, maps, pointers and interfaces are followed; what
// can't be set (unexported fields) is left. Use it where a stone's or a
// member's data enters Tolk.
func Walk(v any) {
	if v == nil {
		return
	}
	walk(reflect.ValueOf(v), false)
}

func walk(v reflect.Value, multiline bool) {
	switch v.Kind() {
	case reflect.Pointer:
		if !v.IsNil() {
			walk(v.Elem(), multiline)
		}
	case reflect.Interface:
		// The value in an interface can't be set; a copy is, and put back.
		if v.IsNil() || !v.CanSet() {
			return
		}
		copied := reflect.New(v.Elem().Type()).Elem()
		copied.Set(v.Elem())
		walk(copied, multiline)
		v.Set(copied)
	case reflect.String:
		if v.CanSet() {
			if multiline {
				v.SetString(Text(v.String()))
			} else {
				v.SetString(Line(v.String()))
			}
		}
	case reflect.Struct:
		t := v.Type()
		for i := 0; i < v.NumField(); i++ {
			if field := t.Field(i); field.IsExported() {
				switch field.Tag.Get("clean") {
				case "skip":
				case "multiline":
					walk(v.Field(i), true)
				default:
					walk(v.Field(i), false)
				}
			}
		}
	case reflect.Slice, reflect.Array:
		if v.Type().Elem().Kind() == reflect.Uint8 {
			return
		}
		for i := 0; i < v.Len(); i++ {
			walk(v.Index(i), multiline)
		}
	case reflect.Map:
		walkMap(v, multiline)
	}
}

func walkMap(v reflect.Value, multiline bool) {
	if v.IsNil() {
		return
	}
	for _, key := range v.MapKeys() {
		value := reflect.New(v.Type().Elem()).Elem()
		value.Set(v.MapIndex(key))
		walk(value, multiline)
		if key.Kind() == reflect.String {
			if cleaned := Line(key.String()); cleaned != key.String() {
				v.SetMapIndex(key, reflect.Value{})
				key = reflect.ValueOf(cleaned).Convert(key.Type())
			}
		}
		v.SetMapIndex(key, value)
	}
}

package commands

import (
	"regexp"
	"slices"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// T3: Tolk has no chat, calendar, plans, location, entries or room features,
// and no interactive screen. The old verbs are unknown commands.

// The deleted verbs are unknown: exit code 2, the usual text, no request.
func TestDeletedCommandsAreUnknown(t *testing.T) {
	work, _ := world(t)
	for _, verb := range []string{"chat", "cal", "calendar", "plan", "plans", "location", "entry", "entries", "features", "feature"} {
		before := len(work.Requests())
		code, out, errOut := run("", verb, "--room", "work:Projects")
		if code != exit.Usage || !strings.Contains(errOut, "Unknown command") || out != "" {
			t.Errorf("%s: code %d, out %q, err %q", verb, code, out, errOut)
		}
		if len(work.Requests()) != before {
			t.Errorf("%s: the stone was asked: %v", verb, work.Requests()[before:])
		}
	}
}

// The deleted flags and settings are usage errors, and settings knows four.
func TestDeletedFlagsAreUsageErrors(t *testing.T) {
	world(t)
	for _, args := range [][]string{
		{"send", "x", "work:Projects/", "--share"},
		{"send", "x", "work:Projects/", "-m", "hi"},
		{"send", "x", "work:Projects/", "--message", "hi"},
		{"room", "new", "work:Plans", "--features", "chat"},
		{"settings", "bell", "true"},
		{"settings", "present", "false"},
		{"settings", "layout", "chat-only"},
	} {
		if code, _, errOut := run("", args...); code != exit.Usage {
			t.Errorf("%v: code %d, %s", args, code, errOut)
		}
	}
	out := must(t, "", "settings")
	var keys []string
	for _, line := range strings.Split(strings.TrimSpace(out), "\n") {
		keys = append(keys, strings.Fields(line)[0])
	}
	if strings.Join(keys, " ") != "appearance clock language theme" {
		t.Errorf("settings: %q", out)
	}
	shown := object(t, must(t, "", "settings", "--output", "json"))
	var names []string
	for key := range shown {
		names = append(names, key)
	}
	slices.Sort(names)
	if strings.Join(names, " ") != "appearance clock language theme" {
		t.Errorf("settings as JSON: %v", shown)
	}
}

// 'members' asks the stone for the members, and nothing about who is online.
func TestMembersAsksNoPresence(t *testing.T) {
	work, _ := world(t)
	before := len(work.Requests())
	out := must(t, "", "members", "--room", "work:Projects")
	for _, request := range work.Requests()[before:] {
		if strings.Contains(request, "socket") {
			t.Errorf("a socket request: %s", request)
		}
	}
	gaps := regexp.MustCompile(`\s{2,}`)
	want := []string{"admin  Administrator", "birgit  Can read and write"}
	lines := strings.Split(strings.TrimRight(out, "\n"), "\n")
	if len(lines) != len(want) {
		t.Fatalf("members:\n%s", out)
	}
	for i, line := range lines {
		if line != strings.TrimRight(line, " ") || strings.Contains(line, "online") {
			t.Errorf("a line with a trailing space or an online column: %q", line)
		}
		if gaps.ReplaceAllString(line, "  ") != want[i] {
			t.Errorf("line %d: %q, want %q", i, line, want[i])
		}
	}
	if strings.Contains(must(t, "", "members", "--room", "work:Projects", "--output", "json"), "online") {
		t.Error("the JSON of members has an online field")
	}
}

// Bare 'tolk' prints the help and exits 0, on a terminal and on a pipe.
func TestBareTolkPrintsHelp(t *testing.T) {
	setup(t)
	_, overview, _ := run("", "--lang", "en", "help")
	code, out, errOut := run("", "--lang", "en")
	if code != exit.OK || out != overview || errOut != "" || !strings.Contains(out, "tolk help") {
		t.Errorf("bare tolk: code %d, %q, %q", code, out, errOut)
	}
}

// The help, the man pages and the completion know none of the deleted verbs.
func TestHelpAndCompletionWithoutChat(t *testing.T) {
	setup(t)
	dead := []string{"tolk chat", "tolk calendar", "tolk plan", "tolk location", "tolk entry", "tolk features",
		"--share", "--features", "interactive mode", "--plain"}
	for _, lang := range []string{"en", "de"} {
		_, all, _ := run("", "--lang", lang, "help", "all")
		_, overview, _ := run("", "--lang", lang, "help")
		_, page, _ := run("", "--lang", lang, "man")
		for name, text := range map[string]string{"help all": all, "help": overview, "man": page} {
			for _, word := range dead {
				if strings.Contains(strings.ReplaceAll(text, `\-`, "-"), word) {
					t.Errorf("%s, %s, still says %q", lang, name, word)
				}
			}
			if name != "help" && !strings.Contains(text, "tolk stone features") {
				t.Errorf("%s, %s: tolk stone features is gone", lang, name)
			}
		}
		for _, topic := range []string{"chat", "features"} {
			if code, _, _ := run("", "--lang", lang, "help", topic); code != exit.Usage {
				t.Errorf("%s: help %s: code %d, want an unknown topic", lang, topic, code)
			}
		}
	}
	if _, out, _ := run("", "--lang", "en", "help", "stone"); !strings.Contains(out, "tolk stone features") {
		t.Errorf("help stone does not show tolk stone features:\n%s", out)
	}
	if _, out, _ := run("", "--lang", "en", "stone", "features", "--help"); !strings.Contains(out, "tolk stone features") {
		t.Errorf("stone features --help:\n%s", out)
	}
	_, script, _ := run("", "completion", "bash")
	for _, verb := range []string{"chat", "cal", "calendar", "plan", "plans", "location", "entry", "entries", "feature"} {
		if strings.Contains(" "+script+" ", " "+verb+" ") {
			t.Errorf("the bash script names %q", verb)
		}
	}
	stones := func() []string { return []string{"work"} }
	words := completeWords([]string{""}, stones)
	for _, verb := range []string{"chat", "cal", "calendar", "plan", "plans", "location", "entry", "entries", "feature", "features"} {
		if slices.Contains(words, verb) {
			t.Errorf("%q is completed as a command", verb)
		}
	}
	if got := sorted(completeWords([]string{"stone", "features", ""}, stones)); !slices.Equal(got, []string{"list", "offer", "withdraw"}) {
		t.Errorf("stone features |: %v", got)
	}
	if got := sorted(completeWords([]string{"stone", "features", "offer", ""}, stones)); !slices.Equal(got, []string{"all", "calendar", "calls", "chat", "location", "plans"}) {
		t.Errorf("stone features offer |: %v", got)
	}
}

func sorted(list []string) []string {
	out := slices.Clone(list)
	slices.Sort(out)
	return out
}

// The stone's features and its status keys are still there, by both names.
func TestStoneFeaturesAndKeysStay(t *testing.T) {
	world(t)
	must(t, "", "stone", "features")
	must(t, "", "stone", "key")
	must(t, "", "stone", "keys")
}

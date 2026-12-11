package fakestone

import (
	"fmt"
	"strconv"
	"strings"
)

// The knobs of the settings (T8): a setting which someone else changed, and a wait for a request, so that a test does not sleep.

// Set stores a setting as the stone has it, as a change by another administrator would.
func (s *Stone) Set(key, value string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.settings[key] = value
}

// Setting is the stored value of a setting, empty when there is none.
func (s *Stone) Setting(key string) string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.settings[key]
}

// waiter waits for a request which holds a text.
type waiter struct {
	text string
	done chan struct{}
}

// Seen returns a channel which is closed when a request holds the text: at once if one has been got already. The text is looked for
// in "METHOD path body", so a setting which was changed is found by its key.
func (s *Stone) Seen(text string) <-chan struct{} {
	s.mu.Lock()
	defer s.mu.Unlock()
	done := make(chan struct{})
	for _, entry := range s.requests {
		if strings.Contains(entry, text) {
			close(done)
			return done
		}
	}
	s.waiting = append(s.waiting, waiter{text: text, done: done})
	return done
}

// noted lets go of those who wait for the request; the stone's lock is held.
func (s *Stone) noted(entry string) {
	kept := s.waiting[:0]
	for _, w := range s.waiting {
		if strings.Contains(entry, w.text) {
			close(w.done)
		} else {
			kept = append(kept, w)
		}
	}
	s.waiting = kept
}

// ranges are the values the fake stone accepts for a few settings, as the stone refuses the others with SETTING_WARNING (492) and a text
// which names the range.
var ranges = map[string][2]int{
	"eds.stream.max.downloads":    {0, 1000},
	"eds.session.timeout.minutes": {5, 10080},
}

// settingWarning is why the stone would refuse the changes, or empty: a key which is empty, the one which only the stone sets, or a
// value out of its range.
func settingWarning(changes map[string]any) string {
	for key, value := range changes {
		text, _ := value.(string)
		switch limits, ranged := ranges[key]; {
		case key == "":
			return "A key is empty."
		case key == "eds.is.ready":
			return "eds.is.ready is set by EDS itself and can't be changed."
		case ranged:
			n, err := strconv.Atoi(text)
			if err != nil || n < limits[0] || n > limits[1] {
				return fmt.Sprintf("The setting %s needs a value from %d to %d.", key, limits[0], limits[1])
			}
		}
	}
	return ""
}

// AddAdmin makes an account with the role ADMIN which is not the Stone Administrator: it reads the settings and is refused a change.
func (s *Stone) AddAdmin(name, passphrase string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.accounts[name] = &account{id: s.id("m"), name: name, passphrase: passphrase, admin: true}
}

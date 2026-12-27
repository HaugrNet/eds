// Package stonesettings is what Tolk knows about the settings of a stone: the table of the standard settings, the hints for
// what only the container can change, and the rules which say where the settings of one stone do not fit together. Everything in it
// is pure: it reads no stone and no file, and it compares nothing between stones.
package stonesettings

import (
	"strings"
	"unicode/utf8"

	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
)

// Kind is what a value looks like, so that the view can check it before it asks the stone. The ranges are the stone's own and are
// not copied here: its refusal names them.
type Kind string

// The kinds of a setting.
const (
	Int  Kind = "int"
	Bool Kind = "bool"
	Enum Kind = "enum"
	Text Kind = "text"
)

// Effect says from when a changed value counts. The stone does not tell it: the classes are those the contract's own text states.
type Effect string

// The effects.
const (
	// Live: the stone applies it at once and, through its peers, the other stones of its database.
	Live Effect = "live"
	// New: it counts only for what is made after the change.
	New Effect = "new"
)

// Group is where a setting is shown.
type Group string

// The groups.
const (
	Crypto      Group = "crypto"
	Sessions    Group = "sessions"
	Logins      Group = "logins"
	Invitations Group = "invitations"
	Streams     Group = "streams"
	Data        Group = "data"
	Status      Group = "status"
	Other       Group = "other"
)

// Care marks a setting whose change needs a word of care in the confirm.
type Care string

// The care marks. Weakens: the change makes the stone give more away or defend less. Lockout: the change may leave the stone with few
// places to check a passphrase, and the view's own logins may then be answered busy.
const (
	NoCare  Care = ""
	Weakens Care = "weakens"
	Lockout Care = "lockout"
)

// Setting is a row of the table.
type Setting struct {
	Key     string
	Kind    Kind
	Default string
	Effect  Effect
	Group   Group
	// Care is the mark of the row, which counts for the values in Risky.
	Care  Care
	Risky []string
}

// MaxLength is the longest value the view sends, in characters.
const MaxLength = 256

// The key of the setting which only the stone sets.
const isReady = "eds.is.ready"

func row(key string, kind Kind, def string, effect Effect, group Group) Setting {
	return Setting{Key: key, Kind: kind, Default: def, Effect: effect, Group: group}
}

func (s Setting) careful(care Care, values ...string) Setting {
	s.Care, s.Risky = care, values
	return s
}

// Table is every standard setting of the stone which the view may change: all but eds.is.ready. A test reads the contract and fails
// when this table and the contract differ.
func Table() []Setting {
	return []Setting{
		row("eds.crypto.symmetric.algorithm", Enum, "AES_GCM_256", New, Crypto),
		row("eds.crypto.asymmetric.algorithm", Enum, "MLKEM1024_P384", New, Crypto),
		row("eds.crypto.pbe.algorithm", Enum, "PBE_GCM_256", New, Crypto),
		row("eds.crypto.pbe.iterations", Int, "210000", New, Crypto),
		row("eds.crypto.hash.algorithm", Enum, "SHA_512", New, Crypto),
		row("eds.system.locale", Text, "EN", Live, Other),
		row("eds.show.all.circles", Bool, "false", Live, Other).careful(Weakens, "true"),
		row("eds.show.trustees", Bool, "false", Live, Other).careful(Weakens, "true"),
		row("eds.sanity.check.startup", Bool, "true", Live, Data),
		row("eds.sanity.check.interval.days", Int, "180", Live, Data),
		row("eds.sanity.check.frequency", Enum, "nightly", Live, Data),
		row("eds.session.timeout.minutes", Int, "480", Live, Sessions),
		row("eds.session.max.per.member", Int, "10", Live, Sessions),
		row("eds.auth.max.failed.attempts", Int, "0", Live, Logins).careful(Weakens, "0"),
		row("eds.auth.failed.window.minutes", Int, "15", Live, Logins),
		row("eds.auth.lockout.minutes", Int, "15", Live, Logins),
		row("eds.auth.delay.free.attempts", Int, "3", Live, Logins),
		row("eds.auth.delay.base.millis", Int, "100", Live, Logins).careful(Weakens, "0"),
		row("eds.auth.delay.max.millis", Int, "5000", Live, Logins),
		row("eds.auth.delay.max.waiting", Int, "64", Live, Logins),
		row("eds.auth.concurrent.passphrases", Int, "0", Live, Logins).careful(Lockout, "0", "1"),
		row("eds.auth.passphrase.wait.millis", Int, "2000", Live, Logins).careful(Lockout, "0"),
		row("eds.auth.source.share.percent", Int, "25", Live, Logins),
		row("eds.auth.acts.need.passphrase", Bool, "false", Live, Logins),
		row("eds.download.token.lifetime.minutes", Int, "60", Live, Sessions),
		row("eds.invitation.timeout.hours", Int, "168", Live, Invitations),
		row("eds.invitation.max.pending", Int, "20", Live, Invitations),
		row("eds.invitation.max.per.hour", Int, "10", Live, Invitations),
		row("eds.recovery.enabled", Bool, "true", Live, Logins).careful(Weakens, "false"),
		row("eds.passphrase.min.length", Int, "15", New, Logins),
		row("eds.passphrase.min.entropy.bits", Int, "64", New, Logins),
		row("eds.circle.secret.rotation.days", Int, "365", New, Crypto),
		row("eds.circle.secret.rotation.threads", Int, "2", Live, Crypto),
		row("eds.stream.max.object.size", Int, "1048576000", Live, Streams),
		row("eds.stream.transaction.timeout.seconds", Int, "3600", Live, Streams),
		row("eds.stream.read.batch.size", Int, "4194304", New, Streams),
		row("eds.stream.max.downloads", Int, "16", Live, Streams),
		row("eds.stream.max.downloads.per.member", Int, "6", Live, Streams),
		row("eds.stream.write.timeout.seconds", Int, "60", Live, Streams),
		row("eds.stream.min.bytes.per.second", Int, "32768", Live, Streams),
		row("eds.data.max.inline.size", Int, "10485760", Live, Data),
		row("eds.data.max.total.size", Int, "0", Live, Data),
		row("eds.sanity.check.max.percent", Int, "100", Live, Data),
		row("eds.stone.name", Text, "", Live, Status),
		row("eds.status.load.interval.seconds", Int, "5", Live, Status),
		row("eds.status.inventory.interval.minutes", Int, "60", Live, Status),
		row("eds.cors.value", Text, "", Live, Other),
	}
}

// Find is the row of a key, and whether the table has it.
func Find(key string) (Setting, bool) {
	for _, s := range Table() {
		if s.Key == key {
			return s, true
		}
	}
	return Setting{}, false
}

// IsInternal says whether a key is EDS's own business: it is not shown and can not be changed by a person.
func IsInternal(key string) bool { return key == isReady }

// AllowsEmpty says whether the stone accepts an empty value for the key: the name of the stone and the CORS origins, and no other.
func AllowsEmpty(key string) bool { return key == "eds.stone.name" || key == "eds.cors.value" }

// CareOf is the care a value needs on a key: the mark of the row when the value is one of its risky ones.
func CareOf(key, value string) Care {
	s, ok := Find(key)
	if !ok {
		return NoCare
	}
	for _, risky := range s.Risky {
		if risky == value {
			return s.Care
		}
	}
	return NoCare
}

// Valid checks a value of a key by its kind only, and says why not in the words of the person: an empty text when it is fine. allowed
// are the values the stone offers for the key, if it does; a value outside them is refused whatever the kind.
func Valid(key, value string, allowed []string) string {
	kind := Text
	if s, ok := Find(key); ok {
		kind = s.Kind
	}
	if utf8.RuneCountInString(value) > MaxLength {
		return i18n.T("A value is at most %d characters.", MaxLength)
	}
	if value == "" && !AllowsEmpty(key) {
		return i18n.T("This setting needs a value; only the name of the stone and the CORS origins may be empty.")
	}
	if len(allowed) > 0 {
		for _, one := range allowed {
			if one == value {
				return ""
			}
		}
		return i18n.T("The stone takes one of: %s.", strings.Join(allowed, ", "))
	}
	switch kind {
	case Int:
		for _, r := range value {
			if r < '0' || r > '9' {
				return i18n.T("This setting is a whole number: digits only.")
			}
		}
	case Bool:
		if value != "true" && value != "false" {
			return i18n.T("This setting is true or false.")
		}
	}
	return ""
}

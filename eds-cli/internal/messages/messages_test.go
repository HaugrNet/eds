package messages

import (
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/format"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
)

func TestFriendly(t *testing.T) {
	en, de := format.Locale{Language: "en"}, format.Locale{Language: "de"}
	i18n.Set("en")
	defer i18n.Set("en")
	for message, want := range map[string]string{
		"The requesting Account is not permitted to Process Data.":                   "You can only read in this room.",
		"The current Account is not allowed to perform the given action.":            "You don't have permission to do that in this room.",
		"Only its author may edit a message.":                                        "Only the author can edit a message.",
		"The content is larger than the allowed 2147483648 bytes.":                   "The file is larger than the stone allows (2.0 GB).",
		"The Credential is too weak. Use more characters.":                           "The passphrase is too weak. Use more characters.",
		"The name of the Data Object is invalid, it must be shorter.":                "The name is empty or too long.",
		"No Circle was found, and the Data Objects of the Circle stay.":              "No room was found, and the files of the room stay.",
		"Something EDS says that the table doesn't know.":                            "Something EDS says that the table doesn't know.",
		"It is only permitted to add a Trustee when authenticating with Passphrase.": "This needs your passphrase.",
	} {
		if got := Friendly(message, en); got != want {
			t.Errorf("%q:\n got %q\nwant %q", message, got, want)
		}
	}
	// Every busy answer of the stone gets the one text, which does not say that nothing was changed; another "try again" stays.
	const busy = "The stone is busy at the moment, and this request was not carried out. Try again in a moment."
	for _, message := range []string{
		"You have as many changes under way as are allowed at once; nothing was done, repeat the request after a second.",
		"The stone has as many changes under way as it allows at once; nothing was done, repeat the request after a second.",
		"The stone is streaming as many downloads and uploads as it allows, try again shortly.",
		"You have as many downloads and uploads as are allowed at once, try again shortly.",
		"The stone is busy checking other passphrases, try again shortly.",
		"The request conflicted with another change of the same data and was not carried out; try again shortly.",
		"The stone cannot take this request body now: its memory for request bodies is in use, or this source has used its share of it. Try again shortly.",
		"The content kept changing while the download started, try again.",
		"A Circle of the account was deleted at the same moment; try again.",
	} {
		if got := Friendly(message, en); got != busy {
			t.Errorf("%q:\n got %q\nwant %q", message, got, busy)
		}
	}
	if got, want := Friendly("The stone allows 5 invitations of new names an hour to you and those you invited; try again later.", en), "The stone allows 5 invitations of new names an hour to you and those you invited; try again later."; got != want {
		t.Errorf("a later try: got %q", got)
	}
	i18n.Set("de")
	if got, want := Friendly("The content is larger than the allowed 1610612736 bytes.", de), "Die Datei ist größer, als der Stein erlaubt (1,5 GB)."; got != want {
		t.Errorf("de: got %q, want %q", got, want)
	}
}

// Every text of the table has a German translation in Rune's catalog.
func TestTableIsTranslated(t *testing.T) {
	de := i18n.RuneCatalog("de")
	if len(Texts()) < 15 {
		t.Fatalf("the table has only %d entries", len(Texts()))
	}
	for _, text := range Texts() {
		if de[text] == "" {
			t.Errorf("Rune's German catalog has no %q", text)
		}
	}
}

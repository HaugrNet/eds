package service

import (
	"mime"
	"path/filepath"
	"regexp"
	"strings"

	"github.com/HaugrNet/eds/eds-cli/internal/safefile"
)

// What Tolk's commands and its interactive mode share of Rune's ways.

// MediaTypePattern is what EDS accepts as a media type, as Rune checks it.
var MediaTypePattern = regexp.MustCompile(`^[a-zA-Z0-9][a-zA-Z0-9!#$&^_.+-]{0,126}/[a-zA-Z0-9][a-zA-Z0-9!#$&^_.+-]{0,126}$`)

// MediaTypeOf guesses the media type from a file's name; empty if unknown.
func MediaTypeOf(name string) string {
	mediaType, _, _ := strings.Cut(mime.TypeByExtension(strings.ToLower(filepath.Ext(name))), ";")
	mediaType = strings.TrimSpace(mediaType)
	if !MediaTypePattern.MatchString(mediaType) {
		return ""
	}
	return mediaType
}

// LocalName makes a file's name in a room safe as a local file name: see
// safefile.Name.
func LocalName(name string) string { return safefile.Name(name) }

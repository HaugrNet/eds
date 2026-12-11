// Package features is what Tolk knows of the features a stone offers
// (FEATURES.md): their names, labels and the declarations Rune brings, which
// `tolk stone features offer` gives to a stone. Tolk does not use a feature
// itself; people use them in Rune. Nothing here talks to a stone.
package features

import (
	"encoding/json"

	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n/rune"
)

// Names are the features Tolk knows, in the order Rune shows them.
var Names = []string{"chat", "calendar", "plans", "location", "calls"}

// Declaration is the declaration of a feature Tolk knows, as it is offered to
// a stone; nil for a feature Tolk doesn't know.
func Declaration(name string) []byte {
	switch name {
	case "chat":
		return rune.ChatFeature
	case "calendar":
		return rune.CalendarFeature
	case "plans":
		return rune.PlansFeature
	case "location":
		return rune.LocationFeature
	case "calls":
		return rune.CallsFeature
	}
	return nil
}

// Version is the version of the declaration Tolk brings of a feature; 0 for a
// feature it doesn't know.
func Version(name string) int {
	var declared struct {
		Version int `json:"version"`
	}
	_ = json.Unmarshal(Declaration(name), &declared)
	return declared.Version
}

// Label is what Rune and Tolk call a feature.
func Label(name string) string {
	switch name {
	case "chat":
		return i18n.Rune("Chat")
	case "calendar":
		return i18n.Rune("Calendar")
	case "plans":
		return i18n.Rune("Plans")
	case "location":
		return i18n.Rune("Location")
	case "calls":
		return i18n.Rune("Calls")
	}
	return name
}

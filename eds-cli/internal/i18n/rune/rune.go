// Package rune holds the files Tolk shares with Rune, so the two say the
// same: Rune's German catalog, the table that turns EDS's messages into
// Rune's words, the table of what is sent again when the stone is busy, the
// test vectors of the convention for end-to-end encryption, the examples of
// the plans and of a share, and the declarations of the features. They are
// copies of the files in Rune's sources, as Go only embeds files of its own
// module; `go generate ./...` renews them, and a
// test fails when a copy differs from its source.
package rune

import _ "embed"

//go:generate go run copy.go

const sources = "../../../../eds-quarkus/src/main/webui/src/"

// Sources maps each copy to its source, relative to this directory.
var Sources = map[string]string{
	"de.json":             sources + "i18n/de.json",
	"messages.json":       sources + "messages.json",
	"busy.json":           sources + "busy.json",
	"vectors.json":        sources + "e2e/vectors.json",
	"plans-examples.json": sources + "features/plans-examples.json",
	"share-examples.json": sources + "features/share-examples.json",
	"chat.json":           sources + "features/declarations/chat.json",
	"calendar.json":       sources + "features/declarations/calendar.json",
	"location.json":       sources + "features/declarations/location.json",
	"plans.json":          sources + "features/declarations/plans.json",
	"calls.json":          sources + "features/declarations/calls.json",
}

// German is Rune's German catalog: English text to German text, with
// {name} for values.
//
//go:embed de.json
var German []byte

// Messages is the table of EDS's messages (see its "about").
//
//go:embed messages.json
var Messages []byte

// Busy is the table of what is sent again when the stone is busy (busy.json
// of Rune): the requests, how often, how long the pause is, and the vectors
// both clients test it with.
//
//go:embed busy.json
var Busy []byte

// Vectors are the test vectors of the convention for end-to-end encryption
// (E2E.md), made by an independent implementation.
//
//go:embed vectors.json
var Vectors []byte

// PlansExamples are the examples of who owes whom (FEATURES.md, "Plans").
//
//go:embed plans-examples.json
var PlansExamples []byte

// ShareExamples are the examples of one share of an expense, which Rune's form
// check and Tolk's --split both follow (FEATURES.md, "Plans").
//
//go:embed share-examples.json
var ShareExamples []byte

// The declarations of the features Rune and Tolk know (FEATURES.md).
//
//go:embed chat.json
var ChatFeature []byte

//go:embed calendar.json
var CalendarFeature []byte

//go:embed location.json
var LocationFeature []byte

//go:embed plans.json
var PlansFeature []byte

//go:embed calls.json
var CallsFeature []byte

// Embedded maps each copy to what is embedded of it.
var Embedded = map[string]*[]byte{
	"de.json": &German, "messages.json": &Messages, "busy.json": &Busy, "vectors.json": &Vectors, "plans-examples.json": &PlansExamples, "share-examples.json": &ShareExamples,
	"chat.json": &ChatFeature, "calendar.json": &CalendarFeature, "location.json": &LocationFeature, "plans.json": &PlansFeature, "calls.json": &CallsFeature,
}

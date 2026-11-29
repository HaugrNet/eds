package features

import (
	"testing"
	"time"
)

// The two kinds of the calendar: which kind an event gets, what a save asks of
// the stone, and the line which says whom an event is for.
func TestCalendarKinds(t *testing.T) {
	same(t, "the kinds Tolk reads", CalendarKinds, []string{"event", "activity"})
	same(t, "the kind from For", []string{KindFor([]string{"anna"}, "anna"), KindFor(nil, "anna"), KindFor([]string{"ben"}, "anna"), KindFor([]string{"anna", "ben"}, "anna")},
		[]string{"event", "activity", "activity", "activity"})
	same(t, "a new event for oneself", SavePlan(nil, []string{"pia"}, "pia"), SavingPlan{Kind: "event"})
	same(t, "a new event for nobody", SavePlan(nil, nil, "pia"), SavingPlan{Kind: "activity"})
	same(t, "unchanged For is changed in place", SavePlan(&Saved{Kind: "event", Author: "anna", Who: []string{"anna"}}, []string{"anna"}, "pia"), SavingPlan{Kind: "event", InPlace: true})
	same(t, "an event now for others is added anew as an activity", SavePlan(&Saved{Kind: "event", Author: "anna", Who: []string{"anna"}}, []string{"anna", "ben"}, "pia"), SavingPlan{Kind: "activity"})
	same(t, "an activity now for its author alone is added anew as an event", SavePlan(&Saved{Kind: "activity", Author: "pia", Who: []string{"ben"}}, []string{"pia"}, "pia"), SavingPlan{Kind: "event"})

	event := &Event{UID: "u", Title: "x", Start: "2026-12-01", End: "2026-12-02", AllDay: true}
	same(t, "no line, no one", event.For(), []string(nil))
	event.SetFor([]string{"a", "b"})
	same(t, "the line is written and read", []any{event.For(), event.Other}, []any{[]string{"a", "b"}, []string{"X-EDS-FOR:a\\,b"}})
	event.SetFor([]string{"c"})
	same(t, "a new For replaces the line", event.Other, []string{"X-EDS-FOR:c"})
	same(t, "it goes through iCalendar", ParseEvent(WriteEvent(event, time.Unix(0, 0))).For(), []string{"c"})
	event.SetFor(nil)
	same(t, "none takes the line away", len(event.Other), 0)
}

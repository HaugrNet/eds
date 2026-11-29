package features

// The two kinds of entries of the calendar (FEATURES.md, "Calendar"). An
// "event" is about oneself: anyone who may write adds it, and its author and
// the administrators of the room change and remove it. An "activity" is for
// other people and for the group: only administrators add, change and remove
// it. Whom an entry is for is inside its encrypted content, which the stone
// never reads, so the stone enforces by kind and the client chooses the kind
// from the people the event is for, as Rune does.
const (
	// KindEvent is an entry about oneself.
	KindEvent = "event"
	// KindActivity is an entry for other people and for the group.
	KindActivity = "activity"
)

// CalendarKinds are the kinds of entries of the calendar, as they are read.
var CalendarKinds = []string{KindEvent, KindActivity}

// KindFor is the kind of an entry made by author for these people: for the
// author alone an event; for others, or nobody, an activity.
func KindFor(who []string, author string) string {
	if len(who) == 1 && who[0] == author {
		return KindEvent
	}
	return KindActivity
}

// SavingPlan is what saving an entry asks of the stone: the kind it has afterwards,
// and whether the old entry is changed in place (the entry's kind can't
// change) or a new one is added first and the old one removed after.
type SavingPlan struct {
	Kind    string
	InPlace bool
}

// SavePlan says what saving an event needs. old is nil for a new event;
// else it holds the kind of the entry, its author and whom it was for. An
// entry whose For is unchanged, or still fits its kind by its author, is
// changed in place; any other is added anew by me and the old one removed.
func SavePlan(old *Saved, who []string, me string) SavingPlan {
	if old == nil {
		return SavingPlan{Kind: KindFor(who, me)}
	}
	if sameWho(old.Who, who) || (old.Author != "" && KindFor(who, old.Author) == old.Kind) {
		return SavingPlan{Kind: old.Kind, InPlace: true}
	}
	return SavingPlan{Kind: KindFor(who, me)}
}

// Saved is an entry of the calendar which is there already.
type Saved struct {
	Kind, Author string
	Who          []string
}

func sameWho(a, b []string) bool {
	left := map[string]bool{}
	for _, id := range a {
		left[id] = true
	}
	right := map[string]bool{}
	for _, id := range b {
		right[id] = true
	}
	if len(left) != len(right) {
		return false
	}
	for id := range left {
		if !right[id] {
			return false
		}
	}
	return true
}

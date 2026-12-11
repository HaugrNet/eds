package fakestone

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"
)

// The features a stone offers, the chambers' marks and the status, as far as
// Tolk's tests need them: the fake stone stores what it is given without
// looking inside.

// declaration is the declaration of a feature a stone offers; only the
// feature, its version and the existence of kinds are checked.
type declaration struct {
	Feature string                     `json:"feature"`
	Version int                        `json:"version"`
	Kinds   map[string]json.RawMessage `json:"kinds"`
	text    string
}

func now() string { return time.Now().UTC().Format("2006-01-02T15:04:05.000000") }

// OfferFeature lets the stone offer a feature, by its declaration, as its Stone
// Administrator would.
func (s *Stone) OfferFeature(text []byte) {
	s.mu.Lock()
	defer s.mu.Unlock()
	var d declaration
	if json.Unmarshal(text, &d) == nil && d.Feature != "" {
		d.text = string(text)
		s.features[d.Feature] = &d
	}
}

func (s *Stone) roomByName(name string) *room {
	for _, r := range s.rooms {
		if r.name == name {
			return r
		}
	}
	return nil
}

// extra answers the operations for chambers, the features a stone offers and
// the status; false if
// the route isn't one of them.
func (s *Stone) extra(route string, parts []string, r *http.Request, in map[string]any, me *account, out response, fail func(int, string)) bool {
	str := func(key string) string { v, _ := in[key].(string); return v }
	query := r.URL.Query()
	number := func(key string) int64 { n, _ := strconv.ParseInt(query.Get(key), 10, 64); return n }
	switch route {
	case "GET circles/*":
		if room := s.room(parts[1], me, "READ", fail); room != nil {
			out["circles"] = []response{{"circleId": room.id, "circleName": room.name, "avatar": room.avatar, "circleKey": room.circleKey, "chamber": room.chamber}}
		}
	case "GET features":
		if me == nil {
			fail(401, "The Session has expired.")
			break
		}
		names := make([]string, 0, len(s.features))
		for name := range s.features {
			names = append(names, name)
		}
		sort.Strings(names)
		list := []response{}
		for _, name := range names {
			list = append(list, response{"name": name, "version": s.features[name].Version, "declaration": s.features[name].text})
		}
		out["features"] = list
	case "PUT features/*", "DELETE features/*":
		if me == nil || !me.first {
			fail(403, "Only the Stone Administrator decides which features the stone offers.")
			break
		}
		if r.Method == http.MethodDelete {
			delete(s.features, parts[1])
			break
		}
		var d declaration
		if json.Unmarshal([]byte(str("declaration")), &d) != nil || d.Feature != parts[1] || len(d.Kinds) == 0 {
			fail(406, "The declaration is invalid.")
			break
		}
		d.text = str("declaration")
		s.features[d.Feature] = &d
	case "GET status":
		bearer := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
		byKey := false
		for _, key := range s.statusKeys {
			byKey = byKey || (key != "" && key == bearer)
		}
		if !byKey && me == nil {
			fail(401, "The status key or the session isn't accepted.")
			break
		}
		if !byKey && !me.admin {
			fail(403, "Cannot complete this request, as it is only allowed for an administrator.")
			break
		}
		s.status(out, number("since"), query.Get("history") == "true")
	case "GET status/keys", "POST status/keys", "DELETE status/keys/*":
		if me == nil || !me.admin {
			fail(403, "Cannot complete this request, as it is only allowed for an administrator.")
			break
		}
		switch r.Method {
		case http.MethodPost:
			label := str("label")
			if label == "" || s.statusKeys[label] != "" {
				fail(406, "The label is missing, or used already.")
				return true
			}
			s.statusKeys[label] = base64.RawURLEncoding.EncodeToString([]byte(fmt.Sprintf("status-key-%s-%04d-padding-to-32b", label, len(s.statusKeys))))
			out["key"] = s.statusKeys[label]
		case http.MethodDelete:
			if s.statusKeys[parts[2]] == "" {
				fail(404, "There is no status key with the label.")
				return true
			}
			delete(s.statusKeys, parts[2])
		}
		labels := make([]string, 0, len(s.statusKeys))
		for label := range s.statusKeys {
			labels = append(labels, label)
		}
		sort.Strings(labels)
		out["keys"] = labels
	default:
		return false
	}
	return true
}

// StatusKey returns the status key with a label, as its Stone
// Administrator got it.
func (s *Stone) StatusKey(label string) string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.statusKeys[label]
}

// AddStatusKey makes a status key with a label and returns it.
func (s *Stone) AddStatusKey(label string) string {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.statusKeys[label] = "status-key-of-" + label
	return s.statusKeys[label]
}

// Load sets what the stone tells of its load in its next samples: the
// requests since the last sample and its share of the processors.
func (s *Stone) Load(requests, share float64) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.loadRequests, s.loadShare = requests, share
	s.sequence++
}

// Asleep makes the stone tell that it is locked and waits for its
// MasterKey.
func (s *Stone) Asleep(asleep bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.asleep = asleep
}

func (s *Stone) status(out response, since int64, history bool) {
	counts, interval, without := s.knobs.settings()
	s.sequence = max(s.sequence, 3, int64(counts[0]))
	out["name"], out["version"], out["awake"] = s.settings["eds.stone.name"], "2.0-TEST", !s.asleep
	out["time"], out["started"] = now(), s.started
	out["database"], out["persistent"] = "H2", false
	samples := []response{}
	for sequence := max(1, s.sequence-2); sequence <= s.sequence; sequence++ {
		if sequence <= since {
			continue
		}
		samples = append(samples, response{"sequence": sequence, "time": now(), "values": response{
			"requests": s.loadRequests, "failed": 0, "requestMillis": 4.5, "requestMillisMax": 12, "databaseMillis": 0.8,
			"accounts": len(s.sessions), "connections": 0, "processShare": s.loadShare, "systemLoad": 1.5, "processors": 4,
			"memoryUsed": 64 << 20, "memoryMax": 1 << 30, "threads": 30,
		}})
	}
	if counts[0] > 0 {
		samples = fixedLoad(counts[0], s.sequence, since, interval, s.loadRequests, s.loadShare)
	}
	leave(samples, without)
	out["load"] = response{"interval": interval, "samples": samples}
	stored := 0
	for _, e := range s.entries {
		stored += len(e.Content)
	}
	inventory := response{"sequence": 1, "time": s.started, "values": response{
		"storageUsed": stored, "storageCeiling": 2 << 30, "accounts": len(s.accounts), "circles": len(s.rooms),
		"files": len(s.entries), "entries": 0, "sessions": len(s.sessions),
	}}
	kept := []response{inventory}
	if counts[2] > 0 {
		kept = fixedInventory(counts[2], stored)
		if !history {
			kept = kept[len(kept)-1:]
		}
	}
	leave(kept, without)
	out["inventory"] = response{"interval": 3600, "samples": kept}
	if history {
		day := []response{{"sequence": 1, "time": s.started, "values": response{
			"requests": s.loadRequests * 60, "processShare": s.loadShare, "processShareMax": s.loadShare, "samples": 60,
		}}}
		if counts[1] > 0 {
			day = fixedDay(counts[1], s.loadRequests, s.loadShare)
		}
		leave(day, without)
		out["day"] = response{"interval": 300, "samples": day}
	}
}

// RoomID returns the ID of a room; empty if there is none of the name.
func (s *Stone) RoomID(roomName string) string {
	s.mu.Lock()
	defer s.mu.Unlock()
	if r := s.roomByName(roomName); r != nil {
		return r.id
	}
	return ""
}

// Strip presents a chamber as an ordinary room, as a stone would which
// turned against its people: the flag and the shared value are gone.
func (s *Stone) Strip(roomName string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if r := s.roomByName(roomName); r != nil {
		r.circleKey = ""
		r.chamber = false
	}
}

// MakeChamber marks a room as a chamber the way the clients do: it gets the
// flag and a shared value (a literal text; no key is made).
func (s *Stone) MakeChamber(roomName string) {
	s.SetChamber(roomName, true)
	s.SetCircleKey(roomName, `{"e2e":1,"version":1}`)
}

// SetChamber sets the kind the stone keeps for a room, without touching the
// shared value (a chamber with no value yet, or a room with one).
func (s *Stone) SetChamber(roomName string, chamber bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if r := s.roomByName(roomName); r != nil {
		r.chamber = chamber
	}
}

// SetCircleKey sets the shared value of a room to any text.
func (s *Stone) SetCircleKey(roomName, value string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if r := s.roomByName(roomName); r != nil {
		r.circleKey = value
	}
}

// HideRow makes the list of rooms (GET circles) leave out a room, which
// the account's trustees still name.
func (s *Stone) HideRow(roomName string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if r := s.roomByName(roomName); r != nil {
		if s.hidden == nil {
			s.hidden = map[string]bool{}
		}
		s.hidden[r.id] = true
	}
}

// Requests returns every request the stone got, reads included, as "METHOD
// /path" and for those which are not reads the JSON body (not content bytes).
func (s *Stone) Requests() []string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return append([]string(nil), s.requests...)
}

// PutFile stores a file at the top of a room as an app would which sends
// the content as it is. It returns the ID of the file; empty if there is no room of that name.
func (s *Stone) PutFile(roomName, name string, content []byte) string {
	s.mu.Lock()
	defer s.mu.Unlock()
	if r := s.roomByName(roomName); r != nil {
		e := &Entry{ID: s.id("d"), RoomID: r.id, FolderID: r.id, Name: name, Content: content, ETag: "\"plain\""}
		s.entries[e.ID] = e
		return e.ID
	}
	return ""
}

// PutFolder makes a folder at the top of a room, and returns its ID; empty if there is no room of that name.
func (s *Stone) PutFolder(roomName, name string) string {
	s.mu.Lock()
	defer s.mu.Unlock()
	if r := s.roomByName(roomName); r != nil {
		e := &Entry{ID: s.id("d"), RoomID: r.id, FolderID: r.id, Name: name, Folder: true}
		s.entries[e.ID] = e
		return e.ID
	}
	return ""
}

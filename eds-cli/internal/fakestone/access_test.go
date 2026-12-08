package fakestone

import (
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"testing"
)

// call makes a request of the fake stone and returns the return code of the answer:
// the HTTP status for the ID-based operations, the returnCode for the JSON ones.
func call(t *testing.T, stone *Stone, token, method, path, body string) int {
	t.Helper()
	request, err := http.NewRequest(method, stone.URL()+path, strings.NewReader(body))
	if err != nil {
		t.Fatal(err)
	}
	request.Header.Set("Content-Type", "application/json")
	if token != "" {
		request.Header.Set("Authorization", "Bearer "+token)
	}
	response, err := http.DefaultClient.Do(request)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = response.Body.Close() }()
	var out struct {
		ReturnCode int `json:"returnCode"`
	}
	if err := json.NewDecoder(response.Body).Decode(&out); err != nil {
		t.Fatal(err)
	}
	return out.ReturnCode
}

// The fake stone, like the stone, lets every administrator read the settings, and only
// the Stone Administrator change them, delete another account and offer or withdraw a
// feature (ACCESS-1).
func TestOnlyTheStoneAdministratorChangesTheStone(t *testing.T) {
	stone := New("admin secret")
	defer stone.Close()
	stone.AddUser("alice", "alice secret")
	stone.mu.Lock()
	stone.accounts["second"] = &account{id: stone.id("m"), name: "second", passphrase: "second secret", admin: true}
	alice := stone.accounts["alice"].id
	stone.mu.Unlock()

	session := func(name string) string {
		stone.mu.Lock()
		defer stone.mu.Unlock()
		token := b64(stone.id("session"))
		stone.sessions[token] = name
		return token
	}
	first, second := session("admin"), session("second")
	declaration := `{"declaration": "{\"feature\": \"board\", \"version\": 1, \"kinds\": {\"note\": {\"add\": \"WRITE\"}}}"}`
	readOnly := `{"credentialType": "SESSION", "credential": "%s", "settings": {}}`
	proof := func(name, passphrase, rest string) string {
		return fmt.Sprintf(`{"accountName": %q, "credentialType": "PASSPHRASE", "credential": %q, %s}`, name, b64(passphrase), rest)
	}
	change := func(name, passphrase string) string {
		return proof(name, passphrase, `"settings": {"eds.system.locale": "DA"}`)
	}
	remove := func(name, passphrase, id string) string {
		return proof(name, passphrase, fmt.Sprintf(`"memberId": %q`, id))
	}

	// Every administrator reads the settings; only the Stone Administrator changes them.
	if got := call(t, stone, "", "POST", "/settings", fmt.Sprintf(readOnly, second)); got != 200 {
		t.Errorf("an administrator reading the settings got %d", got)
	}
	if got := call(t, stone, "", "POST", "/settings", change("second", "second secret")); got != 403 {
		t.Errorf("an administrator changing the settings got %d", got)
	}
	if got := call(t, stone, "", "POST", "/settings", change("admin", "admin secret")); got != 200 {
		t.Errorf("the Stone Administrator changing the settings got %d", got)
	}

	// Features of the stone.
	if got := call(t, stone, second, "PUT", "/features/board", declaration); got != 403 {
		t.Errorf("an administrator offering a feature got %d", got)
	}
	if got := call(t, stone, first, "PUT", "/features/board", declaration); got != 200 {
		t.Errorf("the Stone Administrator offering a feature got %d", got)
	}
	if got := call(t, stone, second, "DELETE", "/features/board", ""); got != 403 {
		t.Errorf("an administrator withdrawing a feature got %d", got)
	}

	// Another account: only the Stone Administrator deletes it.
	if got := call(t, stone, "", "POST", "/members/deleteMember", remove("second", "second secret", alice)); got != 405 {
		t.Errorf("an administrator deleting a user got %d", got)
	}
	if got := call(t, stone, "", "POST", "/members/deleteMember", remove("admin", "admin secret", alice)); got != 200 {
		t.Errorf("the Stone Administrator deleting a user got %d", got)
	}
}

// The acts which last (AUTH-4) carry the account and its passphrase, in the JSON operations: a session is refused with the
// stone's text, a wrong passphrase is answered as at a login, and the resource forms of five of them are gone (the one
// which is left, the Trustee's secret, refuses a level).
func TestLastingActsNeedThePassphrase(t *testing.T) {
	stone := New("admin secret")
	defer stone.Close()
	stone.AddUser("alice", "alice secret")
	stone.AddUser("bob", "bob secret")
	room := stone.AddRoom("Garden", "alice", "ADMIN")
	stone.mu.Lock()
	bob := stone.accounts["bob"].id
	stone.mu.Unlock()
	token := func(name string) string {
		stone.mu.Lock()
		defer stone.mu.Unlock()
		session := b64(stone.id("session"))
		stone.sessions[session] = name
		return session
	}
	admin, alice := token("admin"), token("alice")
	secret := func(text string) string { return b64(text) }
	by := func(session string) string {
		return fmt.Sprintf(`"credentialType": "SESSION", "credential": "%s"`, session)
	}
	with := func(name, passphrase string) string {
		return fmt.Sprintf(`"accountName": "%s", "credentialType": "PASSPHRASE", "credential": "%s"`, name, secret(passphrase))
	}
	accounts := func() int {
		stone.mu.Lock()
		defer stone.mu.Unlock()
		return len(stone.accounts)
	}
	level := func() string {
		stone.mu.Lock()
		defer stone.mu.Unlock()
		return stone.rooms[room].members["bob"]
	}

	made := `, "newAccountName": "carol", "newCredential": "` + secret("made") + `"`
	if got := call(t, stone, "", "POST", "/members/createMember", "{"+by(admin)+made+"}"); got != 406 {
		t.Errorf("creating an account with a session got %d", got)
	}
	if got := call(t, stone, "", "POST", "/members/createMember", "{"+with("admin", "not it")+made+"}"); got != 401 {
		t.Errorf("creating an account with a wrong passphrase got %d", got)
	}
	if accounts() != 3 {
		t.Errorf("an account was made without the passphrase: %d accounts", accounts())
	}
	if got := call(t, stone, "", "POST", "/members/createMember", "{"+with("admin", "admin secret")+made+"}"); got != 200 || accounts() != 4 {
		t.Errorf("creating an account with the passphrase got %d, %d accounts", got, accounts())
	}

	// An account which may not do the act is told so, with the passphrase or without.
	if got := call(t, stone, "", "POST", "/members/createMember", "{"+by(alice)+made+"}"); got != 403 {
		t.Errorf("a user creating an account with a session got %d", got)
	}

	// Trustees: added and changed with the passphrase of an administrator of the room.
	add := fmt.Sprintf(`, "circleId": "%s", "memberId": "%s", "trustLevel": "READ"`, room, bob)
	if got := call(t, stone, "", "POST", "/trustees/addTrustee", "{"+by(alice)+add+"}"); got != 406 {
		t.Errorf("adding a Trustee with a session got %d", got)
	}
	if got := call(t, stone, "", "POST", "/trustees/addTrustee", "{"+with("alice", "alice secret")+add+"}"); got != 200 || level() != "READ" {
		t.Errorf("adding a Trustee with the passphrase got %d, level %q", got, level())
	}
	alter := fmt.Sprintf(`, "circleId": "%s", "memberId": "%s", "trustLevel": "WRITE"`, room, bob)
	if got := call(t, stone, "", "POST", "/trustees/alterTrustee", "{"+by(alice)+alter+"}"); got != 406 || level() != "READ" {
		t.Errorf("changing an access with a session got %d, level %q", got, level())
	}
	if got := call(t, stone, "", "POST", "/trustees/alterTrustee", "{"+with("alice", "alice secret")+alter+"}"); got != 200 || level() != "WRITE" {
		t.Errorf("changing an access with the passphrase got %d, level %q", got, level())
	}
	// The resource form is for the secret alone.
	if got := call(t, stone, alice, "PUT", "/circles/"+room+"/trustees/"+bob, `{"trustLevel": "READ"}`); got != 406 || level() != "WRITE" {
		t.Errorf("the resource form with a level got %d, level %q", got, level())
	}
	if got := call(t, stone, alice, "PUT", "/circles/"+room+"/trustees/"+bob, `{"secret": "wrapped"}`); got != 200 {
		t.Errorf("the resource form with a secret got %d", got)
	}

	// Role, deleting, inviting, settings.
	role := `, "memberId": "` + bob + `", "memberRole": "ADMIN"`
	if got := call(t, stone, "", "POST", "/members/alterMember", "{"+by(admin)+role+"}"); got != 406 {
		t.Errorf("a role with a session got %d", got)
	}
	if got := call(t, stone, "", "POST", "/members/alterMember", "{"+with("admin", "admin secret")+role+"}"); got != 200 {
		t.Errorf("a role with the passphrase got %d", got)
	}
	invite := fmt.Sprintf(`, "circleId": "%s", "newAccountName": "dave", "trustLevel": "READ"`, room)
	if got := call(t, stone, "", "POST", "/members/inviteMember", "{"+by(alice)+invite+"}"); got != 406 {
		t.Errorf("an invitation with a session got %d", got)
	}
	if got := call(t, stone, "", "POST", "/members/inviteMember", "{"+with("alice", "alice secret")+invite+"}"); got != 200 {
		t.Errorf("an invitation with the passphrase got %d", got)
	}
	change := `, "settings": {"eds.system.locale": "DA"}`
	if got := call(t, stone, "", "POST", "/settings", "{"+by(admin)+change+"}"); got != 406 {
		t.Errorf("a setting with a session got %d", got)
	}
	if got := call(t, stone, "", "POST", "/settings", "{"+by(admin)+`, "settings": {}}`); got != 200 {
		t.Errorf("reading the settings with a session got %d", got)
	}
	if got := call(t, stone, "", "POST", "/settings", "{"+with("admin", "admin secret")+change+"}"); got != 200 {
		t.Errorf("a setting with the passphrase got %d", got)
	}
	gone := `, "memberId": "` + bob + `"`
	if got := call(t, stone, "", "POST", "/members/deleteMember", "{"+by(admin)+gone+"}"); got != 406 {
		t.Errorf("deleting an account with a session got %d", got)
	}
	if got := call(t, stone, "", "POST", "/members/deleteMember", "{"+with("admin", "admin secret")+gone+"}"); got != 200 || accounts() != 4 {
		t.Errorf("deleting an account with the passphrase got %d, %d accounts", got, accounts())
	}

	// The resource forms which were only for these acts are gone.
	for _, gone := range [][2]string{{"POST", "/members"}, {"PUT", "/members/" + bob}, {"DELETE", "/members/" + bob}, {"POST", "/circles/" + room + "/trustees"}} {
		request, _ := http.NewRequest(gone[0], stone.URL()+gone[1], strings.NewReader("{}"))
		request.Header.Set("Authorization", "Bearer "+admin)
		response, err := http.DefaultClient.Do(request)
		if err != nil {
			t.Fatal(err)
		}
		_ = response.Body.Close()
		if response.StatusCode != 404 {
			t.Errorf("%s %s answered %d, not 404", gone[0], gone[1], response.StatusCode)
		}
	}
}

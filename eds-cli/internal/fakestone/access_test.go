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
// the Stone Administrator change them and offer or withdraw a feature (ACCESS-1).
func TestOnlyTheStoneAdministratorChangesTheStone(t *testing.T) {
	stone := New("admin secret")
	defer stone.Close()
	stone.mu.Lock()
	stone.accounts["second"] = &account{id: stone.id("m"), name: "second", passphrase: "second secret", admin: true}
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
	change := func(name, passphrase string) string {
		return fmt.Sprintf(`{"accountName": %q, "credentialType": "PASSPHRASE", "credential": %q, "settings": {"eds.system.locale": "DA"}}`, name, b64(passphrase))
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
}

// The act which lasts (AUTH-4), the change of a setting, carries the account and its passphrase in a JSON operation: a session
// is refused with the stone's text, a wrong passphrase is answered as at a login, and reading the settings keeps its session.
func TestLastingActsNeedThePassphrase(t *testing.T) {
	stone := New("admin secret")
	defer stone.Close()
	stone.mu.Lock()
	session := b64(stone.id("session"))
	stone.sessions[session] = "admin"
	stone.mu.Unlock()
	by := fmt.Sprintf(`"credentialType": "SESSION", "credential": "%s"`, session)
	with := func(passphrase string) string {
		return fmt.Sprintf(`"accountName": "admin", "credentialType": "PASSPHRASE", "credential": "%s"`, b64(passphrase))
	}
	change := `, "settings": {"eds.system.locale": "DA"}`
	if got := call(t, stone, "", "POST", "/settings", "{"+by+change+"}"); got != 406 {
		t.Errorf("a setting with a session got %d", got)
	}
	if got := call(t, stone, "", "POST", "/settings", "{"+with("not it")+change+"}"); got != 401 || stone.Refusals() != 1 {
		t.Errorf("a setting with a wrong passphrase got %d, %d refusals", got, stone.Refusals())
	}
	if got := call(t, stone, "", "POST", "/settings", "{"+by+`, "settings": {}}`); got != 200 {
		t.Errorf("reading the settings with a session got %d", got)
	}
	if got := call(t, stone, "", "POST", "/settings", "{"+with("admin secret")+change+"}"); got != 200 {
		t.Errorf("a setting with the passphrase got %d", got)
	}
}

// An account an administrator made may do nothing but read itself and choose its passphrase, which must be another one.
func TestAMadeAccountChoosesItsPassphrase(t *testing.T) {
	stone := New("admin secret")
	defer stone.Close()
	stone.AddMadeUser("carl", "given")
	stone.mu.Lock()
	id := stone.accounts["carl"].id
	session := b64(stone.id("session"))
	stone.sessions[session] = "carl"
	stone.mu.Unlock()
	choose := func(next string) string {
		return fmt.Sprintf(`{"accountName": "carl", "credentialType": "PASSPHRASE", "credential": "%s", "newCredential": "%s"}`, b64("given"), b64(next))
	}
	if got := call(t, stone, session, "GET", "/circles", ""); got != 428 {
		t.Errorf("a request of a made account got %d, want 428", got)
	}
	if got := call(t, stone, session, "GET", "/members/"+id, ""); got != 200 {
		t.Errorf("a made account reading itself got %d", got)
	}
	if got := call(t, stone, "", "POST", "/members/updateMember", choose("given")); got != 406 {
		t.Errorf("choosing the given passphrase got %d, want 406", got)
	}
	if got := call(t, stone, "", "POST", "/members/updateMember", choose("my own")); got != 200 {
		t.Errorf("choosing a passphrase got %d", got)
	}
	if got := call(t, stone, session, "GET", "/circles", ""); got != 200 {
		t.Errorf("a request after the choice got %d", got)
	}
}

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
	change := `{"credentialType": "SESSION", "credential": "%s", "settings": {"eds.system.locale": "DA"}}`

	// Every administrator reads the settings; only the Stone Administrator changes them.
	if got := call(t, stone, "", "POST", "/settings", fmt.Sprintf(readOnly, second)); got != 200 {
		t.Errorf("an administrator reading the settings got %d", got)
	}
	if got := call(t, stone, "", "POST", "/settings", fmt.Sprintf(change, second)); got != 403 {
		t.Errorf("an administrator changing the settings got %d", got)
	}
	if got := call(t, stone, "", "POST", "/settings", fmt.Sprintf(change, first)); got != 200 {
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
	if got := call(t, stone, second, "DELETE", "/members/"+alice, ""); got != 405 {
		t.Errorf("an administrator deleting a user got %d", got)
	}
	if got := call(t, stone, first, "DELETE", "/members/"+alice, ""); got != 200 {
		t.Errorf("the Stone Administrator deleting a user got %d", got)
	}
}

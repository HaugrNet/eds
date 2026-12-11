package fakestone

import (
	"fmt"
	"testing"
)

// The knobs of the settings: Seen waits for a request without sleeping, Set and Setting are what another administrator does, and the stone
// refuses a value out of range, all or none, with 492.
func TestSettingsKnobs(t *testing.T) {
	stone := New("admin secret")
	defer stone.Close()

	later := stone.Seen("/settings")
	select {
	case <-later:
		t.Fatal("Seen was closed before a request")
	default:
	}
	change := func(settings string) int {
		return call(t, stone, "", "POST", "/settings", fmt.Sprintf(`{"accountName": "admin", "credentialType": "PASSPHRASE", "credential": %q, "settings": %s}`, b64("admin secret"), settings))
	}
	if got := change(`{"eds.stone.name": "a"}`); got != 200 || stone.Setting("eds.stone.name") != "a" {
		t.Fatalf("a change: %d, %q", got, stone.Setting("eds.stone.name"))
	}
	<-later // closed by the request
	<-stone.Seen("eds.stone.name")
	otherwise := stone.Seen("never asked")
	select {
	case <-otherwise:
		t.Error("Seen was closed for a text which was never asked")
	default:
	}

	stone.Set("eds.session.timeout.minutes", "60")
	if stone.Setting("eds.session.timeout.minutes") != "60" {
		t.Error("Set did not set")
	}
	// All or none: one value out of range and nothing is stored.
	if got := change(`{"eds.stone.name": "b", "eds.stream.max.downloads": "1001"}`); got != 492 || stone.Setting("eds.stone.name") != "a" {
		t.Errorf("a value out of range: %d, the name is %q", got, stone.Setting("eds.stone.name"))
	}
	if got := change(`{"eds.is.ready": "false"}`); got != 492 || stone.Setting("eds.is.ready") != "true" {
		t.Errorf("eds.is.ready: %d", got)
	}
	if got := change(`{"eds.stream.max.downloads": "1000"}`); got != 200 {
		t.Errorf("the top of the range: %d", got)
	}

	stone.AddAdmin("second", "second secret")
	if a := stone.accounts["second"]; a == nil || !a.admin || a.first {
		t.Errorf("AddAdmin: %+v", a)
	}
}

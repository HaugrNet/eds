package service

import (
	"context"
	"errors"
	"strings"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/config"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/fakestone"
)

// settingsWorld is a stone of the fake with the Stone Administrator "admin", an administrator "second", a Member "tom", and a container
// which keeps the stone twice: "work" with the account of the Stone Administrator, "keyed" with a status key only.
func settingsWorld(t *testing.T) (*fakestone.Stone, *Service) {
	t.Helper()
	stone := fakestone.New("admin secret")
	t.Cleanup(stone.Close)
	stone.AddAdmin("second", "second secret")
	stone.AddUser("tom", "tom secret")
	key := stone.AddStatusKey("ops")
	container := &config.Container{Default: "work", Stones: map[string]config.Stone{
		"work":  {URL: stone.URL(), Account: "admin", Passphrase: "admin secret"},
		"keyed": {URL: stone.URL(), StatusKey: key},
	}}
	access := Direct(container)
	t.Cleanup(access.Close)
	svc := NewService(access)
	t.Cleanup(svc.Close)
	return stone, svc
}

// settingsCalls are the requests which asked for the settings.
func settingsCalls(stone *fakestone.Stone) []string {
	var out []string
	for _, request := range stone.Requests() {
		if strings.Contains(request, "/settings") {
			out = append(out, request)
		}
	}
	return out
}

func returnCode(err error) int {
	var e *exit.Error
	if errors.As(err, &e) {
		return e.ReturnCode
	}
	return 0
}

// 27: a typed login reads and logs out; the stone kept with a status key only is read with it.
func TestReadSettingsWithATypedLogin(t *testing.T) {
	stone, svc := settingsWorld(t)
	got, err := svc.ReadSettings(context.Background(), "keyed", &Login{Account: "admin", Passphrase: []byte("admin secret")})
	if err != nil || got.Settings["eds.session.timeout.minutes"] != "480" {
		t.Fatalf("the read: %v, %v", got, err)
	}
	if stone.Logins() != 0 {
		t.Errorf("the typed login was not logged out: %d sessions open", stone.Logins())
	}
	if calls := settingsCalls(stone); len(calls) != 1 || !strings.Contains(calls[0], `"credentialType":"SESSION"`) {
		t.Errorf("the read: %v", calls)
	}
	// No login: the session of the account the container keeps, as 'tolk stone settings' does.
	if got, err := svc.ReadSettings(context.Background(), "work", nil); err != nil || got.Settings["eds.stone.name"] != "" {
		t.Errorf("the read with the session: %v, %v", got, err)
	}
}

// 27: a status key alone can not read the settings: the stone is refused before a call.
func TestAStatusKeyAloneCanNotReadTheSettings(t *testing.T) {
	stone, svc := settingsWorld(t)
	_, err := svc.ReadSettings(context.Background(), "keyed", nil)
	var e *exit.Error
	if !errors.As(err, &e) || e.Code != exit.Usage {
		t.Errorf("a read of a stone with a key only: %v", err)
	}
	if len(stone.Requests()) != 0 {
		t.Errorf("the stone was asked: %v", stone.Requests())
	}
}

// 27: a change carries the passphrase credential and no session, and changes one key.
func TestChangeSettingCarriesThePassphrase(t *testing.T) {
	stone, svc := settingsWorld(t)
	got, err := svc.ChangeSetting(context.Background(), "keyed", Login{Account: "admin", Passphrase: []byte("admin secret")}, "eds.stone.name", "flow")
	if err != nil || got.Settings["eds.stone.name"] != "flow" || stone.Setting("eds.stone.name") != "flow" {
		t.Fatalf("the change: %v, %v", got, err)
	}
	calls := settingsCalls(stone)
	if len(calls) != 1 || !strings.Contains(calls[0], `"credentialType":"PASSPHRASE"`) || strings.Contains(calls[0], "SESSION") || stone.Logins() != 0 {
		t.Errorf("the change: %v, %d sessions", calls, stone.Logins())
	}
	if strings.Contains(strings.Join(calls, "\n"), "admin secret") {
		t.Errorf("the passphrase is in the request in the clear: %v", calls)
	}
}

// 27: a wrong passphrase is one call and one 401, and counts once at the stone.
func TestChangeSettingWithAWrongPassphrase(t *testing.T) {
	stone, svc := settingsWorld(t)
	_, err := svc.ChangeSetting(context.Background(), "keyed", Login{Account: "admin", Passphrase: []byte("not it")}, "eds.stone.name", "flow")
	if returnCode(err) != 401 || len(settingsCalls(stone)) != 1 || stone.Refusals() != 1 || stone.Setting("eds.stone.name") != "" {
		t.Errorf("a wrong passphrase: %v, %d calls, %d refusals", err, len(settingsCalls(stone)), stone.Refusals())
	}
	// A read with a wrong passphrase is a login which fails: no settings call.
	before := len(settingsCalls(stone))
	if _, err := svc.ReadSettings(context.Background(), "keyed", &Login{Account: "admin", Passphrase: []byte("not it")}); returnCode(err) != 401 || len(settingsCalls(stone)) != before {
		t.Errorf("a read with a wrong passphrase: %v", err)
	}
}

// 27: an administrator who is not the Stone Administrator reads and is refused a change with 403; a Member is refused the read.
func TestChangeSettingByAnAdministratorWhoIsNotTheStoneAdministrator(t *testing.T) {
	stone, svc := settingsWorld(t)
	second := Login{Account: "second", Passphrase: []byte("second secret")}
	if got, err := svc.ReadSettings(context.Background(), "keyed", &second); err != nil || got.Settings == nil {
		t.Errorf("the read by an administrator: %v, %v", got, err)
	}
	if _, err := svc.ChangeSetting(context.Background(), "keyed", second, "eds.stone.name", "mine"); returnCode(err) != 403 || stone.Setting("eds.stone.name") != "" {
		t.Errorf("the change by an administrator: %v", err)
	}
	if _, err := svc.ReadSettings(context.Background(), "keyed", &Login{Account: "tom", Passphrase: []byte("tom secret")}); returnCode(err) != 403 {
		t.Errorf("the read by a Member: %v", err)
	}
	if stone.Logins() != 0 {
		t.Errorf("sessions left open: %d", stone.Logins())
	}
}

// 27: the key which only the stone sets is refused before any call; so is a login without an account or a passphrase; a refusal of the
// value keeps the text of the stone.
func TestChangeSettingRefusals(t *testing.T) {
	stone, svc := settingsWorld(t)
	admin := Login{Account: "admin", Passphrase: []byte("admin secret")}
	if _, err := svc.ChangeSetting(context.Background(), "keyed", admin, "eds.is.ready", "false"); err == nil || len(stone.Requests()) != 0 {
		t.Errorf("eds.is.ready: %v, %v", err, stone.Requests())
	}
	for _, login := range []Login{{Account: "", Passphrase: []byte("x")}, {Account: "admin"}} {
		if _, err := svc.ChangeSetting(context.Background(), "keyed", login, "eds.stone.name", "x"); err == nil || len(stone.Requests()) != 0 {
			t.Errorf("a login %+v: %v", login, err)
		}
	}
	_, err := svc.ChangeSetting(context.Background(), "keyed", admin, "eds.stream.max.downloads", "1001")
	var e *exit.Error
	if !errors.As(err, &e) || e.ReturnCode != 492 || !strings.Contains(e.ReturnMessage, "0 to 1000") {
		t.Errorf("a value out of range: %v", err)
	}
	if _, err := svc.ChangeSetting(context.Background(), "nobody", admin, "eds.stone.name", "x"); err == nil {
		t.Error("a stone which does not exist")
	}
}

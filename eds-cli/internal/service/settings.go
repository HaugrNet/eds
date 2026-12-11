package service

import (
	"context"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/stonesettings"
)

// Login is an account of a stone and its passphrase as a person typed them into the stones view (T8): the passphrase of the account on
// that stone, not the container's. It is a byte slice so that its owner can zero it; the requests and the encoder make strings of it,
// which can not be wiped (TOLK.md, "Acts which last").
type Login struct {
	Account    string
	Passphrase []byte
}

// ReadSettings reads the settings of a stone. With no login it uses the session of the account the container keeps for the stone (as
// 'tolk stone settings' does; a stone kept with a status key only has none, and is refused before any call). With a login it asks the
// stone directly (never through an agent): it logs in with it, reads, and logs out.
func (s *Service) ReadSettings(ctx context.Context, name string, login *Login) (*client.SettingResponse, error) {
	if login == nil {
		stone, err := s.Stone(ctx, name)
		if err != nil {
			return nil, err
		}
		var settings *client.SettingResponse
		err = stone.Do(ctx, func(token string) error {
			var err error
			settings, err = stone.Client.Settings(ctx, token)
			return err
		})
		return settings, err
	}
	c, err := s.typed(name, *login)
	if err != nil {
		return nil, err
	}
	token, err := c.Login(ctx, login.Account, string(login.Passphrase))
	if err != nil {
		return nil, err
	}
	defer func() {
		// A stone which hangs must not hold up the view for long.
		out, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
		defer cancel()
		_ = c.Logout(out, token)
	}()
	return c.Settings(ctx, token)
}

// ChangeSetting changes one setting of a stone with a typed login: it carries the passphrase of the account and no session, as the stone
// wants for an act which lasts. The key which only the stone sets is refused before any call.
func (s *Service) ChangeSetting(ctx context.Context, name string, login Login, key, value string) (*client.SettingResponse, error) {
	if stonesettings.IsInternal(key) {
		return nil, exit.New(exit.Usage, "%s", i18n.T("%q is EDS's own setting and can't be changed.", key))
	}
	c, err := s.typed(name, login)
	if err != nil {
		return nil, err
	}
	return c.ChangeSettings(ctx, client.Proof{Account: login.Account, Passphrase: string(login.Passphrase)}, map[string]string{key: value})
}

// typed is the client of a stone for a typed login, by the address the container keeps: the rules of every call hold.
func (s *Service) typed(name string, login Login) (*client.Client, error) {
	if login.Account == "" || len(login.Passphrase) == 0 {
		return nil, exit.New(exit.Usage, "%s", i18n.T("A login needs the account and its passphrase."))
	}
	info, err := s.Info(name)
	if err != nil {
		return nil, err
	}
	url, _, err := s.access.Secrets(info.Name)
	if err != nil {
		return nil, err
	}
	return client.New(url), nil
}

package commands

import (
	"encoding/base32"
	"encoding/base64"
	"fmt"
	"os"
	"strings"

	"github.com/HaugrNet/eds/eds-cli/internal/clean"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
)

// EnvClaimCode is the environment variable with the claim code of a fresh
// stone. Only 'tolk register stone' and 'tolk update stone' read it, and send
// it to the stone named there, never with other logins.
const EnvClaimCode = "EDS_CLAIM_CODE"

// claimCodeOf is the claim code of 'register stone' and 'update stone': from
// --claim-code-stdin (with --passphrase-stdin the code is the first line and
// the passphrase the second), from EDS_CLAIM_CODE, or from --claim-code,
// which other users of the computer can read in the process list and which
// the shell keeps, so it is warned about. Empty when none is given.
func (c *command) claimCodeOf(flagValue string, fromStdin bool) (string, error) {
	flagValue = strings.TrimSpace(flagValue)
	switch {
	case flagValue != "" && fromStdin:
		return "", usage("Give the claim code either with --claim-code-stdin or with --claim-code, not both.")
	case fromStdin:
		code, err := service.ReadSecret(c.env.In)
		if err != nil || strings.TrimSpace(code) == "" {
			return "", usage("No claim code on standard input.")
		}
		return strings.TrimSpace(code), nil
	case flagValue != "":
		c.note("%s", i18n.T("Warning: the claim code is in the command line, where other users of this computer can read it (process list) and the shell keeps it (history). Give it on standard input with --claim-code-stdin, or in EDS_CLAIM_CODE."))
		return flagValue, nil
	}
	return strings.TrimSpace(os.Getenv(EnvClaimCode)), nil
}

// issuedCode is an account recovery code which a stone gave in an answer.
type issuedCode struct {
	stone, account, code string
}

// keepIssued notes an account recovery code of an answer (Base64), to be
// shown once when the command ends. Tolk never saves it.
func (c *command) keepIssued(stone, account, code string) {
	if code != "" {
		c.issued = append(c.issued, issuedCode{stone: stone, account: account, code: code})
	}
}

// accountRecoveryCode is the code of an answer as people write it down, in
// Base32 groups of four. What isn't 32 bytes of Base64 is shown as it came,
// so nothing is lost.
func accountRecoveryCode(code string) string {
	raw, err := base64.StdEncoding.DecodeString(code)
	if err != nil || len(raw) != 32 {
		return clean.Line(code)
	}
	return groupCode(raw)
}

// groupCode is 32 bytes as people write them down: Base32 in groups of four.
func groupCode(raw []byte) string {
	text := base32.StdEncoding.WithPadding(base32.NoPadding).EncodeToString(raw)
	groups := []string{}
	for i := 0; i < len(text); i += 4 {
		groups = append(groups, text[i:min(i+4, len(text))])
	}
	return strings.Join(groups, "-")
}

// recoveryJSON adds the account recovery code to the JSON of a command, if
// the stone gave one.
func recoveryJSON(out map[string]any, code string) map[string]any {
	if code != "" {
		out["accountRecoveryCode"] = code
	}
	return out
}

// tellIssued shows the account recovery codes the command was given, once,
// on standard error. With --output json and a command which succeeded, the
// code goes into its JSON instead, and is returned for that; a command which
// failed shows it on standard error in any case, as the stone has made it
// and nobody else ever sees it. At a terminal, Tolk waits until the person
// has written it down.
func (c *command) tellIssued(failed bool) string {
	issued := c.issued
	c.issued = nil
	if len(issued) == 0 {
		return ""
	}
	if c.json() && !failed {
		return accountRecoveryCode(issued[len(issued)-1].code)
	}
	for _, each := range issued {
		lines := []string{
			"",
			i18n.T("The stone made an account recovery code for %s on %s. With it and the account name, a new passphrase can be chosen if this one is forgotten.", clean.Line(each.account), clean.Line(each.stone)),
			i18n.T("It is shown only now, and Tolk does not keep it. Write it down or print it, and keep it apart from the passphrase and as safe: whoever has it can take the account. It is not the recovery key of a chamber."),
			"",
			"    " + accountRecoveryCode(each.code),
			"",
		}
		fmt.Fprintln(c.env.Err, strings.Join(lines, "\n"))
	}
	if c.interactive() && c.env.ReadLine != nil {
		_, _ = c.env.ReadLine(i18n.T("Press Enter when you have written the account recovery code down."))
	}
	return ""
}

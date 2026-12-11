package service

import (
	"testing"
)

// CheckName refuses the names the stone refuses after it trims them: empty
// ones and those with a dot first, also behind spaces. In a chamber the stone
// sees ciphertext and can't refuse, so the client does.
func TestCheckNameRefusesWhatTheStoneRefuses(t *testing.T) {
	for _, name := range []string{"", "   ", "  ", ".env", ".", "..", " .env", " .env", "　.env", "\t.env", "\u001f.env", "\u001f"} {
		if err := CheckName(name); err == nil {
			t.Errorf("CheckName(%q) was accepted", name)
		}
	}
}

func TestCheckNameAcceptsOrdinaryNames(t *testing.T) {
	for _, name := range []string{"report.pdf", "a.b", "x.", "Steuererklärung 2026.pdf", "a  b"} {
		if err := CheckName(name); err != nil {
			t.Errorf("CheckName(%q) was refused: %v", name, err)
		}
	}
}

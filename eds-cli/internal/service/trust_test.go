package service

import (
	"bytes"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/e2e"
)

func publicKeyOfANewPair(t *testing.T) (string, []byte) {
	t.Helper()
	pair, err := e2e.GenerateKeyPair()
	if err != nil {
		t.Fatal(err)
	}
	return e2e.PublicKeyText(pair.Point), pair.Point
}

// R2.2: a key which isn't the one this device has seen for a Member gets no
// room key, when the Member is added or invited as when a chamber is repaired.
func TestAChangedKeyIsNotTrusted(t *testing.T) {
	st := &Stone{}
	seen, point := publicKeyOfANewPair(t)
	other, _ := publicKeyOfANewPair(t)

	if got := st.trustedKey("m1", seen); !bytes.Equal(got, point) {
		t.Errorf("the first key seen is trusted and remembered, got %x", got)
	}
	if got := st.trustedKey("m1", seen); !bytes.Equal(got, point) {
		t.Errorf("the same key again is trusted, got %x", got)
	}
	if got := st.trustedKey("m1", other); got != nil {
		t.Errorf("another key than the one seen is trusted: %x", got)
	}
	st.AcceptKey("m1", other)
	if got := st.trustedKey("m1", other); got == nil {
		t.Error("an accepted key is not trusted")
	}
	if st.trustedKey("", seen) != nil || st.trustedKey("m2", "not a key") != nil {
		t.Error("a key without a Member, or no key, is trusted")
	}
}

package features

import "testing"

// Every feature Tolk knows has a declaration of a version from 1 on and a
// label; a name which Tolk doesn't know has none.
func TestFeaturesKnownToTolk(t *testing.T) {
	if len(Names) != 5 {
		t.Errorf("Tolk knows %d features, want 5: %v", len(Names), Names)
	}
	for _, name := range Names {
		if len(Declaration(name)) == 0 {
			t.Errorf("%s: no declaration", name)
		}
		if Version(name) < 1 {
			t.Errorf("%s: version %d", name, Version(name))
		}
		if Label(name) == "" || Label(name) == name {
			t.Errorf("%s: label %q", name, Label(name))
		}
	}
	if Declaration("nothing") != nil || Version("nothing") != 0 || Label("nothing") != "nothing" {
		t.Error("a feature nobody knows has a declaration, a version or its own label")
	}
}

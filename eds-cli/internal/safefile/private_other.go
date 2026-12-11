//go:build !unix

package safefile

import (
	"fmt"
	"os"
)

// private is not decided here: the owner and the links of a file are not told
// on this system, and its mode bits mean nothing; the directory under the
// user's profile is what keeps others out.
func private(os.FileInfo) bool { return true }

// beforeOpen refuses a path which is not an ordinary file, a link above all:
// without O_NOFOLLOW the open would follow it, and the descriptor would tell
// of what the link points to. (A link put there between this and the open is
// not caught on this system.)
func beforeOpen(path string) error {
	if _, ok := Regular(path); !ok {
		return fmt.Errorf("%s is not an ordinary file", path)
	}
	return nil
}

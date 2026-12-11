//go:build !unix

package safefile

import "os"

// private is not decided here: the owner and the links of a file are not told
// on this system, and its mode bits mean nothing; the directory under the
// user's profile is what keeps others out.
func private(os.FileInfo) bool { return true }

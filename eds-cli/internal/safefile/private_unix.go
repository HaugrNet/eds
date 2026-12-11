//go:build unix

package safefile

import (
	"os"
	"syscall"
)

// beforeOpen is nothing here: O_NOFOLLOW refuses a link at the open itself.
func beforeOpen(string) error { return nil }

// private tells whether the file is the work of this user alone: owned by the
// user, with one name, and no permission for the group or others.
func private(info os.FileInfo) bool { return privateTo(info, os.Getuid()) }

// privateTo is private for the user with the number uid. What the system does
// not tell about the file is not private.
func privateTo(info os.FileInfo, uid int) bool {
	stat, ok := info.Sys().(*syscall.Stat_t)
	return ok && int(stat.Uid) == uid && uint64(stat.Nlink) == 1 && info.Mode().Perm()&0o077 == 0
}

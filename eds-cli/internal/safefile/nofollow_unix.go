//go:build unix

package safefile

import "syscall"

// noFollow makes open fail on a symbolic link, also one which is put in the
// way between a check and the open.
const noFollow = syscall.O_NOFOLLOW

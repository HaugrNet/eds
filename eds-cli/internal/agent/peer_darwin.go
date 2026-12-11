//go:build darwin

package agent

import (
	"net"
	"os"

	"golang.org/x/sys/unix"
)

// peerAllowed reports whether the process at the other end of a connection
// belongs to the same user, as the kernel says (LOCAL_PEERCRED).
func peerAllowed(conn net.Conn) bool { return peerIs(conn, os.Getuid()) }

// peerIs reports whether the process at the other end belongs to the user.
func peerIs(conn net.Conn, uid int) bool {
	unixConn, ok := conn.(*net.UnixConn)
	if !ok {
		return false
	}
	raw, err := unixConn.SyscallConn()
	if err != nil {
		return false
	}
	var cred *unix.Xucred
	var credErr error
	if err := raw.Control(func(fd uintptr) {
		cred, credErr = unix.GetsockoptXucred(int(fd), unix.SOL_LOCAL, unix.LOCAL_PEERCRED)
	}); err != nil || credErr != nil {
		return false
	}
	return int(cred.Uid) == uid
}

// protectMemory has nothing to do here.
func protectMemory() {}

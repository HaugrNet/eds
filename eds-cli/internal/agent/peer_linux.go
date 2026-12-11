//go:build linux

package agent

import (
	"net"
	"os"
	"syscall"
)

// peerAllowed reports whether the process at the other end of a connection
// belongs to the same user, as the kernel says (SO_PEERCRED): not what the
// process claims.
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
	var cred *syscall.Ucred
	var credErr error
	if err := raw.Control(func(fd uintptr) {
		cred, credErr = syscall.GetsockoptUcred(int(fd), syscall.SOL_SOCKET, syscall.SO_PEERCRED)
	}); err != nil || credErr != nil {
		return false
	}
	return int(cred.Uid) == uid
}

// protectMemory makes the agent's memory unreadable to the processes of the
// same user which have no special right (PR_SET_DUMPABLE 0: no ptrace
// attach, and /proc/<pid>/mem and core dumps are closed), as the container
// is open in it.
func protectMemory() {
	const prSetDumpable = 4
	_, _, _ = syscall.RawSyscall(syscall.SYS_PRCTL, prSetDumpable, 0, 0)
}

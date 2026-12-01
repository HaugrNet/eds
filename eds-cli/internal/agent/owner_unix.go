//go:build !windows

package agent

import (
	"fmt"
	"net"
	"os"
	"os/exec"
	"syscall"
)

func ownedByUser(info os.FileInfo) bool {
	stat, ok := info.Sys().(*syscall.Stat_t)
	return !ok || int(stat.Uid) == os.Getuid()
}

// listenPrivate listens on a socket path with the umask closed, so the socket
// file never exists with a wider mode than 0600.
func listenPrivate(path string) (net.Listener, error) {
	before := syscall.Umask(0o077)
	defer syscall.Umask(before)
	listener, err := net.Listen("unix", path)
	if err != nil {
		return nil, err
	}
	// The umask took away what others had; the owner's execute bit is of no use.
	if err := os.Chmod(path, 0o600); err != nil {
		listener.Close()
		return nil, err
	}
	return listener, nil
}

// verifySocket checks what was made: a socket, of this user, which nobody
// else can open.
func verifySocket(path string) error {
	info, err := os.Lstat(path)
	if err != nil {
		return err
	}
	if info.Mode()&os.ModeSocket == 0 || info.Mode().Perm()&0o077 != 0 || !ownedByUser(info) {
		return fmt.Errorf("%s is not a socket of yours which only you can open", path)
	}
	return nil
}

// detach makes the agent survive the terminal that started it.
func detach(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{Setsid: true}
}

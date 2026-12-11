//go:build windows

package agent

import (
	"net"
	"os"
	"os/exec"
	"syscall"
)

func ownedByUser(os.FileInfo) bool { return true }

// listenPrivate listens on a socket path; on Windows the directory under the
// user's profile is what keeps others out.
func listenPrivate(path string) (net.Listener, error) { return net.Listen("unix", path) }

func verifySocket(string) error { return nil }

// detach makes the agent survive the console that started it.
func detach(cmd *exec.Cmd) {
	const detachedProcess = 0x00000008
	cmd.SysProcAttr = &syscall.SysProcAttr{CreationFlags: detachedProcess | syscall.CREATE_NEW_PROCESS_GROUP, HideWindow: true}
}

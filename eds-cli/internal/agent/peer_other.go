//go:build !linux && !darwin

package agent

import "net"

// peerAllowed has no kernel answer on this system: the socket's directory
// (mode 0700, owned by the user, checked at the start) and the socket (0600)
// are what keep other users out.
func peerAllowed(net.Conn) bool { return true }

// protectMemory has nothing to do here.
func protectMemory() {}

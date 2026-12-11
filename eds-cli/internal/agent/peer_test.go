//go:build linux || darwin

package agent

import (
	"net"
	"os"
	"path/filepath"
	"testing"
)

// The kernel's answer about who is at the other end of a connection.
func TestPeerIsTheUser(t *testing.T) {
	listener, err := net.Listen("unix", filepath.Join(t.TempDir(), "p.sock"))
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	accepted := make(chan net.Conn, 1)
	go func() {
		conn, _ := listener.Accept()
		accepted <- conn
	}()
	client, err := net.Dial("unix", listener.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer client.Close()
	server := <-accepted
	defer server.Close()
	if !peerAllowed(server) || !peerIs(server, os.Getuid()) {
		t.Error("the user's own process is not recognised")
	}
	if peerIs(server, os.Getuid()+1) {
		t.Error("a process of another user is accepted")
	}
	if peerAllowed(&net.TCPConn{}) {
		t.Error("a connection which isn't a socket of the system was accepted")
	}
}

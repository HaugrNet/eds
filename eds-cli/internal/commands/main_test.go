package commands

import (
	"fmt"
	"os"
	"testing"

	"github.com/HaugrNet/eds/eds-cli/internal/agent"
)

// `tolk login` starts the agent as `<this executable> __agent`. Under `go test` that executable is the
// test binary, which without this would run the whole suite as the "agent", and so start more agents.
func TestMain(m *testing.M) {
	if len(os.Args) == 2 && os.Args[1] == agent.ChildArg {
		if err := agent.RunChild(); err != nil {
			fmt.Fprintln(os.Stderr, "tolk:", err)
			os.Exit(1)
		}
		os.Exit(0)
	}
	os.Exit(m.Run())
}

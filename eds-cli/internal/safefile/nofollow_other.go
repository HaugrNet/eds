//go:build !unix

package safefile

// noFollow is not there on this system; the checks with Lstat before an open,
// and O_EXCL, stand in for it.
const noFollow = 0

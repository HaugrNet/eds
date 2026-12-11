//go:build !unix

package safefile

// noFollow is not there on this system; the Lstat before an open (beforeOpen,
// and Remove before Create) and O_EXCL stand in for it. A link put in the way
// between the Lstat and the open is not caught here.
const noFollow = 0

// nonBlock is not there on this system either.
const nonBlock = 0

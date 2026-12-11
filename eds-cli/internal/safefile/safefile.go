// Package safefile is how Tolk writes what a stone sends to the disk: under
// a name which can't do harm, into a file which is new (or is one of its own
// unfinished downloads), never through a symbolic link which somebody put in
// the way, and never more than was announced and allowed.
package safefile

import (
	"errors"
	"fmt"
	"io"
	"io/fs"
	"math"
	"os"
	"strconv"
	"strings"
	"unicode/utf8"

	"github.com/HaugrNet/eds/eds-cli/internal/clean"
)

// MaxName is the longest local file name Tolk makes, in bytes. File systems
// allow 255; what Tolk adds to it (".eds-part.etag") must fit too.
const MaxName = 200

// Fallback is the name for a file whose name is nothing usable.
const Fallback = "download"

// forbidden are the characters of a file name which a file system treats as
// something else than a name: separators, and what Windows reserves (a colon
// opens an alternate data stream there).
const forbidden = `/\:*?"<>|`

var reserved = map[string]bool{"CON": true, "PRN": true, "AUX": true, "NUL": true, "CONIN$": true, "CONOUT$": true}

// Name makes the name of a file in a room, which anybody in the room chose,
// usable as a local file name: no directories, no control characters or escape
// sequences or bidirectional controls, no characters which Windows reads as
// something else than a name, no Windows device names (also with an
// extension), no trailing dots or spaces, no leading dot (a download is never
// a hidden file such as .bashrc), and not too long. What can't be kept
// becomes an underscore.
func Name(name string) string {
	name = clean.Line(name)
	var b strings.Builder
	for _, r := range name {
		if strings.ContainsRune(forbidden, r) || r == utf8.RuneError {
			r = '_'
		}
		b.WriteRune(r)
	}
	name = strings.TrimLeft(b.String(), " ")
	name = strings.TrimRight(name, ". ")
	if trimmed := strings.TrimLeft(name, "."); trimmed != name {
		name = strings.Repeat("_", len(name)-len(trimmed)) + trimmed
	}
	if name == "" {
		return Fallback
	}
	if isReserved(name) {
		name = "_" + name
	}
	return shorten(name)
}

func isReserved(name string) bool {
	base, _, _ := strings.Cut(name, ".")
	base = strings.ToUpper(strings.TrimRight(base, " "))
	if reserved[base] {
		return true
	}
	if strings.HasPrefix(base, "COM") || strings.HasPrefix(base, "LPT") {
		// Windows reserves COM0 to COM9 and LPT0 to LPT9, and the superscript
		// digits one to three as well (COM¹, LPT³).
		switch base[3:] {
		case "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "\u00B9", "\u00B2", "\u00B3":
			return true
		}
	}
	return false
}

// shorten cuts a name to MaxName bytes without cutting a character in two,
// and keeps a short extension.
func shorten(name string) string {
	if len(name) <= MaxName {
		return name
	}
	ext := ""
	if i := strings.LastIndexByte(name, '.'); i > 0 && len(name)-i <= 16 {
		ext = name[i:]
	}
	keep := MaxName - len(ext)
	cut := name[:keep]
	for !utf8.ValidString(cut) {
		cut = cut[:len(cut)-1]
	}
	return strings.TrimRight(cut, ". ") + ext
}

// Create makes a new file for writing, 0600. It never opens an existing file
// and never follows a symbolic link (even a dangling one): the path must be
// free.
func Create(path string) (*os.File, error) {
	return os.OpenFile(path, os.O_WRONLY|os.O_CREATE|os.O_EXCL|noFollow, 0o600)
}

// Fresh is Create for a file which may be there from an earlier try: what is
// there, a file or a link, is removed first. A link which is put there after
// that makes Create fail rather than write through it.
func Fresh(path string) (*os.File, error) {
	if err := Remove(path); err != nil {
		return nil, err
	}
	return Create(path)
}

// Remove removes a file, or a link (not what it points to), if it is there.
// A directory is never removed.
func Remove(path string) error {
	info, err := os.Lstat(path)
	if errors.Is(err, fs.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	if info.IsDir() {
		return fmt.Errorf("%s is a directory", path)
	}
	if err := os.Remove(path); err != nil && !errors.Is(err, fs.ErrNotExist) {
		return err
	}
	return nil
}

// Regular tells whether the path is an ordinary file; a link is not, and
// neither is anything else. A missing path is not.
func Regular(path string) (size int64, ok bool) {
	info, err := os.Lstat(path)
	if err != nil || !info.Mode().IsRegular() {
		return 0, false
	}
	return info.Size(), true
}

// Exists tells whether anything is at the path, a dangling link too.
func Exists(path string) bool {
	_, err := os.Lstat(path)
	return err == nil
}

// openPrivate opens a file of this user alone, to continue or to read it: the
// open comes first (never through a link, never waiting on a named pipe) and
// what it is is asked of the descriptor, so there is no gap between the check
// and the use. An ordinary file, owned by the user, with one name and no
// permission for the group or others (on Windows only the first of these).
func openPrivate(path string, flag int) (*os.File, error) {
	if err := beforeOpen(path); err != nil {
		return nil, err
	}
	file, err := os.OpenFile(path, flag|noFollow, 0)
	if err != nil {
		return nil, err
	}
	info, err := file.Stat()
	if err != nil {
		file.Close()
		return nil, err
	}
	if !info.Mode().IsRegular() || !private(info) {
		file.Close()
		return nil, fmt.Errorf("%s is not an ordinary file of yours which only you can use", path)
	}
	return file, nil
}

// Append opens a file to continue it, for writing at its end. Only the work of
// this user alone is continued (see openPrivate): a link, another kind of
// file, a file of somebody else, one with a second name or one which others
// can write is refused, and the caller starts over with Fresh.
func Append(path string) (*os.File, error) {
	return openPrivate(path, os.O_RDWR|os.O_APPEND)
}

// Read reads a file of up to limit bytes which is the work of this user alone
// (see openPrivate).
func Read(path string, limit int64) ([]byte, error) {
	file, err := openPrivate(path, os.O_RDONLY|nonBlock)
	if err != nil {
		return nil, err
	}
	defer file.Close()
	return io.ReadAll(io.LimitReader(file, limit))
}

// DefaultMaxDownload is how much a download may be, unless --max-size or
// TOLK_MAX_DOWNLOAD says otherwise: a stone which sends more is stopped.
const DefaultMaxDownload = 8 << 30

// EnvMaxDownload is the environment variable with the largest download.
const EnvMaxDownload = "TOLK_MAX_DOWNLOAD"

// MaxDownload is the most a download may be, in bytes: the flag's value, else
// the environment variable's, else the default; -1 is no limit. On a value
// which isn't a size the error holds the value, and from says where it came
// from.
func MaxDownload(flag string) (limit int64, from string, err error) {
	text, from := flag, "--max-size"
	if text == "" {
		text, from = os.Getenv(EnvMaxDownload), EnvMaxDownload
	}
	if strings.TrimSpace(text) == "" {
		return DefaultMaxDownload, from, nil
	}
	if limit, err = ParseSize(text); err != nil {
		return 0, from, errors.New(text)
	}
	return limit, from, nil
}

// ErrTooLarge is the error of a reader which was given more than allowed.
var ErrTooLarge = errors.New("more arrived than was announced or allowed")

type bounded struct {
	r         io.Reader
	remaining int64
}

// Bound limits a reader to max bytes: one more byte is an ErrTooLarge, not an
// end of the data, so a stone which sends on and on is noticed and stopped. A
// negative max is no limit.
func Bound(r io.Reader, max int64) io.Reader {
	if max < 0 {
		return r
	}
	return &bounded{r: r, remaining: max}
}

func (b *bounded) Read(p []byte) (int, error) {
	if b.remaining <= 0 {
		// Is there more? One byte tells.
		var one [1]byte
		n, err := b.r.Read(one[:])
		if n > 0 {
			return 0, ErrTooLarge
		}
		return 0, err
	}
	if int64(len(p)) > b.remaining {
		p = p[:b.remaining]
	}
	n, err := b.r.Read(p)
	b.remaining -= int64(n)
	return n, err
}

// ParseSize reads a size: a number of bytes, or a number with B, KB, MB, GB,
// TB (powers of 1000) or KiB, MiB, GiB, TiB (powers of 1024), in any case.
// "0" and "unlimited" are no limit: -1.
func ParseSize(text string) (int64, error) {
	text = strings.ToLower(strings.TrimSpace(text))
	if text == "unlimited" || text == "none" {
		return -1, nil
	}
	units := []struct {
		suffix string
		factor int64
	}{
		{"kib", 1 << 10}, {"mib", 1 << 20}, {"gib", 1 << 30}, {"tib", 1 << 40},
		{"kb", 1e3}, {"mb", 1e6}, {"gb", 1e9}, {"tb", 1e12}, {"b", 1},
	}
	factor := int64(1)
	for _, unit := range units {
		if strings.HasSuffix(text, unit.suffix) {
			text, factor = strings.TrimSpace(strings.TrimSuffix(text, unit.suffix)), unit.factor
			break
		}
	}
	n, err := strconv.ParseFloat(text, 64)
	// NaN fails every comparison, so it is asked for by name; a number above 0 and
	// below one byte is no size either (it would be a limit of 0 bytes).
	bytes := n * float64(factor)
	if err != nil || math.IsNaN(n) || n < 0 || bytes > 1<<62 || (n > 0 && bytes < 1) {
		return 0, fmt.Errorf("%q is not a size", text)
	}
	if n == 0 {
		return -1, nil
	}
	return int64(bytes), nil
}

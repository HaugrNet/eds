package commands

import (
	"context"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/HaugrNet/eds/eds-cli/internal/clean"
	"github.com/HaugrNet/eds/eds-cli/internal/client"
	"github.com/HaugrNet/eds/eds-cli/internal/exit"
	"github.com/HaugrNet/eds/eds-cli/internal/i18n"
	"github.com/HaugrNet/eds/eds-cli/internal/safefile"
	"github.com/HaugrNet/eds/eds-cli/internal/service"
)

var mediaTypePattern = service.MediaTypePattern

func mediaTypeOf(name string) string { return service.MediaTypeOf(name) }

// progress shows how far a transfer is, on standard error, when a person is
// watching; it never writes to standard output, which may carry the data.
type progress struct {
	c       *command
	label   string
	total   int64 // -1 if unknown
	done    int64
	shown   time.Time
	visible bool
	mu      sync.Mutex
}

func (c *command) progress(label string, total int64) *progress {
	return &progress{c: c, label: label, total: total, visible: c.env.ErrTTY && !c.json()}
}

func (p *progress) add(n int) {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.done += int64(n)
	if !p.visible || time.Since(p.shown) < 200*time.Millisecond {
		return
	}
	p.shown = time.Now()
	p.draw()
}

func (p *progress) draw() {
	locale := p.c.locale()
	if p.total > 0 {
		fmt.Fprintf(p.c.env.Err, "\r\x1b[K%s  %3d %%  %s / %s", clean.Line(p.label), p.done*100/p.total, locale.Size(p.done), locale.Size(p.total))
	} else {
		fmt.Fprintf(p.c.env.Err, "\r\x1b[K%s  %s", clean.Line(p.label), locale.Size(p.done))
	}
}

// clear removes the progress line, before the result is written.
func (p *progress) clear() {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.visible && !p.shown.IsZero() {
		fmt.Fprint(p.c.env.Err, "\r\x1b[K")
	}
}

type progressReader struct {
	r io.Reader
	p *progress
}

func (r progressReader) Read(b []byte) (int, error) {
	n, err := r.r.Read(b)
	if n > 0 {
		r.p.add(n)
	}
	return n, err
}

// upload is a prepared upload: the file is registered in its room, or the
// file to replace is found, and only the content is left to send.
type upload struct {
	t       target
	dataID  string
	name    string
	created bool // registered by this command; removed again if the content fails
}

// prepare registers the file an upload will fill, or finds the one to
// replace.
func (c *command) prepare(ctx context.Context, t target, name, mediaType string, replace, parents bool) (*upload, error) {
	if err := service.CheckWrite(t.room); err != nil {
		return nil, err
	}
	// A chamber is refused before any request names a file.
	if err := t.stone.CheckDestination(ctx, t.room); err != nil {
		return nil, err
	}
	dest, err := resolveDestination(ctx, t, name, parents)
	if err != nil {
		return nil, err
	}
	u := &upload{t: t, name: dest.name}
	if dest.existing != nil {
		if dest.existing.IsFolder() || !replace {
			e := exit.New(exit.Usage, "%s", i18n.Rune("A file or folder with this name already exists here."))
			if !dest.existing.IsFolder() {
				e.Message += " " + i18n.T("Use --replace to replace its content.")
			}
			return nil, e
		}
		u.dataID = dest.existing.DataID
		return u, nil
	}
	if mediaType == "" {
		mediaType = mediaTypeOf(dest.name)
	}
	err = t.stone.Do(ctx, func(token string) error {
		var err error
		u.dataID, err = t.stone.Client.AddData(ctx, token, client.ProcessDataRequest{CircleID: t.room.ID, FolderID: dest.folderID, DataName: dest.name, MediaType: mediaType})
		return err
	})
	if err != nil {
		return nil, err
	}
	u.created = true
	return u, nil
}

// store sends the content of a prepared upload. The session was used just
// before, to prepare, so the content, which may come from a pipe and can't
// be sent twice, isn't repeated after a failure. A file registered for
// content that then failed is removed again.
func (c *command) store(ctx context.Context, u *upload, content io.Reader, length int64) (string, error) {
	etag, err := u.t.stone.Client.Upload(ctx, u.t.stone.Token(), u.dataID, content, length)
	if err != nil && u.created {
		cleanup, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		_ = u.t.stone.Client.DeleteData(cleanup, u.t.stone.Token(), u.dataID)
	}
	return etag, err
}

// send uploads a file, or standard input, to one or more rooms.
func (c *command) send(args []string) error {
	fs := c.flags("send")
	name := fs.String("name", "", "")
	mediaType := fs.String("type", "", "")
	replace := fs.Bool("replace", false, "")
	parents := fs.Bool("parents", false, "")
	fs.BoolVar(parents, "p", false, "")
	pos, err := parse(fs, args)
	if err != nil {
		return err
	}
	if len(pos) < 2 {
		return usage("Use 'tolk send <file|-> <[stone:]room[/folder/][name]> … [--name <name>] [--replace]'.")
	}
	if *mediaType != "" && !mediaTypePattern.MatchString(*mediaType) {
		return usage("%q is not a media type, like text/plain.", *mediaType)
	}
	source, destinations := pos[0], pos[1:]

	// What is sent: a file, which can be read again for each room, or a
	// stream, which can be read once.
	var file *os.File
	length := int64(-1)
	sourceName := *name
	if source == "-" {
		if in, ok := c.env.In.(*os.File); ok {
			if info, err := in.Stat(); err == nil && info.Mode().IsRegular() {
				// tolk send - < file: the length is known after all.
				if at, err := in.Seek(0, io.SeekCurrent); err == nil {
					file, length = in, info.Size()-at
				}
			}
		}
	} else {
		opened, err := os.Open(source)
		if err != nil {
			return exit.New(exit.NotFound, "%s", i18n.T("Cannot read %s: %v", source, rootError(err)))
		}
		defer opened.Close()
		info, err := opened.Stat()
		if err != nil {
			return exit.New(exit.Other, "%v", err)
		}
		if info.IsDir() {
			return usage("%s is a directory; send its files one by one.", source)
		}
		if info.Mode().IsRegular() {
			file, length = opened, info.Size()
		}
		if sourceName == "" {
			sourceName = filepath.Base(source)
		}
		if file == nil {
			// A named pipe or device: read once, like standard input.
			c.env.In = opened
		}
	}

	svc, err := c.service()
	if err != nil {
		return err
	}
	defer svc.Close()
	ctx, cancel := c.context()
	defer cancel()

	done := func(u *upload, etag string, size int64) (map[string]any, error) {
		c.note("%s", i18n.T("Sent %s to %s (%s).", u.name, u.t.label, c.locale().Size(size)))
		out := map[string]any{"id": u.dataID, "name": u.name, "size": size, "etag": etag}
		return out, nil
	}
	if file != nil {
		start, _ := file.Seek(0, io.SeekCurrent)
		return c.each(ctx, svc, destinations, func(t target) (any, error) {
			u, err := c.prepare(ctx, t, sourceName, *mediaType, *replace, *parents)
			if err != nil {
				return nil, err
			}
			if _, err := file.Seek(start, io.SeekStart); err != nil {
				return nil, exit.New(exit.Other, "%v", err)
			}
			bar := c.progress(t.label, length)
			etag, err := c.store(ctx, u, progressReader{io.LimitReader(file, length), bar}, length)
			bar.clear()
			if err != nil {
				return nil, err
			}
			return done(u, etag, length)
		})
	}

	// A stream: every room is prepared first, then the stream is read once
	// and sent to all of them at the same time.
	plan, err := c.resolveAll(ctx, svc, destinations)
	if err != nil {
		return err
	}
	outcomes := make([]outcome, len(plan))
	var uploads []*upload
	var slots []int // where each upload's outcome goes, to keep the order given
	for i, p := range plan {
		if p.failed != nil {
			outcomes[i] = *p.failed
			continue
		}
		u, err := c.prepare(ctx, p.target, sourceName, *mediaType, *replace, *parents)
		if err != nil {
			outcomes[i] = c.failure(p.target.label, err)
			continue
		}
		uploads, slots = append(uploads, u), append(slots, i)
	}
	if len(uploads) > 0 {
		bar := c.progress(i18n.T("Sending"), -1)
		etags, errs, size := c.fanOut(ctx, progressReader{c.env.In, bar}, uploads)
		bar.clear()
		for i, u := range uploads {
			if errs[i] != nil {
				outcomes[slots[i]] = c.failure(u.t.label, errs[i])
				continue
			}
			result, err := done(u, etags[i], size)
			if err != nil {
				outcomes[slots[i]] = c.failure(u.t.label, err)
				continue
			}
			outcomes[slots[i]] = outcome{Target: u.t.label, OK: true, Result: result}
		}
	}
	return c.finish(outcomes)
}

// fanOut reads a stream once and sends it to every prepared upload at the
// same time, through memory only. An upload that fails is dropped; the
// others go on. It returns each upload's ETag or error, and the bytes read.
func (c *command) fanOut(ctx context.Context, source io.Reader, uploads []*upload) ([]string, []error, int64) {
	etags := make([]string, len(uploads))
	errs := make([]error, len(uploads))
	writers := make([]*io.PipeWriter, len(uploads))
	var wait sync.WaitGroup
	for i, u := range uploads {
		reader, writer := io.Pipe()
		writers[i] = writer
		wait.Add(1)
		go func() {
			defer wait.Done()
			etags[i], errs[i] = c.store(ctx, u, reader, -1)
			// Whatever is still written is refused, so the source goes on
			// for the others.
			reader.CloseWithError(io.ErrClosedPipe)
		}()
	}
	var size int64
	buffer := make([]byte, 256<<10)
	var readErr error
	for {
		n, err := source.Read(buffer)
		if n > 0 {
			size += int64(n)
			for _, writer := range writers {
				_, _ = writer.Write(buffer[:n]) // a failed upload reports its own error
			}
		}
		if err != nil {
			if err != io.EOF {
				readErr = err
			}
			break
		}
		if ctx.Err() != nil {
			readErr = ctx.Err()
			break
		}
	}
	for _, writer := range writers {
		if readErr != nil {
			writer.CloseWithError(readErr)
		} else {
			writer.Close()
		}
	}
	wait.Wait()
	if readErr != nil {
		for i := range errs {
			if errs[i] == nil {
				errs[i] = exit.New(exit.Other, "%s", i18n.T("Reading the input failed: %v", readErr))
			}
		}
	}
	return etags, errs, size
}

func rootError(err error) error {
	var pathErr *os.PathError
	if errors.As(err, &pathErr) {
		return pathErr.Err
	}
	return err
}

// get downloads a file, to a local file or to standard output. A download
// to a file that was interrupted is continued by running it again.
func (c *command) get(args []string) error {
	fs := c.flags("get")
	output := fs.String("o", "", "")
	fs.StringVar(output, "out", "", "")
	force := fs.Bool("force", false, "")
	maxSize := fs.String("max-size", "", "")
	pos, err := parse(fs, args)
	if err != nil {
		return err
	}
	if len(pos) != 1 {
		return usage("Use 'tolk get <[stone:]room/path> [-o <file|folder|->]'.")
	}
	limit, err := downloadLimit(*maxSize)
	if err != nil {
		return err
	}
	svc, err := c.service()
	if err != nil {
		return err
	}
	defer svc.Close()
	ctx, cancel := c.context()
	defer cancel()
	addresses, err := svc.Expand(pos)
	if err != nil {
		return err
	}
	if len(addresses) != 1 || addresses[0].AllRooms {
		return usage("Name one file, as [stone:]room/path.")
	}
	targets, err := c.targets(ctx, svc, addresses[0])
	if err != nil {
		return err
	}
	t := targets[0]
	entry, err := t.stone.File(ctx, t.room, t.path)
	if err != nil {
		return err
	}

	if *output == "-" {
		var content *client.Content
		err = t.stone.Do(ctx, func(token string) error {
			var err error
			content, err = t.stone.Client.Download(ctx, token, entry.DataID, 0, "")
			return err
		})
		if err != nil {
			return err
		}
		defer content.Body.Close()
		if err := c.tooLarge(entry.DataName, content, limit); err != nil {
			return err
		}
		bar := c.progress(entry.DataName, content.Total)
		_, err = io.Copy(c.env.Out, progressReader{safefile.Bound(content.Body, allowed(content, 0, limit)), bar})
		bar.clear()
		if errors.Is(err, safefile.ErrTooLarge) {
			return exit.New(exit.Other, "%s", i18n.T("The stone sent more of %s than it announced or than is allowed (%s); the download was stopped.", entry.DataName, c.locale().Size(limit)))
		}
		if err != nil {
			return &exit.Error{Code: exit.Network, Message: i18n.T("The download of %s was interrupted: %v", entry.DataName, err)}
		}
		return nil
	}

	path := *output
	if path == "" {
		path = safeLocalName(entry.DataName)
	} else if info, err := os.Stat(path); (err == nil && info.IsDir()) || strings.HasSuffix(path, string(os.PathSeparator)) || strings.HasSuffix(path, "/") {
		path = filepath.Join(path, safeLocalName(entry.DataName))
	}
	if safefile.Exists(path) && !*force {
		if !c.interactive() {
			return exit.New(exit.Usage, "%s", i18n.T("%s exists already. Use --force to replace it.", path))
		}
		ok, err := c.confirm(false, i18n.T("%s exists already. Replace it?", path))
		if err != nil {
			return err
		}
		if !ok {
			return exit.New(exit.Other, "%s", i18n.T("Nothing was downloaded."))
		}
	}

	// The unfinished download is kept beside the file, with the ETag of the
	// content it is a part of, so it is only continued with the same content.
	part, tag := path+".eds-part", path+".eds-part.etag"
	// Only the work of this user alone is continued (see continuable); the
	// part is held open from here to the end of the write, so what was checked
	// is what is written to.
	kept, from, etag := continuable(part, tag)
	defer func() {
		if kept != nil {
			kept.Close()
		}
	}()
	download := func() (*client.Content, error) {
		var content *client.Content
		err := t.stone.Do(ctx, func(token string) error {
			var err error
			content, err = t.stone.Client.Download(ctx, token, entry.DataID, from, etag)
			return err
		})
		return content, err
	}
	content, err := download()
	var e *exit.Error
	if errors.As(err, &e) && e.ReturnCode == 416 && from > 0 {
		// The part is as long as the content, or longer: start again.
		from, etag = 0, ""
		content, err = download()
	}
	if err == nil && content.Partial && content.Start != from {
		// A 206 which does not start where the part ends (or says nowhere
		// where it starts) is not appended to the part: its body is given up
		// and the download starts again, once, from the beginning.
		content.Body.Close()
		if from == 0 {
			return exit.New(exit.Other, "%s", i18n.T("The stone sent a part of %s which was not asked for.", entry.DataName))
		}
		from, etag = 0, ""
		content, err = download()
		if err == nil && content.Partial {
			content.Body.Close()
			return exit.New(exit.Other, "%s", i18n.T("The stone sent a part of %s which was not asked for.", entry.DataName))
		}
	}
	if err != nil {
		return err
	}
	defer content.Body.Close()
	resumed := content.Partial && from > 0
	if !resumed {
		from = 0
	}
	if err := c.tooLarge(entry.DataName, content, limit); err != nil {
		return err
	}
	// The part and its ETag are made new (a file or link which was there is
	// removed, a link which appears meanwhile makes the open fail), or, to
	// continue, the part which was checked and kept open is written to; never
	// through a link.
	var file *os.File
	if resumed {
		file, kept = kept, nil
	} else {
		if kept != nil {
			kept.Close()
			kept = nil
		}
		file, err = safefile.Fresh(part)
	}
	if err != nil {
		return exit.New(exit.Other, "%s", i18n.T("Cannot write %s: %v", part, rootError(err)))
	}
	if err := writeNew(tag, content.ETag+"\n"); err != nil {
		file.Close()
		return exit.New(exit.Other, "%s", i18n.T("Cannot write %s: %v", tag, rootError(err)))
	}
	total := content.Total
	bar := c.progress(entry.DataName, total)
	bar.done = from
	written, err := io.Copy(file, progressReader{safefile.Bound(content.Body, allowed(content, from, limit)), bar})
	bar.clear()
	closeErr := file.Close()
	if err == nil {
		err = closeErr
	}
	if errors.Is(err, safefile.ErrTooLarge) {
		// Not an interruption which can be continued: what was written is removed.
		_ = safefile.Remove(part)
		_ = safefile.Remove(tag)
		return exit.New(exit.Other, "%s", i18n.T("The stone sent more of %s than it announced or than is allowed (%s); the download was stopped and the part removed.", entry.DataName, c.locale().Size(limit)))
	}
	if err == nil && content.Length >= 0 && written != content.Length {
		err = io.ErrUnexpectedEOF
	}
	if err != nil {
		return &exit.Error{Code: exit.Network, Message: i18n.T("The download of %s was interrupted after %s: %v. Run the command again to continue.", entry.DataName, c.locale().Size(from+written), err)}
	}
	size := from + written
	if err := os.Rename(part, path); err != nil {
		_ = safefile.Remove(part)
		return exit.New(exit.Other, "%s", i18n.T("Cannot write %s: %v", path, rootError(err)))
	}
	_ = safefile.Remove(tag)
	if c.json() {
		return c.printJSON(map[string]any{"id": entry.DataID, "name": entry.DataName, "file": path, "size": size, "resumed": resumed})
	}
	if resumed {
		c.note("%s", i18n.T("Downloaded %s to %s (%s, continued).", entry.DataName, path, c.locale().Size(size)))
	} else {
		c.note("%s", i18n.T("Downloaded %s to %s (%s).", entry.DataName, path, c.locale().Size(size)))
	}
	return nil
}

// continuable opens the unfinished part of a download to continue it, with its
// size and the ETag of the content it is a part of; nil, 0 and "" when it is
// not to be continued and the download starts over. It is continued only if
// the part and its tag file are the work of this user alone (an ordinary file,
// of this user, with one name, no permission for the group or others, opened
// without following a link) and the tag holds an ETag; otherwise a part which
// somebody planted would be taken for ours and the stone's rest appended to it.
func continuable(part, tag string) (file *os.File, size int64, etag string) {
	file, err := safefile.Append(part)
	if err != nil {
		return nil, 0, ""
	}
	info, err := file.Stat()
	if err != nil || info.Size() == 0 {
		file.Close()
		return nil, 0, ""
	}
	data, err := safefile.Read(tag, 1024)
	etag = strings.TrimSpace(string(data))
	if err != nil || etag == "" {
		file.Close()
		return nil, 0, ""
	}
	return file, info.Size(), etag
}

// downloadLimit is the most a download may be, in bytes: the flag, else the
// environment variable, else the default; -1 is no limit.
func downloadLimit(flag string) (int64, error) {
	limit, from, err := safefile.MaxDownload(flag)
	if err != nil {
		return 0, usage("%s: %q is not a size. Use bytes, or a number with B, KB, MB, GB, TB, KiB, MiB, GiB or TiB; 0, none or unlimited is no limit.", from, err.Error())
	}
	return limit, nil
}

// tooLarge refuses a download which the stone announces as larger than
// allowed, before anything is written.
func (c *command) tooLarge(name string, content *client.Content, limit int64) error {
	if limit >= 0 && content.Total > limit {
		return exit.New(exit.Other, "%s", i18n.T("%s is larger than the %s which a download may be. Raise it with --max-size or TOLK_MAX_DOWNLOAD.",
			name, c.locale().Size(limit)))
	}
	return nil
}

// allowed is how many bytes of the body of a download are accepted: what the
// stone announced for it, and what is left of the limit.
func allowed(content *client.Content, from, limit int64) int64 {
	left := int64(-1)
	if limit >= 0 {
		left = max(limit-from, 0)
	}
	if content.Length >= 0 && (left < 0 || content.Length < left) {
		return content.Length
	}
	return left
}

// writeNew writes a small new file, 0600, where nothing was (a link or an old
// file is removed first), never through a link.
func writeNew(path, text string) error {
	file, err := safefile.Fresh(path)
	if err != nil {
		return err
	}
	_, err = file.WriteString(text)
	if closeErr := file.Close(); err == nil {
		err = closeErr
	}
	return err
}

func safeLocalName(name string) string { return service.LocalName(name) }

// cp copies a file to other rooms, also on other stones. The content goes
// from stone to stone through Tolk's memory, never its disk.
func (c *command) cp(args []string) error {
	fs := c.flags("cp")
	replace := fs.Bool("replace", false, "")
	parents := fs.Bool("parents", false, "")
	fs.BoolVar(parents, "p", false, "")
	pos, err := parse(fs, args)
	if err != nil {
		return err
	}
	if len(pos) < 2 {
		return usage("Use 'tolk cp <[stone:]room/path> <[stone:]room[/folder/][name]> … [--replace]'.")
	}
	svc, err := c.service()
	if err != nil {
		return err
	}
	defer svc.Close()
	ctx, cancel := c.context()
	defer cancel()
	sources, err := svc.Expand(pos[:1])
	if err != nil {
		return err
	}
	if len(sources) != 1 || sources[0].AllRooms {
		return usage("Name one file to copy, as [stone:]room/path.")
	}
	from, err := c.targets(ctx, svc, sources[0])
	if err != nil {
		return err
	}
	src := from[0]
	entry, err := src.stone.File(ctx, src.room, src.path)
	if err != nil {
		return err
	}
	return c.each(ctx, svc, pos[1:], func(t target) (any, error) {
		u, err := c.prepare(ctx, t, entry.DataName, entry.MediaType, *replace, *parents)
		if err != nil {
			return nil, err
		}
		var content *client.Content
		err = src.stone.Do(ctx, func(token string) error {
			var err error
			content, err = src.stone.Client.Download(ctx, token, entry.DataID, 0, "")
			return err
		})
		if err != nil {
			if u.created {
				_ = t.stone.Client.DeleteData(ctx, t.stone.Token(), u.dataID)
			}
			return nil, err
		}
		defer content.Body.Close()
		bar := c.progress(t.label, content.Length)
		etag, err := c.store(ctx, u, progressReader{content.Body, bar}, content.Length)
		bar.clear()
		if err != nil {
			return nil, err
		}
		c.note("%s", i18n.T("Copied %s to %s (%s).", src.label, t.label, c.locale().Size(bar.done)))
		return map[string]any{"id": u.dataID, "name": u.name, "size": bar.done, "etag": etag}, nil
	})
}

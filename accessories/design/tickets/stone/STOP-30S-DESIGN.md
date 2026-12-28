# R18-HTTP-6 and R20-HTTP-6: a stop which waits its whole 30 s (design, not reviewed, no code begun)

Read on `iteration/BATCH-7` (3e8e65687). Measured on the built jar of `iteration/SOCKETS` (8c8847e45), whose HTTP layer is the same; H2, plain HTTP, cold JVM, one stop each. Not run: TLS, a warm JVM, PostgreSQL, a stop behind nginx.

## What still stands

| At the stop | The stop took | |
|---|---|---|
| 6 downloads which the stone gave up, **their clients gone since** | **30.2 s, ERROR** | R18-HTTP-6 stands |
| 6 such downloads, clients still connected | **30.2 s, ERROR** | the same |
| 12 connections with one unread contract each, no account | 0.2 s | the contract (787 KB) had gone out to the system's buffers |
| 12 connections which ask for the contract 40 times each and read nothing, no account | **30.1 s, ERROR** | R20-HTTP-6 stands |
| half the body of a login, no account | 9.2 s | bounded by the 10 s a body before the authentication may take |
| 5 idle keep-alive connections and 2 sockets after AUTH | 0.2 s | nothing to do |
| 5 short answers nobody read | 0.6 s | nothing to do |
| a download and an upload with 9 s to go | 9.2 s, both whole | must stay so |
| a download which reads steadily, too slow for the 30 s | 30.3 s, then cut | as `RUNNING.md` says |

- **R18-HTTP-6 is worse than its row.** The row speaks of open connections; the wait also comes after they are closed. The count of the graceful shutdown is never taken down for such a request: RESTEasy resets the answer, Vert.x marks it closed, and tells nobody of its end or close from then on. By reading, one given-up download is enough for a slow stop as long as the stone runs, not only soon after it.
- **R20-HTTP-6 stands, without an account.** One unread contract per connection no longer shows it, as it goes out to the system's buffers; asked for again and again it fills them, and the stop waits for the answer which does not fit.
- **R20-HTTP-12** (small chunks) has no part in a stop. `OneAtATime` joins the parts now.

## The smallest change (R18-HTTP-6)

The idea of the second attempt on `iteration/R18-HTTP-6` holds; its code was never compiled and is to be written anew.

1. `RequestEnd.closer()` (eds-core): the HTTP layer installs what makes the action, as for `onEnd`; without it the action does nothing.
2. `DataService.streamOf`: a stream which fails runs the action, then throws on as today.
3. `SourceFilter`: if the head is out and the answer has not ended, hand the close from the front of the pipeline to the event loop, **then** call `response().end()`. The end is told while the answer is not yet marked closed, so the request is counted out; `reset()` afterwards does nothing. A failure before the head is answered as today.

`AnswerPlaces.closer` can't be used as it is: it looks again on the event loop, where the answer has ended by then and a connection with room would stay open with a short answer. `ClosedConnectionGuard`, which the old paper leans on, is gone; `OneAtATime` holds the next request back, and drops it at the close.

About 45 to 60 lines of production code with Javadoc, 100 of tests (estimates).

**Tests.** Red first: a given-up download is counted out, with the event loop held so that the losing order always happens; its connection is gone within 2 s while the client does not read; a failure before the first byte is answered and the connection serves the next request; an answer which has ended is not cut. By hand: the first two rows of the table become short, also warm and over TLS; the download and the upload of the table stay whole; no new ERROR line.

## R20-HTTP-6: a proposal, not decided

**Proposal: accept it as a limit of `SECURITY.md`.** Closing unread answers at the stop needs a hook at its beginning (Quarkus has an event only with `quarkus.shutdown.delay`), a list of the connections, and a measure of progress: about 50 lines more. It would not keep anybody from causing the wait: whoever reads a little is making progress. And it can cut an honest slow reader, whose progress shows only in large steps, as the system's buffers hold megabytes. The wait is bounded (30 s, the container is killed at 40 s).

## Open

- Whether R20-HTTP-6 is accepted.
- The review of this paper; whether ERROR lines change when RESTEasy meets an ended answer.
- `end()` counts an answer out before its last bytes are read, so a stop can cut the tail of an answer to a slow client. By reading; true today, not changed here.

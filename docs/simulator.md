# The simulator and its API

Six scanners at a made-up event, North Lawn Fest. Each one is the real engine from `core` on a SQLite file
of its own, with a key of its own. The simulator hands them tickets, carries their messages, cuts them off
and restarts them. It never decides about a ticket or a transfer. Every answer in it is one that a
scanner's engine gave.

Tickets 1 to 1,000 are in eight groups of 125, Blue 01 to Blue 08. Scanners A to D hold two each, so A has
Blue 01 (1 to 125) and Blue 02 (126 to 250). E and F are spares.

A has a battery at 2% and E one at 86%. Both are part of the story, called `simulatedBattery`, and were
never measured. The others have none.

"Offline" is about the simulated scanners. A browser stays connected to this server all the time. Whether
a real phone works without a network is something that only a real phone can show.

## Runs

A **run** is one visitor's own event. It has new keys, new databases and a history. A **guided** run plays
the missing receipt in nine milestones. A **sandbox** takes single actions. It starts with the event open,
or as a copy of another run at some step, in which the same actions are carried out again. A copy keeps its
`origin`, the run and the step where it began. A reset goes back there and does not need that run any more. A
copy of a copy has the same origin.

Each action is a **step**. After every step the simulator keeps what there was to see. Looking back reads
that, and touches no scanner.

## Endpoints

All of them are below `/v1/demo/runs`.

| Request | Body | Answer |
|---|---|---|
| `POST /` | `mode`, `from` with `run` and `step` for a copy, and optionally `commandId` | The new run |
| `GET /` | | Every run of this session. Looking keeps none of them alive |
| `GET /{run}` | | Its mode, status, step, milestone, origin and time of expiry |
| `DELETE /{run}` | | Nothing. The run and its files are gone |
| `POST /{run}/reset` | Optionally `commandId` | A new run of the same kind, which replaces this one |
| `POST /{run}/guide/advance` | `commandId`, `expectedStep` | What the next milestone did |
| `POST /{run}/commands` | `commandId`, `expectedStep`, `action` | What the action did |
| `GET /{run}/actions` | | Every action and whether it is possible now |
| `GET /{run}/views/{perspective}?step=&since=` | | What `observer`, `server` or a scanner such as `A` has at a step, or now |
| `GET /{run}/trace?perspective=&step=&after=&since=` | | The events that a perspective noticed. `after` is for the observer only |
| `GET /{run}/steps` | | Every action with what it changed |
| `GET /{run}/records?perspective=&step=` | | The signed records that a perspective has at a step, read from their bytes and checked again |
| `POST /{run}/replay` | | Whether the same actions come to the same result with new scanners |

`docs/examples` has a real request and response for each kind. A test asks the running server for them
again and compares. `server/src/test/resources/contract.txt` lists every field with its types, and is
checked in the same way.

## Commands

A command has an ID of its own, 8 to 64 letters, digits or hyphens, and names the step it was made for.

- The same command again gets the same answer again, and nothing happens. This also holds when its step is
  long past.
- The same ID with anything else in it is refused.
- A command for another step than the present one is refused. If two tabs send one each, one wins and the
  other has to look again.

The three requests that make a run can have an ID as well. If the answer gets lost, the same request with the
same ID gets the same run, also while it is still being made, and also if the run it replaced or was copied
from is gone. It counts as one new simulation. The ID belongs to a session, and is free again once the run is
gone. Without an ID, every request makes another run.

Commands of one run take effect one after the other, in the order in which they get the run's lock.

| Action | Fields | What it does |
|---|---|---|
| `SCAN` | `scanner`, `ticket` | Shows a ticket to a scanner. The same number is always the same ticket, so a second scan is a copy |
| `REQUEST_TRANSFER` | `scanner`, `group`, `from` | A spare asks for a group. Creates a request |
| `COMMIT_TRANSFER` | `scanner`, `message` | A scanner gives a group up, for a request that it has read. Creates a grant |
| `DELIVER` | `message`, optional `to` | One scanner reads another one's screen. Reading a grant creates a receipt |
| `DROP` | `message` | The code is shown and nobody reads it |
| `DELAY` | `message`, `actions` | The code is shown by itself after 1 to 20 further actions |
| `DISCONNECT`, `RECONNECT` | `scanner` | The connection to the venue server. Scanners can read each other's codes without it |
| `RESTART` | `scanner` | Ends the process and starts it on the same storage |
| `POWER_OFF`, `POWER_ON` | `scanner` | Away for a while. The storage stays |
| `LOSE` | `scanner` | Gone for good, with its storage |
| `CLOSE` | `scanner` | The scanner finishes the event |
| `UPLOAD` | `scanner` | Sends the server what it does not have of the scanner's journal |
| `SHOW_FORGED` | `scanner`, `forgery`, and `ticket` or `group` | Holds a prepared forgery in front of a scanner |

A **refused scan** is an ordinary result with status 200, for example
[a ticket at the wrong scanner](examples/refused-scan.json). An action that the simulated world does not
allow, such as switching on a scanner that is running, is not carried out and
[answered with an error](examples/impossible-action.json).

## Forged records

`SHOW_FORGED` takes the name of a forgery. There are 17, listed under `choices` in
[the actions](examples/actions.json): tickets, requests, grants and receipts that were changed, cut short, signed
by somebody else, made for another event, or sent to somebody who did not ask. The simulator makes the bytes
from the state of the run and gives them to the scanner like any other code. The scanner's engine refuses
them, and [the answer](examples/forged-receipt.json) has its reason. Nobody can send bytes of their own, and no
key ever leaves the server.

A test shows every forgery to every scanner at every point of a handover, and after a second one. None of them changes a record.
Forgeries that would contradict a grant that was accepted before are not possible here, because a scanner
writes such a conflict down. That case is in the [recorded demonstrations](#recorded-files).

## When messages and scanners are lost

A message keeps its bytes. What happens to it follows these assumptions:

| Situation | The message |
|---|---|
| Dropped | One attempt is wasted. The sender still has it and can show it again |
| Its sender is restarted, or off for a while | It is in the sender's storage, and can be shown once the sender runs |
| Its sender is lost before anybody read it | It is gone. A grant that is gone stops its group for good |
| Somebody has read it | The simulation assumes that they may have kept a picture. It can be shown again even if its sender is gone. This also holds if the reader was the wrong scanner, because the message is still genuine and still for the same recipient |

A lost scanner cannot be started again. A group that was imported does not need its sender any more. No
loss of a message or a scanner ever gives a group back to someone who gave it up.

## Perspectives

| Perspective | Made from |
|---|---|
| `observer` | Everything: all scanners, messages and attempts, refused scans, the server's evidence, the monitor and the guide |
| A scanner | Its own snapshot, its own journal, and what it has answered since it was started |
| `server` | The manifest, and the journals that were uploaded |

A scanner's view and the server's view are not the observer's view with parts left out. They are built
from what that party has, have types of their own, and number their events by themselves. What a scanner
cannot know is named under `unknown`. What it has in writing about others is under `known`, with the signed
message that shows it.

Neither has the steps of the run or the IDs of messages. Both count what happens everywhere, so a gap would
tell A that something had happened at E. Whoever runs the simulation may still ask how much is new: with
`since`, a step, the answer has the number of newer events in `recent`.

At the lost receipt, compare [the observer](examples/lost-receipt-observer.json),
[A](examples/lost-receipt-scanner-A.json), [E](examples/lost-receipt-scanner-E.json) and
[the server](examples/lost-receipt-server.json). E holds Blue 02. A knows that it has given it up and
that no receipt has come. The server knows the manifest.

`records` gives the signed records in the same way, with their fields, sizes, SHA-256 digests and the result of
checking them again. [The observer](examples/records-of-observer.json) has every code and every forgery that
was shown. [A scanner](examples/records-of-A.json) has those in its own journal, and the server those that were
uploaded.

A refused scan is in the observer's trace, with its reason under `rejected`, and in the scanner's view until that scanner is restarted. It is
in no journal. `journalSequence` is null for everything that a scanner did not write down.

Changing the perspective is a way of looking. It does not protect one person's data from another's. The
same visitor can open all of them.

## The server's evidence

The server has only what was uploaded. It checks that each entry follows the last one and that signed
messages in it verify. A journal is `PARTIAL` until the scanner has closed and signed its end, and coverage
is complete once it has six signed ends. It lists what the journals say, and tickets that appear in more
than one. `reconciliation` compares the journals in the same way as [the organizer](organizer.md) does. It is
`INCOMPLETE` until nothing is missing, then `RECONCILED`, and `CONTRADICTORY` if they cannot all be true. The
simulator's scanners are honest, so only its tests ever see the last one. A recorded demonstration shows it.

## The monitor

An observer outside of the simulated world checks seven rules after every operation, with a ledger of its
own: one holder at most, one admission per ticket, used tickets stay used, former holders stay locked,
other groups are unaffected, transfers stay within their bounds, and repeats change nothing.

`VERIFIED` is about what was observed so far. A group that nobody holds is fine. `INSUFFICIENT_EVIDENCE`
means that a scanner which last held a group cannot be observed. It still counts as the holder.
`VIOLATED` stays, whatever happens afterwards. Scanners and the server never see any of this.

## Safe, going on, and seen

These are three questions, and one answer says nothing about the others. The observer has them apart, under
`assessment` and for each group.

| | Values | Meaning |
|---|---|---|
| `safety` | `NO_VIOLATION_SEEN`, `VIOLATED` | Whether a rule of the monitor was broken in what could be observed |
| `availability` of a group | `AVAILABLE`, `PAUSED`, `STOPPED`, `CLOSED` | Whether anybody can admit it now, and if not, whether that can still change |
| `evidence` | `COMPLETE`, `INCOMPLETE` | Whether every scanner can be observed. `unseen` lists the others and what they last held |

`cause` says what stands in the way of a group. It has stopped for good in three cases:

| Cause | What happened |
|---|---|
| `HOLDER_LOST` | The scanner that held it is lost, and its records with it |
| `GRANT_LOST` | It was released, and the sender was lost before anybody had read the grant |
| `RECIPIENT_LOST` | It was released to one scanner alone, and that one is lost |

[A group that has stopped for good](examples/stopped-for-good-observer.json) breaks no rule. That is the price
of never having two holders. The other causes, such as `HOLDER_OFF` or `GRANT_ON_ITS_WAY`, can be helped. The
tests compare this with what the engines do when everything that could still help has been tried.

## The guided story

Each milestone gives commands and then compares what can be observed with what was expected. Both are in
the observer's view. If one does not match, the milestone fails, the run stops there, and the difference
stays on show.

## Recorded files

`docs/recorded` has two files that the web page shows without a server. Tests write them down again each
time and fail if anything in them is different.

| File | Contents | Compared by |
|---|---|---|
| `guided-story.json` | The observer's view and events at each of the nine milestones | `ExamplesTest` in `server` |
| `demonstrations.json` | Nine traces: three unsafe designs next to the real engine, a write that fails, a commit with an unknown outcome, a process killed on either side of a commit, damaged records, and a sender that signs two grants | `RecordedDemonstrationsTest` in `verification` |

The unsafe designs are in the tests of `verification`. Neither the simulator nor the engine can be switched to
one of them. A killed process is not a loss of power, and the traces do not show what a phone's storage keeps
then.

## Errors

An error has a stable `code`, sometimes a more precise `reason`, and a `message` for developers.

| Status | Codes |
|---|---|
| 400 | `INVALID_REQUEST`, `UNSUPPORTED_OPERATION` |
| 403 | `RUN_ACCESS_DENIED`, `CROSS_SITE_REQUEST` |
| 404 | `UNKNOWN_RUN`, `NOT_FOUND` |
| 405, 411, 413, 415 | `UNSUPPORTED_OPERATION`, `INVALID_REQUEST`, `REQUEST_TOO_LARGE`, `INVALID_REQUEST` |
| 409 | `STALE_COMMAND`, `COMMAND_ID_CONFLICT`, `ACTION_NOT_POSSIBLE`, `WRONG_RUN_STATE` |
| 410 | `RUN_EXPIRED` |
| 429 | `LIMIT_REACHED` |
| 500 | `INTERNAL_FAILURE` |

## Limits and storage

| Limit | Default | Counts for | Setting |
|---|---|---|---|
| Runs at a time | 40 | The whole server process | `demo.runs` |
| Runs at a time | 3 | One browser session | `demo.runs-per-session` |
| New simulations in any 60 seconds | 60 | The whole server process | `demo.creations-per-minute` |
| Steps | 300 | One run | `demo.steps` |
| Time without a request | 20 minutes | One run | `demo.idle` |
| Time without a request once all 40 places are taken | 2 minutes | The run that was not used for longest | `demo.idle-when-full` |
| Request body | 4 KB | One request | `demo.largest-request` |

These are cautious choices for a demonstration. They say nothing about what a server could carry.

A new run, a reset, a branch and a replay each count as a new simulation. A reset and a replay use the place
of the run they are about, so for a moment there can be one more than the limit. A branch needs a place of
its own, and brings the steps that it has copied. If two resets of one run arrive together, one succeeds.

A session is a cookie, and leaving it out makes a new one. That is why the limits for the whole process are
there. They are counted in memory, so several processes would each count for themselves.

A browser is recognised by a random cookie that scripts cannot read and that other sites cannot use. The
server keeps only its digest. There is no login.

Databases are in one directory that the server chooses names in, and that one server uses at a time. A run
that ends takes its files with it, and what a killed server left is deleted at the next start. Keys exist
only in memory. The log has shortened run IDs and the causes of failures, and no tickets or messages.

The simulator is only there with the `demo` profile. `./gradlew :server:bootRun` switches it on, and
nothing else does. The server listens on this machine only, unless `server.address` says otherwise.

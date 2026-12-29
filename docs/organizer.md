# The organizer

A service and a page for the person who is responsible for an event. It makes the event before the doors open and
works out what happened after they have closed. In between it plays no part. Phones decide about tickets by
themselves, and nothing here can change what a phone may admit.

It is a program of its own, in the module `organizer`. The public simulator contains nothing of this module, and none of its
keys or data. Both are built with the same libraries for records and reconciliation.

## Run it

```sh
./gradlew :organizer:runLocally
```

This starts the service on `http://127.0.0.1:8090`, with a PostgreSQL 18 that is started and stopped with it.
Everything is kept in `build/organizer`. No Docker is needed. That PostgreSQL has no password, so it is only for one
computer. In a second terminal, with Node 22.22.2 or later:

```sh
cd web
npm ci
npm run organizer
```

Then open `http://127.0.0.1:5174`. The first account needs a code from `build/organizer/keys/setup-code.txt`, because
otherwise whoever opened the page first would own the installation.

[Docker Compose](deployment.md) starts the service, its page and a PostgreSQL with a password.

With a database of your own, start the jar with `--spring.datasource.url`, a user, a password, and
`--organizer.directory` for its key file. Flyway creates the tables. Only one server may run at a time, because it
keeps challenges in memory.

## An event from beginning to end

| Phase | What happens | What it needs |
|---|---|---|
| Planning | Tickets, lanes and phones are laid out. Each phone is registered by a picture of its code, or by a pairing code | |
| Sealed | The manifest is signed and every ticket is issued. Nobody can change anything any more, not even in the database | Every phone is registered |
| Doors open | The opening code appears | Every phone has shown that it is ready, or is named as missing |
| Collecting evidence | The page points out what is missing. It cannot stop a phone that is somewhere else | |
| Concluded | | Everything adds up. There is no way around this |

**A conclusion is about the evidence of its time, and later evidence never changes it in silence.** If evidence turns up
afterwards, the result is worked out again at once:

- It is still complete, with the same admissions. The conclusion holds, and the history says that it was looked at again.
- Anything else. The event goes back to collecting. The page keeps showing who had concluded it, when and with which
  number, that this no longer holds, and which phone's evidence ended it. So does the list of events.

Every conclusion is kept, with what ended it, and not even the database lets anybody change that.

**When everything is over, an event can be removed.** Under "Records", save everything as a file and choose that file
again. The service compares it with what there is at that moment, so an old or cut-off copy is not enough. Then the
journals, the tickets and the key that signed them are deleted for good. What stays is that there was an event with this
ID, when it was removed, and the digest of the saved file. An event that is still open cannot be removed.

A phone shows that it is ready with its first evidence: one signed journal entry in a code. That is also the first
proof that it has the private half of the key it was registered with.

## Evidence

A phone hands in its journal in batches of at most 100 entries. It signs each batch with its own key. A batch
contains consecutive journal entries, refused scans, and the signed end of the journal once the phone has finished.
[`EvidenceBatch`](../evidence/src/main/java/splittheline/evidence/EvidenceBatch.java) describes every byte. The
records of the [protocol](protocol.md) are unchanged. A batch begins with a letter where they have their version, so
neither can be taken for the other.

| Way | For |
|---|---|
| A file that the phone saves | The scanner app. It has no permission to use a network |
| A picture of a code, or this computer's camera | Short journals, and the proof that a phone is ready |
| `POST /v1/events/{id}/evidence` | Devices that can reach the server. The scanner app is not one of them |

What is done with a batch:

| It is | Result |
|---|---|
| New and genuine | Kept |
| The same as before | Nothing changes, however often and in whatever order |
| Genuine, and different from what is there for the same place | Both are kept, and it is an incident |
| Changed, forged, or of another event | Turned away. The attempt is on record |

## When an event adds up

The result is worked out from the evidence alone, again and again, by a function that knows nothing about when or in
which order it arrived. An event is `RECONCILED` only if all of this holds:

- Every enrolled phone has handed in an unbroken journal up to an end that it has signed. That includes spares that
  did nothing.
- Every entry is one that a phone could have written by the rules. This is replayed here, and not taken from the
  phone's own check.
- Every lane has gone from its first owner along signed handovers to a phone that closed with it.
- No ticket was admitted twice, and nothing contradicts anything else.

Otherwise it is `INCOMPLETE` or, if records disagree, `CONTRADICTORY`. Notes that people write explain an incident.
They never change the result.

**Lanes are settled by their holder.** A lane is finished when the last phone on its path has closed with it. No
handover can exist beyond that, so it settles every request for this lane, whoever made it. Two spares that asked each
other do not have to wait for each other.

**A spare that waits cannot close**, though, because only a signed message could tell it that no answer will come, and
the protocol has none. If its lane is finished, the page says that the request is settled. The event still stays
incomplete.

## Incidents

| Incident | Kind |
|---|---|
| A ticket was admitted more than once | Contradiction |
| A lane was given to two phones | Contradiction |
| A phone has two histories, or ended twice | Contradiction |
| An entry breaks the rules, or its message is not genuine | Contradiction |
| A handover left out used tickets | Contradiction |
| A complete journal does not mention a handover or a receipt that its phone has signed | Contradiction |
| Nothing from a phone, entries missing, no signed end | Missing |
| A handover that nothing shows to have arrived | Missing |
| Used tickets without a record of who admitted them | Missing |
| A spare that still waits for a lane | Missing |

Each has the entries that show it, what it means and does not mean, what can be done, and a history: when it was
noticed, when more became known, when it cleared up, and the notes. The history cannot be edited. While the doors are
open, missing evidence is only to be expected and is not listed.

**All of this is about recorded admissions, and not about people.** "2 tickets admitted" means that two numbers were
marked as used and shown green. Who walked in, and how many, is in no record.

Refused scans are kept apart. Phones note them beside the journal, so no chain would show that one is missing.
They never count as admissions and never affect the result.

## Access

- People sign in. The session cookie is not readable by scripts and is not sent from other sites, and every change
  needs a token as well. Each person sees only events of their own. Others do not even learn that they exist.
- Devices prove themselves with a signature over a challenge that is used once, within two minutes, together with the
  method, the address and the body of the request.
- The key that signs an event is stored encrypted. What it is encrypted with is a file outside the database. If that
  file is lost, the server does not start, rather than making a new one.
- Triggers in the database refuse to change or remove evidence, tickets, uploads and sealed events. The only way
  around them is the removal of a whole event after it is over.

## Tests

```sh
./gradlew :evidence:test :reconciliation:test :organizer:test
cd web && npm test && npm run organizer:e2e
```

- Reconciliation works on journals of real engines: late, repeated, missing and reordered evidence, restored phones,
  forged handovers. In 40 random events any part of honest evidence was incomplete and never contradictory. An event
  with 100,000 tickets, 800 lanes and 20 phones agreed with a separate account in five shuffled runs.
- The service runs on a real PostgreSQL, over real connections, with simultaneous requests and restarts.
- The page is tested in Chromium and WebKit against the real service, from 320 to 1440 pixels.
- `verification/emulators/organizer.py` plays an event with the page in a browser and two Android emulators. The
  phones save their evidence through Android's own dialog.

## Limits

- **A phone that was restored from a backup** is noticed when its two histories differ and both arrive. If only one of
  them is handed in, or if the restored phone does exactly what the first one did, nothing shows it.
- **A phone that is lost** leaves its event incomplete for good. What others hold about it is shown, such as receipts.
- **Refused scans** are what phones report. They could leave some out.
- **Times** are this server's. When something happened at a door is not known.
- The page has not been used by an organizer at a real event, and evidence has not been handed in from a real phone.
- There is no way yet to change a password or to add a second person.

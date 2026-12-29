# Architecture

## The parts

```mermaid
flowchart LR
    subgraph door["At the door, without any network"]
        A["Scanner app A"] <-- "QR codes" --> E["Scanner app E"]
    end
    subgraph office["The organizer's computer"]
        OP["Workspace<br>(React)"] --> OS["Organizer service<br>(Spring Boot)"] --> PG[("PostgreSQL")]
        OS --- K["Key file"]
    end
    subgraph public["Public, synthetic data only"]
        DP["Simulator page<br>(React)"] --> DS["Simulator service<br>(Spring Boot)"] --> S[("SQLite file<br>for each scanner")]
    end
    OS -- "event and tickets,<br>as codes" --> door
    door -- "signed journals,<br>as files or codes" --> OP
```

These are three separate worlds while they run: the phones, the organizer's computer and the public simulator. None of
them can reach another one over a network, and they have no key, database or process in common. What passes between the
phones and the organizer is carried by people, as codes and files. Nothing passes between either of them and the simulator.

What they do share is source code. Each is built with its own copy of these libraries:

```mermaid
flowchart TD
    core["core<br>records, signatures, rules"]
    sqlite["sqlite-store"] --> core
    evidence --> core
    reconciliation --> core
    simulator --> sqlite & reconciliation
    server --> simulator
    organizer --> evidence & reconciliation & qr
    scanner["scanner (Android)"] --> core & evidence & qr
```

`core` depends on nothing but Java. It is compiled for Java 17, so Android can use it. It has two parts, which not
everybody uses:

| Runs in | `Scanner`, the engine that decides | Records and signatures | Storage | Keys |
|---|---|---|---|---|
| Scanner app | Yes | Yes | Room, on Android's SQLite | Android Keystore |
| Simulator service | Yes, six for each run | Yes | One SQLite file for each scanner | Java keys, in memory only |
| Organizer service | **No** | Yes | PostgreSQL | An encrypted key for each event |
| Pages | No | No | None | None |

The organizer replays the journals with the rules in `reconciliation`, which were written separately. The simulator uses
the same library for what its server says at the end. So an error in the engine is not simply repeated when the evidence
is checked. An error in reading records or signatures would be, because that part is shared.

## Who decides what

| Part | Decides | Never |
|---|---|---|
| `core` | Whether a ticket is admitted and whether a lane changes hands | Looks at a clock, a network or another device |
| Scanner app | What is shown, after the engine has answered | Shows green before the commit has returned |
| Simulator | When messages are delivered, lost or late, and which phone fails | Answers for a scanner, or looks into another one's records to do so |
| Organizer service | Whether the evidence adds up | Gives anybody a lane, or drops one of two contradicting records |
| Pages | How an answer is worded and drawn | Work out whether a ticket is valid |

## One command on a phone

```mermaid
sequenceDiagram
    participant C as Camera
    participant S as Scanner (core)
    participant DB as Database
    C->>S: Bytes of a ticket
    S->>S: Signature, event, number, lane
    S->>DB: Begin, taking the only writer lock
    S->>DB: Read again: do I have the lane? Is the ticket unused?
    S->>DB: Admission, used bit, journal entry
    DB-->>S: Commit has returned
    S-->>C: Green
```

If the commit fails, nothing was admitted. If nobody can tell whether it failed, the phone does not show green, looks at
its records again, and reports the ticket to a supervisor. Room on Android and SQLite on the computer implement the same
`ScannerStore`, with the same tables and triggers.

The journal is a chain: every entry contains the digest of the one before, and the last one is signed when the phone
finishes. On every start the phone replays it and compares the result with its tables.

## Keys

| Key | Made and kept | Signs |
|---|---|---|
| Event | By the organizer service, one per event, encrypted in the database. The key for that is in a file beside it | The event, its opening, every ticket |
| Phone | In the phone's Android Keystore, one per event. It cannot be read out | Requests, handovers, receipts, the end of the journal, evidence |

The public simulator makes new keys for every run and keeps them in memory only.

## Deployment

One page server for each product, and one service behind it that nothing else can reach. [Deployment](deployment.md) has
the details and the reasons.

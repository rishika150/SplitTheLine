# Split the Line

**A queue at a college fest. No network. One phone at 2%. Can a volunteer hand the line over to another phone without the
same ticket being admitted twice?**

Yes, if giving a lane away is final. The phone writes down that it no longer admits those tickets *before* anybody can
see the code that hands them over, and it never takes them back.

**The price is availability.** Until the spare has read the code, nobody may admit that lane. If the spare is lost before
it has read it, or the first phone before anybody has, **the lane stays closed for good**. Nothing here opens it again,
because nothing could tell whether the other phone is admitting. That is chosen on purpose: a lane that stops is noticed at
once, and people can be sent elsewhere. A ticket that is admitted twice is not noticed at the door, and afterwards only if
both phones hand in their records.

| | |
|---|---|
| ![The simulator after a lost receipt](docs/images/receipt-lost.png) | ![The app on emulators](docs/images/app-on-emulators.png) |
| **Try it in a browser.** The receipt is lost: A stays locked, E admits | **The app at the door**, here on emulators |
| ![A forged handover code is refused](docs/images/forged-code-refused.png) | ![Two journals that contradict each other](docs/images/records-contradict.png) |
| **Try to break it.** 17 kinds of forged codes, answered by the real engine | **Afterwards.** The organizer finds out whether the records add up |

> A tested prototype. It has run on emulators and **not yet on real phones**. [What is not shown](#what-this-does-not-show).

## Try it

With Docker, open `http://127.0.0.1:8180` after:

```sh
docker compose -f compose.demo.yaml up --build --wait
```

Without Docker, with JDK 21 and Node 22.22.2 or later, open `http://127.0.0.1:5173` after starting both:

```sh
./gradlew :server:bootRun
```
```sh
cd web && npm ci && npm run dev
```

If port 8080 is taken, add `--args=--server.port=8085` to the first command and put
`SIMULATOR_URL=http://127.0.0.1:8085` in front of `npm run dev`.

Admit a ticket at scanner A, hand its lane to E, and try copies of the ticket at both. Then lose a message, restart a
phone or destroy one, and see who can still admit. "How it works" tells the story of the missing receipt in nine steps
and asks: *would you unlock A now?* [A five-minute demonstration](docs/demonstration.md) suggests what to show.

## How it works

```mermaid
sequenceDiagram
    participant A as Phone A (2%)
    participant E as Spare phone E
    E->>A: Request, signed, with a fresh number
    Note over A: Writes down: "Blue 02 is no longer mine"
    A->>E: Handover code, signed, with every used ticket
    Note over E: Writes it down, and admits from now on
    E--xA: Receipt, lost
    Note over A: Stays locked. Silence proves nothing
    A->>E: The same code again
    E->>A: The same receipt again
```

As long as phones run the real app, keep their storage, and nobody puts an older copy of it back:

1. At most one phone may admit a lane's tickets. During a handover there may be none, and after a loss in the
   middle of one, none ever again.
2. Each ticket number is admitted at most once. A used ticket never becomes unused, and goes along with the lane.
3. A phone that has given a lane away never takes it back: not after a timeout, a restart, or anything a server says.
4. Green is only shown once the admission has been committed to storage.
5. The server compares what the phones recorded. It cannot give anybody permission.

**"Admitted" means recorded, and not that somebody walked in.** The phone has written down that a ticket number is used
and shown green, once. Whether one person went through, or nobody, or two, is for the volunteer to see.

### One engine, separate worlds

The app and the simulator run the same Java engine, `core`, each in an environment of its own: on Android with Room and
the Keystore, in the simulator on a server with a SQLite file and a key for each scanner. The organizer does not run that
engine. It uses the same record formats and signature checks, and follows the journals with rules written separately. Pages
in the browser decide nothing.

The phones show each other QR codes. They need no network, and the app does not even have the permission to use one.
More in [Architecture](docs/architecture.md), [How a group changes hands](docs/handover.md) and
[Record formats](docs/protocol.md).

## What was checked

| Question | Evidence |
|---|---|
| Can two phones hold one lane, or a ticket be admitted twice? | Not in 10,000 generated sequences of 50 commands with 3 to 20 devices, compared step by step with a separate model. The same checks catch three unsafe designs |
| What if a phone dies in the middle? | Every command was killed on either side of its commit, on the JVM and on Android, and recovered |
| Are the records right, or only consistent with themselves? | Python and OpenSSL wrote the same records independently, and they verify |
| Does Android behave like the JVM? | One long history comes out the same, line by line, with other storage and other keys |
| Does the *order* of the evidence matter, or getting it twice? | No. The same evidence gives the same result, also for 100,000 tickets in shuffled runs with a tenth of it repeated |
| What if evidence is *missing*? | The event stays incomplete, and the page names what is missing. It is never called complete, and never contradictory only because something is late |
| What if *new evidence disagrees* with what is there? | The result changes, and is meant to. Both records are kept, and the event cannot be concluded. If it was already, the page says that this no longer holds, and why |
| Does it work through screens and cameras? | From A to E to F between three *emulators*, with a lost receipt and killed apps |

Measured on one computer, with programs instead of visitors: with 20 of them at once in the public simulator, 95 of 100
scans were answered within 11 ms. Reconciling 100,000 tickets took at most 0.43 s. **No time was measured on a real phone.**
[Measurements](docs/benchmarks.md) have their conditions next to them, and [Testing](docs/testing.md) says what each test covers.

## What this does not show

- **Real phones.** An emulator's camera sees a perfect picture. Reading a dense code from another phone's screen, with
  glare and moving hands, is untried. [The trial](docs/phone-trial.md) is written and waits for phones.
- **Loss of power.** Killing a process is not a power cut.
- **A phone put back to an older copy** cannot notice it, and would admit again. The organizer finds that afterwards,
  if both histories arrive and differ. The simulator has a recording of exactly this.
- **Copied tickets.** Whoever shows a copy first is admitted with it. A signature proves that a ticket is genuine, not who
  should hold it.
- **People.** A green screen does not stop two of them from walking through.

[The threat model](docs/threat-model.md) lists what is assumed and what is left open.

## Where things are

| Module | Contents |
|---|---|
| `core` | Records, signatures, the rules, and `Scanner`, which carries out commands for one device. No dependencies |
| `sqlite-store` | One device's records in one SQLite file, for the simulator and the tests |
| `scanner` | The Android app, in Kotlin: camera, screens, Room and Android Keystore around `core` |
| `qr` | Exact bytes to QR symbols and back |
| `evidence`, `reconciliation` | What phones hand in, and whether it adds up |
| `simulator`, `server` | Six virtual scanners with failures and perspectives, and the public API around them |
| `organizer` | The organizer's service, with PostgreSQL. It runs apart from the public simulator, and is not meant for the public |
| `web` | Both pages, in React and TypeScript. They show what a server answers, and decide nothing about tickets |
| `verification` | Generated, fault, concurrency and process-kill tests, load, and runs between emulators |

## Documents

| To | Read |
|---|---|
| Understand it | [Architecture](docs/architecture.md), [Handover](docs/handover.md), [Record formats](docs/protocol.md), [Threat model](docs/threat-model.md) |
| See why it is like this | [Give up before you show](docs/decisions/1-give-up-before-you-show.md), [One engine](docs/decisions/2-one-engine-everywhere.md), [The server only observes](docs/decisions/3-the-server-only-observes.md) |
| Run it | [Demonstration](docs/demonstration.md), [Deployment](docs/deployment.md), [Organizer](docs/organizer.md), [Scanner app](docs/scanner.md) |
| See what is new | [Release notes for v0.1.0](docs/releases/v0.1.0.md) |
| Check it | [Testing](docs/testing.md), [Measurements](docs/benchmarks.md), [Trial with real phones](docs/phone-trial.md) |
| Work on it | [Simulator and its API](docs/simulator.md), [Web page](docs/web.md), [Third-party software](THIRD_PARTY.md) |

## License

The code and documents of this project are under the [MIT License](LICENSE). Copyright (c) 2026 Rishika Sharan.

Third-party software keeps its own terms. The fonts in this repository, Space Grotesk and Plus Jakarta Sans, are under the
SIL Open Font License 1.1, and the Gradle wrapper is under the Apache License 2.0. [Third-party software](THIRD_PARTY.md)
lists everything that is used and what ships.

# Split the Line

**A queue at a college fest. No network. One phone at 2%. Can a volunteer hand the line over to another phone without
letting a copied ticket in twice?**

Yes, if giving a lane away is final. The phone writes down that it no longer admits those tickets *before* anybody can
see the code that hands them over. If the answer never comes, it stays locked. For a moment nobody may admit them, and
that is the price: a short wait instead of two phones that both say yes.

This repository has the engine that decides it, a public simulator, an Android app for the door, and a service for the
organizer, who works out afterwards whether everything adds up. All of them run the same Java engine.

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

1. At most one phone may admit a lane's tickets. During a handover there may be none.
2. A used ticket never becomes unused, and goes along with the lane.
3. A phone that has given a lane away never takes it back: not after a timeout, a restart, or anything a server says.
4. Green is only shown once the admission has been committed to storage.
5. The server compares what the phones recorded. It cannot give anybody permission.

The phones show each other QR codes. They need no network, and the app does not even have the permission to use one.
More in [Architecture](docs/architecture.md), [How a group changes hands](docs/handover.md) and
[Record formats](docs/protocol.md).

## What was checked

| Question | Evidence |
|---|---|
| Can two phones hold one lane, or a ticket get in twice? | Not in 10,000 generated sequences of 50 commands with 3 to 20 devices, compared step by step with a separate model. The same checks catch three unsafe designs |
| What if a phone dies in the middle? | Every command was killed on either side of its commit, on the JVM and on Android, and recovered |
| Are the records right, or only consistent with themselves? | Python and OpenSSL wrote the same records independently, and they verify |
| Does Android behave like the JVM? | One long history comes out the same, line by line, with other storage and other keys |
| Do late, repeated or missing uploads change the result? | No. 100,000 tickets in 800 lanes agree with a separate account in every shuffled order |
| Does it work through screens and cameras? | From A to E to F between three *emulators*, with a lost receipt and killed apps |

[Testing](docs/testing.md) says what each test covers and how to run it. [Measurements](docs/benchmarks.md) have their
conditions next to them.

## What this does not show

- **Real phones.** An emulator's camera sees a perfect picture. Reading a dense code from another phone's screen, with
  glare and moving hands, is untried. [The trial](docs/phone-trial.md) is written and waits for two phones.
- **Loss of power.** Killing a process is not a power cut.
- **A phone put back to an older copy** cannot notice it, and would admit again. The organizer finds that afterwards,
  if both histories arrive. The simulator has a recording of exactly this.
- **Copied tickets.** The first copy gets in. A signature proves that a ticket is genuine, not who should hold it.

[The threat model](docs/threat-model.md) lists what is assumed and what is left open.

## Where things are

| Module | Contents |
|---|---|
| `core` | Records, signatures, the rules, and `Scanner`, which carries out commands for one device. No dependencies |
| `sqlite-store` | One device's records in one SQLite file |
| `scanner` | The Android app, in Kotlin: camera, screens, Room and Android Keystore around the same engine |
| `qr` | Exact bytes to QR symbols and back |
| `evidence`, `reconciliation` | What phones hand in, and whether it adds up |
| `simulator`, `server` | Six virtual scanners with failures and perspectives, and the public API around them |
| `organizer` | The organizer's service, with PostgreSQL. It shares nothing with the public simulator |
| `web` | Both pages, in React and TypeScript. They show what a server answers, and decide nothing about tickets |
| `verification` | Generated, fault, concurrency and process-kill tests, load, and runs between emulators |

## Documents

| To | Read |
|---|---|
| Understand it | [Architecture](docs/architecture.md), [Handover](docs/handover.md), [Record formats](docs/protocol.md), [Threat model](docs/threat-model.md) |
| See why it is like this | [Give up before you show](docs/decisions/1-give-up-before-you-show.md), [One engine](docs/decisions/2-one-engine-everywhere.md), [The server only observes](docs/decisions/3-the-server-only-observes.md) |
| Run it | [Demonstration](docs/demonstration.md), [Deployment](docs/deployment.md), [Organizer](docs/organizer.md), [Scanner app](docs/scanner.md) |
| Check it | [Testing](docs/testing.md), [Measurements](docs/benchmarks.md), [Trial with two phones](docs/phone-trial.md) |
| Work on it | [Simulator and its API](docs/simulator.md), [Web page](docs/web.md), [Third-party software](THIRD_PARTY.md) |

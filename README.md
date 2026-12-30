# Split the Line

**Offline ticket admission for Android, with an interactive failure simulator.**

[Run the simulator](#try-it) · [Five-minute demo](docs/demonstration.md) · [Architecture](docs/architecture.md) · [Threat model](docs/threat-model.md) · [v0.1.0 pre-release](https://github.com/rishika150/SplitTheLine/releases/tag/v0.1.0)

At a college fest, scanner A has 2% battery left and no network. It has already admitted ticket **145**.
A volunteer transfers the lane to spare phone E by QR code. E accepts the transfer, but A never receives the receipt.

**Can A safely reopen the lane?** No. E might already be admitting tickets. A gives up the lane in local storage
*before* it displays the signed handover code. E inherits the record of used tickets, so it refuses a copy of 145
and can admit 146. A can still serve its other lane.

![The missing receipt in the simulator. A has released Blue 02 and E can admit its tickets.](docs/images/receipt-lost.png)

> **Prototype status** — Tested on Android emulators. Physical phones, real camera conditions and power loss remain
> unverified. Use synthetic tickets for evaluation. [Limits and assumptions](#what-this-does-not-show)

## Try it

Clone the repository and start the simulator with Docker Compose. If you already have a checkout, run only the last command from its root.

```sh
git clone https://github.com/rishika150/SplitTheLine.git
cd SplitTheLine
docker compose -f compose.demo.yaml up --build --wait
```

Open [127.0.0.1:8180](http://127.0.0.1:8180). The browser connects to a local server that simulates six offline scanners and 1,000 synthetic tickets.
Each scanner runs the same Java admission engine as the Android app, with its own keys and SQLite database.

1. **Scan** ticket 145 at A. Try a copy at A to see the duplicate refusal.
2. **Transfer** Blue 02 to E. Have E request the lane and A read the request. Once A releases the lane, pause before E reads the code. Neither scanner can admit 146 yet.
3. **Lose the receipt.** After E takes over, open **What could go wrong?** and choose **Nobody reads it** for the receipt. Try 145 and 146 at E, then switch to the guided story to compare what A, E and the server know.

Open **Whole entrance** to control all six scanners, attempt a second handover or try 17 kinds of forged codes.
The [demo guide](docs/demonstration.md) walks through the scenarios.

Stop the simulator with `docker compose -f compose.demo.yaml down`.

<details>
<summary>Run without Docker using JDK 21 and Node.js 22.22.2 or later</summary>

Start the server from the repository root.

```sh
./gradlew :server:bootRun
```

In a second terminal, start the web app from the same directory.

```sh
cd web && npm ci && npm run dev
```

Open [127.0.0.1:5173](http://127.0.0.1:5173). If port 8080 is busy, add `--args=--server.port=8085` to the
Gradle command and prefix `npm run dev` with `SIMULATOR_URL=http://127.0.0.1:8085`.

</details>

## How it works

A **lane** is a range of ticket numbers assigned to one scanner. Blue 02 covers tickets 126–250.
The phones exchange signed QR codes directly. The Android app requests no internet permission.

```mermaid
sequenceDiagram
    participant A as Scanner A
    participant E as Spare E
    E->>A: Signed request with a fresh nonce
    Note over A: Commit release of Blue 02
    A->>E: Signed grant with used tickets
    Note over E: Commit takeover of Blue 02
    E--xA: Receipt lost
    Note over A: Keep Blue 02 locked
    A->>E: Show the same grant again
    E->>A: Return the same signed receipt
    Note over A: Record confirmation, keep lane released
```

**The trade-off is availability.** A timeout cannot tell A whether E received the grant. A never reclaims the
lane, even after a restart. If the grant can no longer reach its intended recipient, the lane can stay closed
for the rest of the event. [Why release comes first](docs/decisions/1-give-up-before-you-show.md)

Under the [trust and storage assumptions](docs/threat-model.md), at most one scanner holds a lane and each
ticket number can be admitted at most once. An admission means the scanner committed the ticket to storage.
Only then can it show green. A crash can happen between those two steps.

### One engine, separate worlds

The [Android app](docs/scanner.md) uses Room and Android Keystore. The [simulator](docs/simulator.md)
runs the same Java engine on the JVM. Both record decisions locally for each scanner.

The [organizer](docs/organizer.md) runs separately on a private computer. It shares the record formats and
signature checks, then applies independent rules to reconcile journals. It cannot authorize an admission.

![Android emulator screens showing the volunteer’s scanner workflow](docs/images/app-on-emulators.png)

| Simulator · Forged handover | Organizer · Conflicting journals |
|---|---|
| ![A scanner refuses a handover signed by the wrong device](docs/images/forged-code-refused.png) | ![The organizer flags contradictory evidence in submitted journals](docs/images/records-contradict.png) |

## What was checked

[CI](https://github.com/rishika150/SplitTheLine/actions/workflows/ci.yml) · [v0.1.0 release checks](https://github.com/rishika150/SplitTheLine/actions/runs/52819904131) · [Run the tests](docs/testing.md)

| Check | Evidence |
|---|---|
| Exclusive ownership and duplicate prevention | 10,000 generated sequences of 50 commands across 3–20 devices. A separate model checked every step. Safety checks that do not rely on the model caught three deliberately unsafe designs. |
| Crash recovery | Tests killed processes before and after commits on the JVM and Android emulators, then checked the recovered state. |
| Interoperability | Independent Python and OpenSSL fixtures verified the record formats. A shared command history produced matching decisions on Android and the JVM. |
| Offline handover | Three emulators transferred a lane from A to E to F with a lost receipt and process restarts. |
| Reconciliation | Five shuffled runs over a 100,000-ticket event, with 10% of journal entries repeated, matched an independent account. |

Missing evidence keeps the event incomplete. Repeating identical evidence leaves the result unchanged.
New contradictory evidence can reopen a concluded event. The organizer retains both records for investigation.

### Local benchmarks

| Workload | Result |
|---|---|
| 400 simulator scans with 20 concurrent virtual visitors | **11.1 ms p95** |
| Reconcile 92,239 journal entries across 800 lanes | **425 ms** on the first run, **179–248 ms** on subsequent runs |

These synthetic workloads ran on one Apple M5 with 24 GB of memory. They exclude physical camera scanning
and public network latency. [Methodology and full results](docs/benchmarks.md)

## What this does not show

- **Real devices.** Camera performance under glare, hardware key storage and decision times need a [physical phone trial](docs/phone-trial.md).
- **Power loss.** The crash tests terminate a process. They cannot establish what survives a power cut.
- **Storage rollback.** Restoring an older database can allow a second admission. The organizer can detect the conflict only if both histories arrive and differ.
- **Identity and entry.** A valid copied ticket can be used first. The signature authenticates the ticket. Volunteers still have to check the holder and control physical entry.

## Where things are

| Module | Contents |
|---|---|
| `core` | Java admission rules, signed records and scanner state transitions. No runtime dependencies |
| `sqlite-store` | Per-scanner SQLite persistence for simulation and testing |
| `scanner` | The Android app, in Kotlin: camera, screens, Room and Android Keystore around `core` |
| `qr` | Binary QR encoding and decoding |
| `evidence`, `reconciliation` | Journal import, independent reconciliation and conflict detection |
| `simulator`, `server` | Scanner orchestration, failure injection, replay and the HTTP API |
| `organizer` | Private event management service backed by PostgreSQL |
| `web` | React and TypeScript interfaces for the simulator and organizer |
| `verification` | Model-based tests, fault injection, concurrency, crash recovery, load tests and emulator trials |

## Documents

| To | Read |
|---|---|
| Understand the system | [Architecture](docs/architecture.md), [Handover](docs/handover.md), [Record formats](docs/protocol.md), [Threat model](docs/threat-model.md) |
| Explore design decisions | [Release before displaying the grant](docs/decisions/1-give-up-before-you-show.md), [One engine](docs/decisions/2-one-engine-everywhere.md), [The server only observes](docs/decisions/3-the-server-only-observes.md) |
| Run it | [Demonstration](docs/demonstration.md), [Deployment](docs/deployment.md), [Organizer](docs/organizer.md), [Scanner app](docs/scanner.md) |
| Review the release | [Release notes for v0.1.0](docs/releases/v0.1.0.md) |
| Verify the results | [Testing](docs/testing.md), [Measurements](docs/benchmarks.md), [Physical phone trial](docs/phone-trial.md) |
| Develop locally | [Simulator and its API](docs/simulator.md), [Web page](docs/web.md), [Third-party software](THIRD_PARTY.md) |

## License

The code and documents of this project are under the [MIT License](LICENSE). Copyright (c) 2026 Rishika Sharan.

Third-party software keeps its own terms. The fonts in this repository, Space Grotesk and Plus Jakarta Sans, are under the
SIL Open Font License 1.1, and the Gradle wrapper is under the Apache License 2.0. [Third-party software](THIRD_PARTY.md)
lists everything that is used and what ships.

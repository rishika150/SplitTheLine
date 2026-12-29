# Split the Line

Can a volunteer hand over a ticket queue to another phone, with no network, without a copied ticket
being admitted twice?

This repository has the engine that decides it, a simulator in which six scanners run that engine,
lose messages and are restarted, an Android app for the phone at the door, and a service for the organizer, who
plans the event and works out afterwards what happened. On a web page all of the simulated scanners can be tried,
and a guided story shows what happens when a receipt goes missing. The same engine runs in the simulator and in the
app. The app has run on emulators, and not yet on real phones.

## Run the checks

You need JDK 21, and no Android SDK or Docker. Only the web page needs Node, and only the scanner app needs
an Android SDK. Without one, Gradle leaves the app out and builds the rest.

```sh
./gradlew clean test
```

The first run downloads Gradle, checked against a pinned SHA-256, and the libraries from Maven Central.
After that, add `--offline` to run without a network. Test reports are written to each module's
`build/reports/tests`, and QR images to `verification/build/qr`.

The larger generated workload takes a few minutes and writes its counts to
`verification/build/workload`:

```sh
./gradlew :verification:workload
```

`-Psequences=` and `-Pseed=` choose how many sequences to run and where to start. A seed always gives
the same commands. A failing one is shortened and printed.

## Run the simulator

```sh
./gradlew :server:bootRun
```

This task switches on the `demo` profile. The built jar does not, and serves nothing until it is given
`--spring.profiles.active=demo`. The simulator listens on `http://127.0.0.1:8080`. With Node 22.22.2 or
later, start the page in a second terminal and open `http://127.0.0.1:5173`:

```sh
cd web
npm ci
npm run dev
```

The page opens with two offline scanners and one ticket. Admit it, hand the lane over to the spare, and try
copies of the ticket at both. Then choose a failure, and the moment for it, and see what is still safe, who can
still admit, and what can still be done. "Whole entrance" has all six scanners, every lane and ticket, a second
handover, and forged records that the engine has to refuse.

From there, the guided story plays an offline handover in nine milestones and asks what a scanner should do
when the receipt for it never comes. The same story can be seen as the observer, as either scanner and as
the server, each with only what it can know. [The web page](docs/web.md) describes the board, the story, the
perspectives and playback.

[Recorded demonstrations](docs/web.md#without-a-simulator) show what cannot be done live, such as unsafe
designs and failing storage. They were written down by the tests, and are labelled as recorded.

The simulator can also be used without the page. This creates a guided run and plays its first milestone:

```sh
curl -c cookies -H 'Content-Type: application/json' -d '{"mode":"GUIDED"}' \
  http://127.0.0.1:8080/v1/demo/runs
curl -b cookies -H 'Content-Type: application/json' -d '{"commandId":"milestone-1","expectedStep":0}' \
  http://127.0.0.1:8080/v1/demo/runs/RUN/guide/advance
```

[The simulator and its API](docs/simulator.md) describes the rest, with example responses that are
checked against the running server.

## Run the scanner app

With an Android SDK, `./gradlew :scanner:assembleDebug` builds the app. [The scanner app](docs/scanner.md)
describes how to set up phones for a made-up event, what a volunteer sees, and how a handover between emulators is
played through their screens and cameras.

## Run the organizer

```sh
./gradlew :organizer:runLocally
```

It brings a PostgreSQL of its own, without Docker. [The organizer](docs/organizer.md) describes the page that goes
with it, an event from its plan to its conclusion, and when the evidence of its phones adds up.

## What is here

| Module | Contents |
|---|---|
| `core` | Records, signatures, the rules of a handover, and `Scanner`, which carries out commands for one device. No dependencies. Compiled for Java 17 so that Android can use it |
| `sqlite-store` | Keeps one device's records in one SQLite file |
| `scanner` | The Android app, in Kotlin: camera, screens, Room and Android Keystore around the same engine |
| `qr` | Exact bytes to QR symbols and back, with ZXing. Shared by the app and the computer |
| `evidence` | What phones hand in: signed batches of their journal, with refused scans |
| `reconciliation` | Works out from the journals whether an event adds up, and what stands in the way. No dependencies |
| `organizer` | The organizer's service, with Spring Boot and PostgreSQL. It shares nothing with the public simulator |
| `organizer-fixture` | Made-up events and phones without a phone, for trying things and for tests |
| `simulator` | Six virtual scanners, each with the real engine and a database of its own, the messages between them, failures, perspectives and the guided story |
| `server` | The simulator over HTTP, with Spring Boot |
| `web` | The page, in React and TypeScript. It shows what the server answers and decides nothing about tickets |
| `verification` | Scenario, fault, concurrency, process-kill and generated tests on real database files, and the QR checks |

Inside `core`, `splittheline.core` holds the records and their encodings, and
`splittheline.core.scanner` holds the engine. A platform supplies four things: a `ScannerStore`, a
`RecordSigner`, a `NonceSource` and a `FailureLog`.

```java
Scanner scanner = Scanner.open(store, signer, NonceSource.secure(), failureLog);
Decision decision = scanner.execute(new Command.Admit(ticket));
if (decision.admits()) { ... }      // committed, and only then
LocalSnapshot view = scanner.snapshot();   // this device's own records, nothing else
```

- [How a group changes hands](docs/handover.md): the rules, what cannot be undone, what happens when a
  step fails, and the limits.
- [Record formats](docs/protocol.md): every field of every record.
- [The simulator and its API](docs/simulator.md): runs, perspectives, commands and limits.
- [The scanner app](docs/scanner.md): what a volunteer sees, setting up phones, storage and keys, tests and
  what is still open.
- [The organizer](docs/organizer.md): events, evidence, reconciliation, incidents, access and limits.
- [The web page](docs/web.md): the scanner board, the whole entrance, the guided story, recorded
  demonstrations, accessibility and its tests.

## What the checks show

- **Records.** Records written with Python and signed with OpenSSL are read, verified and hashed to the
  same values. Each record is rejected in place of any other, and after any changed, missing or extra
  byte. A grant is 107 bytes unsigned and a two-hop chain at most 361.
- **Handover.** Lost grants, lost receipts, restarts, repeated and misdirected messages, onward
  handover, short last groups and closing are played out between real engines with separate databases.
- **Generated sequences.** 10,000 sequences of 50 commands, for events of 3 to 20 devices, agree step by
  step with a separate model that works on plain sets. At most one holder per group, one admission per
  ticket and no forgotten ticket are checked separately from what the devices report. Three unsafe
  designs are run the same way to show that the checks notice them.
- **Storage.** Every command was killed on either side of its commit, in a separate process, and
  recovered. Refused writes, a full disk and commits with an unknown outcome never look like success.
  Several connections compete for the same tickets and groups, with no lock in Java between them.
- **Simulator.** The guided story is played by real scanners, and is compared with what was expected of
  them after every milestone. Runs with different keys come to the same result. No perspective contains
  anything that its owner has no evidence for, in the response itself. Repeated, conflicting, outdated
  and simultaneous commands are told apart over real HTTP. Whether a group has stopped for good is compared
  with what the scanners can still do, for 30 failures in each of two handovers and in random histories.
  Seventeen kinds of forged records are shown to every scanner at every point of a handover, and change nothing.
- **Web page.** In Chromium and WebKit, against the real simulator: the scanner board with every one of
  those 30 failures, the whole entrance, every forgery, the whole story, the four perspectives, playback at three speeds, interruptions,
  lost answers, two tabs, use by keyboard, and pages from 320 to 1440 pixels. What is painted is checked
  every 40 ms of every transition for contradictions.
- **QR transport.** Chains of up to 361 bytes come back byte for byte from a PNG at error correction
  Q. The largest needs QR version 17, which is 85 modules wide. ZXing's detector cannot read about 1%
  of random payloads of this size as first drawn (112 of 12,000 sampled), and never returned wrong
  bytes. Drawing the same bytes with a different standard QR mask fixed every case, so a sender should
  check its own symbol before showing it. Other readers may behave differently.

- **Scanner app.** On emulators with Android 10 and 17, Room and Android Keystore keys come to the same account
  of one long history as SQLite and Java keys, line by line. Every command of a handover was killed on either side
  of its commit. A lane went from A to E to F through the screens and cameras of three emulators, with a lost
  receipt, killed apps and a phone that was switched off. The JVM then opened the three databases and verified
  every signature in them.

- **Reconciliation.** Any part of the evidence of 40 random honest events was called incomplete, and never
  contradictory. 100,000 tickets in 800 lanes agreed with a separate account in five shuffled runs. Late, repeated
  and missing uploads end in the same result as complete ones, and two histories of one phone never do.
- **Organizer.** Over real connections to a real PostgreSQL: simultaneous requests, restarts, forged evidence, and
  other people's events. An event was played from its plan to its conclusion with the page in a browser and two
  emulators, which saved their evidence as files.

## What they do not show

- The app has not run on a real phone. An emulator's camera sees a perfect picture, which is not evidence that a
  phone can read a code from another phone's screen. Speed and secure hardware are open for the same reason.
- Killing a process is not a power cut. On macOS, SQLite's `synchronous=FULL` uses `fsync`, which does
  not force the drive to empty its own cache.
- Generated tests cover many cases inside their bounds. They are not a proof.

The [limits](docs/handover.md#limits) of the design itself matter too. A copied ticket that arrives
first gets in, and a device cannot tell that its storage was replaced by an older copy. The organizer can tell
afterwards, but only if both histories arrive and differ.

## Third-party software

| Component | Use | License |
|---|---|---|
| Gradle wrapper | Build | Apache-2.0 |
| SQLite JDBC, including SQLite | `sqlite-store` | Apache-2.0, public domain |
| Spring Boot, Spring Framework | `server`, `organizer` | Apache-2.0 |
| Spring Security, Flyway, HikariCP | `organizer` | Apache-2.0 |
| PostgreSQL JDBC driver | `organizer` | BSD-2-Clause |
| PostgreSQL 18, as packaged by zonky.io | Tests of `organizer`, and running it on one computer | PostgreSQL License, Apache-2.0 |
| Tomcat, Jackson, SnakeYAML, Micrometer, Log4j API, JSpecify, Commons Logging | `server`, `organizer`, through Spring Boot | Apache-2.0 |
| SLF4J | `server`, through Spring Boot | MIT |
| Logback | `server`, through Spring Boot | EPL-2.0 or LGPL-2.1 |
| Jakarta Annotations | `server`, through Spring Boot | EPL-2.0 or GPL-2.0 with the Classpath Exception |
| JUnit | Tests | EPL-2.0 |
| ZXing core | `qr`, and with it `scanner`, `organizer` and `organizer-fixture` | Apache-2.0 |
| AndroidX: Activity, CameraX, Compose, Lifecycle, Room | `scanner` | Apache-2.0 |
| Kotlin and its coroutines | `scanner` | Apache-2.0 |
| Media3, Guava, Dagger, AutoValue, Jakarta Inject, JSpecify, Error Prone, J2ObjC and FindBugs annotations | `scanner`, through CameraX | Apache-2.0 |
| Checker Framework qualifiers | `scanner`, through Guava | MIT |
| Android Gradle plugin, KSP | Build of `scanner` | Apache-2.0 |
| AndroidX Test, JUnit 4 | Tests of `scanner` | Apache-2.0, EPL-1.0 |
| React | `web` | MIT |
| Plus Jakarta Sans, from Fontsource | `web`, and as a TTF in `scanner` | OFL-1.1 |
| Space Grotesk Bold | `web`, `scanner` | OFL-1.1 |
| Vite, Vitest, Testing Library, jsdom, ESLint, typescript-eslint | Build and tests of `web` | MIT |
| TypeScript, Playwright | Build and tests of `web` | Apache-2.0 |
| axe-core | Tests of `web` | MPL-2.0 |

The built page contains `licenses.md` with the full licences of Plus Jakarta Sans and of React, and
`fonts/SpaceGrotesk-OFL.txt` with the one of Space Grotesk. The app has the licences of both fonts in
`assets/licenses`.

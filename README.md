# Split the Line

Can a volunteer hand over a ticket queue to another phone, with no network, without a copied ticket
being admitted twice?

This repository has the engine that decides it, and a simulator in which six scanners run that engine,
lose messages and are restarted. It runs on the JVM. There is no scanner app and no web page yet.

## Run the checks

You need JDK 21. No Android SDK, Docker or Node is required.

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
`--spring.profiles.active=demo`. The simulator listens on `http://127.0.0.1:8080` and has no page of its
own. This creates a guided run and plays its
first milestone:

```sh
curl -c cookies -H 'Content-Type: application/json' -d '{"mode":"GUIDED"}' \
  http://127.0.0.1:8080/v1/demo/runs
curl -b cookies -H 'Content-Type: application/json' -d '{"commandId":"milestone-1","expectedStep":0}' \
  http://127.0.0.1:8080/v1/demo/runs/RUN/guide/advance
```

[The simulator and its API](docs/simulator.md) describes the rest, with example responses that are
checked against the running server.

## What is here

| Module | Contents |
|---|---|
| `core` | Records, signatures, the rules of a handover, and `Scanner`, which carries out commands for one device. No dependencies. Compiled for Java 17 so that Android can use it |
| `sqlite-store` | Keeps one device's records in one SQLite file |
| `simulator` | Six virtual scanners, each with the real engine and a database of its own, the messages between them, failures, perspectives and the guided story |
| `server` | The simulator over HTTP, with Spring Boot |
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
  and simultaneous commands are told apart over real HTTP.
- **QR transport.** Chains of up to 361 bytes come back byte for byte from a PNG at error correction
  Q. The largest needs QR version 17, which is 85 modules wide. ZXing's detector cannot read about 1%
  of random payloads of this size as first drawn (112 of 12,000 sampled), and never returned wrong
  bytes. Drawing the same bytes with a different standard QR mask fixed every case, so a sender should
  check its own symbol before showing it. Other readers may behave differently.

## What they do not show

- Nothing has run on Android. Keystore signing, Room and the bundled barcode reader are untested.
- Decoding a generated image is not evidence that a phone camera can read it from a screen.
- Killing a process is not a power cut. On macOS, SQLite's `synchronous=FULL` uses `fsync`, which does
  not force the drive to empty its own cache.
- Generated tests cover many cases inside their bounds. They are not a proof.

The [limits](docs/handover.md#limits) of the design itself matter too. A copied ticket that arrives
first gets in, and a device cannot tell that its storage was replaced by an older copy.

## Third-party software

| Component | Use | License |
|---|---|---|
| Gradle wrapper | Build | Apache-2.0 |
| SQLite JDBC, including SQLite | `sqlite-store` | Apache-2.0, public domain |
| Spring Boot, Spring Framework | `server` | Apache-2.0 |
| Tomcat, Jackson, SnakeYAML, Micrometer, Log4j API, JSpecify, Commons Logging | `server`, through Spring Boot | Apache-2.0 |
| SLF4J | `server`, through Spring Boot | MIT |
| Logback | `server`, through Spring Boot | EPL-2.0 or LGPL-2.1 |
| Jakarta Annotations | `server`, through Spring Boot | EPL-2.0 or GPL-2.0 with the Classpath Exception |
| JUnit | Tests | EPL-2.0 |
| ZXing core | Tests | Apache-2.0 |

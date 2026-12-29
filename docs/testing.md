# Testing

## Run it

"Takes" is what it took on the computer of [the measurements](benchmarks.md).

| What | Command | Needs | Takes |
|---|---|---|---|
| Engine, storage, simulator, services | `./gradlew test` | JDK 21 | 1 to 3 minutes |
| Pages, without a browser | `npm ci && npm run typecheck && npm run lint && npm test` in `web` | Node 22.22.2 | 20 s |
| Simulator in Chromium and WebKit | `npx playwright install chromium webkit`, then `npm run e2e` in `web` | both | 5 minutes |
| Organizer in Chromium and WebKit | `npm run organizer:e2e` in `web` | both | 45 s |
| 10,000 generated sequences | `./gradlew :verification:workload` | JDK 21 | some minutes |
| App, on the computer | `./gradlew :scanner:testDebugUnitTest :scanner:lintDebug` | Android SDK | 1 minute |
| App, on a phone or emulator | `./gradlew :scanner:connectedDebugAndroidTest` | the same | 2 minutes |
| A to E to F between emulators | [`handover.py`](../verification/emulators/handover.py) | 6 GB of free memory | 9 to 11 minutes |
| An event with the organizer and two emulators | [`organizer.py`](../verification/emulators/organizer.py) | the same | 5 minutes |
| The containers | `deploy/check.sh`, after starting both | Docker | 2 s |
| Many visitors at once | `python3 verification/load/demo.py` | a running simulator | 40 s |
| Libraries: known vulnerabilities and licences | `python3 verification/dependencies/check.py` | a network | 10 s |

`E2E_URL=http://127.0.0.1:8180 npm run e2e` tests the containers of `compose.demo.yaml` instead. They need higher limits
for that: `DEMO_RUNS=500` and `DEMO_CREATIONS_PER_MINUTE=1000`.

The organizer's containers can be tested in the same way while they are new. This makes an account and events in them, so
remove them afterwards with `docker compose down -v`:

```sh
mkdir -p build/organizer-e2e/keys && docker compose cp organizer:/data/keys/setup-code.txt build/organizer-e2e/keys/
```
```sh
cd web && E2E_KEEP=1 E2E_URL=http://127.0.0.1:8190 npm run organizer:e2e
```

`-Psequences=` and `-Pseed=` choose how many generated sequences to run and where to begin. A seed always gives the same
commands, and a failing one is shortened and printed.

## The twelve scenarios

| | What is done | Where it can be seen | Checked in |
|---|---|---|---|
| S01 | A copied ticket at two phones, then again at the first | Board | `HandoverScenarioTest`, `GuidedScenario` |
| S02 | Only one of two lanes is handed over | Story, step 3 | the same |
| S03 | The receipt is lost, and A is restarted | Story, steps 5 to 8 | the same |
| S04 | The handover code is lost | Board, "Nobody reads it" | `HandoverScenarioTest`, `MessageLossTest` |
| S05 | A scan and a handover in both orders, and at the same moment | Whole entrance, in both orders | `ConcurrencyTest` |
| S06 | A ticket is used, then the old code is shown again | Story, step 7 | `HandoverScenarioTest` |
| S07 | From A to E to F, and what is no longer possible then | Whole entrance | `HandoverScenarioTest`. A third handover needs a third spare, so only the test tries it |
| S08 | Records that are forged, changed, or of another event | Whole entrance, 17 kinds | `ForgeryTest`, `HostileMessageTest` |
| S09 | Evidence that is late, in another order, repeated or incomplete | Whole entrance, story, step 9 | `PerspectiveTest`, `EvidenceTest`, `ReconciliationTest` |
| S10 | The only phone with a lane is lost | Board, "Lost for good" | `AvailabilityTest` |
| S11 | Storage fails, the process is killed around a commit | Recorded demonstrations | `FaultTest`, `ProcessKillTest`, and on Android `RoomScannerStoreTest`, `ProcessKillTest` |
| S12 | One phone has two histories | Recorded demonstrations | `RecordedDemonstrationsTest`, `ReconciliationTest`, `EvidenceTest` |

## What the checks show

- **Records.** Records written with Python and signed with OpenSSL are read, verified and hashed to the same values.
  Each record is rejected in place of any other, and after any changed, missing or extra byte.
- **Generated sequences.** They are compared after every command with a separate model that works on plain sets. One
  holder for each lane, one admission for each ticket and no forgotten ticket are checked apart from what the devices
  say. Three unsafe designs run the same way, to show that the checks notice them.
- **Storage.** Every command was killed on either side of its commit, in a process of its own, and recovered. Refused
  writes, a full disk and commits with an unknown outcome never look like success. Several connections compete for the
  same tickets, with no lock in Java between them.
- **Simulator.** The story is played by real scanners and compared after every step. No perspective contains anything
  that its owner has no evidence for, in the response itself. Whether a lane has stopped for good is compared with what
  the scanners can still do, for 30 failures in each of two handovers and in random histories.
- **Page.** What is painted is checked every 40 ms of every transition for contradictions. Any complaint of the browser
  fails a test, so the content security policy is checked as well.
- **QR codes.** The largest chain has 361 bytes and needs version 17. ZXing cannot find about 1 in 100 random symbols of
  this size as first drawn. It never returned wrong bytes. A sender therefore reads its own symbol before showing it and
  draws it with another mask if needed, and a reader looks a second time at half the size.
- **App.** Room and the Android Keystore come to the same account of one long history as SQLite and Java keys, line by
  line, on Android 10 and 17.
- **Evidence.** Three things are kept apart. The *same* evidence in another order, or more than once, gives the same result.
  *Missing* evidence leaves the event incomplete: any part of the evidence of 40 random honest events was incomplete, and
  never contradictory. *New* evidence that disagrees changes the result to contradictory, keeps both records, and ends a
  conclusion that had been made before.
- **Organizer.** Over real connections to a real PostgreSQL: simultaneous requests, restarts, forged evidence, evidence
  after the conclusion, and other people's events at every address.

## What they do not show

Generated tests cover many cases inside their bounds and are no proof. Emulators are not phones. Playwright's WebKit is
the engine of Safari and not Safari. No screen reader was used, and nobody from outside has tried the pages. The CI
workflows have been checked for mistakes, and have never run.

## Continuous integration

[`ci.yml`](../.github/workflows/ci.yml) runs for every change: tests, types, lint, a selection of browser tests, the app
with and without an SDK, the containers, and a search for secrets. [`release.yml`](../.github/workflows/release.yml) is
started by hand before a version is tagged, and runs the long ones. Neither publishes anything.

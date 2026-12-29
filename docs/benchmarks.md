# Measurements

There are three kinds of numbers here, and they must not be mixed up:

| Kind | What it can show | Taken |
|---|---|---|
| **Local and synthetic**: programs instead of visitors, made-up events, one computer | That the limits hold, and whether something became slower | Yes |
| **Emulator**: the app on a simulated phone, with this computer's processor and disk | That the app and its measurement work | Yes |
| **Physical phones** | How long a volunteer waits, and whether the camera is good enough | **No, not one** |

The first two were measured on 30 December 2026 on an Apple M5 with 10 cores and 24 GB of memory, macOS 26.5.1, OpenJDK 21.0.11, Docker
29.6.1. Everything ran on this one computer, and nothing here says how fast a phone, a hosted server or an entrance is. Other
containers were running on it and were idle.

```sh
docker compose -f compose.demo.yaml up -d --build --wait
verification/load/benchmarks.sh
```

It writes what it finds to `build/benchmarks`. The script was run three times, with a fresh start of the simulator before
each. Every number below is the highest of the three.

## Local and synthetic: the public simulator with 20 visitors at once

Each visitor plays the whole story and then admits 20 tickets in a second run, with up to two seconds between two
commands. That takes up all 40 places there are. The simulator had been started just before, so its code was not yet
warm. It may use 768 MB, and every request goes through the page server.

| | Count | p50 | p95 | Worst | Target for p95 |
|---|---|---|---|---|---|
| Create a run: six new scanners, keys and databases | 40 | 154.6 ms | 289.8 ms | 290.1 ms | |
| Play a milestone, up to 14 actions | 180 | 7.0 ms | 92.8 ms | 98.2 ms | 300 ms |
| Scan a ticket | 400 | 5.4 ms | 9.8 ms | 70.2 ms | 300 ms |
| Read the observer's view | 180 | 1.7 ms | 48.0 ms | 51.6 ms | |
| Remove a run | 40 | 11.3 ms | 14.3 ms | 14.6 ms | |

All 20 stories ended with the same two admissions and none twice, and nobody could open somebody else's run. With all
places taken, the service used 300 MB of memory, 41 MB of storage and 736 open files. Afterwards no run was left on disk.

When a program without cookies had taken every place, a visitor who was already there went on as before. New ones were
turned away with `TOO_MANY_RUNS`, and got in after the time that an abandoned run is kept.

## Local and synthetic: reconciliation of a large event

100,000 tickets of which 92,019 were admitted, 800 lanes, 18 scanners, 2 spares, 40 handovers, 92,239 journal entries.
In each of the five runs a tenth of the entries came twice and all were shuffled.

| | Result | Target |
|---|---|---|
| Agrees with a separate account of who admitted what and who has which lane | 5 of 5 | 5 of 5 |
| Time for one run, the first and then the others | 392 ms, then 161 to 205 ms | to be reported |
| Heap at most, with the evidence itself and garbage | 301 MB | to be reported |

Signing and storing all 100,000 tickets of such an event in PostgreSQL took 2.2 s. Showing it then took 35 ms.

## Emulator: a decision on Android

From the bytes of a ticket to the answer that may be shown: verifying the signature, one durable transaction with Room,
and reading the new state. 1,000 different tickets after 100 to warm up. The camera is not part of it.

| | p50 | p95 | Worst | Target for p95 |
|---|---|---|---|---|
| Emulator with Android 10 | 5.7 ms | 7.6 ms | 29.6 ms | |
| Emulator with Android 17 | 2.7 ms | 3.8 ms | 35.3 ms | |
| A real phone | **not measured** | | | 150 ms |

One run each. An emulator uses this computer's processor and disk, so this says nothing about any phone.
[The trial](phone-trial.md) says how to take it on a phone.

## Not measured

Reading codes with a real camera, a hosted server with visitors from outside, and many tickets a minute at a door.

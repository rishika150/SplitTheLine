# The scanner app

An Android app for the phone at the door. It reads a ticket with the camera and gives one instruction. It uses
the same engine as the simulator, from `core`, and works without any network. The app does not have the
permission to use one.

It has run on emulators only. What that leaves open is [at the end](#what-has-not-been-shown).

## Build it

The app is part of the Gradle build if an Android SDK is found, through `sdk.dir` in `local.properties` or
through `ANDROID_HOME`. Without one, everything else still builds. It needs platform 37.0 and build tools 36.0.0,
and runs on Android 10 and later.

```sh
./gradlew :scanner:assembleDebug
```

`:scanner:assembleTrial` builds it as it would be released, signed with this computer's debug key, for
[the trial with real phones](phone-trial.md). `:scanner:assembleRelease` leaves it unsigned. The key for a real release has
to be made and kept by whoever publishes the app, and is not part of this repository. The app is about 33 MB, because
it brings camera libraries for four kinds of processors and is not shrunk.

## Set up phones for a made-up event

[The organizer](organizer.md) makes events for phones. For trying the app alone, `organizer-fixture` is enough. It is
a program for the computer, which makes an event with new keys, and forgets the issuer's key when it ends.

1. Give each phone a screen lock, install the app and open it. The phone makes its key and shows a code with
   the public half.
2. Take a picture of each of these codes and make the event. The phones are called by their letters. A to D
   are scanners with two lanes each, E and F are spares.

   ```sh
   ./gradlew :organizer-fixture:installDist
   organizer-fixture/build/install/organizer-fixture/bin/organizer-fixture my-event 1-5,126-150 A=a.png E=e.png F=f.png
   ```

3. Open `my-event/index.html`. Scan the event code with each phone, and compare the numbers on both screens. They
   cover the whole event, with its keys and lanes.
4. Scan the opening code. From then on the phones need nothing but each other.

A letter without a phone gets a key that nobody has. Its lanes exist, and nobody can admit to them.

An event with many phones and lanes does not fit into one code. The organizer's page then offers it as a file, and
"Open an event file" reads it. After joining, the phone shows a code that proves to the organizer that it is ready.

A phone belongs to one event. For another one, clear the app's data in Android's settings. That deletes the key
as well, so the phone cannot join the earlier event again.

## At the door

| Shape and color | Says | When |
|---|---|---|
| Check, green | Admit 145 | The engine admitted it, and the commit has returned |
| Cross, pink | Already used | It was admitted here, or before the lane came here |
| Signpost, blue | Go to Blue 02 | Another phone has the lane, or this one gave it away. It names the sign, because no phone can know who has the lane now |
| Question mark, orange | Cannot verify | Not genuine, or for another event. Nothing that it claims is repeated |
| Stop sign, white with a red edge | Stop scanning | Storage failed, or the event is not open here. It stays until somebody dismisses it |

Green is an instruction to let one person in. What the phone records is that the ticket is used, and not that anybody
went through. A volunteer has to watch that only one does.

One ticket gives one answer. Nothing else is read until the ticket has been out of view for 0.8 seconds, and an
answer stays for at least 1.5 seconds. So a copy right behind the first ticket is scanned on its own, and is
refused. "Next ticket" is faster, but the same code still has to leave the picture first. That also holds when the
page changes: an opening code that was just accepted is not taken for a ticket.

Only what is visible on the screen is read. A code beside the visible part of the picture does not count.

## Handing a lane over

| Phone | Does | Shows |
|---|---|---|
| E | Lanes, "Take over a lane", chooses the lane and the phone that has it | A request |
| A | Opens the lane, "Give this lane to a spare", scans the request, confirms, and unlocks the phone | The handover code |
| E | Scans the handover code | A receipt. E admits from now on |
| A | Scans the receipt | That E has it. Nothing else changes |

Before A confirms, it shows the letter of the other phone, how many tickets are used and how often the lane can
still move. Until then nothing has happened. Afterwards nothing can be undone.

Which page comes next follows from the stored records alone. A phone that was switched off in the middle shows
the same code again, byte for byte. If the receipt never comes, A stays locked and E goes on.

## Finishing the event

"About this phone" has two buttons.

- **Finish the event** ends it on this phone, after a warning and the phone's own lock. The phone signs the end of its
  journal and admits no more tickets. A lane that is still here ends with it. A phone that waits for a lane cannot
  finish, because the handover code may still be on its way. It says so, and can hand in what it has.
- **Hand in the evidence** works at any time. The phone signs its journal and the scans that it has refused. If that
  is short enough it shows it as a code. Otherwise, and always, it saves it as a file, through the system's own dialog
  and to a place that the person chooses.

Nothing leaves the phone by itself. The app still has no permission to use a network, so somebody has to carry the
file to the organizer's computer.

## How it is built

| Part | What it does |
|---|---|
| `Station` | The engine, the store and the key. One thread, one command at a time |
| `store` | The engine's `ScannerStore` with Room, on Android's own SQLite |
| `keys` | A P-256 key in the Android Keystore, which signs and never leaves it |
| `camera` | CameraX, and `CodeGate`, which makes single decisions out of a stream of pictures |
| `Desk`, `ui`, `text` | What is on the screen. None of it decides about a ticket |
| `qr` | A module of its own, shared with the computer: raw bytes to QR symbols and back, with ZXing |

**Storage.** Tables and rules are the same as in the JVM's store, so either can open the other's file. Rules
that Room cannot declare are triggers. Three things differ from what Android and Room do by themselves:

- Phones differ in how carefully they write with WAL. `synchronous` is set to `FULL`, and every write transaction
  asks SQLite what applies before it does anything.
- Android deletes a database that it finds damaged. The phone would then look new, and could join the running
  event again with all its lanes unused. Here the file stays as it is, and the phone stops.
- After a failed commit the database is closed and opened again before anything is read. Any commit that raises an
  error counts as uncertain, and an uncertain commit never admits.

**Refused scans** are in a second database. They are only of interest afterwards, so nothing that goes wrong there can
stop the door or touch the records that decide about tickets. A ticket that is not genuine leaves only the reason, and
nothing of what it claimed.

**The key** is not tied to the screen lock. Android would destroy it if somebody removed the lock, and every
lane of that phone would be stuck. Instead the app refuses to work without a screen lock, and asks for it before a
lane is given away and after two minutes without use.

**When the phone starts** it replays its journal and verifies every signature. It stops if the records do not add
up, if they are gone although the key is there, or if the key is gone. If it had admitted somebody before, it shows
the last ticket for the supervisor, because nobody can tell whether that green screen was seen.

**ZXing** reads the codes. It is open source, needs no network and sends nothing. ML Kit would be the
alternative if real cameras turn out to be too slow with it. The app would then have to accept Google's terms and
its usage metrics.

## Tests

```sh
./gradlew :scanner:testDebugUnitTest :scanner:lintDebug    # on the computer
./gradlew :scanner:connectedDebugAndroidTest               # on a connected emulator or phone
```

The tests on the device use databases and keys of their own. They cover:

- The records written with Python and OpenSSL, and one long history that the JVM and Android have to describe
  in the same 89 lines, each with its own storage and keys.
- Keystore signatures, the database rules, failed commits, a full disk, damaged and missing files.
- A real process that is killed before and after the commit of each command of a handover.
- Volunteers with three phones, the screens with a screen reader's eyes, and the largest text size.

`verification/emulators/handover.py` plays the whole handover from A to E to F between emulators. Whatever one shows
is photographed and held in front of the other one's camera. It kills the app, switches phones off and loses a
receipt. Then the engine of the JVM opens the databases of the three phones and verifies them:

```sh
./gradlew :scanner:assembleDebug :organizer-fixture:installDist
python3 verification/emulators/handover.py
./gradlew :verification:phoneRecords
```

It needs the image `system-images;android-37.0;google_apis_playstore;arm64-v8a` and about 6 GB of free memory,
because two emulators run at the same time.

## What has not been shown

- **A real camera.** An emulator's camera sees a perfect picture. Reading a dense code from another phone's
  screen, with glare, movement and little light, is a different matter, and has not been tried.
- **Speed on a phone.** No time that an emulator needs says anything about it. [The trial](phone-trial.md) measures it.
- **Secure hardware.** Emulators keep their keys in software. The app shows which of the two a phone uses.
- **Loss of power.** Killing a process is not the same.
- **Radios.** The emulators were in airplane mode. Two phones in airplane mode have not been tried.

- **Handing in from a phone.** The file was saved and carried over on emulators, and not yet from a real phone.

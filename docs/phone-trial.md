# The trial with real phones

Everything about this app has been tried on emulators only. This is what real phones have to show, and how to find out.
**None of it has been done yet.** Write down what happens, and also what fails.

There are four parts. Each has an event of its own, so none depends on what another one has left behind, and each can be
passed or failed by itself.

| Part | Phones | Event | Answers |
|---|---|---|---|
| [1](#part-1-two-phones-one-handover) | 2 | 500 tickets, 1 scanner, 1 spare | Does one handover work without any network, with a lost receipt? |
| [2](#part-2-three-phones-two-handovers) | 3 | 500 tickets, 1 scanner, 2 spares | Does a lane go from A to B to C? |
| [3](#part-3-the-camera) | 2 or 3 | 750 tickets, 1 scanner, 1 or 2 spares | How often and how fast is a code read from another screen? |
| [4](#part-4-the-time-for-a-decision) | 1 or more | None | How long does a decision take, without the camera? |

The organizer calls the phones by letters: **A** is the scanner, **B** and **C** are the spares. A has every lane at the
start, and only a spare can take one over. So the original holder and two spares are needed for two handovers in a row.
With one scanner and 500 tickets the lanes are:

| Lane | Tickets | At the start |
|---|---|---|
| Blue 01 | 1 to 125 | A |
| Blue 02 | 126 to 250 | A |
| Blue 03 | 251 to 375 | A |
| Blue 04 | 376 to 500 | A |

The steps and answers below are what the app's own logic does with exactly these events. A test plays them,
[`PhoneTrialTest`](../scanner/src/androidTest/kotlin/splittheline/scanner/PhoneTrialTest.kt), but without a camera and on
an emulator. That is why they are known beforehand, and no evidence that a phone does it.

## Before each part

Needed are phones with Android 10 or later that may lose the app's data, each with a screen lock and a rear camera, and
a computer with an Android SDK and a USB cable. Different models tell more than the same one twice.

1. Build the app as it would be released and install it on each phone. It is signed with this computer's own debug key.

   ```sh
   ./gradlew :scanner:assembleTrial
   ```
   ```sh
   adb install scanner/build/outputs/apk/trial/scanner-trial.apk
   ```

2. If the phone was in an event before, clear the app's data in Android's settings. That makes a new phone of it.
3. Start [the organizer](organizer.md) and plan the event of the part. Leave "A lane can be handed over" at twice.
4. Register each phone by a picture of its code, seal the event, and let every phone scan the event code. **Compare the
   numbers on both screens.** Hand in the picture of each phone's code that proves it is ready, open the doors, and let
   every phone scan the opening code.
5. Print the tickets of the part, or open them on another screen.
6. **Switch on airplane mode on every phone**, and check that Wi-Fi, Bluetooth and mobile data are off. They stay off
   until the part is over.
7. Restart every phone, unlock it and open the app. It has to be ready to scan, with its lanes, and without a network.

Write down for each phone the maker, the model, the Android version and security patch, and what "About this phone" says
about where its key is kept.

## Part 1: two phones, one handover

**Tickets:** 1, 145, 146, 147. All but the first belong to Blue 02.

| | Do | Has to be |
|---|---|---|
| 1 | Show 145 to A, and then again | "Admit", then "Already used" |
| 2 | Show 145 to B | "Go to Blue 02" |
| 3 | B: "Take over a lane", Blue 02, phone A. A: opens Blue 02, "Give this lane to a spare", scans the request | A asks for a confirmation: 1 used, 124 left, once more |
| 4 | Confirm and unlock A. B does **not** scan the code yet. Show 146 to both | A: "Go to Blue 02". B: "Blue 02 is not here yet". Nobody admits |
| 5 | Force A to stop in Android's settings and open it again. Go back to Blue 02 | "Restarted", with 145 as the last ticket. Then the same handover code |
| 6 | B scans the code. A does **not** scan B's receipt | B: "Active on this phone", and a receipt |
| 7 | Show 145, 146 and 146 again to B | "Already used", "Admit", "Already used" |
| 8 | Show 146 and then 1 to A | "Go to Blue 02", then "Admit". It still has Blue 01 |
| 9 | B asks A for Blue 03 and opens "Scan the handover code" there. Show it A's code for **Blue 02** again | B goes to the page of Blue 02, with the same receipt. 146 is still "Already used" |
| 10 | A gives Blue 03 to B, and B scans that code | B has both lanes |
| 11 | A scans both receipts. Show 147 to A | "Given away, receipt saved", twice. 147: "Go to Blue 02" |
| 12 | "Finish the event" on both, and "Hand in the evidence" as a file | Both are finished |

Step 9 is the only way to read a code again that was accepted before. A lane that has arrived has no button for it.

Then copy the files to the computer and add them on the organizer's page, **B before A**. With B alone the event has to be
incomplete. With both it has to add up, with **3 tickets admitted, none twice, and 2 handovers**.

**Passed** if every line is as described, in one go and from the first restart on without any network. Anything else is a
failure, also if a second attempt works. This part says nothing about a second handover.

## Part 2: three phones, two handovers

**Tickets:** 145, 146, 147. All of them belong to Blue 02.

| | Do | Has to be |
|---|---|---|
| 1 | Show 145 to A | "Admit" |
| 2 | Hand Blue 02 from A to B. A does not scan the receipt | B: "Active on this phone", 1 used |
| 3 | Show 146 to B | "Admit" |
| 4 | C: "Take over a lane", Blue 02, phone **B**. B gives it away | B asks for a confirmation: 2 used, 123 left, and "cannot be handed over again" |
| 5 | C scans B's code | C: "Active on this phone", 2 used. It says that the lane stays there, and has no button to give it away |
| 6 | Show 145, 146 and 147 to C | "Already used", "Already used", "Admit" |
| 7 | Show 147 to B and to A | "Go to Blue 02", twice |
| 8 | B scans C's receipt. A scans B's, which B still shows | "Given away, receipt saved" on both |
| 9 | "Finish the event" and "Hand in the evidence" on all three | All are finished |

Add the files on the organizer's page in the order **C, B, A**. The event has to be incomplete until the last one, and
then add up, with **3 tickets admitted, none twice, and Blue 02 going through A, B and C**.

**Passed** if every line is as described, in one go and without any network. It does not replace part 1, which is about a
receipt that is lost for a while and an app that was stopped.

## Part 3: the camera

This is about reading codes, and not about lanes. It has an event of its own, because the preparation leaves requests
open on purpose. Its phones can never finish, and their app data is cleared afterwards.

**What is repeated.** A code that was accepted before can be read as often as anybody wants. Nothing is written then,
and the phone goes to the page of its lane every time. The app offers this only on the page of a lane that it still
waits for. That is what the open requests are for.

### 3a. Three phones, with the largest codes

A code for a second handover is the largest there is: about 360 bytes, 85 modules wide. **Event:** 750 tickets, 1 scanner,
2 spares, which makes six lanes.

1. Hand Blue 02 from A to B, and then from B to C.
2. Hand Blue 03 from A to C, and then from C to B.
3. B asks A for Blue 05, and C asks A for Blue 04. Nobody answers.

B now shows a large code for Blue 02, and C one for Blue 03.

| Direction | Code on the screen | Reader |
|---|---|---|
| C reads B | B, page of Blue 02 | C, page of Blue 04, "Scan the handover code" |
| B reads C | C, page of Blue 03 | B, page of Blue 05, "Scan the handover code" |

### 3b. Two phones, with smaller codes

Two phones cannot make the largest code, so this can only be a first impression. **Event:** 750 tickets, 1 scanner, 1 spare.
Hand Blue 02 from A to B. B asks A for Blue 03, and nobody answers. B then reads A's code for Blue 02 from the page of
Blue 03. For the other direction clear both phones, make a **new event** with their places exchanged, and do the same.

### Measuring

1. Hold the phones as people would, 15 to 25 cm apart. Film both screens with another device.
2. Begin with the code out of the reader's sight and its camera page open. Move the code into view.
3. The time runs from the first moment at which the whole code is in the camera's picture until the page of the lane
   appears. After three seconds without that the attempt has failed. Take the code away and go back for the next one.
4. 30 attempts in each direction in ordinary indoor light. Decide beforehand that these 30 count, and count all of them.
5. Then ten in each direction in dim light, and ten with a lamp reflected in the screen. Count them separately.

| | 3a: passed if | 3b |
|---|---|---|
| Ordinary light | At least 29 of 30 within three seconds, **in each direction** | Written down as "smaller code". It cannot pass the requirement |
| Wrong lane, wrong phone or wrong number of used tickets | Never, in any light | Never, in any light |
| Dim light, reflection | Written down. There is no target | Written down |

## Part 4: the time for a decision

Do this last. It puts the version for tests in place of the app, and the tests remove the app with its data at the end.

```sh
./gradlew :scanner:installDebug :scanner:installDebugAndroidTest
```
```sh
adb shell am instrument -w -e measure true -e class splittheline.scanner.ScanSpeedTest splittheline.scanner.test/androidx.test.runner.AndroidJUnitRunner
```

**Passed** if p95 of the 1,000 admissions is below 150 ms, on each phone by itself. The camera is not part of this number.
Afterwards run every other test on the phone with `./gradlew :scanner:connectedDebugAndroidTest`.

## What each set of phones can show

| | Two phones | Three phones |
|---|---|---|
| One handover offline, lost receipt, stopped app | Part 1 | Part 1 |
| Two handovers in a row | No | Part 2 |
| Smaller codes, both directions | 3b | 3b |
| The largest codes, both directions | No | 3a |
| Time for a decision | Part 4 | Part 4 |

With two phones the trial is passed as far as two phones go, if parts 1 and 4 are. The requirement for the camera and the
second handover stay open until parts 2 and 3a are passed.

## Do not

- Use real tickets, or real visitors.
- Pull the battery or force a phone off to test a loss of power. That can damage it, and one success would prove nothing.
- Report a result without the models, the light and the number of attempts.

## Results

No part has been done on a real phone.

| Date | Part | Phones | Light | Result | Attempts within three seconds, each direction | p95 | Notes |
|---|---|---|---|---|---|---|---|

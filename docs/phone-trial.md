# The trial with two phones

Everything about this app has been tried on emulators only. This is what two real phones have to show, and how. Write
down what happens, and also what fails. **Nothing below has been done yet.**

## What is needed

- Two phones with Android 10 or later that may lose the app's data afterwards, each with a screen lock and a rear
  camera. Two different models tell more than two of the same. A third one allows the second handover.
- A computer with an Android SDK, a USB cable, a room with ordinary light, and about 90 minutes.

## Prepare

1. Build the app as it would be released. This one is signed with your computer's own debug key, so a later release
   cannot be installed over it.

   ```sh
   ./gradlew :scanner:assembleTrial
   ```

2. Allow USB debugging on each phone, connect it and install:

   ```sh
   adb install scanner/build/outputs/apk/trial/scanner-trial.apk
   ```

3. Start [the organizer](organizer.md) on the computer and make an event with 500 tickets, two scanners and one spare.
   Without a third phone, plan one scanner and one spare.
4. Register each phone by a picture of its code, seal the event, and let the phones scan the event code. **Compare the
   numbers on both screens.** Then open the doors and scan the opening code.
5. Print a few tickets, or open them on another screen.
6. **Now switch on airplane mode on every phone**, and check that Wi-Fi, Bluetooth and mobile data are off. They stay off
   until the end. From here on the computer is not needed.

Write down for each phone: maker, model, Android version, security patch, and what "About this phone" says about where
the key is kept.

## 1. A cold start

Restart both phones in airplane mode and open the app. It has to be ready to scan without any network, and still know
its lanes.

## 2. The camera

The code for a second handover is the largest. With three phones use that one, with two the first.

1. Hold the phones as people would, 15 to 25 cm apart. Film both screens with a third device, or use a stopwatch.
2. Begin with the code out of sight, move it into view, and stop when the phone says something. Do it 30 times.
3. Change roles and do it 30 times in the other direction. Showing the same code again is allowed and changes nothing.
4. Do ten more of each in dim light, and with a lamp reflected in the screen. Count them separately.

| | Passed if |
|---|---|
| Ordinary light, each direction | At least 29 of 30 within three seconds |
| Wrong result | None, ever |
| Dim light, glare | Written down. There is no target |

## 3. The handover, with a lost receipt

1. Admit ticket 145 on A. Try it again on A, and on E.
2. Hand Blue 02 to E. Close E's receipt before A has read it.
3. Try 145 and 146 on E, and 146 on A.
4. Force A to stop in Android's settings, open it, and show the code again. Scan it with E, and the receipt with A.
5. With a third phone, hand the lane on from E to F and try all three.

| | Has to be |
|---|---|
| 145 on E | Already used |
| 146 on E | Admitted once |
| 146 on A, at any time after the handover | Go to Blue 02 |
| E, after reading the code a second time | The same receipt, and 146 still used |

## 4. The end of the event

Choose "Finish the event" and "Hand in the evidence" on every phone, still in airplane mode. Save the
files, then connect the cable, copy them to the computer and add them on the organizer's page, E before A. The event has
to go from incomplete to complete, with as many admissions as you have counted.

## 5. Speed

Last, because it puts the version for tests in place of the app, and the tests remove it with its data at the end.

```sh
./gradlew :scanner:installDebug :scanner:installDebugAndroidTest
```
```sh
adb shell am instrument -w -e measure true -e class splittheline.scanner.ScanSpeedTest splittheline.scanner.test/androidx.test.runner.AndroidJUnitRunner
```

p95 should be below 150 ms. Then run every other test on the phone with `./gradlew :scanner:connectedDebugAndroidTest`.

## Do not

- Use real tickets, or real visitors.
- Pull the battery or force a phone off to test a loss of power. That can damage it, and one success would prove nothing.
- Report a result without the model, the version, the light and the number of attempts.

## Results

| Date | Phones | Light | A reads E | E reads A | Wrong | p95 of a decision | Notes |
|---|---|---|---|---|---|---|---|
| | | | of 30 | of 30 | | | |

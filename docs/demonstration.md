# A demonstration in five minutes

Start the simulator as in the [README](../README.md#try-it) and open the page.

| Minute | Do | Say or ask |
|---|---|---|
| 0 | Drag ticket 145 to A | It is admitted. Green is only shown after the database has committed it |
| 1 | Hand the lane to E, and stop when A shows the code | *Who can admit 146 now?* Nobody. A has given it up, and E has not read the code. If E were lost now, it would stay like that for good |
| 2 | Let E read the code. Try 145 at E, then 146 | E knows that 145 was used, although it never saw it. It came along with the lane |
| 3 | "Guided story", step 5: the receipt is lost | *Would you unlock A now?* Choose, and look at the counterexample |
| 3½ | Switch between Scanner A, Scanner E and Server | Each knows something else, and none of them is wrong |
| 4 | Go on to step 9 | The evidence is incomplete with E's journal alone. With all six the journals agree |
| 4½ | "Recorded demonstrations", the last one | What this design cannot prevent: a phone that is put back to an older copy |

**If somebody wants to break it**, "Whole entrance" has six scanners, all 1,000 tickets, two handovers in a row, and 17
kinds of forged codes. Every scanner is the real engine with a database of its own.

**If the service does not answer**, the page says so and offers a walkthrough in words, which was recorded by a test.

## The whole way, with an organizer

`docker compose up` or `./gradlew :organizer:runLocally` start [the organizer](organizer.md). Phones that are not there
can be played by the computer:

```sh
./gradlew :organizer-fixture:installDist
```

```sh
java -cp 'organizer-fixture/build/install/organizer-fixture/lib/*' splittheline.organizer.VirtualPhones my-phones
```

It reads commands such as `A key a.png` and `A admit ticket.png`, which the comment in
[`VirtualPhones`](../organizer-fixture/src/main/java/splittheline/organizer/VirtualPhones.java) lists. With an Android SDK,
`verification/emulators/organizer.py` plays an event from its plan to its conclusion by itself, in a browser and with
two emulators.

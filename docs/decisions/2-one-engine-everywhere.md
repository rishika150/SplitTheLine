# 2. One engine for the phone, the simulator and the tests

**Situation.** The rules have to hold on Android, and be shown to people in a browser. Writing them twice would mean that
the simulator demonstrates something other than what the phone does.

**Decision.** `core` is plain Java 17 without dependencies. A platform supplies storage, a signer, random numbers and a
log. Android brings Room and the Keystore, the computer brings SQLite and Java keys. The page is told every outcome and
works out none. They share code and nothing else: each runs in an environment of its own. The organizer is left out on
purpose. It checks journals with rules of its own, so that it does not repeat a mistake of the engine.

**Instead of** a simulator in TypeScript, which would load faster and need no server. It could only prove itself right.

**Consequence.** The public demonstration needs a JVM and a database file for each scanner, about 1 MB per visitor, with
limits on how many there can be. In return, the two platforms can be compared with each other: the same long history has
to come out the same, line by line.

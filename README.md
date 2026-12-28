# Split the Line

Can a volunteer hand over a ticket queue to another phone, with no network, without a copied ticket
being admitted twice?

This repository is at the feasibility stage. It has a signed handover message, a QR transport check
and a durable storage check, all on the JVM. There is no scanner, server or simulator yet.

## Run the checks

You need JDK 21. No Android SDK, Docker or Node is required.

```sh
./gradlew clean :core:test :verification:test
```

The first run downloads Gradle, checked against a pinned SHA-256, and the test libraries from Maven
Central. After that, add `--offline` to run without a network. Test reports are written to
`core/build/reports/tests` and `verification/build/reports/tests`, and QR images to
`verification/build/qr`.

## What is here

- `core` is the shared library. It has no dependencies and is compiled for Java 17 so that Android
  can use it.
- `verification` holds the QR and SQLite checks. It runs on Java 21 and is test code only.

## Wire identifiers

Every signed record starts with a version byte and a type byte, and the signature covers both. The
values are fixed for version 1 and are defined in `WireProtocol`.

| Identifier | Value | Status |
|---|---|---|
| Protocol version | `0x01` | In use |
| Ticket | `0x01` | Reserved, no codec yet |
| Transfer request | `0x02` | Reserved, no codec yet |
| Transfer grant | `0x03` | Implemented in `Grant` |
| Acknowledgement receipt | `0x04` | Reserved, no codec yet |

A reader rejects any other version, and any type other than the one it expects.

## What the checks show

- **Signed grants.** One-hop and two-hop chains signed with ECDSA P-256 encode, decode and verify.
  An unsigned grant is 107 bytes and a two-hop chain is at most 361. Changed, truncated, extended and
  wrongly signed messages are rejected, as are correctly signed messages that break the chain rules.
- **QR transport.** Chains of up to 361 bytes come back byte for byte from a PNG at error correction
  Q. The largest needs QR version 17, which is 85 modules wide. ZXing's detector cannot read about 1%
  of random payloads of this size as first drawn (112 of 12,000 sampled), and never returned wrong
  bytes. Drawing the same bytes with a different standard QR mask fixed every case, so a sender should
  check its own symbol before showing it. Other readers may behave differently.
- **Storage.** Giving up a group, saving the exact grant and writing the journal happen in one SQLite
  transaction. If any of those writes is refused, the group stays live and the original error is
  reported. A process killed before the commit leaves the group live with no grant. One killed after
  the commit leaves it spent, with the same grant bytes.

## What they do not show

- Nothing has run on Android. Keystore signing, Room settings and the bundled barcode reader are
  untested.
- Decoding a generated image is not evidence that a phone camera can read it from a screen.
- Killing a process is not a power cut. On macOS, SQLite's `synchronous=FULL` uses `fsync`, which does
  not force the drive to empty its own cache.
- A verified chain is not yet permission to import it. Whether it is addressed to this device, matches
  its request nonce, conflicts with an earlier grant or sets bits beyond a short last group is not
  checked yet. Those need the manifest or stored state on the receiving device.

## Third-party software

| Component | Use | License |
|---|---|---|
| Gradle wrapper | Build | Apache-2.0 |
| JUnit | Tests | EPL-2.0 |
| SQLite JDBC, including SQLite | Tests | Apache-2.0, public domain |
| ZXing core | Tests | Apache-2.0 |

# Record formats, version 1

Every record is binary, with unsigned big-endian integers and fixed field sizes. It starts with a
version byte and a type byte. A signed record is followed by one length byte and an ECDSA P-256
signature over the SHA-256 digest of the whole record, in DER.

A reader rejects any other version, any type other than the one it expects, missing or trailing
bytes, and any signature that is not in the one strict DER form. Signature verification always uses a
key from the manifest. No message can supply its own key.

## Types

| Type | Value | Signed by |
|---|---|---|
| Ticket | `0x01` | Event issuer |
| Transfer request | `0x02` | Recipient device |
| Transfer grant | `0x03` | Source device |
| Acknowledgement receipt | `0x04` | Recipient device |
| Event manifest | `0x10` | Event issuer |
| Event start | `0x11` | Event issuer |
| Final head | `0x12` | The closing device |

The first four travel between devices as QR codes. The others are used for setting up and closing. They
have types of their own because the same keys sign them.

## Fields after the two header bytes

| Record | Fields and sizes in bytes | Unsigned size |
|---|---|---|
| Ticket | Manifest digest 32, ticket number 4 | 38 |
| Transfer request | Manifest digest 32, group 4, source 2, recipient 2, nonce 16 | 58 |
| Transfer grant | Manifest digest 32, group 4, hop 1, source 2, destination 2, nonce 16, parent grant ID 32, used bitmap 16 | 107 |
| Acknowledgement receipt | Manifest digest 32, grant ID 32, recipient 2, group 4 | 72 |
| Event start | Manifest digest 32 | 34 |
| Final head | Manifest digest 32, device 2, journal sequence 8, journal digest 32 | 76 |

Grants travel as a **chain**: one count byte, then one or two signed grants, at most 361 bytes in all.

The **identity** of a record is the SHA-256 digest of its unsigned bytes. ECDSA signatures differ every
time, so signing the same grant again does not make it a new grant.

## Manifest

| Size | Field |
|---|---|
| 2 | Version and type |
| 16 | Event ID |
| 4 | Ticket count, 1 to 1,000,000 |
| 1 | Maximum transfers of one group, 0 to 2 |
| 65 | Issuer's public key |
| 2 | Device count |
| 68 each | Devices by ascending ID: ID 2, role 1, public key 65 |
| 3 + label each | Groups in order: first owner 2, label size 1, label in UTF-8, at most 32 bytes |

Role 1 is a scanner, which may hold groups from the start and never receives one. Role 2 is a spare,
which starts with nothing and may receive. Public keys are uncompressed points, and are checked to be on
the curve because Java's own key factory does not do that.

A manifest has exactly one encoding. A decoder encodes what it has read again and rejects any
difference. All other records name the digest of that encoding, so none of them can be used at another
event.

## Tickets, groups and bits

Tickets are numbered from 1. Ticket *n* is in group (*n* − 1) div 125, at bit (*n* − 1) mod 125. Bit 0
is the least significant bit of byte 0. The last group may be shorter. Bits that belong to no ticket
must be zero.

## Journal

Each device numbers its own committed operations from 1. An entry's digest is the SHA-256 of the
manifest digest 32, device 2, sequence 8, previous digest 32, kind 1, operation ID 32, body size 4 and
the body. The first entry has a previous digest of zeros.

| Kind | Body | Operation ID |
|---|---|---|
| 1 Enrolled | Empty | Manifest digest |
| 2 Opened | Signed start | Manifest digest |
| 3 Admitted | Ticket number 4 | Ticket identity |
| 4 Requested | Signed request | Request identity |
| 5 Exported | Signed chain | Grant identity |
| 6 Imported | Signed chain | Grant identity |
| 7 Acknowledged | Signed receipt | Grant identity |
| 8 Conflict | Signed chain that contradicts the accepted one | Grant identity |
| 9 Closed | Empty | Manifest digest |

The chain of digests shows that entries were not changed, reordered or removed from the middle. It
cannot show that the latest ones are missing. A signed final head, made when a device closes, says where
its journal ends.

## Evidence, version 1

What a phone gives to the organizer after the event. It is a format of its own around the journal, with its own version.
It changes none of the records above, and no phone needs it to decide about a ticket.

A **batch** is signed as a whole with the device's key, over the SHA-256 digest of everything before the signature.

| Size | Field |
|---|---|
| 4 | `STLE` in ASCII |
| 1 | Version, 1 |
| 32 | Manifest digest |
| 2 | Device |
| 32 | Digest of the entry before the first one. Zeros if there is none, or no entries |
| 8 | Sequence of the first entry, 0 without entries |
| 2 | Entry count, at most 100. The entries are consecutive |
| 35 + body each | Kind 1, operation ID 32, body size 2, body of at most 1,024 |
| 2 | Refused scan count, at most 100 |
| 21 each | Number 8, last journal sequence before it 8, reason 1, ticket number 4 or 0 |
| 1 + n | Size and bytes of the signed final head. Size 0 without one |
| 1 + n | Size and bytes of the DER signature |

Entries carry no digests. A reader works them out from the content and the digest before the first entry, so an entry
cannot come with a digest that does not belong to it. A reader rejects another version, another event, an unknown device,
missing or trailing bytes, and a final head of another device.

The keys that sign a batch also sign the records above. Those begin with their version, `0x01`, and everything signed for
evidence begins with a letter, so neither can be taken for the other.

| Reason | Meaning | Reason | Meaning |
|---|---|---|---|
| 1 | Already used | 6 | Lane given away, receipt known |
| 2 | Not genuine | 7 | Event not open |
| 3 | Another event | 8 | Event closed |
| 4 | Another lane | 9 | Could not be saved |
| 5 | Lane on its way, or given away | 10 | Uncertain |

Refused scans are what a phone reports. They are in no chain, and nothing is ever decided from them.

A **file** is `STLF` in ASCII, version 1, and then each batch with its size in 4 bytes before it. It is not signed itself.

A **proof** shows a server that a device has its key now. It signs an ASCII line, a 32-byte challenge from the server, and
the SHA-256 digest of the content.

| Line, ending in a newline | Content |
|---|---|
| `split-the-line pairing 1` | The device's public key as SubjectPublicKeyInfo |
| `split-the-line request 1` | Method, space, path, newline, body |

## Fixtures

`core/src/test/resources/splittheline/core/golden-v1.properties` holds one of each record. They were
written with Python and signed with OpenSSL, not by this code, and have to stay readable.

`evidence/src/test/resources/splittheline/evidence/golden-evidence-v1.properties` does the same for a batch, a file and both
proofs. They were written from the description above.

# How a group changes hands

A group is a run of up to 125 tickets. One device at a time may admit them. This describes how that
stays true when a group moves between devices that have no network, and what happens when a step fails.

## Rules

1. At most one device may admit a group's tickets. During a transfer there may be none.
2. Each ticket number is admitted at most once. A used ticket never becomes unused.
3. A device gives a group up, durably, before the grant can be seen by anyone. It never takes it back:
   not after a timeout, a restart, a missing receipt or anything a server says.
4. Showing a grant again never replaces newer state.
5. A device speaks only for its own records. Silence from another device means nothing.

Rules 1 and 2 hold as long as devices run this software and keep their storage. [The limits](#limits) say what happens
otherwise. "Admitted" is what a device has recorded about a ticket number. It is not a count of people who came in.

## Roles and holders

The manifest gives every device one role, which never changes. Who holds a group does change.

| | Scanner | Spare |
|---|---|---|
| Holds groups when the event opens | Yes | No |
| May receive a group | Never | Yes, each group once |
| May admit and hand over a group it holds | Yes | Yes |

So a role limits who may *receive*. A spare that has received a group is its holder like any other: it
admits its tickets, and may hand it on to another spare. With scanner A and spares E and F, a group can
go from A to E to F. That is the longest path there is. A and E are then finished with this group for
good. A restart, an old request, a repeated grant or a late receipt does not change that.

## A transfer

| Step | Device | Stored in one transaction | Afterwards |
|---|---|---|---|
| Request | Recipient | Signed request with a fresh nonce | The same request is shown every time |
| Export | Source | Group given up, signed grant, journal entry | **Irreversible.** The source refuses this group's tickets for good |
| Import | Recipient | Group with its used tickets, grant, signed receipt, journal entry | The recipient admits |
| Acknowledge | Source | Receipt, journal entry | Information only. The source was already finished |

Before giving a group up, the source checks its new grant exactly as the recipient will, including its
own signature. A wrong or missing key therefore leaves the group where it is.

A group's states on one device:

```
(never held) --request--> requested --import--> active --export--> sent, unconfirmed --receipt--> sent, confirmed
                                                  ^
                 first owner, from the manifest --'
```

There are no other transitions. A device that has held a group cannot receive it again, and a group
moves at most twice, or fewer if the manifest says so.

An event on one device goes from ready to open to closed and never back. Opening needs a start record
signed by the issuer. Enrolling again with the same manifest changes nothing. A device cannot close while
it has a request that nothing has answered, because a grant may be on its way and only that device could
use it. Closing with a group in hand ends that group.

## Why it holds

The manifest names one first owner. A grant is addressed to one spare, answers that spare's own nonce and
carries every used ticket. Only the holder can make one, and making one ends its hold. The recipient
checks the whole path from the first owner, and stores the grant once.

This depends on storage as much as on signatures:

- The device's state is read again inside the transaction that changes it. In SQLite,
  `BEGIN IMMEDIATE` takes the writer lock first, so a scan and an export cannot both act on the same
  state, even from different processes. The group's row is updated only if it is unchanged, and unique
  keys allow one admission per ticket and one grant per group.
- An answer is given only after the commit has returned. Admissions and grants are never shown early.
- The database also refuses to revive a group, or to change or delete journal entries and admissions,
  whoever asks.

## What a device can tell

Every command gets an answer that names its outcome. An answer about an authentic ticket also has its
number and its group with the printed label. An answer about a valid transfer message has the group, and
the signed message to show next if there is one. A message that was not accepted gets the reason, and
nothing it claims is repeated.

| Question | Where the answer is |
|---|---|
| Why was this ticket admitted or refused? | The outcome |
| Does this device hold the group? | The group's status in its snapshot: requested, active, sent unconfirmed, sent confirmed |
| Which message is still missing? | The snapshot's messages. A device keeps offering a request until the grant arrives, and a grant until the receipt arrives. A recipient keeps offering its receipt, because it is never told that it arrived |
| Was this message seen before? | The outcome is one of the repeated kind, with the same bytes as the first time |
| What survived a restart? | The snapshot and the journal, which are read from storage each time |

"Transfer pending" means that this device has asked for the group, or has given it up without a receipt.
Its status tells which. Neither says anything about another device.

## When something fails

| Failure | What the device does |
|---|---|
| Storage or signing fails before the commit | Nothing is stored. It says so, and trying again is safe |
| The commit reports an error and may have counted | It reads its records again. An admission is **never** shown as successful then. Everything else returns what was stored |
| The process dies before the commit | As if the command had never been given |
| The process dies after the commit | The result is kept. Requests, grants and receipts are shown again byte for byte. The last admission is reported for a supervisor to check |
| The grant is lost | Nobody can admit that group until the same grant arrives. The source can show it again as long as it exists |
| The recipient is lost before it has read the grant | **Nobody can admit that group any more.** The grant is for that device alone, and the source has given the group up for good |
| The source is lost before anybody has read the grant | The same, unless there is a picture of the code |
| The holder is lost | The same. What it admitted is unknown as long as its journal has not arrived |
| The receipt is lost | Nothing changes. The recipient is active and the source is finished |
| A second, contradictory grant arrives | It is refused and kept in the journal as evidence |
| Stored records are damaged or do not add up | The device refuses to start and leaves them as they are |

The answer says only that storage or signing failed, or that the outcome is uncertain. The cause goes to
a `FailureLog` that the platform supplies, for an operator and not for the screen. The engine and the
SQLite store do not quote tickets, messages, keys or file paths in it.

After an uncertain admission, the ticket is either on record or not. If it is, it is refused everywhere
from then on, and the snapshot reports it as the last admission so that a supervisor can check who went
in. If it is not, the answer is that storage failed, and scanning again is safe.

On every start a device replays its journal from the beginning, verifies each signed message in it, and
compares the result with its stored state.

## Limits

- **Copied tickets.** A signature shows that a ticket is genuine, not who should have it. Whoever
  presents it first is admitted with it.
- **Restored or erased storage.** An older copy of the whole database is consistent with itself, so a
  device cannot notice one. An erased device looks new. Backups must exclude the database, and the
  organizer must not enroll the same device twice at a running event.
- **Dishonest devices.** A device whose software or key has been taken over can issue two grants. The
  second recipient cannot know. Two contradictory grants are only recognised where both arrive.
- **Availability.** If a device is lost while it holds a group, or after exporting it but before the
  grant was read, that group stops, and stays stopped. The same holds if the recipient is lost before it has read the
  grant. Nothing here takes over, and no button can force it.
- **People.** An admission is a record about a number. Two people can walk through on one green screen, or nobody.
- **Unanswered requests.** A spare whose request was never answered cannot close. [The organizer](organizer.md) can see
  when its lane has ended elsewhere, but there is no signed record that could tell the spare so.
- **Refused scans** are in no journal. The scanner app notes them beside it, for the organizer.
- **Power loss** has not been tested. Killing the process has.

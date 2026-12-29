# Threat model

What the design protects, against whom, and what it leaves to people. It is for supervised events with synthetic or
unimportant tickets. It is no certificate, and nobody outside of the project has reviewed it.

## What is protected

1. A ticket is admitted once.
2. One phone at most may admit a lane.
3. The account afterwards says what is known, and what is not.
4. The event's signing key, and one organizer's events from another.

## What is assumed

- The organizer is honest and keeps the signing key safe.
- Phones run the real app and keep their storage. Nobody clones it or puts an older copy back.
- P-256, SHA-256 and the platform's own implementations of them are sound.
- At the start somebody compares the numbers on the phone with those on the organizer's screen.

Clocks may be wrong, and messages may be late, lost, repeated or copied. None of that is assumed away.

## Attacks

| Attack | What happens | What is left |
|---|---|---|
| Copying a ticket | One copy gets in, and every later one is refused, also after a handover | The copy may come first. Nobody can tell who the ticket belongs to |
| Making or changing a ticket | The signature does not verify. The phone repeats nothing of what it claims | |
| Changing a handover code, replaying an old one, or showing it to another phone | Refused before anything is stored. It names one phone, one request and one path | |
| Showing the same handover to its phone again | The same receipt, and no used ticket is forgotten | |
| Claiming that a handover never arrived | The sender stays locked | The lane stops until the code is read |
| Killing the app or filling the storage at the worst moment | Nothing is shown that was not committed | A power cut was not tested |
| Changing the phone's database | The journal and the tables no longer match, and the phone does not start | |
| **Putting an older copy of the whole storage back** | **The phone cannot tell, and admits again.** Backups exclude the app's data | Found afterwards if both histories arrive |
| A phone whose software was taken over | It can sign two handovers of one lane, and both may be accepted | Found afterwards, when both arrive |
| A stolen, unlocked phone | It can go on admitting what it had. Handing a lane over asks for the phone's own lock | It cannot be shut off from afar |
| Reading a handover code over somebody's shoulder | It shows which tickets of a lane were used. Only the named phone can use it | No secrecy is claimed |
| Handing in changed evidence | Turned away, and the attempt is on record | |
| Leaving out refused scans | Cannot be noticed. They are in no chain, and never affect the result | |

## The organizer's service

| Attack | Defence |
|---|---|
| Owning a fresh installation by being first | A code from a file on the server |
| Guessing a password | BCrypt, at least 12 characters, a pause of five minutes after ten wrong ones |
| Making a signed-in browser do something | A token for every change, `SameSite=Strict`, and no page from elsewhere may frame it |
| Reading somebody else's event | Every address answers the same for a foreign event and for one that does not exist. A test goes through all of them |
| Taking a phone's place | A signature over a challenge that is used once, with the method, address and body of the request |
| Stealing the database | The signing keys in it are encrypted with a key from a file that is not in it |
| Changing evidence in the database | Triggers refuse it. Whoever owns the database can remove them |
| Large or endless uploads | A size limit before anything is read, and at most a few versions of the same entry |

## The public simulator

| Attack | Defence |
|---|---|
| Getting to real events or keys | There are none. It has no code, network, volume or secret in common with the organizer |
| Taking every place | 40 runs, 3 for each session, 60 new ones a minute. Once all are taken, one that nobody has used for two minutes gives way |
| Somebody else's run | It belongs to a random cookie that scripts cannot read, of which only a digest is kept |
| Filling memory or storage | 300 steps for each run, 4 KB for each request, storage of fixed size, limits on the container |
| Running code in the page | A content security policy without any exception for scripts |

A determined flood can still keep visitors out for as long as it lasts. Only something in front of the service, which
sees where requests come from, can prevent that. The service itself keeps no addresses.

## Left open on purpose

- A spare whose request can never be answered cannot finish. It would need another signed record.
- One organizer service at a time, because challenges are in memory. No change of password, and no second person yet.
- The app is not hardened against somebody who controls the phone's operating system.

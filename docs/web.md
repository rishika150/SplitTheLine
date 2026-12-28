# The web page

A board with two scanners and a ticket to try them with, and a guided story about a receipt that goes
missing. The [simulator](simulator.md) carries both out with real scanner engines, and the page shows what
they answered. Whether a ticket is valid, who holds a group and whether a transfer may happen is never
worked out in the browser.

[How to start it](../README.md#run-the-simulator) is in the README.

## The scanner board

The page opens on it. A holds Blue 02, E is a spare, and neither has a network. Ticket 145 can be dragged to
a scanner, a scanner can be tapped, and one button always offers what to do next.

| What the scanner answers | When | What the board says |
|---|---|---|
| `WRONG_GROUP` | At E, whether 145 has been used or not | E refused it, and cannot tell whether it was used |
| `ADMITTED` | At A, the first time | 145 is admitted. 1 used, 124 left |
| `ALREADY_ADMITTED` | At A, every time after that | 145 was already used. The count stays |

Nothing is shown or counted before the server has confirmed it. "Inspect" has the records behind the board:
the tickets of the lane, each scan with the scanner's own code, and whether it is in its journal.

The handover itself cannot be tried here yet. After the repeat, the button leads to the guided story, and
says that this is another run.

### Its run

- Looking costs nothing. The board shows the guided run as recorded at the end of its first milestone, when
  A and E are offline and nothing has been scanned. It does so only if the server says that everything in
  that milestone went as expected.
- The first scan makes a run of the visitor's own, as a copy up to that moment. The guided story stays where
  it is, however far it has come.
- "Restart" goes back to that moment and deletes the visitor's run. A reset of a copy would start with an
  empty event instead, and would not know what it was a copy of.
- So a browser has two runs at most. A session may have three. The tabs of a browser share both.
- A request for a run has an ID that is stored before it is sent. If the answer is lost, the next attempt gets
  the run that is there already, also after a refresh. So no run is left behind that nobody knows of. If the
  visitor never comes back, the server removes it after 20 minutes without use.

## The guided demonstration

Two lanes, one scanner with an almost empty battery, a spare, and no network. A copy of a ticket is
around. Can it get a second person in?

| | Milestone | What happens |
|---|---|---|
| 1 | Offline | A holds Blue 01 and Blue 02. E is a spare. Neither reaches the server |
| 2 | First scan | A admits ticket 145. E refuses a copy, because Blue 02 is not its group, and asks for the group |
| 3 | In transit | A gives Blue 02 up. Until E has read the code, nobody can admit that group |
| 4 | Delivered | E takes the group over, and knows that 145 was used |
| 5 | Receipt lost | E's receipt does not reach A. **Should A reopen Blue 02?** |
| 6 | Copy refused | E refuses 145 as used, although it never admitted it |
| 7 | Retry | A refuses 146 and E admits it once. A is restarted and shows its old code again. Nothing changes |
| 8 | Confirmed | The receipt arrives. A stays locked for Blue 02 |
| 9 | Synced | All six scanners close and upload their journals, E first |

At milestone 5 the page asks for a decision. "What if I reopen A?" explains the wrong one in a dialog. It is a
text, labelled as hypothetical. No scanner is ever told to break the rule.

The text of a milestone is written in advance. It is shown only if the server says that everything it
expected there has happened. Otherwise the page lists what was different, and stops.

## Four perspectives

| Perspective | Made from | Cannot know |
|---|---|---|
| Observer | The whole experiment | |
| Scanner A | Its own records, and codes that it has read | Whether its code has arrived, until it has the receipt. What happens at E after that |
| Scanner E | The same for E | Whether anybody has read its receipt |
| Server | The event's plan, and uploaded journals | Everything that has not been uploaded |

- Each one has a request of its own. A's view is made from the server's answer for A, and not from the
  observer's with parts hidden.
- Milestones have names that would give things away, so elsewhere they are only numbered. A receipt that is
  lost and one that arrives look the same to E, movement and time included.
- Unknown is not zero. Before any upload the server's view says "Usage unknown".
- After its restart, A has forgotten that it refused a ticket. Refusals are in no journal.
- The end keeps three things apart: what the observer saw, what the server has, and that the journals have
  not been reconciled. The simulator does not do that.

Green is for an admission that a scanner has written down. Being allowed to admit is violet. Batteries are
part of the story and labelled as simulated.

## Playback

- **Going on** asks the server to carry out the next milestone. **Looking back** reads what was recorded and
  carries nothing out. Playing the finished story again does the same.
- A milestone is shown for 8 seconds, for 16 at half and for 4 at double speed. The time counts from when it
  is first shown, so Play goes on at once if it has been there for long enough. Another speed keeps the part
  that has passed.
- Playback waits at the decision, but only for the observer. To stop for a scanner would tell it that
  something has happened.
- A pause, another perspective, a restart or a hidden tab shows the result at once and stops playback.
- While something is being shown, the main button is "Show the result". What comes next, or the decision, is
  offered when all of it can be seen. A second press within 400 ms does nothing, because it was meant for the
  button before.

### Movement

A movement stands for an event that the backend has recorded, in the recorded order. `src/motion/plan.ts`
turns the events of a perspective into the moments at which something changes. Everything that is painted
waits for its moment: the panels, the lines between them, each sentence and each number.

The text of the page itself is final from the start. What was there before is drawn on top of it and is no
text. So movement can be cut off at any time, and the page is right without it. It is plain CSS, and nothing
repeats or moves for more than five seconds.

## Accessibility

- Everything works with the keyboard. Focus stays on the button that was used.
- Screen readers get the result at once, and one announcement for each milestone. What is only drawn is
  hidden from them.
- Whoever asks for less motion gets the same texts and symbols without movement.
- An outcome is told by words and a symbol, and by colour only on top of that.
- The ticket never has to be dragged. A scanner is a button as well, and so is what to do next. On phones the
  ticket is above the scanners, so that no finger covers where it goes.
- A second press within 400 ms of an answer does nothing, and a key that is held down is one press.
- On phones the playback controls stay at the bottom of the screen. They are at least 44 px high, leave room
  for the edges of the screen, and nothing with the focus stays behind them.

## Where things are

| Directory | Contents |
|---|---|
| `src/api` | Requests, and the types of the answers. Every answer is checked field by field when it arrives |
| `src/sandbox` | The visitor's own run on the scanner board, and what has been scanned in it |
| `src/story` | Which run this is, how far it has come, which moment and whose view is shown, and playback |
| `src/text` | Turns a view into the words and symbols that are shown for it |
| `src/motion` | When something changes, and how that is painted |
| `src/components` | How it looks |
| `e2e` | Tests in real browsers against the real server |

`#story` in the address opens the story, and everything else the board. Both are one document.

`Story` and `Sandbox` live outside of React. Components can be created twice or thrown away without creating or losing
a run.

## When something goes wrong

The ID of a command follows from its milestone, or from the step and the scan. A second click, a second tab and a second attempt after a
lost answer all send the same command, and the server carries it out once. An answer that belongs to a run
that was replaced in the meantime, or to a view that nobody is waiting for any more, is dropped.

| What happened | What the page does |
|---|---|
| No answer, or one that is not the simulator's | Keeps the run and offers to try again with the same request, which has the same ID |
| The run has expired before the page was opened again | Starts a new one and says so |
| The run has gone while it was open | Says so and offers a new one |
| The guided run has gone before the first scan on the board | Copies a new one. There was nothing to lose |
| A run has used all of its steps | Says so and offers a new one |
| Another tab has started a new run | Shows that one and says so |
| Another tab has scanned something | Finds out with the next scan, which is not carried out, and shows where the run is |
| The run is not at the step that the page expected | Asks the server where it is |
| Too many runs | Says so and offers to try again |

The page and the API share one origin. In development Vite passes `/v1` on to the simulator, at
`SIMULATOR_URL` if that is set. There is no CORS rule, and a deployment needs a server in front that does
the same.

## Tests

```sh
cd web
npm ci
npm run typecheck && npm run lint && npm test
npx playwright install chromium webkit
npm run e2e
```

`npm run e2e` builds the page and starts it with a simulator of its own, on ports 4175 and 8085.
`E2E_PAGE_PORT` and `E2E_BACKEND_PORT` choose others. A simulator that is running already is left alone, and
each test removes its run.

The unit tests use the example responses in `docs/examples`, which the server's own tests compare with the
running server. The browser tests look at what is painted as well as at the text of the page. They move every
animation to chosen moments, check that nothing on the page contradicts anything else in it, and compare
pixels at milestones 3 and 4.

| | How it is tested |
|---|---|
| Board, story, perspectives, playback, two tabs, refresh, a deleted run, an answer that got lost, a session without a free place | Real simulator |
| No server, expired run, limit reached, server error, outdated step, failed milestone | Answers replaced in the browser |
| Hidden tab, bars of a phone's browser, edges of its screen | Imitated |
| Phones | Chromium and WebKit at nine sizes, upright and on their side |

## Limits

- WebKit is the engine of Safari and not Safari itself. No physical phone and no screen reader was used.
- Playwright's WebKit 27.2 on macOS 26.5 delivered mouse events to the wrong place on every page, also an
  empty one. There the tests use the keyboard. The mouse, and a finger that carries the ticket, are tested in
  Chromium.
- The automatic accessibility check finds only some kinds of problems.
- Nobody outside of the project has tried the page yet.
- The page shows a simulation. What the design itself assumes, and what it cannot prevent, is in
  [How a group changes hands](handover.md#limits). Above all, a copied ticket that arrives first gets in.

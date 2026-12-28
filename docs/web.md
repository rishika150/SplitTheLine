# The web page

One page that tells the story of the missing receipt. The [simulator](simulator.md) plays it with real
scanner engines, and the page shows what they answered. Whether a ticket is valid, who holds a group and
whether a transfer may happen is never worked out in the browser.

## Where things are

| Directory | Contents |
|---|---|
| `src/api` | Requests, and the types of the answers. Every answer is checked field by field when it arrives |
| `src/story` | Which run this is, how far it has come, which moment and whose view is shown, and playback |
| `src/text` | Turns a view into the words and symbols that are shown for it |
| `src/components` | How it looks |
| `e2e` | Tests in real browsers against the real server |

`Story` lives outside of React. Components can be created twice or thrown away without creating or losing
a run.

## What is on the screen

- **The text of a milestone** is written in advance. It is shown only if the server says that everything it
  expected at that milestone has happened. Otherwise the page lists what was different, and stops there.
- **The other perspectives** each have a request of their own. A's view is made from the server's answer
  for A, and not from the observer's with parts hidden. Milestones have names that would give things away,
  so there they are only numbered.
- **Unknown is not zero.** Before any upload the server's view says "Usage unknown".
- **Green** is for an admission that a scanner has committed. Being allowed to admit is violet.
- **Batteries** are part of the story and labelled as simulated.
- **The counterexample** is a text. No scanner is ever told to break the rule.

## Going on, looking back

Going on asks the server to carry out the next milestone. Looking back reads what was recorded and carries
nothing out. Playback does the first until the story has ended, and the second when it is watched again. It
waits at the missing receipt.

The ID of a command follows from its milestone. A second click, a second tab and a second attempt after a
lost answer all send the same command, and the server carries it out once. An answer that belongs to a run
that was replaced in the meantime, or to a view that nobody is waiting for any more, is dropped.

## When something goes wrong

| What happened | What the page does |
|---|---|
| No answer, or one that is not the simulator's | Keeps the run and offers to try again with the same command |
| The run has expired before the page was opened again | Starts a new one and says so |
| The run has gone while it was open | Says so and offers a new one |
| Another tab has started a new run | Shows that one and says so |
| The run is not at the step that the page expected | Asks the server where it is |
| Too many runs | Says so and offers to try again |

The page and the API share one origin. In development Vite passes `/v1` on to the simulator, at
`SIMULATOR_URL` if that is set. There is no CORS rule, and a deployment needs a server in front that does
the same.

## Checks

```sh
cd web
npm run typecheck && npm run lint && npm test
npm run build
npx playwright install chromium webkit
npm run e2e
```

The unit tests use the example responses in `docs/examples`, which the server's own tests compare with the
running server. The browser tests build the page, and start it and a simulator on ports of their own. Errors
that a real server gives rarely, such as a limit, are put in between.

## Limits

- Playwright's WebKit 27.2 on macOS 26.5 delivered mouse events to the wrong place on every page, also an
  empty one. There the tests use the keyboard. The mouse is tested in Chromium.
- WebKit is the engine of Safari and not Safari itself. No physical phone and no screen reader was used.
- The automatic accessibility check finds only some kinds of problems.

import type { LocalEntry } from '../api/types.ts';
import type { Scene } from '../story/scenes.ts';

/** How long each kind of movement takes, in milliseconds. */
export const TIMES = {
  /** A code goes from one scanner to the other. */
  travel: 700,
  /** Half of that way: until a code is lost, or as far as one scanner can tell. */
  half: 420,
  /** What was there goes, and then what is there now comes. */
  leave: 120,
  reveal: 180,
  mark: 180,
  /** The number of a ticket is at the scanner before there is an answer to it. */
  enter: 160,
  /** Between two things that happened one after the other. */
  gap: 120,
  /** Between the first journal and the rest, so that incomplete evidence can be read as that. */
  incomplete: 1_800,
} as const;

/** From the moment at which something turns until its new state is there. */
const CHANGE = TIMES.leave + TIMES.reveal;

/**
 * Where a code goes on the screen. `whole` and `lost` are for the observer, who sees both ends. One
 * scanner sees its own end: something is `leaving` or `arriving`, and nothing says how it ended.
 */
export type Way = 'whole' | 'lost' | 'leaving' | 'arriving';

export type Row = 'upper' | 'lower';

export interface Travel {
  readonly row: Row;
  readonly way: Way;
  readonly at: number;
  readonly end: number;
}

/** A ticket at a scanner, or a restart. Each has a line of its own in the panel, in this order. */
export interface Answer {
  readonly scanner: string;
  readonly at: number;
  readonly turn: number;
}

/**
 * A moment at which something becomes another thing. `of` is an event, as in "GRANT_IMPORTED E", or a
 * part of the picture that changes with it: "scanner E", "note E" or "row upper".
 */
export interface Turn {
  readonly of: string;
  readonly at: number;
}

export interface Plan {
  readonly travels: readonly Travel[];
  readonly answers: readonly Answer[];
  readonly turns: readonly Turn[];
  readonly end: number;
}

/** What moves while one milestone follows another. It belongs to one moment and is then thrown away. */
export interface Motion extends Plan {
  /** The milestone before, as the same perspective had it. It is what the changes start from. */
  readonly before: Scene;
}

/**
 * When the first of these things turns. Everything that is painted asks here, the words of the story
 * as well as the panels, so that no part of the page is ahead of another one.
 */
export function turnOf(motion: Plan | null, ...of: readonly string[]): number | null {
  const times = motion?.turns.filter((turn) => of.includes(turn.of)).map(({ at }) => at) ?? [];
  return times.length === 0 ? null : Math.min(...times);
}

/** For a claim that depends on something the plan does not know. By then everything has turned. */
export const lastTurn = ({ turns }: Plan): number => Math.max(0, ...turns.map(({ at }) => at));

/** An event as anybody may have it. Only the observer knows which code it is about. */
export type Happening = LocalEntry & { readonly message?: string | null };

/** Codes from A to E are in the upper row, and codes from E to A in the lower one. */
const rowTo = (receiver: string | null): Row => (receiver === 'E' ? 'upper' : 'lower');

/**
 * Turns the events of one milestone, as one perspective has them, into what moves and when. Everything
 * follows from the order of these events. An event that is not among them moves nothing.
 */
export function plan(scene: Scene): Plan {
  return arrange(
    // The server also notices who is connected. Its view has nothing that would change with that.
    scene.kind === 'server'
      ? scene.events.filter(({ kind }) => kind === 'EVIDENCE_UPLOADED')
      : scene.events,
    scene.kind === 'observer',
  );
}

function arrange(events: readonly Happening[], seesBothEnds: boolean): Plan {
  const travels: Travel[] = [];
  const answers: Answer[] = [];
  const turns: Turn[] = [];
  /** When the last thing is over. Nothing has begun yet if it is 0. */
  let over = 0;
  /** When the last code arrived. What reading it brings about happens in the same moment. */
  let arrival = 0;
  const until = (end: number) => {
    over = Math.max(over, end);
  };
  const next = (pause: number = TIMES.gap) => (over === 0 ? 0 : over + pause);
  const turn = (at: number, ...of: string[]) => {
    of.forEach((one) => turns.push({ of: one, at }));
    until(at + CHANGE);
  };
  const travel = (row: Row, way: Way) => {
    const at = next();
    arrival = at + (way === 'whole' ? TIMES.travel : TIMES.half);
    travels.push({ row, way, at, end: arrival });
    turn(arrival, `row ${row}`);
  };

  events.forEach((event, index) => {
    const { kind, scanner, other } = event;
    if (scanner === null) {
      return;
    }
    const itself = `${kind} ${scanner}`;
    const goesOn = events[index + 1]?.kind === kind;
    switch (kind) {
      case 'MESSAGE_PRESENTED': {
        if (!seesBothEnds) {
          travel(rowTo(other), 'leaving');
          break;
        }
        const fate = events.find(
          (later) =>
            later.sequence > event.sequence &&
            later.message === event.message &&
            (later.kind === 'MESSAGE_READ' || later.kind === 'MESSAGE_DROPPED'),
        );
        if (fate !== undefined) {
          travel(rowTo(other), fate.kind === 'MESSAGE_READ' ? 'whole' : 'lost');
        }
        break;
      }
      case 'MESSAGE_DROPPED':
        turn(arrival, itself);
        break;
      case 'REQUEST_READ':
      case 'GRANT_IMPORTED':
      case 'GRANT_REPEATED':
      case 'RECEIPT_RECEIVED':
      case 'RECEIPT_REPEATED':
        if (!seesBothEnds) {
          travel(rowTo(scanner), 'arriving');
        }
        turn(arrival, itself);
        if (kind === 'GRANT_IMPORTED' || kind === 'RECEIPT_RECEIVED') {
          turn(arrival, `scanner ${scanner}`);
          if (!seesBothEnds && other !== null) {
            // What it knows about the other one, it knows from this code and not sooner.
            turn(arrival, `scanner ${other}`);
          }
        }
        if (kind === 'GRANT_REPEATED') {
          turn(arrival, `row ${rowTo(other)}`); // The same receipt is due again.
        }
        break;
      case 'RECEIPT_CREATED':
        // It was written down in one go with the group that it is for.
        turn(arrival, itself, `row ${rowTo(other)}`);
        break;
      case 'TRANSFER_REQUESTED':
      case 'GRANT_COMMITTED':
        turn(next(), itself, `scanner ${scanner}`, `row ${rowTo(other)}`);
        break;
      case 'SCAN_ADMITTED':
      case 'SCAN_REJECTED':
      case 'SCAN_FAILED': {
        const at = next();
        answers.push({ scanner, at, turn: at + TIMES.enter });
        turn(at + TIMES.enter, itself);
        break;
      }
      case 'SCANNER_RESTARTED': {
        const at = next();
        answers.push({ scanner, at, turn: at });
        turn(at, itself);
        break;
      }
      case 'CONNECTION_RESTORED':
      case 'SCANNER_CLOSED':
        // All of them do it one after the other, and it is shown when the last one has.
        if (!goesOn) {
          const all = events.filter((one) => one.kind === kind);
          turn(
            next(),
            ...all.map((one) => `${kind} ${one.scanner}`),
            ...(kind === 'SCANNER_CLOSED' ? all.map((one) => `scanner ${one.scanner}`) : []),
          );
        }
        break;
      case 'EVIDENCE_UPLOADED': {
        const all = events.filter((one) => one.kind === kind);
        const first = all[0] === event;
        if (first || !goesOn) {
          turn(
            next(first ? TIMES.gap : TIMES.incomplete),
            ...(first ? [event] : all.slice(1)).flatMap((one) => [
              `${kind} ${one.scanner}`,
              `note ${one.scanner}`,
            ]),
            ...(first ? ['first upload'] : []),
            ...(goesOn ? [] : ['last upload']),
          );
        }
        break;
      }
      default:
        break;
    }
  });
  return { travels, answers, turns, end: over };
}

export function motionTo(scene: Scene, before: Scene): Motion | null {
  const planned = plan(scene);
  return planned.end === 0 ? null : { ...planned, before };
}

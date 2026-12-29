import type { Action } from '../api/client.ts';
import type { Message, ObserverView, TraceEntry } from '../api/types.ts';
import { STORY_GROUP, named } from '../text/words.ts';

/** The ticket that is shown first, and the next one. Both belong to the lane that changes hands. */
export const TICKET = 145;
export const NEXT_TICKET = 146;
/** A ticket of the other lane at A, which has nothing to do with the handover. */
export const OTHER_LANE_TICKET = 12;

export const SCANNERS = ['A', 'B', 'C', 'D', 'E', 'F'] as const;
export type ScannerName = (typeof SCANNERS)[number];
export const SPARES: readonly ScannerName[] = ['E', 'F'];

export const isScanner = (name: string | null | undefined): name is ScannerName =>
  SCANNERS.some((one) => one === name);

/** What there is to see at one step of the visitor's run, exactly as the server gives it. */
export interface Moment {
  readonly step: number;
  readonly view: ObserverView;
  /** What has happened in the visitor's own run, without what was copied into it. */
  readonly events: readonly TraceEntry[];
}

/**
 * How far a handover has come. These are the six places at which something can go wrong between two
 * steps, in their order.
 */
export const POINTS = ['before', 'asked', 'read', 'released', 'taken', 'confirmed'] as const;
export type Point = (typeof POINTS)[number];

/** One lane on its way from one scanner to another one. */
export interface Handover {
  /** The scanner that has the lane before, and the one that it goes to. */
  readonly from: ScannerName;
  readonly to: ScannerName;
  /** A lane can be handed over twice. */
  readonly leg: 1 | 2;
  readonly point: Point;
  readonly request: Message | null;
  readonly grant: Message | null;
  readonly receipt: Message | null;
}

export const scannerIn = (view: ObserverView, name: string) =>
  view.scanners.find((scanner) => scanner.name === name);

export const groupIn = (view: ObserverView, lane = STORY_GROUP) =>
  view.groups.find(({ label }) => label === lane);

export const powerOf = (view: ObserverView, name: string) =>
  scannerIn(view, name)?.power ?? 'LOST';

/**
 * Reads from the scanners' records and the messages how far a lane has come. As long as nobody has asked
 * its present holder for it, that is the last handover.
 */
export function handover({ view }: Pick<Moment, 'view'>, lane = STORY_GROUP): Handover {
  const path = groupIn(view, lane)?.path.filter(isScanner) ?? [];
  const holder = path.at(-1) ?? 'A';
  const messages = view.messages.filter(({ group }) => group === lane);
  // If several have asked, it is about the last one who can still get the lane.
  const asked = messages
    .filter(({ type, to }) => type === 'REQUEST' && to === holder)
    .map(({ from }) => from)
    .filter(isScanner);
  const next = asked.findLast((name) => powerOf(view, name) !== 'LOST') ?? asked.at(-1);
  const [from, to] =
    next !== undefined
      ? [holder, next]
      : path.length > 1
        ? [path.at(-2) ?? 'A', holder]
        : [holder, SPARES.find((name) => name !== holder) ?? 'E'];
  const between = (type: Message['type'], sender: string, reader: string) =>
    messages.findLast(
      (one) => one.type === type && one.from === sender && one.to === reader,
    ) ?? null;
  const request = between('REQUEST', to, from);
  const grant = between('GRANT', from, to);
  const receipt = between('RECEIPT', to, from);
  const status = named(scannerIn(view, from)?.groups ?? [], lane)?.status;
  const leg = path.indexOf(from) === 1 ? 2 : 1;
  return { from, to, leg, request, grant, receipt, point: pointOf() };

  function pointOf(): Point {
    if (status === 'SENT_CONFIRMED') {
      return 'confirmed';
    }
    // There is a receipt as soon as the spare has written down that it has the lane.
    if (receipt !== null) {
      return 'taken';
    }
    if (grant !== null) {
      return 'released';
    }
    if (request === null) {
      return 'before';
    }
    return scannerIn(view, from)?.requestsRead.includes(request.id) ? 'read' : 'asked';
  }
}

export const isScan = ({ kind }: TraceEntry) => kind.startsWith('SCAN_');

/** A scan counts as an admission only if the scanner has written it down. */
export const isAdmission = ({ kind, journalSequence }: TraceEntry): boolean =>
  kind === 'SCAN_ADMITTED' && journalSequence !== null;

export const scan = (scanner: string, ticket: number): Action => ({
  type: 'SCAN',
  scanner,
  ticket,
});
export const deliver = (message: string, to?: string): Action => ({
  type: 'DELIVER',
  message,
  ...(to !== undefined && { to }),
});

/** The spare that a lane could go to next, if there is one that never had it. */
export function nextSpare(view: ObserverView, lane = STORY_GROUP): ScannerName | null {
  const group = groupIn(view, lane);
  return (
    SPARES.find(
      (name) =>
        group !== undefined &&
        group.movesLeft > 0 &&
        !group.path.includes(name) &&
        powerOf(view, name) === 'RUNNING',
    ) ?? null
  );
}

/**
 * The next ordinary step on the way to a point, or null if it has been reached. Ticket 145 is admitted
 * first, so that there is something that must not be forgotten. A second handover comes after the first.
 */
export function towards(moment: Moment, point: Point, leg: 1 | 2 = 1): Action | null {
  const { view } = moment;
  const { from, to, request, grant, receipt, point: now, leg: present } = handover(moment);
  if (groupIn(view)?.admittedTickets.includes(TICKET) !== true) {
    return scan('A', TICKET);
  }
  if (present < leg && now === 'confirmed') {
    const next = nextSpare(view);
    return next === null || point === 'before' ? null : ask(next, to);
  }
  if (present === leg && POINTS.indexOf(now) >= POINTS.indexOf(point)) {
    return null;
  }
  switch (now) {
    case 'before':
      return ask(to, from);
    case 'asked':
      return request && deliver(request.id);
    case 'read':
      return request && { type: 'COMMIT_TRANSFER', scanner: from, message: request.id };
    case 'released':
      return grant && deliver(grant.id);
    case 'taken':
      return receipt && deliver(receipt.id);
    case 'confirmed':
      return null;
  }
}

export const ask = (spare: string, from: string, lane = STORY_GROUP): Action => ({
  type: 'REQUEST_TRANSFER',
  scanner: spare,
  group: lane,
  from,
});

/** What goes wrong when somebody makes it go wrong. Before the first of these, all was as it should be. */
const EXPERIMENTS = new Set([
  'SCANNER_RESTARTED',
  'SCANNER_UNAVAILABLE',
  'SCANNER_LOST',
  'MESSAGE_DROPPED',
  'MESSAGE_DELAYED',
  'GRANT_REPEATED',
  'GRANT_REFUSED',
  'RECEIPT_REFUSED',
  'CONNECTION_RESTORED',
  'CONNECTION_LOST',
  'FORGERY_SHOWN',
]);

/** The first thing in this run that was not an ordinary step, or null. */
export const firstFailure = (events: readonly TraceEntry[]): TraceEntry | null =>
  events.find(({ kind }) => EXPERIMENTS.has(kind)) ?? null;

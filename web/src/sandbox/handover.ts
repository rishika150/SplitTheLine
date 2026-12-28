import type { Action } from '../api/client.ts';
import type { Message, ObserverView, TraceEntry } from '../api/types.ts';
import { STORY_GROUP, named } from '../text/words.ts';

/** The ticket that is shown first, and the next one. Both belong to the lane that changes hands. */
export const TICKET = 145;
export const NEXT_TICKET = 146;
/** A ticket of the other lane at A, which has nothing to do with the handover. */
export const OTHER_LANE_TICKET = 12;

export type ScannerName = 'A' | 'E' | 'F';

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

export interface Handover {
  /** The scanner that the lane goes to. */
  readonly spare: 'E' | 'F';
  readonly point: Point;
  readonly request: Message | null;
  readonly grant: Message | null;
  readonly receipt: Message | null;
}

export const scannerIn = (view: ObserverView, name: string) =>
  view.scanners.find((scanner) => scanner.name === name);

export const groupIn = (view: ObserverView) =>
  view.groups.find(({ label }) => label === STORY_GROUP);

export const powerOf = (view: ObserverView, name: string) =>
  scannerIn(view, name)?.power ?? 'LOST';

/** Reads from the scanners' records and the messages how far the handover of the lane has come. */
export function handover({ view, events }: Moment): Handover {
  const asked = events.findLast(
    ({ kind, group }) => kind === 'TRANSFER_REQUESTED' && group === STORY_GROUP,
  )?.scanner;
  const spare = asked === 'F' ? 'F' : 'E';
  const between = (type: Message['type'], from: string, to: string) =>
    view.messages.findLast(
      (one) =>
        one.type === type && one.group === STORY_GROUP && one.from === from && one.to === to,
    ) ?? null;
  const request = between('REQUEST', spare, 'A');
  const grant = between('GRANT', 'A', spare);
  const receipt = between('RECEIPT', spare, 'A');
  const a = named(scannerIn(view, 'A')?.groups ?? [], STORY_GROUP)?.status;
  return { spare, request, grant, receipt, point: pointOf() };

  function pointOf(): Point {
    if (a === 'SENT_CONFIRMED') {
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
    return scannerIn(view, 'A')?.requestsRead.includes(request.id) ? 'read' : 'asked';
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

/**
 * The next ordinary step on the way to a point, or null if it has been reached. Ticket 145 is admitted
 * first, so that there is something that must not be forgotten.
 */
export function towards(moment: Moment, point: Point): Action | null {
  const { spare, request, grant, receipt, point: now } = handover(moment);
  if (now === 'before' && groupIn(moment.view)?.admittedTickets.includes(TICKET) !== true) {
    return scan('A', TICKET);
  }
  if (POINTS.indexOf(now) >= POINTS.indexOf(point)) {
    return null;
  }
  switch (now) {
    case 'before':
      return { type: 'REQUEST_TRANSFER', scanner: spare, group: STORY_GROUP, from: 'A' };
    case 'asked':
      return request && deliver(request.id);
    case 'read':
      return request && { type: 'COMMIT_TRANSFER', scanner: 'A', message: request.id };
    case 'released':
      return grant && deliver(grant.id);
    case 'taken':
      return receipt && deliver(receipt.id);
    case 'confirmed':
      return null;
  }
}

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
]);

/** The first thing in this run that was not an ordinary step, or null. */
export const firstFailure = (events: readonly TraceEntry[]): TraceEntry | null =>
  events.find(({ kind }) => EXPERIMENTS.has(kind)) ?? null;

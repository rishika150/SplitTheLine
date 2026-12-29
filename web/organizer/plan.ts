import type { EventView, Plan } from './api.ts';

export const TICKETS_PER_LANE = 125;

export const nameOf = (device: number): string =>
  device >= 1 && device <= 26 ? String.fromCharCode(64 + device) : `${device}`;

export const laneCount = (tickets: number): number =>
  Math.max(0, Math.ceil(Math.max(0, Math.trunc(tickets) || 0) / TICKETS_PER_LANE));

export interface Draft {
  readonly name: string;
  readonly tickets: number;
  readonly maxTransfers: number;
  readonly scanners: number;
  readonly spares: number;
  /** In front of the number on each sign, unless a lane was given a name of its own. */
  readonly prefix: string;
  /** Only what somebody has changed, by lane. */
  readonly labels: Readonly<Record<number, string>>;
  readonly owners: Readonly<Record<number, number>>;
}

export const EMPTY: Draft = {
  name: '',
  tickets: 1000,
  maxTransfers: 2,
  scanners: 4,
  spares: 2,
  prefix: 'Blue',
  labels: {},
  owners: {},
};

export interface PlannedLane {
  readonly position: number;
  readonly label: string;
  readonly owner: number;
}

/** Neighbouring lanes go to the same scanner, and every scanner gets about as many as the others. */
export function lanes(draft: Draft): PlannedLane[] {
  const n = laneCount(draft.tickets);
  const digits = Math.max(2, `${n}`.length);
  const scanners = Math.max(1, draft.scanners);
  return Array.from({ length: n }, (_, position) => {
    const chosen = draft.owners[position];
    return {
      position,
      label:
        draft.labels[position] ?? `${draft.prefix.trim()} ${`${position + 1}`.padStart(digits, '0')}`.trim(),
      owner: chosen !== undefined && chosen <= scanners ? chosen : Math.floor((position * scanners) / n) + 1,
    };
  });
}

export const toPlan = (draft: Draft): Plan => ({
  name: draft.name.trim(),
  tickets: draft.tickets,
  maxTransfers: draft.maxTransfers,
  scanners: draft.scanners,
  spares: draft.spares,
  lanes: lanes(draft),
});

/** What was saved, so that it can be changed again. */
export function toDraft(event: EventView): Draft {
  const scanners = event.phones.filter(({ role }) => role === 'SCANNER').length;
  return {
    name: event.name,
    tickets: event.tickets,
    maxTransfers: event.maxTransfers,
    scanners,
    spares: event.phones.length - scanners,
    prefix: EMPTY.prefix,
    labels: Object.fromEntries(event.lanes.map(({ position, label }) => [position, label])),
    owners: Object.fromEntries(
      event.lanes.map(({ position, owner }) => [
        position,
        event.phones.find(({ name }) => name === owner)?.device ?? 1,
      ]),
    ),
  };
}

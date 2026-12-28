import type { ObserverView, TraceEntry } from '../api/types.ts';
import { type ScannerName, type Shown, TICKET } from '../sandbox/store.ts';
import { scannerCard } from './cards.ts';
import { STORY_GROUP, named, refusal } from './words.ts';

export interface Lane {
  readonly name: ScannerName;
  readonly role: string;
  /** Simulated, and null unless the scenario gives it one. */
  readonly battery: number | null;
  /** Whether the scanner may admit the tickets of the lane, by its own records. */
  readonly ready: boolean;
  readonly status: string;
  readonly note: string;
  /** What it answered, if it was the last one to be shown a ticket. */
  readonly answer: Answer | null;
}

export interface Answer {
  /** Another scan is another answer, also if it says the same. */
  readonly id: number;
  readonly text: 'Admitted' | 'Refused' | 'Not saved';
  readonly tone: 'admitted' | 'refused';
}

export type NextStep = 'scan' | 'scan-again' | 'handover';

export interface BoardText {
  readonly tickets: string;
  readonly connection: { readonly text: string; readonly offline: boolean };
  readonly lanes: readonly Lane[];
  readonly title: string;
  readonly note: string;
  /** Changes with every answer. */
  readonly moment: number;
  readonly next: NextStep;
}

export function boardText({ view, scans }: Shown): BoardText {
  const last = scans.at(-1) ?? null;
  const group = laneOf(view);
  return {
    tickets: group === undefined ? '' : `Tickets ${group.firstTicket}–${group.lastTicket}`,
    connection: connection(view),
    lanes: (['A', 'E'] as const).map((name) => lane(view, name, last)),
    ...told(last),
    moment: last?.sequence ?? 0,
    next: nextStep(scans),
  };
}

export const laneOf = (view: ObserverView) =>
  view.event.groups.find(({ label }) => label === STORY_GROUP);

/** A scan counts as an admission only if the scanner has written it down. */
export const admitted = ({ kind, journalSequence }: TraceEntry): boolean =>
  kind === 'SCAN_ADMITTED' && journalSequence !== null;

function connection(view: ObserverView): BoardText['connection'] {
  const cut = view.scanners.filter(
    ({ name, connected }) => (name === 'A' || name === 'E') && !connected,
  );
  return cut.length === 2
    ? { text: 'Both offline', offline: true }
    : cut.length === 0
      ? { text: 'Both online', offline: false }
      : { text: `${cut[0]?.name ?? ''} offline`, offline: true };
}

function lane(view: ObserverView, name: ScannerName, last: TraceEntry | null): Lane {
  const scanner = view.scanners.find((one) => one.name === name);
  const group = named(scanner?.groups ?? [], STORY_GROUP);
  const size = laneOf(view);
  const usual = scanner?.power === 'RUNNING' && scanner.phase === 'OPEN';
  const base = {
    name,
    role: scanner?.role === 'SPARE' ? 'Spare' : 'Scanner',
    battery: scanner?.simulatedBattery ?? null,
    ready: usual && group?.status === 'ACTIVE',
    answer: last?.scanner === name ? answer(last) : null,
  };
  if (usual && group === undefined) {
    return { ...base, status: 'Standby', note: 'No lane assigned' };
  }
  if (base.ready && size !== undefined) {
    const used = group?.usedTickets?.length ?? 0;
    const left = size.lastTicket - size.firstTicket + 1 - used;
    return {
      ...base,
      status: 'Can admit',
      note: used === 0 ? 'No tickets used' : `${used} used · ${left} left`,
    };
  }
  // Nothing that can be done here leads to this. If it happens anyway, it is said as in the story.
  const { status, note } = scannerCard({ kind: 'observer', view, events: [], partial: null }, name);
  return { ...base, status, note };
}

function answer(scan: TraceEntry): Answer {
  const id = scan.sequence;
  if (admitted(scan)) {
    return { id, text: 'Admitted', tone: 'admitted' };
  }
  return { id, text: scan.kind === 'SCAN_REJECTED' ? 'Refused' : 'Not saved', tone: 'refused' };
}

/** What happened, and the reason that the scanner gave for it. */
function told(scan: TraceEntry | null): { title: string; note: string } {
  if (scan === null) {
    return { title: `Scan ticket ${TICKET}`, note: `Drag ${TICKET} to A or tap the scanner.` };
  }
  const who = scan.scanner ?? 'The scanner';
  const ticket = scan.ticket ?? TICKET;
  if (admitted(scan)) {
    return {
      title: `${ticket} admitted at ${who}.`,
      note: `${who} has it on record now. Show the same ticket again.`,
    };
  }
  switch (scan.outcome) {
    case 'WRONG_GROUP':
      return {
        title: `${who} refused ${ticket}.`,
        note: `Wrong group. ${who} cannot tell whether this ticket was used.`,
      };
    case 'ALREADY_ADMITTED':
      return {
        title: `${ticket} was already used.`,
        note: `${who} refused it. The handover is in the guided story, a separate run.`,
      };
    default:
      return {
        title:
          scan.kind === 'SCAN_REJECTED'
            ? `${who} refused ${ticket}.`
            : `${who} did not admit ${ticket}.`,
        note: `The reason it gave: ${refusal(scan.outcome)}.`,
      };
  }
}

/** One thing to do next. Everything else stays possible. */
function nextStep(scans: readonly TraceEntry[]): NextStep {
  if (!scans.some(admitted)) {
    return 'scan';
  }
  return scans.some(({ outcome }) => outcome === 'ALREADY_ADMITTED') ? 'handover' : 'scan-again';
}

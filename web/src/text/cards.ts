import type { GroupAuthority, LocalEntry, ObserverView, ServerView } from '../api/types.ts';
import type { Scene } from '../story/scenes.ts';
import { STORY_GROUP, type ScanResult, count, named, scanResults, sentence } from './words.ts';

export type StatusIcon = 'admits' | 'locked' | 'waiting' | 'closed' | 'away' | 'unknown' | 'evidence';

/** What a panel says about one scanner, from the chosen perspective. */
export interface ScannerCard {
  readonly name: string;
  /** Simulated, and null unless the scenario gives this perspective one. */
  readonly battery: number | null;
  readonly known: boolean;
  readonly icon: StatusIcon;
  /** Always about the group of the story, if it is about a group at all. */
  readonly status: string;
  readonly note: string;
  readonly scans: readonly ScanResult[];
  /** A ticket that was refused because the note already had it. Then the note is the reason. */
  readonly because: number | null;
  /** The scanner's other groups, because giving one up does not concern them. */
  readonly others: string | null;
}

interface Known {
  readonly name: string;
  readonly simulatedBattery: number | null;
  readonly phase: 'READY' | 'OPEN' | 'CLOSED';
  readonly groups: readonly GroupAuthority[];
  readonly lastAdmission: number | null;
}

export function scannerCard(scene: Scene, name: string): ScannerCard {
  switch (scene.kind) {
    case 'observer': {
      const scanner = scene.view.scanners.find((candidate) => candidate.name === name);
      if (scanner === undefined) {
        return unknownCard(name, 'Not part of this event');
      }
      return scanner.power === 'RUNNING'
        ? knownCard(scanner, scene.events)
        : awayCard(scanner);
    }
    case 'scanner':
      return scene.view.name === name
        ? knownCard(scene.view, scene.events)
        : heardOf(scene.view.others, name);
    case 'server':
      return reported(scene.view, name);
  }
}

function knownCard(scanner: Known, events: readonly LocalEntry[]): ScannerCard {
  const group = named(scanner.groups, STORY_GROUP);
  const scans = scanResults(events, scanner.name);
  const admitted = scans.filter(({ tone }) => tone === 'admitted').map(({ ticket }) => ticket);
  const base = {
    name: scanner.name,
    battery: scanner.simulatedBattery,
    known: true,
    scans,
    because:
      events.find(
        ({ kind, scanner: where, outcome, ticket }) =>
          kind === 'SCAN_REJECTED' &&
          where === scanner.name &&
          outcome === 'ALREADY_ADMITTED' &&
          !admitted.includes(ticket),
      )?.ticket ?? null,
    others: otherGroups(scanner),
  };
  if (scanner.phase === 'CLOSED') {
    const uploaded = events.some(
      (event) => event.kind === 'EVIDENCE_UPLOADED' && event.scanner === scanner.name,
    );
    return {
      ...base,
      icon: 'closed',
      status: 'Closed',
      note: uploaded ? 'Journal uploaded' : 'Journal signed',
    };
  }
  if (scanner.phase === 'READY') {
    return { ...base, icon: 'waiting', status: 'Not open yet', note: 'Enrolled' };
  }
  const used = group?.usedTickets ?? [];
  switch (group?.status) {
    case 'ACTIVE':
      return {
        ...base,
        icon: 'admits',
        status: `Lane active · ${STORY_GROUP}`,
        note: used.length === 0 ? 'No ticket used yet' : `Knows ${sentence(used)} as used`,
      };
    case 'REQUESTED':
      return {
        ...base,
        icon: 'waiting',
        status: `Asked for ${STORY_GROUP}`,
        note: 'Waiting for the code',
      };
    case 'SENT_UNCONFIRMED':
      return {
        ...base,
        icon: 'locked',
        status: `Locked for ${STORY_GROUP}`,
        note: 'No receipt yet',
      };
    case 'SENT_CONFIRMED':
      return {
        ...base,
        icon: 'locked',
        status: `Locked for ${STORY_GROUP}`,
        note: 'Receipt saved',
      };
    case undefined:
      return { ...base, icon: 'waiting', status: 'Standing by', note: 'Spare, holds no group' };
  }
}

function otherGroups({ groups, phase }: Known): string | null {
  const active = groups.filter(
    ({ label, status }) => label !== STORY_GROUP && status === 'ACTIVE',
  );
  if (active.length === 0 || phase === 'READY') {
    return null;
  }
  const names = sentence(active.map(({ label }) => label));
  if (phase === 'CLOSED') {
    return `${names} is closed too`;
  }
  const holdsBoth = named(groups, STORY_GROUP)?.status === 'ACTIVE';
  return `${holdsBoth ? 'Also' : 'Still'} admits ${names}`;
}

function awayCard(scanner: ObserverView['scanners'][number]): ScannerCard {
  return {
    name: scanner.name,
    battery: scanner.simulatedBattery,
    known: true,
    icon: 'away',
    status: scanner.power === 'LOST' ? 'Lost' : 'Switched off',
    note: 'Still counts as holding what it held',
    scans: [],
    because: null,
    others: null,
  };
}

function unknownCard(name: string, note: string): ScannerCard {
  return {
    name,
    battery: null,
    known: false,
    icon: 'unknown',
    status: 'Unknown',
    note,
    scans: [],
    because: null,
    others: null,
  };
}

/** What a scanner has in writing about another one. It is never about the present. */
function heardOf(
  others: readonly { name: string; known: readonly { kind: string; group: string }[] }[],
  name: string,
): ScannerCard {
  const fact = others
    .find((other) => other.name === name)
    ?.known.findLast(({ group }) => group === STORY_GROUP);
  if (fact === undefined) {
    return unknownCard(name, 'Nothing in writing from it');
  }
  return {
    ...unknownCard(name, 'In writing. Unknown since then'),
    icon: 'evidence',
    status:
      fact.kind === 'RECEIVED_GROUP'
        ? `Received ${STORY_GROUP}`
        : fact.kind === 'GAVE_GROUP_UP'
          ? `Gave up ${STORY_GROUP}`
          : 'Sent something signed',
  };
}

function reported(view: ServerView, name: string): ScannerCard {
  const evidence = view.evidence.find(({ scanner }) => scanner === name);
  if (evidence === undefined || evidence.state === 'NONE') {
    const assigned = view.event.groups
      .filter(({ firstOwner }) => firstOwner === name)
      .map(({ label }) => label);
    return unknownCard(
      name,
      assigned.length === 0 ? 'Enrolled as a spare' : `Assigned ${sentence(assigned)} at first`,
    );
  }
  const tickets = view.admissions
    .filter(({ scanner }) => scanner === name)
    .map(({ ticket }) => ticket);
  return {
    ...unknownCard(
      name,
      tickets.length === 0 ? 'Reports no admission' : `Reports ${sentence(tickets)} admitted`,
    ),
    icon: 'evidence',
    status: evidence.state === 'FINAL' ? 'Journal complete' : 'Journal incomplete',
    others: count(evidence.entries, 'journal entry', 'journal entries'),
  };
}

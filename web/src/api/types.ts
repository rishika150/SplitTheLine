/**
 * The parts of the server's responses that this application uses. The server's own tests keep the
 * complete list in contract.txt, and ours check these definitions against its documented examples.
 */
import {
  type Decoded,
  boolean,
  integer,
  list,
  nullable,
  object,
  oneOf,
  string,
} from './decode.ts';

export const runView = object({
  id: string,
  mode: string,
  status: oneOf('ACTIVE', 'COMPLETED', 'SCENARIO_FAILED', 'BROKEN'),
  step: integer,
  milestone: nullable(integer),
  milestones: nullable(integer),
});
export type RunView = Decoded<typeof runView>;

const eventView = object({
  name: string,
  tickets: integer,
  groups: list(
    object({ label: string, firstTicket: integer, lastTicket: integer, firstOwner: string }),
  ),
  scanners: list(object({ name: string, role: string })),
});

const groupAuthority = object({
  label: string,
  status: oneOf('REQUESTED', 'ACTIVE', 'SENT_UNCONFIRMED', 'SENT_CONFIRMED'),
  usedTickets: nullable(list(integer)),
  unknown: list(string),
});
export type GroupAuthority = Decoded<typeof groupAuthority>;

const phase = oneOf('READY', 'OPEN', 'CLOSED');

const traceEntry = object({
  sequence: integer,
  step: integer,
  kind: string,
  scanner: nullable(string),
  group: nullable(string),
  ticket: nullable(integer),
  /** Only the observer sees which code an event is about. */
  message: nullable(string),
  other: nullable(string),
  outcome: nullable(string),
  reason: nullable(string),
  /** The entry of the scanner's journal. Null for what it did not write down. */
  journalSequence: nullable(integer),
});
export type TraceEntry = Decoded<typeof traceEntry>;

export const traceView = object({ perspective: string, step: integer, events: list(traceEntry) });

const attempt = object({
  step: integer,
  shownTo: string,
  result: oneOf('READ', 'DROPPED', 'NOT_SHOWN'),
});

const message = object({
  id: string,
  type: oneOf('REQUEST', 'GRANT', 'RECEIPT'),
  group: string,
  from: string,
  to: string,
  state: oneOf('WAITING', 'DELAYED', 'MISSED', 'DELIVERED'),
  createdAtStep: integer,
  attempts: list(attempt),
});
export type Message = Decoded<typeof message>;

const expectation = object({ what: string, expected: string, actual: string, met: boolean });
export type Expectation = Decoded<typeof expectation>;

const guide = object({
  status: oneOf('IN_PROGRESS', 'COMPLETED', 'FAILED'),
  completed: integer,
  milestones: list(
    object({
      number: integer,
      id: string,
      name: string,
      decision: boolean,
      step: nullable(integer),
      results: list(expectation),
    }),
  ),
});
export type Guide = Decoded<typeof guide>;

const coverage = object({ complete: boolean, missing: list(string) });

export const observerView = object({
  perspective: oneOf('OBSERVER'),
  step: integer,
  event: eventView,
  scanners: list(
    object({
      name: string,
      role: string,
      simulatedBattery: nullable(integer),
      power: oneOf('RUNNING', 'OFF', 'LOST'),
      connected: boolean,
      phase,
      groups: list(groupAuthority),
      lastAdmission: nullable(integer),
    }),
  ),
  groups: list(
    object({
      label: string,
      state: oneOf('HELD', 'IN_TRANSIT', 'HOLDER_UNAVAILABLE', 'CLOSED'),
      holder: nullable(string),
      admittedTickets: list(integer),
    }),
  ),
  messages: list(message),
  totals: object({
    admitted: integer,
    duplicateAdmissions: integer,
    rejected: integer,
    failed: integer,
    transfers: integer,
  }),
  server: object({ coverage, reconciliation: string }),
  monitor: object({ status: oneOf('VERIFIED', 'INSUFFICIENT_EVIDENCE', 'VIOLATED') }),
  guide: nullable(guide),
});
export type ObserverView = Decoded<typeof observerView>;

export const scannerView = object({
  perspective: string,
  step: integer,
  name: string,
  simulatedBattery: nullable(integer),
  available: boolean,
  connected: boolean,
  phase,
  event: eventView,
  groups: list(groupAuthority),
  lastAdmission: nullable(integer),
  others: list(
    object({
      name: string,
      known: list(object({ kind: string, group: string, evidence: string })),
    }),
  ),
  toShow: list(object({ type: string, group: string, to: string })),
  answers: list(traceEntry),
});
export type ScannerView = Decoded<typeof scannerView>;

export const serverView = object({
  perspective: oneOf('SERVER'),
  step: integer,
  event: eventView,
  evidence: list(
    object({
      scanner: string,
      state: oneOf('NONE', 'PARTIAL', 'FINAL'),
      entries: integer,
      reachable: boolean,
    }),
  ),
  coverage,
  admissions: list(object({ ticket: integer, group: string, scanner: string })),
  transfers: list(
    object({ group: string, from: string, to: string, reportedBy: list(string) }),
  ),
  conflictingTickets: list(integer),
  reconciliation: string,
});
export type ServerView = Decoded<typeof serverView>;

export const commandView = object({ commandId: string, fromStep: integer, run: runView });
export type CommandView = Decoded<typeof commandView>;

export const apiError = object({ code: string, reason: nullable(string) });

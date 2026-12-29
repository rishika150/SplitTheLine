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
  /** Where a copy was made. A reset goes back there. */
  origin: nullable(object({ run: string, step: integer })),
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

const noticed = {
  sequence: integer,
  kind: string,
  scanner: nullable(string),
  group: nullable(string),
  ticket: nullable(integer),
  other: nullable(string),
  outcome: nullable(string),
  reason: nullable(string),
  /** The entry of the scanner's journal. Null for what it did not write down. */
  journalSequence: nullable(integer),
};
/** An event as a scanner or the server noticed it. Nothing in it counts what happens elsewhere. */
const localEntry = object(noticed);
export type LocalEntry = Decoded<typeof localEntry>;

/** An event as the observer sees it, with the step and the code that it belongs to. */
const traceEntry = object({ ...noticed, step: integer, message: nullable(string) });
export type TraceEntry = Decoded<typeof traceEntry>;

export const traceView = object({ perspective: string, step: integer, events: list(traceEntry) });
/** `recent` answers the question of this page how much of it is new. The scanner does not know that. */
export const localTraceView = object({
  perspective: string,
  recent: integer,
  events: list(localEntry),
});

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
  /** Of the signed bytes. */
  size: integer,
  createdAtStep: integer,
  /** When a delayed message will be shown. */
  dueAtStep: nullable(integer),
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

/** Why nobody can admit a group. */
const cause = oneOf(
  'NOT_OPEN',
  'HOLDER_OFF',
  'HOLDER_LOST',
  'GRANT_ON_ITS_WAY',
  'SENDER_OFF',
  'RECIPIENT_OFF',
  'GRANT_LOST',
  'RECIPIENT_LOST',
);
export type Cause = Decoded<typeof cause>;

/** Whether the journals that have arrived add up. */
const reconciliation = oneOf('INCOMPLETE', 'RECONCILED', 'CONTRADICTORY');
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
      /** Requests that it could answer now. */
      requestsRead: list(string),
      lastAdmission: nullable(integer),
    }),
  ),
  groups: list(
    object({
      label: string,
      state: oneOf('HELD', 'IN_TRANSIT', 'HOLDER_UNAVAILABLE', 'CLOSED'),
      holder: nullable(string),
      availability: oneOf('AVAILABLE', 'PAUSED', 'STOPPED', 'CLOSED'),
      cause: nullable(cause),
      admittedTickets: list(integer),
      path: list(string),
      movesLeft: integer,
    }),
  ),
  messages: list(message),
  /** Refused scans. No scanner writes these down. */
  rejected: list(
    object({
      event: integer,
      step: integer,
      scanner: string,
      ticket: integer,
      group: nullable(string),
      outcome: string,
      reason: nullable(string),
      /** What was shown, if it was no genuine ticket. */
      forgery: nullable(string),
      /** Whether it had been admitted anywhere by then. Only the observer can tell. */
      usedBefore: nullable(boolean),
    }),
  ),
  totals: object({
    admitted: integer,
    duplicateAdmissions: integer,
    rejected: integer,
    failed: integer,
    transfers: integer,
  }),
  server: object({ coverage, reconciliation }),
  monitor: object({ status: oneOf('VERIFIED', 'INSUFFICIENT_EVIDENCE', 'VIOLATED') }),
  assessment: object({
    safety: oneOf('NO_VIOLATION_SEEN', 'VIOLATED'),
    brokenRules: list(string),
    stopped: list(string),
    paused: list(string),
    evidence: oneOf('COMPLETE', 'INCOMPLETE'),
    unseen: list(object({ scanner: string, forGood: boolean, lastHeld: list(string) })),
  }),
  guide: nullable(guide),
});
export type ObserverView = Decoded<typeof observerView>;

export const scannerView = object({
  perspective: string,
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
  answers: list(localEntry),
  recent: integer,
  journal: list(
    object({ sequence: integer, kind: string, group: nullable(string), ticket: nullable(integer) }),
  ),
});
export type ScannerView = Decoded<typeof scannerView>;

export const serverView = object({
  perspective: oneOf('SERVER'),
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
  reconciliation,
});
export type ServerView = Decoded<typeof serverView>;

const action = object({
  type: string,
  scanner: nullable(string),
  ticket: nullable(integer),
  group: nullable(string),
  from: nullable(string),
  message: nullable(string),
  to: nullable(string),
  actions: nullable(integer),
  forgery: nullable(string),
});
export type ActionView = Decoded<typeof action>;

/** What is possible in the simulated world now. Whether a scanner agrees is another question. */
export const actionsView = object({
  step: integer,
  accepted: boolean,
  choices: object({
    firstTicket: integer,
    lastTicket: integer,
    groups: list(string),
    scanners: list(string),
    longestDelay: integer,
    forgeries: list(
      object({ name: string, kind: oneOf('TICKET', 'REQUEST', 'GRANT', 'RECEIPT') }),
    ),
  }),
  options: list(object({ action, possible: boolean, obstacle: nullable(string) })),
});
export type ActionsView = Decoded<typeof actionsView>;

const signedRecord = object({
  type: oneOf('TICKET', 'REQUEST', 'GRANT', 'RECEIPT'),
  message: nullable(string),
  entry: nullable(integer),
  forgery: nullable(string),
  size: integer,
  parts: list(
    object({ digest: string, signer: string, fields: list(object({ name: string, value: string })) }),
  ),
  valid: boolean,
  problem: nullable(string),
});
export type SignedRecord = Decoded<typeof signedRecord>;
export const recordsView = object({ perspective: string, records: list(signedRecord) });

export const replayView = object({
  equivalent: boolean,
  steps: integer,
  events: integer,
  differences: list(string),
});
export type ReplayView = Decoded<typeof replayView>;

export const stepsView = object({ steps: list(object({ step: integer, action })) });
export const runsView = object({ runs: list(runView) });

export const commandView = object({ commandId: string, fromStep: integer, run: runView });
export type CommandView = Decoded<typeof commandView>;

export const apiError = object({ code: string, reason: nullable(string) });

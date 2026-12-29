import { describe as suite, expect, it } from 'vitest';
import { Refusal, type EventView, type Incident, type Phone } from './api.ts';
import { resultText } from './parts/AddEvidence.tsx';
import { EMPTY, laneCount, lanes, toPlan } from './plan.ts';
import { parse, toIncident } from './routes.ts';
import { STATUS, describe, endedText, journalText, nextStep, problemText, some } from './words.ts';

const incident = (kind: string, more: Partial<Incident> = {}): Incident => ({
  key: `${kind}:x`,
  kind,
  weight: 'MISSING',
  phone: 'A',
  lane: 'Blue 02',
  ticket: null,
  facts: [],
  phones: [],
  evidence: [],
  ...more,
});

const phone = (more: Partial<Phone> = {}): Phone => ({
  device: 1,
  name: 'A',
  role: 'SCANNER',
  registered: true,
  fingerprint: '7F3A',
  joined: true,
  opened: true,
  closed: false,
  heardAt: null,
  journal: 'OPEN',
  unbrokenTo: 3,
  missing: [],
  admissions: 1,
  waitingFor: [],
  ...more,
});

const event = (more: Partial<EventView>): EventView => ({
  id: 'x',
  name: 'Fair',
  phase: 'CLOSING',
  tickets: 500,
  maxTransfers: 2,
  createdAt: '2026-12-29T20:00:00Z',
  fingerprint: '7F3A',
  fitsOneCode: true,
  phones: [phone()],
  lanes: [],
  report: null,
  refused: null,
  conclusion: null,
  ...more,
});

// The names are those of Incident.Kind in the service.
const KINDS = [
  'DUPLICATE_ADMISSION',
  'CONFLICTING_GRANTS',
  'FORKED_JOURNAL',
  'CONFLICTING_END',
  'IMPOSSIBLE_ENTRY',
  'USED_TICKETS_LOST',
  'HANDOVER_NOT_RECORDED',
  'RECEIPT_WITHOUT_IMPORT',
  'NO_JOURNAL',
  'MISSING_ENTRIES',
  'NOT_CLOSED',
  'HANDOVER_NOT_RECEIVED',
  'UNEXPLAINED_USE',
  'OPEN_REQUEST',
];

suite('incidents', () => {
  it.each(KINDS)('explains %s in full sentences', (kind) => {
    const text = describe(incident(kind, { ticket: 145, facts: [3, 4], phones: ['E', 'F'] }));
    for (const part of [text.what, text.meaning, text.todo]) {
      expect(part).toMatch(/^[A-Z].*[.]$/s);
      expect(part).not.toMatch(/undefined|null|NaN|[A-Z]+_[A-Z]+/);
    }
    expect(text.title).not.toMatch(/undefined|null|_|\.$/);
  });

  it('names the phones that admitted a ticket twice', () => {
    const ref = { device: 1, digest: '', kind: 'ADMITTED' };
    const text = describe(
      incident('DUPLICATE_ADMISSION', {
        ticket: 146,
        evidence: [
          { ...ref, phone: 'A', sequence: 4 },
          { ...ref, phone: 'E', sequence: 7 },
        ],
      }),
    );
    expect(text.title).toBe('Ticket 146 was admitted twice');
    expect(text.what).toBe('It is in 2 journal entries: entry 4 of phone A and entry 7 of phone E.');
  });

  it('does not speak of two phones where there was one', () => {
    const ref = { device: 1, digest: '', kind: 'ADMITTED', phone: 'A' };
    const { todo } = describe(
      incident('DUPLICATE_ADMISSION', {
        ticket: 4,
        evidence: [
          { ...ref, sequence: 10 },
          { ...ref, sequence: 11 },
        ],
      }),
    );
    expect(todo).toContain('an incident about phone A');
    expect(todo).not.toContain('two phones');
  });

  it('tells a settled request from one that may still be answered', () => {
    expect(describe(incident('OPEN_REQUEST', { facts: [1, 1], phones: ['A'] })).meaning).toContain(
      'no answer can come any more',
    );
    expect(describe(incident('OPEN_REQUEST', { facts: [1, 0], phones: ['A'] })).meaning).toContain(
      'may still be on its way',
    );
  });

  it('names gaps', () => {
    expect(describe(incident('MISSING_ENTRIES', { facts: [3, 3] })).what).toContain('entry 3.');
    expect(describe(incident('MISSING_ENTRIES', { facts: [3, 4, 9, 9] })).what).toContain(
      'entries 3 to 4 and 9.',
    );
    expect(journalText(phone({ journal: 'GAPS', missing: [{ first: 3, last: 4 }] }))).toBe('Missing 3 to 4');
    expect(some([1, 2, 3], 2)).toBe('1, 2 and 1 more');
  });
});

suite('what comes next', () => {
  const report = (status: keyof typeof STATUS) => ({
    status,
    evidenceRevision: 1,
    totals: { tickets: 500, admitted: 1, admittedAgain: 0, unexplained: 0 },
    completeJournals: 1,
    finishedLanes: 0,
    incidents: [],
  });

  it('offers a conclusion only if everything adds up', () => {
    expect(nextStep(event({ report: report('RECONCILED') })).action).toBe('conclude');
    expect(nextStep(event({ report: report('INCOMPLETE') })).action).toBe('evidence');
    expect(nextStep(event({ report: report('CONTRADICTORY') })).action).toBe('investigate');
  });

  it('asks for the phones that are missing', () => {
    const draft = event({ phase: 'DRAFT', phones: [phone({ registered: false }), phone({ name: 'B' })] });
    expect(nextStep(draft)).toMatchObject({ title: 'Register phone A', action: null });
    expect(nextStep(event({ phase: 'DRAFT' })).action).toBe('seal');
  });
});

suite('conclusions', () => {
  const concluded = {
    at: '2026-12-29T22:00:00Z',
    by: 'Someone',
    admitted: 2,
    endedAt: null,
    endedBy: null,
    endedStatus: null,
  };

  it('says nothing as long as it holds, and always says why it does not', () => {
    expect(endedText(concluded)).toBeNull();
    for (const endedStatus of ['RECONCILED', 'INCOMPLETE', 'CONTRADICTORY'] as const) {
      const text = endedText({ ...concluded, endedAt: concluded.at, endedBy: 'A C', endedStatus });
      expect(text).toContain('concluded with 2 tickets admitted');
      expect(text).toContain('from phone A and C');
    }
  });
});

suite('uploads', () => {
  const batch = {
    outcome: 'ACCEPTED' as const,
    device: 1,
    reason: null,
    newEntries: 3,
    repeatedEntries: 0,
    newRefusals: 1,
  };

  it('says what was new', () => {
    expect(resultText([batch], event({}))).toBe('Phone A: 3 new entries and 1 refused scan.');
    expect(resultText([{ ...batch, outcome: 'REPEATED', newEntries: 0, newRefusals: 0 }], event({}))).toBe(
      'Phone A: nothing new, all of it was here already.',
    );
  });

  it('never calls a forged file accepted', () => {
    const forged = { ...batch, outcome: 'REJECTED' as const, device: null, reason: 'BAD_SIGNATURE' };
    expect(resultText([{ ...forged, newEntries: 0, newRefusals: 0 }], event({}))).toBe(
      'Turned away. It is not genuine, or it was changed on the way.',
    );
  });

  it('says that a contradiction is kept', () => {
    expect(resultText([{ ...batch, outcome: 'CONFLICTING' }], event({}))).toContain('Both are kept.');
  });
});

suite('plans', () => {
  it('covers every ticket and shares the lanes out', () => {
    expect([0, 1, 125, 126, 1000].map(laneCount)).toEqual([0, 1, 1, 2, 8]);
    const plan = toPlan({ ...EMPTY, name: ' Fair ' });
    expect(plan.name).toBe('Fair');
    expect(plan.lanes.map(({ owner }) => owner)).toEqual([1, 1, 2, 2, 3, 3, 4, 4]);
    expect(plan.lanes[1]).toEqual({ position: 1, label: 'Blue 02', owner: 1 });
  });

  it('does not leave a lane at a scanner that is gone', () => {
    const draft = { ...EMPTY, scanners: 2, owners: { 0: 4, 1: 2 } };
    expect(
      lanes(draft)
        .slice(0, 2)
        .map(({ owner }) => owner),
    ).toEqual([1, 2]);
  });
});

suite('addresses', () => {
  it('leads to an incident and back', () => {
    const key = 'DUPLICATE_ADMISSION:lane-1:ticket-146';
    expect(parse(toIncident('id-1', key))).toEqual({
      page: 'event',
      id: 'id-1',
      section: 'incidents',
      incident: key,
    });
    expect(parse('#event/id-1/nonsense')).toMatchObject({ section: 'overview' });
    expect(parse('')).toEqual({ page: 'events' });
  });
});

it('says what is wrong in words', () => {
  expect(problemText(new Refusal('WRONG_CONTENT', 'BAD_KEY'))).toBe(
    'This is not the code that a new phone shows.',
  );
  expect(problemText(new Refusal('NO_CODE_FOUND', null))).toContain('No code can be read');
});

import { describe, expect, it } from 'vitest';
import type { GroupAuthority, ObserverView, TraceEntry } from '../api/types.ts';
import type { Scene } from '../story/scenes.ts';
import { examples } from '../test/examples.ts';
import { scannerCard } from './cards.ts';
import { exchanges, nothingBetween } from './exchange.ts';
import { admissionResult, scannerSays, serverSays, told } from './narration.ts';
import { summary } from './summary.ts';
import { refusal, scanResults } from './words.ts';

const AFTER = 9;
const observer: Scene = { kind: 'observer', view: examples.observer, events: [] };
const a: Scene = {
  kind: 'scanner',
  view: examples.scannerA,
  events: examples.scannerA.answers.filter(({ step }) => step > AFTER),
};
const e: Scene = {
  kind: 'scanner',
  view: examples.scannerE,
  events: examples.scannerE.answers.filter(({ step }) => step > AFTER),
};
const server: Scene = { kind: 'server', view: examples.server };

const everythingSaid = (scene: Scene) =>
  JSON.stringify([
    scannerCard(scene, 'A'),
    scannerCard(scene, 'E'),
    exchanges(scene, AFTER),
    summary(scene),
    scene.kind === 'server'
      ? serverSays(scene.view)
      : scene.kind === 'scanner'
        ? scannerSays(scene.view)
        : null,
  ]);

describe('at the lost receipt', () => {
  it('the observer sees both scanners and the loss', () => {
    expect(scannerCard(observer, 'A')).toMatchObject({
      status: 'Locked for Blue 02',
      others: 'Still admits Blue 01',
      battery: 2,
    });
    expect(scannerCard(observer, 'E')).toMatchObject({
      status: 'Can admit Blue 02',
      icon: 'admits',
      note: 'Knows 145 as used',
      battery: 86,
    });
    expect(exchanges(observer, AFTER)).toEqual([
      { text: 'Handover delivered', towards: 'right', state: 'arrived', fresh: false },
      { text: 'Receipt lost', towards: 'left', state: 'lost', fresh: true },
    ]);
    expect(summary(observer)).toEqual({
      tickets: 'Tickets 126–250',
      used: '1 used',
      connection: 'A and E offline',
    });
  });

  it('A knows that nothing has come back, and nothing about E', () => {
    expect(scannerCard(a, 'A').status).toBe('Locked for Blue 02');
    expect(scannerCard(a, 'E')).toMatchObject({ known: false, status: 'Unknown', battery: null });
    expect(exchanges(a, AFTER)).toContainEqual({
      text: 'No receipt so far',
      towards: null,
      state: 'open',
      fresh: false,
    });
    expect(exchanges(a, AFTER).some(({ state }) => state !== 'open')).toBe(false);
    expect(summary(a).used).toBe('1 known used');
    expect(everythingSaid(a)).not.toMatch(/lost|delivered|86/i);
  });

  it('E knows the handover, and not that its receipt was lost', () => {
    expect(scannerCard(e, 'A')).toMatchObject({
      status: 'Gave up Blue 02',
      icon: 'evidence',
      battery: null,
    });
    expect(exchanges(e, AFTER).map(({ text }) => text)).toEqual([
      'Handover received',
      'Receipt shown',
    ]);
    expect(everythingSaid(e)).not.toMatch(/lost|locked/i);
  });

  it('the server knows how it began, and says that usage is unknown and not none', () => {
    expect(scannerCard(server, 'A').note).toBe('Assigned Blue 01 and Blue 02 at first');
    expect(scannerCard(server, 'E').note).toBe('Enrolled as a spare');
    expect(exchanges(server, AFTER)).toEqual([]);
    expect(nothingBetween(server)).toBe('Nothing uploaded');
    expect(summary(server)).toMatchObject({ used: 'Usage unknown', connection: '0 of 6 journals' });
    expect(everythingSaid(server)).not.toMatch(/145|receipt|locked|lost|0 used/i);
  });
});

describe('a scanner', () => {
  const group = (status: GroupAuthority['status'], label = 'Blue 02'): GroupAuthority => ({
    label,
    status,
    usedTickets: status === 'REQUESTED' ? null : [],
    unknown: [],
  });
  const scanner = (change: Partial<ObserverView['scanners'][number]>): Scene => ({
    kind: 'observer',
    events: [],
    view: {
      ...examples.observer,
      scanners: examples.observer.scanners.map((s) => (s.name === 'E' ? { ...s, ...change } : s)),
    },
  });

  it.each([
    [{ groups: [group('ACTIVE')] }, 'Can admit Blue 02', 'admits'],
    [{ groups: [group('REQUESTED')] }, 'Asked for Blue 02', 'waiting'],
    [{ groups: [group('SENT_UNCONFIRMED')] }, 'Locked for Blue 02', 'locked'],
    [{ groups: [group('SENT_CONFIRMED')] }, 'Locked for Blue 02', 'locked'],
    [{ groups: [] }, 'Standing by', 'waiting'],
    [{ phase: 'CLOSED' }, 'Closed', 'closed'],
    [{ phase: 'READY' }, 'Not open yet', 'waiting'],
    [{ power: 'OFF' }, 'Switched off', 'away'],
    [{ power: 'LOST' }, 'Lost', 'away'],
  ] as const)('%j is said as "%s"', (change, status, icon) => {
    expect(scannerCard(scanner(change), 'E')).toMatchObject({ status, icon });
  });

  it('tells an unconfirmed handover from a confirmed one', () => {
    const notes = (['SENT_UNCONFIRMED', 'SENT_CONFIRMED'] as const).map(
      (status) => scannerCard(scanner({ groups: [group(status)] }), 'E').note,
    );
    expect(notes).toEqual(['No receipt yet', 'Receipt saved']);
  });
});

describe('the result at the end', () => {
  const ended = (
    totals: Partial<ObserverView['totals']>,
    status: ObserverView['monitor']['status'] = 'VERIFIED',
  ): ObserverView => ({
    ...examples.completed,
    totals: { ...examples.completed.totals, ...totals },
    monitor: { status },
  });

  it('is what the server counted', () => {
    expect(told('synced', examples.completed)?.title).toBe('Two tickets admitted. No duplicates.');
    expect(admissionResult(ended({ admitted: 0 }))).toBe('No tickets admitted. No duplicates.');
    expect(admissionResult(ended({ admitted: 1 }))).toBe('One ticket admitted. No duplicates.');
    expect(admissionResult(ended({ admitted: 12 }))).toBe('12 tickets admitted. No duplicates.');
  });

  it('never hides a duplicate', () => {
    expect(admissionResult(ended({ duplicateAdmissions: 1 }))).toBe(
      'Two tickets admitted. One duplicate admission.',
    );
    expect(admissionResult(ended({ duplicateAdmissions: 2 }, 'VIOLATED'))).toBe(
      'Two tickets admitted. Two duplicate admissions.',
    );
  });

  it.each(['VIOLATED', 'INSUFFICIENT_EVIDENCE'] as const)(
    'claims nothing about duplicates if the monitor says %s',
    (status) => {
      expect(admissionResult(ended({}, status))).toBe(
        'Two tickets admitted. Duplicates not ruled out.',
      );
    },
  );

  it('does not take uploaded journals for reconciled ones', () => {
    expect(told('synced', examples.completed)?.body).toContain('have not been reconciled');
  });
});

describe('the results of scans', () => {
  const scan = (kind: string, ticket: number, outcome: string): TraceEntry => ({
    step: 1,
    kind,
    scanner: 'E',
    group: 'Blue 02',
    ticket,
    other: null,
    outcome,
    reason: null,
  });

  it('are admissions only if they were committed', () => {
    const events = [
      scan('SCAN_ADMITTED', 146, 'ADMITTED'),
      scan('SCAN_REJECTED', 146, 'ALREADY_ADMITTED'),
      scan('SCAN_FAILED', 147, 'OUTCOME_UNCERTAIN'),
      { ...scan('SCAN_ADMITTED', 1, 'ADMITTED'), scanner: 'A' },
    ];
    expect(scanResults(events, 'E')).toEqual([
      { text: '146 admitted', tone: 'admitted' },
      { text: '146 refused, already used', tone: 'refused' },
      { text: '147: ask a supervisor', tone: 'failed' },
    ]);
  });

  it('never make up a reason', () => {
    expect(refusal('SOMETHING_NEW')).toBe('not accepted');
    expect(refusal(null)).toBe('not accepted');
  });
});

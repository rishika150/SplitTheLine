import { describe, expect, it } from 'vitest';
import type { GroupAuthority, ObserverView, ServerView, TraceEntry } from '../api/types.ts';
import type { Scene } from '../story/scenes.ts';
import { examples } from '../test/examples.ts';
import { scannerCard } from './cards.ts';
import { exchanges, nothingBetween } from './exchange.ts';
import { admissionResult, scannerSays, serverHas, serverSays, told } from './narration.ts';
import { summary } from './summary.ts';
import { refusal, scanResults } from './words.ts';

const observer: Scene = {
  kind: 'observer',
  view: examples.observer,
  events: [],
  partial: null,
};
const a: Scene = {
  kind: 'scanner',
  view: examples.scannerA,
  events: [], // Nothing reached A in this milestone.
};
const e: Scene = {
  kind: 'scanner',
  view: examples.scannerE,
  events: examples.scannerE.answers.slice(-1), // It has shown its receipt.
};
const server: Scene = { kind: 'server', view: examples.server, events: [], partial: null };

const everythingSaid = (scene: Scene) =>
  JSON.stringify([
    scannerCard(scene, 'A'),
    scannerCard(scene, 'E'),
    exchanges(scene),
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
      status: 'Lane active · Blue 02',
      icon: 'admits',
      note: 'Knows 145 as used',
      battery: 86,
    });
    expect(exchanges(observer)).toEqual([
      { text: 'Handover delivered', towards: 'right', row: 'upper', state: 'arrived' },
      { text: 'Receipt lost', towards: 'left', row: 'lower', state: 'lost' },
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
    expect(exchanges(a)).toContainEqual({
      text: 'No receipt so far',
      towards: null,
      row: 'lower',
      state: 'open',
    });
    expect(exchanges(a).some(({ state }) => state !== 'open')).toBe(false);
    expect(summary(a).used).toBe('1 known used');
    expect(everythingSaid(a)).not.toMatch(/lost|delivered|86/i);
  });

  it('E knows the handover, and not that its receipt was lost', () => {
    expect(scannerCard(e, 'A')).toMatchObject({
      status: 'Gave up Blue 02',
      icon: 'evidence',
      battery: null,
    });
    expect(exchanges(e).map(({ text }) => text)).toEqual([
      'Handover received',
      'Receipt shown',
    ]);
    expect(everythingSaid(e)).not.toMatch(/lost|locked/i);
  });

  it('the server knows how it began, and says that usage is unknown and not none', () => {
    expect(scannerCard(server, 'A').note).toBe('Assigned Blue 01 and Blue 02 at first');
    expect(scannerCard(server, 'E').note).toBe('Enrolled as a spare');
    expect(exchanges(server)).toEqual([]);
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
    partial: null,
    view: {
      ...examples.observer,
      scanners: examples.observer.scanners.map((s) => (s.name === 'E' ? { ...s, ...change } : s)),
    },
  });

  it.each([
    [{ groups: [group('ACTIVE')] }, 'Lane active · Blue 02', 'admits'],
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

  it('takes the battery from the scenario, and says nothing about one that has none', () => {
    const battery = (level: number | null) =>
      told('offline', {
        ...examples.observer,
        scanners: examples.observer.scanners.map((one) => ({ ...one, simulatedBattery: level })),
      })?.title;
    expect(told('offline', examples.observer)?.title).toBe('A’s battery is at 2%');
    expect(battery(40)).toBe('A’s battery is at 40%');
    expect(battery(null)).not.toMatch(/battery|%/);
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

  it('the server says what it did not know with the first journal alone', () => {
    const complete = {
      ...examples.server,
      evidence: examples.server.evidence.map((one) => ({ ...one, state: 'FINAL' as const })),
      coverage: { complete: true, missing: [] },
      reconciliation: 'RECONCILED' as const,
      admissions: [
        { ticket: 145, group: 'Blue 02', scanner: 'A' },
        { ticket: 146, group: 'Blue 02', scanner: 'E' },
      ],
    };
    const partial = {
      ...examples.server,
      evidence: examples.server.evidence.map((one) =>
        one.scanner === 'E' ? { ...one, state: 'FINAL' as const } : one,
      ),
      coverage: { complete: false, missing: ['A', 'B', 'C', 'D', 'F'] },
      admissions: complete.admissions.slice(1),
    };
    expect(serverSays(partial)).toEqual({
      title: 'Some journals are missing',
      body: 'They report these admissions: 146 at E. I am still waiting for A, B, C, D and F.',
    });
    expect(serverSays(complete, partial)).toMatchObject({
      title: 'All journals are here',
      note: 'E’s journal came first. With it alone, I only knew of 146 at E. Then the other five arrived.',
    });
    expect(serverSays(complete).body).toContain('and the journals agree with each other');
    expect(serverSays(complete).note).toBeUndefined();
  });

  it('tells what the observer saw from what the server has', () => {
    const server = (missing: string[], reconciliation: ServerView['reconciliation'] = 'RECONCILED') => ({
      ...examples.completed,
      server: {
        coverage: { complete: missing.length === 0, missing },
        reconciliation,
      },
    });
    expect(serverHas(server(['A', 'B', 'C', 'D', 'E', 'F']))).toBe('No journal yet.');
    expect(serverHas(server(['A', 'B', 'C', 'D', 'F']))).toBe(
      '1 of 6 journals. The evidence is still incomplete.',
    );
    expect(serverHas(server([]), server(['A', 'B', 'C', 'D', 'F']))).toBe(
      'All six journals, E’s first. The evidence is complete now, and the journals agree with each other.',
    );
    expect(serverHas(server([]))).toContain('All six journals. The evidence is complete now');
    // It is said because the server says so, and not because it always was like that.
    expect(serverHas(server([], 'INCOMPLETE'))).toContain('not explained yet');
    expect(serverHas(server([], 'CONTRADICTORY'))).toContain('contradict each other');
    // The totals of the observer do not depend on any of this.
    expect(admissionResult(server(['A', 'B', 'C', 'D', 'E', 'F']))).toBe(
      'Two tickets admitted. No duplicates.',
    );
  });

  it('says at the end whether the journals agree', () => {
    expect(told('synced', examples.completed)?.body).toContain('and the journals agree with each other');
  });
});

describe('the results of scans', () => {
  const scan = (kind: string, ticket: number, outcome: string): TraceEntry => ({
    sequence: 1,
    message: null,
    journalSequence: kind === 'SCAN_ADMITTED' ? 3 : null,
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
      { ticket: 146, text: '146 admitted', tone: 'admitted', symbol: 'admitted' },
      { ticket: 146, text: '146 refused, already used', tone: 'refused', symbol: 'refused' },
      { ticket: 147, text: '147: ask a supervisor', tone: 'failed', symbol: 'refused' },
    ]);
  });

  it('never call something an admission that is in no journal', () => {
    const [result] = scanResults(
      [{ ...scan('SCAN_ADMITTED', 146, 'ADMITTED'), journalSequence: null }],
      'E',
    );
    expect(result).toMatchObject({ text: '146 not written down', tone: 'failed' });
  });

  it('tell a ticket of another group from one that was used', () => {
    const at = (outcome: string) => scanResults([scan('SCAN_REJECTED', 145, outcome)], 'E')[0];
    expect(at('WRONG_GROUP')).toMatchObject({
      text: '145 refused, not its group',
      symbol: 'elsewhere',
    });
    expect(at('ALREADY_ADMITTED')).toMatchObject({
      text: '145 refused, already used',
      symbol: 'refused',
    });
    expect(at('TRANSFER_PENDING')).toMatchObject({
      text: '145 refused, group locked',
      symbol: 'locked',
    });
  });

  it('point to the record only if it was there before', () => {
    const card = (...events: TraceEntry[]) =>
      scannerCard({ kind: 'observer', view: examples.observer, events, partial: null }, 'E').because;
    const copy = scan('SCAN_REJECTED', 145, 'ALREADY_ADMITTED');
    expect(card(copy)).toBe(145);
    expect(card(scan('SCAN_REJECTED', 145, 'WRONG_GROUP'))).toBeNull();
    expect(card(scan('SCAN_ADMITTED', 145, 'ADMITTED'), copy)).toBeNull();
    expect(card({ ...copy, scanner: 'A' })).toBeNull();
  });

  it('never make up a reason', () => {
    expect(refusal('SOMETHING_NEW')).toBe('not accepted');
    expect(refusal(null)).toBe('not accepted');
  });
});

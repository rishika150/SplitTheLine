import { describe, expect, it } from 'vitest';
import { type ObserverView, type TraceEntry, traceView } from '../api/types.ts';
import type { Moment } from '../sandbox/handover.ts';
import { examples } from '../test/examples.ts';
import refused from '../../../docs/examples/refused-scan.json';
import { boardText, guidance, obstacleText, outcome } from './scanBoard.ts';

/** What a real scanner E answered to 145. */
const [wrongGroup] = traceView(
  { perspective: 'OBSERVER', step: 2, events: refused.response.events },
  'refused',
).events as readonly [TraceEntry];
const scan = (change: Partial<TraceEntry>): TraceEntry => ({ ...wrongGroup, ...change });
const first = scan({ sequence: 14, scanner: 'A', kind: 'SCAN_ADMITTED', outcome: 'ADMITTED', journalSequence: 3 });
const again = scan({ sequence: 15, scanner: 'A', outcome: 'ALREADY_ADMITTED' });

type Scanner = ObserverView['scanners'][number];

/** The recorded view, with A as it is as long as it has the lane. */
const view = (used: number[], change: Partial<Scanner> = {}): ObserverView => ({
  ...examples.observer,
  messages: [],
  scanners: examples.observer.scanners.map((scanner) => ({
    ...scanner,
    ...(scanner.name === 'A' && change),
    groups: scanner.name === 'A' ? [{ label: 'Blue 02', status: 'ACTIVE', usedTickets: used, unknown: [] }] : [],
  })),
});
/** Each of these events is a step of its own. */
const moment = (of: ObserverView, ...events: TraceEntry[]): Moment => ({
  step: events.length,
  view: of,
  events: events.map((event, index) => ({ ...event, step: index + 1 })),
});
const text = (used: number[], ...scans: TraceEntry[]) => boardText(moment(view(used), ...scans));

describe('what the board says', () => {
  it('starts with one thing to do', () => {
    expect(text([])).toMatchObject({
      tickets: 'Tickets 126–250',
      connection: { text: 'Both offline', offline: true },
      title: 'Scan ticket 145',
      lanes: [
        { role: 'Scanner', battery: 2, ready: true, status: 'Lane active', note: 'No tickets used', answer: null },
        { role: 'Spare', battery: 86, ready: false, status: 'Standby', note: 'No lane assigned', answer: null },
      ],
    });
  });

  it('tells a wrong group, a first admission and a repeat apart', () => {
    expect(text([], wrongGroup)).toMatchObject({
      title: 'E refused 145.',
      note: 'Wrong group. E cannot tell whether this ticket was used.',
    });
    expect(text([145], first)).toMatchObject({
      title: '145 admitted at A.',
      lanes: [{ note: '1 used · 124 left', answer: { text: 'Admitted', tone: 'admitted' } }, { answer: null }],
    });
    expect(text([145], first, again)).toMatchObject({
      title: '145 was already used.',
      note: 'A has it on record and refused it.',
      lanes: [{ answer: { text: 'Refused', tone: 'refused' } }, {}],
    });
  });

  it('calls nothing an admission that was not written down', () => {
    expect(text([], { ...first, journalSequence: null })).toMatchObject({
      title: 'A did not admit 145.',
      lanes: [{ answer: { text: 'Not saved', tone: 'refused' } }, {}],
    });
  });

  it('takes counts from the records and not from the scans', () => {
    expect(text([126, 145], first).lanes[0]?.note).toBe('2 used · 123 left');
  });

  it('never says that a scanner can admit if it is away or closed', () => {
    for (const change of [{ power: 'LOST' }, { power: 'OFF' }, { phase: 'CLOSED' }] as const) {
      const [a] = boardText(moment(view([], change))).lanes;
      expect(a?.ready).toBe(false);
      expect(a?.status).not.toBe('Lane active');
    }
    expect(boardText(moment(examples.observer)).lanes).toMatchObject([
      { ready: false, status: 'Blue 02 released', note: 'No receipt yet · still admits Blue 01' },
      { ready: true, status: 'Lane active' },
    ]);
  });

  it('does not call a lost scanner offline', () => {
    const text = (change: Partial<Scanner>) => boardText(moment(view([], change))).connection.text;
    expect(text({ power: 'LOST' })).toBe('E offline');
    expect(text({ connected: true })).toBe('E offline');
  });
});

describe('after a failure', () => {
  /** A real run in which E was lost after A had released the lane. */
  const stopped = moment(examples.stopped);

  it('keeps being safe, going on and being seen apart', () => {
    expect(outcome(moment(examples.observer), stopped)).toEqual([
      { question: 'Safe', before: 'No ticket admitted twice', now: 'No ticket admitted twice' },
      { question: 'Who can admit', before: 'E admits Blue 02', now: 'Nobody, ever again' },
      { question: 'What can be seen', before: 'Every scanner', now: 'E is gone with its records' },
    ]);
  });

  it('hides no broken rule and no double entry', () => {
    const { assessment, totals } = examples.stopped;
    const safe = (change: Partial<ObserverView>) =>
      outcome(stopped, moment({ ...examples.stopped, ...change }))[0]?.now;
    expect(safe({ totals: { ...totals, duplicateAdmissions: 1 } })).toBe('1 ticket admitted twice');
    expect(safe({ assessment: { ...assessment, safety: 'VIOLATED' } })).toBe('A rule was broken');
  });

  it('says that the lane is closed for good, and what still works', () => {
    expect(guidance(stopped)).toMatch(/A cannot take the lane back\. Close this lane .* supervisor\. A still admits Blue 01\./);
  });

  it('has advice for every cause, and never the same for two', () => {
    const group = examples.stopped.groups.find(({ label }) => label === 'Blue 02');
    const advice = (
      ['HOLDER_OFF', 'HOLDER_LOST', 'GRANT_ON_ITS_WAY', 'SENDER_OFF', 'RECIPIENT_OFF', 'GRANT_LOST', 'RECIPIENT_LOST'] as const
    ).map((cause) =>
      guidance(moment({ ...examples.stopped, groups: group === undefined ? [] : [{ ...group, cause }] })),
    );
    expect(new Set(advice).size).toBe(7);
    expect(advice).not.toContain(null);
  });

  it('explains obstacles without their codes', () => {
    expect(obstacleText('SAME_SCANNER')).toContain('own screen');
    expect(obstacleText('SOMETHING_NEW')).toBe('That is not possible at the moment.');
  });
});

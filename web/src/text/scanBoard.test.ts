import { describe, expect, it } from 'vitest';
import { type ObserverView, type TraceEntry, traceView } from '../api/types.ts';
import { examples } from '../test/examples.ts';
import refused from '../../../docs/examples/refused-scan.json';
import { boardText } from './scanBoard.ts';

/** What a real scanner E answered to 145. */
const [wrongGroup] = traceView(
  { perspective: 'OBSERVER', step: 2, events: refused.response.events },
  'refused',
).events as readonly [TraceEntry];
const scan = (change: Partial<TraceEntry>): TraceEntry => ({ ...wrongGroup, ...change });
const first = scan({ sequence: 14, scanner: 'A', kind: 'SCAN_ADMITTED', outcome: 'ADMITTED', journalSequence: 3 });
const again = scan({ sequence: 15, scanner: 'A', outcome: 'ALREADY_ADMITTED' });

/** The recorded view, with A as it is as long as it has the lane. */
const view = (used: number[], change: Partial<ObserverView['scanners'][number]> = {}): ObserverView => ({
  ...examples.observer,
  scanners: examples.observer.scanners.map((scanner) => ({
    ...scanner,
    ...(scanner.name === 'A' && change),
    groups: scanner.name === 'A' ? [{ label: 'Blue 02', status: 'ACTIVE', usedTickets: used, unknown: [] }] : [],
  })),
});
const text = (used: number[], ...scans: TraceEntry[]) => boardText({ view: view(used), scans });
const lanes = (used: number[], ...scans: TraceEntry[]) => text(used, ...scans).lanes;

describe('what the board says', () => {
  it('starts with one thing to do', () => {
    expect(text([])).toMatchObject({
      tickets: 'Tickets 126–250',
      connection: { text: 'Both offline', offline: true },
      title: 'Scan ticket 145',
      next: 'scan',
    });
    expect(lanes([])).toMatchObject([
      { role: 'Scanner', battery: 2, ready: true, status: 'Can admit', note: 'No tickets used', answer: null },
      { role: 'Spare', battery: 86, ready: false, status: 'Standby', note: 'No lane assigned', answer: null },
    ]);
  });

  it('tells a wrong group, a first admission and a repeat apart', () => {
    expect(text([], wrongGroup)).toMatchObject({
      title: 'E refused 145.',
      note: 'Wrong group. E cannot tell whether this ticket was used.',
      next: 'scan',
    });
    expect(text([145], first)).toMatchObject({ title: '145 admitted at A.', next: 'scan-again' });
    expect(text([145], first, again)).toMatchObject({ title: '145 was already used.', next: 'handover' });
    expect(lanes([145], first)).toMatchObject([
      { note: '1 used · 124 left', answer: { text: 'Admitted', tone: 'admitted' } },
      { answer: null },
    ]);
    expect(lanes([145], first, again)[0]?.answer).toMatchObject({ text: 'Refused', tone: 'refused' });
  });

  it('gives the same answer again a moment of its own', () => {
    expect(text([], wrongGroup).moment).not.toBe(text([], wrongGroup, scan({ sequence: 99 })).moment);
  });

  it('calls nothing an admission that was not written down', () => {
    const lost = { ...first, journalSequence: null };
    expect(text([], lost)).toMatchObject({ next: 'scan', title: 'A did not admit 145.' });
    expect(lanes([], lost)[0]?.answer).toMatchObject({ text: 'Not saved', tone: 'refused' });
  });

  it('takes counts from the records and not from the scans', () => {
    expect(lanes([126, 145], first)[0]?.note).toBe('2 used · 123 left');
  });

  it('never says that a scanner can admit if it is away or closed', () => {
    for (const change of [{ power: 'LOST' }, { power: 'OFF' }, { phase: 'CLOSED' }] as const) {
      const [a] = boardText({ view: view([], change), scans: [] }).lanes;
      expect(a?.ready).toBe(false);
      expect(a?.status).not.toBe('Can admit');
    }
    const locked = boardText({ view: examples.observer, scans: [] }).lanes;
    expect(locked).toMatchObject([
      { ready: false, status: 'Locked for Blue 02' },
      { ready: true, status: 'Can admit' },
    ]);
  });
});

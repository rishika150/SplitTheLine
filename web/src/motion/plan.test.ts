import { describe, expect, it } from 'vitest';
import type { TraceEntry } from '../api/types.ts';
import type { Scene } from '../story/scenes.ts';
import { MILLIS_PER_MILESTONE, SPEEDS, motionRate } from '../story/store.ts';
import { examples } from '../test/examples.ts';
import { type Plan, motionTo, plan, turnOf } from './plan.ts';

type Told = readonly [
  step: number,
  scanner: string,
  kind: string,
  detail?: { other?: string; message?: string; reason?: string; ticket?: number },
];

const entry = ([step, scanner, kind, detail]: Told, index: number): TraceEntry => ({
  sequence: index + 1,
  step,
  kind,
  scanner,
  group: 'Blue 02',
  ticket: detail?.ticket ?? null,
  message: detail?.message ?? null,
  other: detail?.other ?? null,
  outcome: null,
  journalSequence: null,
  reason: detail?.reason ?? null,
});

const observer = (...events: Told[]): Scene => ({
  kind: 'observer',
  view: examples.observer,
  events: events.map(entry),
  partial: null,
});
const scanner = (name: 'A' | 'E', ...events: Told[]): Scene => ({
  kind: 'scanner',
  view: name === 'A' ? examples.scannerA : examples.scannerE,
  events: events.map(entry),
});

const REQUEST = { other: 'A', message: 'm1', reason: 'REQUEST' };
const GRANT = { other: 'E', message: 'm2', reason: 'GRANT' };
const RECEIPT = { other: 'A', message: 'm3', reason: 'RECEIPT' };

/** The story as the server records it, in the order in which it does. */
const SEEN = {
  3: observer(
    [7, 'E', 'MESSAGE_PRESENTED', REQUEST],
    [7, 'A', 'MESSAGE_READ', { other: 'E', message: 'm1' }],
    [7, 'A', 'REQUEST_READ', { other: 'E', message: 'm1' }],
    [8, 'A', 'GRANT_COMMITTED', { other: 'E', message: 'm2' }],
  ),
  4: observer(
    [9, 'A', 'MESSAGE_PRESENTED', GRANT],
    [9, 'E', 'MESSAGE_READ', { other: 'A', message: 'm2' }],
    [9, 'E', 'GRANT_IMPORTED', { other: 'A', message: 'm2' }],
    [9, 'E', 'RECEIPT_CREATED', { other: 'A', message: 'm3' }],
  ),
  5: observer(
    [10, 'E', 'MESSAGE_PRESENTED', RECEIPT],
    [10, 'E', 'MESSAGE_DROPPED', RECEIPT],
  ),
  7: observer(
    [12, 'A', 'SCAN_REJECTED', { ticket: 146 }],
    [13, 'E', 'SCAN_ADMITTED', { ticket: 146 }],
    [14, 'A', 'SCANNER_RESTARTED'],
    [15, 'A', 'MESSAGE_PRESENTED', GRANT],
    [15, 'E', 'MESSAGE_READ', { other: 'A', message: 'm2' }],
    [15, 'E', 'GRANT_REPEATED', { other: 'A', message: 'm2' }],
    [16, 'E', 'SCAN_REJECTED', { ticket: 146 }],
  ),
  9: observer(
    [18, 'A', 'CONNECTION_RESTORED'],
    [19, 'E', 'CONNECTION_RESTORED'],
    [20, 'A', 'SCANNER_CLOSED'],
    [21, 'B', 'SCANNER_CLOSED'],
    [24, 'E', 'SCANNER_CLOSED'],
    [26, 'E', 'EVIDENCE_UPLOADED'],
    [27, 'A', 'EVIDENCE_UPLOADED'],
    [31, 'F', 'EVIDENCE_UPLOADED'],
  ),
  8: observer(
    [17, 'E', 'MESSAGE_PRESENTED', RECEIPT],
    [17, 'A', 'MESSAGE_READ', { other: 'E', message: 'm3' }],
    [17, 'A', 'RECEIPT_RECEIVED', { other: 'E', message: 'm3' }],
  ),
};

/** A plan in the order in which it is seen. */
const said = ({ travels, answers, turns }: Plan) => [
  ...travels.map(({ at, end, row, way }) => `${at}-${end} ${row} ${way}`),
  ...answers.map(({ at, turn, scanner }) => `${at} at ${scanner}, answer ${turn}`),
  ...turns
    .filter(({ of }) => /^(scanner|note|row)/.test(of))
    .map(({ at, of }) => `${at} ${of}`)
    .filter((one, index, all) => all.indexOf(one) === index),
];

describe('for the observer', () => {
  it('A gives the group up after the request has arrived', () => {
    expect(said(plan(SEEN[3]))).toEqual([
      '0-700 lower whole',
      '700 row lower',
      '1120 scanner A',
      '1120 row upper',
    ]);
  });

  it('E takes the group over when the code arrives, and has a receipt in the same moment', () => {
    expect(said(plan(SEEN[4]))).toEqual([
      '0-700 upper whole',
      '700 row upper',
      '700 scanner E',
      '700 row lower',
    ]);
  });

  it('the lost receipt stops half way, and neither scanner changes', () => {
    expect(said(plan(SEEN[5]))).toEqual(['0-420 lower lost', '420 row lower']);
  });

  it('the receipt arrives in the end, and only A changes', () => {
    expect(said(plan(SEEN[8]))).toEqual(['0-700 lower whole', '700 row lower', '700 scanner A']);
  });

  it('the repeated code changes no scanner, and everything comes in the recorded order', () => {
    const planned = plan(SEEN[7]);
    expect(said(planned)).toEqual([
      '1580-2280 upper whole',
      '0 at A, answer 160',
      '580 at E, answer 740',
      '1160 at A, answer 1160',
      '2700 at E, answer 2860',
      '2280 row upper',
      '2280 row lower',
    ]);
    expect(planned.end).toBe(3_160);
  });

  it('closing and uploading change the panels, and the first journal comes alone', () => {
    const planned = plan(SEEN[9]);
    expect(said(planned)).toEqual([
      '420 scanner A',
      '420 scanner B',
      '420 scanner E',
      '840 note E',
      '2940 note A',
      '2940 note F',
    ]);
    expect(turnOf(planned, 'CONNECTION_RESTORED A')).toBe(0);
    expect(turnOf(planned, 'first upload')).toBe(840);
    expect(turnOf(planned, 'last upload')).toBe(2_940);
  });

  it('nothing travels if nobody has recorded what became of it', () => {
    expect(plan(observer([10, 'E', 'MESSAGE_PRESENTED', RECEIPT])).travels).toEqual([]);
    expect(
      plan(
        observer(
          [10, 'E', 'MESSAGE_PRESENTED', RECEIPT],
          [10, 'A', 'MESSAGE_READ', { other: 'E', message: 'another one' }],
        ),
      ).travels,
    ).toEqual([]);
  });

  it.each([3, 4, 5, 7, 8, 9] as const)('every movement at %i goes with its event', (milestone) => {
    const scene = SEEN[milestone];
    const { events } = scene;
    const size = ({ travels, answers, turns }: Plan) =>
      travels.length + answers.length + turns.length;
    const all = size(plan(scene));
    events.forEach((event) => {
      const rest = { ...scene, events: events.filter((other) => other !== event) };
      expect(size(plan(rest as Scene)), event.kind).toBeLessThan(all);
    });
    expect(size(plan({ ...scene, events: [] }))).toBe(0);
  });

  it('every event of the story has a moment that its sentence can wait for', () => {
    [3, 4, 5, 7, 8, 9].forEach((milestone) => {
      const scene = SEEN[milestone as keyof typeof SEEN];
      scene.events
        .filter(({ kind }) => !/^MESSAGE_(PRESENTED|READ)$/.test(kind))
        .forEach(({ kind, scanner: name }) => {
          expect(turnOf(plan(scene), `${kind} ${name ?? ''}`), kind).not.toBeNull();
        });
    });
  });
});

describe('time', () => {
  it('is always enough to see everything before playback goes on, and never more than five seconds', () => {
    Object.values(SEEN).forEach((scene) => {
      SPEEDS.forEach((speed) => {
        const takes = plan(scene).end / motionRate(speed);
        expect(takes).toBeLessThan(MILLIS_PER_MILESTONE / speed);
        expect(takes).toBeLessThan(5_000);
      });
    });
  });
});

describe('for one scanner', () => {
  const shows: Told = [10, 'E', 'MESSAGE_PRESENTED', { other: 'A', reason: 'RECEIPT' }];

  it('its code leaves, and nothing says where to', () => {
    expect(said(plan(scanner('E', shows)))).toEqual(['0-420 lower leaving', '420 row lower']);
  });

  it('what it reads arrives, and all that it learns comes with it', () => {
    expect(
      said(
        plan(
          scanner(
            'E',
            [9, 'E', 'GRANT_IMPORTED', { other: 'A' }],
            [9, 'E', 'RECEIPT_CREATED', { other: 'A' }],
          ),
        ),
      ),
    ).toEqual([
      '0-420 upper arriving',
      '420 row upper',
      '420 scanner E',
      '420 scanner A',
      '420 row lower',
    ]);
    expect(said(plan(scanner('A', [17, 'A', 'RECEIPT_RECEIVED', { other: 'E' }])))).toEqual([
      '0-420 lower arriving',
      '420 row lower',
      '420 scanner A',
      '420 scanner E',
    ]);
  });

  it('nothing moves if it has noticed nothing', () => {
    expect(plan(scanner('A')).end).toBe(0);
    expect(motionTo(scanner('A'), scanner('A'))).toBeNull();
  });

  it('gaps in the numbers of the steps, where others did something, make no difference', () => {
    const events: Told[] = [
      [7, 'A', 'REQUEST_READ', { other: 'E' }],
      [8, 'A', 'GRANT_COMMITTED', { other: 'E' }],
      [13, 'A', 'SCANNER_RESTARTED'],
    ];
    const later = events.map(([step, ...rest], index): Told => [step + 100 * index, ...rest]);
    expect(plan(scanner('A', ...later))).toEqual(plan(scanner('A', ...events)));
  });
});

describe('for the server', () => {
  const server = (...events: Told[]): Scene => ({
    kind: 'server',
    view: examples.server,
    events: events.map(entry),
    partial: null,
  });

  it('nothing moves before something is uploaded, whoever is connected', () => {
    expect(motionTo(server(), server())).toBeNull();
    expect(motionTo(server([18, 'A', 'CONNECTION_RESTORED']), server())).toBeNull();
  });

  it('the first journal comes alone, and the others complete it', () => {
    const planned = plan(
      server(
        [18, 'A', 'CONNECTION_RESTORED'],
        [26, 'E', 'EVIDENCE_UPLOADED'],
        [27, 'A', 'EVIDENCE_UPLOADED'],
        [31, 'F', 'EVIDENCE_UPLOADED'],
      ),
    );
    expect(said(planned)).toEqual(['0 note E', '2100 note A', '2100 note F']);
  });
});

import { describe, expect, it } from 'vitest';
import type { ObserverView } from '../api/types.ts';
import { DEMONSTRATIONS } from '../recorded/demonstrations.ts';
import { STORY } from '../recorded/story.ts';
import { type Moment, handover, nextSpare, towards } from '../sandbox/handover.ts';
import { failuresAt, itemsIn, nextMove } from '../sandbox/moves.ts';
import { examples } from '../test/examples.ts';
import { compare } from './compare.ts';
import { explain, forgeryText } from './reasons.ts';
import { answerText, demonstrationText, isDouble, recordsText, stepText } from './recorded.ts';
import { boardText, tell } from './scanBoard.ts';

/** The guided story as a real server has recorded it. Its handover is an ordinary one. */
const at = (milestone: number): Moment => {
  const scene = STORY[milestone - 1];
  if (scene === undefined) {
    throw new Error('there are nine milestones');
  }
  return { step: scene.view.step, view: scene.view, events: scene.events };
};

describe('how far a handover has come', () => {
  it('follows from what a real run has on record', () => {
    expect([1, 2, 3, 4, 5, 6, 7, 8].map((milestone) => handover(at(milestone)).point)).toEqual([
      'before',
      'asked',
      'released',
      'taken',
      'taken',
      'taken',
      'taken',
      'confirmed',
    ]);
    expect(handover(at(8))).toMatchObject({ from: 'A', to: 'E', leg: 1 });
  });

  it('goes on to the next spare, and no further', () => {
    const { view } = at(8);
    expect(nextSpare(view)).toBe('F');
    const asked: ObserverView = {
      ...view,
      messages: [
        ...view.messages,
        ...view.messages.slice(0, 1).map((one) => ({
          ...one,
          id: 'm9',
          from: 'F',
          to: 'E',
          state: 'WAITING' as const,
          attempts: [],
        })),
      ],
    };
    expect(handover({ view: asked })).toMatchObject({ from: 'E', to: 'F', leg: 2, point: 'asked' });
    expect(towards({ step: 0, view: asked, events: [] }, 'read', 2)).toMatchObject({
      type: 'DELIVER',
      message: 'm9',
    });
    const over = {
      ...view,
      groups: view.groups.map((group) => ({ ...group, movesLeft: 0, path: ['A', 'E', 'F'] })),
    };
    expect(nextSpare(over)).toBeNull();
  });

  it('gives the way to the second handover through the first one', () => {
    expect(towards(at(1), 'released', 2)).toMatchObject({ type: 'SCAN', ticket: 145 });
    expect(towards(at(8), 'asked', 2)).toEqual({
      type: 'REQUEST_TRANSFER',
      scanner: 'F',
      group: 'Blue 02',
      from: 'E',
    });
  });

  it('always has something to suggest, and something to hold out', () => {
    for (let milestone = 1; milestone <= 9; milestone++) {
      expect(nextMove(at(milestone)).label).not.toBe('');
      expect(itemsIn(at(milestone)).length).toBeGreaterThan(0);
      expect(boardText(at(milestone)).title).not.toBe('');
    }
    expect(nextMove({ step: 9, view: examples.stopped, events: [] }).label).toBe('Try 146 at A');
  });
});

describe('forgeries', () => {
  it('have words of their own, all of them', () => {
    const { forgeries } = examples.actions.choices;
    expect(forgeries).toHaveLength(17);
    const labels = forgeries.map(({ name }) => forgeryText(name).label);
    expect(new Set(labels).size).toBe(17);
    expect(labels).not.toContain(forgeryText('SOMETHING_NEW').label);
    const used = failuresAt('released').find(({ id }) => id === 'FORGED')?.make(at(3));
    expect(forgeries.map(({ name }) => name)).toContain(used?.forgery);
  });

  it('are named as such, with the reason that the engine gave', () => {
    const [shown] = STORY[0]?.events ?? [];
    if (shown === undefined) {
      throw new Error('nothing recorded');
    }
    const base = { ...shown, scanner: 'A', group: 'Blue 02' };
    const events = [
      { ...base, sequence: 1, kind: 'FORGERY_SHOWN', reason: 'RECEIPT_SIGNED_BY_ANOTHER' },
      {
        ...base,
        sequence: 2,
        kind: 'RECEIPT_REFUSED',
        outcome: 'INVALID_MESSAGE',
        reason: 'BAD_SIGNATURE',
      },
    ];
    const moment = { ...at(3), events };
    const [, answer] = events;
    expect(answer && tell(answer, moment)).toEqual({
      title: 'A refused it: receipt signed by another scanner.',
      note: 'Somebody confirms a handover that went to a different scanner. The signature does not belong to what it says. Nothing changed.',
    });
  });

  it('never get a reason that nobody has given', () => {
    expect(explain('INVALID_TICKET', 'SOMETHING_NEW')).toBe('It was not accepted.');
    expect(explain('WRONG_EVENT', 'WRONG_MANIFEST')).toBe('It belongs to another event.');
  });
});

describe('two endings', () => {
  const action = {
    type: 'SCAN',
    scanner: 'A',
    ticket: 145,
    group: null,
    from: null,
    message: null,
    to: null,
    actions: null,
    forgery: null,
  };
  const done = (...scanners: string[]) =>
    scanners.map((scanner, index) => ({ step: index + 4, action: { ...action, scanner } }));

  it('are told apart by what they mean', () => {
    const { same, otherThen, nowThen, rows } = compare(
      { done: done('A', 'E'), moment: at(8) },
      { done: done('A', 'B', 'C'), moment: { step: 9, view: examples.stopped, events: [] } },
    );
    expect({ same, otherThen, nowThen }).toEqual({
      same: 1,
      otherThen: 'Scan 145 at E',
      nowThen: 'Scan 145 at B',
    });
    expect(rows).toContainEqual({
      question: 'Blue 02',
      other: 'E admits Blue 02',
      now: 'Nobody, ever again',
    });
    expect(rows.map(({ question }) => question)).not.toContain('Blue 01');
  });

  it('say so if one simply went on', () => {
    const more = compare(
      { done: done('A'), moment: at(2) },
      { done: done('A', 'E'), moment: at(8) },
    );
    expect(more).toMatchObject({ same: 1, otherThen: null, nowThen: 'Scan 145 at E' });
  });
});

describe('the recorded demonstrations', () => {
  it('each have a title, what they show and what they do not', () => {
    expect(DEMONSTRATIONS).toHaveLength(10);
    for (const one of DEMONSTRATIONS) {
      const { title, idea, shows, limit } = demonstrationText(one);
      expect(title).not.toBe(one.id);
      expect([idea, shows, limit].every((text) => text.length > 20)).toBe(true);
      for (const { steps } of one.runs) {
        for (const step of steps) {
          expect(`${stepText(step)} ${answerText(step)} ${recordsText(step)}`).not.toMatch(
            /undefined|null|[A-Z]{3,}_/,
          );
        }
      }
    }
  });

  const run = (id: string, engine: string) =>
    DEMONSTRATIONS.find((one) => one.id === id)?.runs.find((one) => one.engine === engine)?.steps ??
    [];
  const entries = (id: string, engine: string) =>
    run(id, engine).filter(({ answer }) => answer === 'ADMITTED').length;

  it('claim a second entry only where there was one', () => {
    expect(entries('RESTORE_WITHOUT_RECEIPT', 'UNSAFE')).toBe(2);
    expect(run('RESTORE_WITHOUT_RECEIPT', 'UNSAFE').some(isDouble)).toBe(true);
    expect(entries('FORGET_USED_TICKETS', 'UNSAFE')).toBe(2);
    expect(entries('REAPPLY_GRANTS', 'UNSAFE')).toBe(1);
    const reapply = DEMONSTRATIONS.find(({ id }) => id === 'REAPPLY_GRANTS');
    expect(reapply && demonstrationText(reapply).shows).toContain('only because the database');
    for (const { id, runs } of DEMONSTRATIONS) {
      if (runs.length === 2) {
        expect(entries(id, 'REAL')).toBe(1);
        expect(run(id, 'REAL').some(isDouble)).toBe(false);
      }
    }
  });

  it('show the limit of the design as what it is', () => {
    const steps = run('OLDER_COPY', 'REAL');
    expect(entries('OLDER_COPY', 'REAL')).toBe(3);
    expect(steps.some(isDouble)).toBe(true);
    const last = steps.at(-1);
    expect(last && answerText(last)).toContain('contradict');
    const copy = DEMONSTRATIONS.find(({ id }) => id === 'OLDER_COPY');
    expect(copy && demonstrationText(copy).limit).toContain('does not prevent it');
  });

  it('do not mistake a stopped process for a loss of power', () => {
    for (const one of DEMONSTRATIONS.filter(({ kind }) => kind === 'PROCESS')) {
      expect(demonstrationText(one).limit).toContain('not a loss of power');
    }
  });
});

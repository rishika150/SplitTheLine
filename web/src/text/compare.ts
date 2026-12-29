import type { Ending } from '../sandbox/store.ts';
import { actionText } from './actions.ts';
import { availability, evidence, safety } from './scanBoard.ts';
import { count, sentence } from './words.ts';

export interface Difference {
  readonly question: string;
  readonly other: string;
  readonly now: string;
}

export interface Comparison {
  /** How many actions both have in common before they part. */
  readonly same: number;
  /** What each of them did first that the other one did not. Null for one that did nothing more. */
  readonly otherThen: string | null;
  readonly nowThen: string | null;
  readonly rows: readonly Difference[];
}

/**
 * Two runs that began at the same moment. It compares what they mean. Bytes and digests are different
 * for the same actions as well, because every run has keys of its own.
 */
export function compare(other: Ending, now: Ending): Comparison {
  const others = other.done.map(({ action }) => actionText(action, other.moment.view));
  const mine = now.done.map(({ action }) => actionText(action, now.moment.view));
  const parting = others.findIndex((action, index) => action !== mine[index]);
  const same = parting < 0 ? others.length : parting;
  const views = [other.moment.view, now.moment.view] as const;
  const row = (question: string, of: (view: Ending['moment']['view']) => string): Difference => ({
    question,
    other: of(views[0]),
    now: of(views[1]),
  });
  // Only lanes that came out differently, or have stopped in one of them.
  const lanes = views[0].groups
    .map(({ label }) => label)
    .filter(
      (label) =>
        availability(views[0], label) !== availability(views[1], label) ||
        views.some(({ assessment }) => assessment.stopped.includes(label)),
    );
  return {
    same,
    otherThen: others[same] ?? null,
    nowThen: mine[same] ?? null,
    rows: [
      row('Safe', safety),
      ...lanes.map((label) => row(label, (view) => availability(view, label))),
      row('Let in', ({ groups }) => {
        const tickets = groups.flatMap(({ admittedTickets }) => admittedTickets);
        return tickets.length === 0 ? 'Nobody' : sentence(tickets);
      }),
      row('Refused', ({ totals }) => (totals.rejected === 0 ? 'Nobody' : count(totals.rejected, 'scan'))),
      row('What can be seen', evidence),
    ],
  };
}

import type { Demonstration, RecordedStep } from '../recorded/demonstrations.ts';
import { explain } from './reasons.ts';
import { sentence } from './words.ts';

interface Told {
  readonly title: string;
  readonly idea: string;
  /** What the recording shows, and nothing more. */
  readonly shows: string;
  readonly limit: string;
}

const LIMIT_OF_DESIGNS =
  'This design exists only in the tests, to see whether they notice it. No scanner here can be switched to it.';
const LIMIT_OF_FAULTS =
  'The test made the storage fail on purpose. It is no statement about real devices or how often this happens.';
const LIMIT_OF_KILLS =
  'A real process was ended by the operating system. That is not a loss of power. What a phone’s storage keeps then was not tested.';

const TOLD: Readonly<Record<string, Told>> = {
  RESTORE_WITHOUT_RECEIPT: {
    title: 'Take the lane back if no receipt comes',
    idea: 'It sounds helpful: E may never have got the code, so A goes on.',
    shows: 'Both scanners have the lane, and each of them admits 146.',
    limit: LIMIT_OF_DESIGNS,
  },
  FORGET_USED_TICKETS: {
    title: 'Hand over the lane without its used tickets',
    idea: 'It would make the code smaller, and E could begin with an empty list.',
    shows: 'E has never heard of 145, and admits it a second time.',
    limit: LIMIT_OF_DESIGNS,
  },
  REAPPLY_GRANTS: {
    title: 'Take in a handover code each time it is shown',
    idea: 'It is simpler than remembering which codes were read before.',
    shows:
      'The old code wipes out that 146 was used. In this recording, 146 is not admitted again only because the database has a rule of its own against it. The list that would go to the next scanner is wrong already.',
    limit: LIMIT_OF_DESIGNS,
  },
  WRITE_FAILS: {
    title: 'The storage refuses a write',
    idea: 'A reads 145, and writing it down fails.',
    shows: 'A says that it failed and admits nothing. Nothing is left of it, and the next try works.',
    limit: LIMIT_OF_FAULTS,
  },
  COMMIT_UNKNOWN: {
    title: 'Nobody knows whether it was saved',
    idea: 'A writes 145 down, and the storage does not say whether it worked.',
    shows:
      'A does not show green. After a restart 145 is on record, so it is refused, and a supervisor can see that it was the last one.',
    limit: LIMIT_OF_FAULTS,
  },
  KILLED_BEFORE_COMMIT: {
    title: 'Stopped just before a release was saved',
    idea: 'A’s process is ended while it is releasing the lane, right before it is written down.',
    shows: 'After the restart A still has the lane, as if nothing had happened. It can release it again.',
    limit: LIMIT_OF_KILLS,
  },
  KILLED_AFTER_COMMIT: {
    title: 'Stopped just after a release was saved',
    idea: 'The same, a moment later. It is written down, and nobody has seen the code.',
    shows: 'After the restart the lane is released. A shows the code that it had saved, and E takes over.',
    limit: LIMIT_OF_KILLS,
  },
  DAMAGED_RECORDS: {
    title: 'Somebody changes the records',
    idea: 'While A is off, the list of its used tickets is emptied in the file.',
    shows: 'A compares the list with its journal, finds that they do not fit, and does not start.',
    limit:
      'An older copy of the whole file would not be noticed, because it fits together. Storage has to be protected from that in another way.',
  },
  CONFLICTING_GRANT: {
    title: 'A sender that signs two different codes',
    idea: 'Only a dishonest scanner, or a copied one, could do this. The signature is good.',
    shows:
      'E keeps to the first code and refuses the second one. It writes it down as evidence, and 146 stays used.',
    limit: 'It shows that one scanner notices this. If two different ones each get a code, only their journals show it later.',
  },
  OLDER_COPY: {
    title: 'A phone is put back to an older copy',
    idea: 'A has given the lane away. Then all of its storage is replaced by a copy from before that.',
    shows:
      'A cannot tell, has the lane again, and admits 146 a second time. When both have finished, their journals contradict each other. Both are kept, and nobody can call the event complete.',
    limit:
      'This is a limit of the design. Comparing the journals finds the second admission afterwards and does not prevent it. It is only found if both journals arrive.',
  },
};

const KINDS: Readonly<Record<Demonstration['kind'], string>> = {
  UNSAFE_DESIGN: 'Unsafe design',
  STORAGE: 'Storage failure',
  PROCESS: 'Stopped process',
  DISHONEST_SENDER: 'Dishonest sender',
  CONFLICTING_HISTORY: 'Limit of the design',
};

export const demonstrationText = ({ id, kind }: Demonstration): Told & { kind: string } => ({
  ...(TOLD[id] ?? { title: id, idea: '', shows: '', limit: '' }),
  kind: KINDS[kind],
});

const FAULTS: Readonly<Record<string, string>> = {
  WRITE_FAILS: 'The write fails.',
  ANSWER_LOST_AFTER_COMMIT: 'It is saved, and the answer gets lost.',
  KILLED_BEFORE_COMMIT: 'The process is ended before the commit, and started again.',
  KILLED_AFTER_COMMIT: 'The process is ended after the commit, and started again.',
  USED_TICKETS_CLEARED: 'The used tickets were wiped out of the file before.',
  OLDER_COPY: 'Its storage is an older copy now.',
  SECOND_CONTRADICTORY_GRANT: 'The code is another one, with other used tickets.',
};

/** What was done, and what went wrong with it. */
export function stepText({ do: command, scanner, ticket, other, fault }: RecordedStep): string {
  const what = {
    ADMIT: `Scan ${ticket ?? ''} at ${scanner}`,
    REQUEST: `${scanner} asks ${other ?? ''} for the lane`,
    EXPORT: `${scanner} releases the lane to ${other ?? ''}`,
    IMPORT: `${scanner} reads the handover code`,
    RESTART: `Restart ${scanner}`,
    COMPARE: 'Both finish, and the server compares their journals',
  }[command];
  return [`${what ?? command}.`, fault === null ? null : FAULTS[fault]].filter(Boolean).join(' ');
}

const DONE: Readonly<Record<string, string>> = {
  ADMITTED: 'Admitted',
  REQUESTED: 'It has asked',
  EXPORTED: 'Released',
  IMPORTED: 'Taken over',
  ALREADY_EXPORTED: 'Released before. The same code again',
  ALREADY_IMPORTED: 'Read before. Nothing changes',
  REFUSED_TO_START: 'It does not start',
  CONTRADICTORY: 'They contradict each other. 146 is in both',
};

export const answerText = ({ answer, detail }: RecordedStep): string =>
  answer === null ? '–' : (DONE[answer] ?? explain(answer, detail));

/** Who has the lane by the scanners' own records, and what they know as used. */
export function recordsText({ records }: RecordedStep): string {
  if (records === null) {
    return 'Nothing can be read from it.';
  }
  const holders = records.filter(([, { lane }]) => lane === 'ACTIVE');
  const say = ([name, { used }]: (typeof records)[number]) =>
    `${name} (${used.length === 0 ? 'none used' : `${used.join(', ')} used`})`;
  return holders.length === 0
    ? 'Nobody has the lane'
    : `${sentence(holders.map(say))} ${holders.length === 1 ? 'has' : 'both have'} the lane`;
}

/** Tickets that a scanner knew as used before this step and does not know any more. */
export const forgotten = (before: RecordedStep | undefined, now: RecordedStep): readonly number[] =>
  (before?.records ?? []).flatMap(([name, { used }]) => {
    const left = now.records?.find(([other]) => other === name)?.[1].used;
    return left === undefined ? [] : used.filter((ticket) => !left.includes(ticket));
  });

/** Whether somebody else had the lane at the same time. */
export const isDouble = ({ records }: RecordedStep): boolean =>
  (records ?? []).filter(([, { lane }]) => lane === 'ACTIVE').length > 1;

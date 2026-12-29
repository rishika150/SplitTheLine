import type { ObserverView, ScannerView, ServerView } from '../api/types.ts';
import { STORY_GROUP, named, sentence } from './words.ts';

export interface Narration {
  readonly title: string;
  readonly body: string;
}

/** A sentence, and the event that it tells of. It is not painted before that event is. */
export type Sentence = readonly [text: string, event: string];

interface Told {
  /** Worked out from the results where the title states one. */
  readonly title: string | ((view: ObserverView) => string);
  /** The event that makes the title true. */
  readonly turn: string;
  readonly sentences: readonly Sentence[] | ((view: ObserverView) => readonly Sentence[]);
  /** What the button says that goes on to the next milestone. */
  readonly next: string;
}

/**
 * The story as the observer hears it. The server compares every milestone with what the scanners
 * really did. This text is only shown for a milestone that passed, and never instead of a result.
 */
const STORY: Readonly<Record<string, Told>> = {
  offline: {
    title: ({ scanners }) => {
      const battery = scanners.find(({ name }) => name === 'A')?.simulatedBattery ?? null;
      return battery === null ? 'A needs a replacement' : `A’s battery is at ${battery}%`;
    },
    turn: 'CONNECTION_LOST E',
    sentences: [
      [
        'Scanner A looks after two lanes, Blue 01 and Blue 02. E is a spare, ready to take one over. Neither can reach the venue server.',
        'CONNECTION_LOST E',
      ],
    ],
    next: 'Scan ticket 145',
  },
  'first-scan': {
    title: 'Ticket 145 is admitted',
    turn: 'SCAN_ADMITTED A',
    sentences: [
      ['A admits and records it.', 'SCAN_ADMITTED A'],
      ['E refuses a copy, but only because Blue 02 is not its group.', 'SCAN_REJECTED E'],
      ['Then it asks for the group.', 'TRANSFER_REQUESTED E'],
    ],
    next: 'Hand over Blue 02',
  },
  'in-transit': {
    title: 'Nobody can scan Blue 02',
    turn: 'GRANT_COMMITTED A',
    sentences: [
      [
        'A gave it up for good. Its code holds the record of 145. The lane waits until E reads it. A keeps Blue 01.',
        'GRANT_COMMITTED A',
      ],
    ],
    next: 'Show the code to E',
  },
  delivered: {
    title: 'E takes the lane',
    turn: 'GRANT_IMPORTED E',
    sentences: [
      [
        'E has Blue 02 now, and knows that 145 was used. It has a signed receipt to show to A.',
        'GRANT_IMPORTED E',
      ],
    ],
    next: 'Lose the receipt',
  },
  'receipt-lost': {
    title: 'Should A reopen Blue 02?',
    turn: 'MESSAGE_DROPPED E',
    sentences: [
      [
        'E has taken the lane over, but A never got the receipt. Can both volunteers safely scan these tickets?',
        'MESSAGE_DROPPED E',
      ],
    ],
    next: 'Try the copied 145',
  },
  'copy-refused': {
    title: 'Ticket 145 is refused',
    turn: 'SCAN_REJECTED E',
    sentences: [
      [
        'E never admitted 145 itself. A’s record came along with the group, so E knows that it was already used.',
        'SCAN_REJECTED E',
      ],
    ],
    next: 'Scan 146 at both',
  },
  retry: {
    title: 'Only E admits 146',
    turn: 'SCAN_ADMITTED E',
    sentences: [
      ['A refuses 146, and E admits it once.', 'SCAN_ADMITTED E'],
      ['A restart does not unlock A.', 'SCANNER_RESTARTED A'],
      ['E answers its old code with the same receipt.', 'GRANT_REPEATED E'],
      ['146 stays used.', 'SCAN_REJECTED E'],
    ],
    next: 'Show the receipt again',
  },
  confirmed: {
    title: 'A has its answer',
    turn: 'RECEIPT_RECEIVED A',
    sentences: [
      [
        'The receipt tells A that Blue 02 arrived. E did not need that to go on. A stays locked for Blue 02 and still admits Blue 01.',
        'RECEIPT_RECEIVED A',
      ],
    ],
    next: 'Reconnect and upload',
  },
  synced: {
    title: admissionResult,
    turn: 'SCANNER_CLOSED A',
    sentences: (view) => [[serverHas(view), 'last upload']],
    next: '',
  },
};

export interface Chapter extends Narration {
  readonly turn: string;
  readonly sentences: readonly Sentence[];
  readonly next: string;
}

export function told(milestone: string, view: ObserverView): Chapter | undefined {
  const story = STORY[milestone];
  if (story === undefined) {
    return undefined;
  }
  const sentences =
    typeof story.sentences === 'function' ? story.sentences(view) : story.sentences;
  return {
    ...story,
    title: typeof story.title === 'string' ? story.title : story.title(view),
    sentences,
    body: sentences.map(([text]) => text).join(' '),
  };
}

const WORDS = ['No', 'One', 'Two', 'Three', 'Four', 'Five', 'Six', 'Seven', 'Eight', 'Nine'];

/**
 * What came of the scans, from the server's own counts. It is about tickets and not about people, whom
 * no scanner can tell apart. That there were no duplicates also needs the monitor, which checks that.
 */
export function admissionResult({ totals, monitor }: ObserverView): string {
  const { admitted: tickets, duplicateAdmissions: duplicates } = totals;
  const count = (number: number, thing: string) =>
    `${WORDS[number] ?? number} ${thing}${number === 1 ? '' : 's'}`;
  const repeats =
    duplicates > 0
      ? count(duplicates, 'duplicate admission')
      : monitor.status === 'VERIFIED'
        ? 'No duplicates'
        : 'Duplicates not ruled out';
  return `${count(tickets, 'ticket')} admitted. ${repeats}.`;
}

/**
 * What the server has, as the observer can see it. The observer knows the totals because it has watched
 * everything. The server only knows what it was sent, and compares that.
 *
 * @param early after the first upload, if that did not give the server everything
 */
export function serverHas(
  { scanners, server }: ObserverView,
  early: ObserverView | null = null,
): string {
  const { complete, missing } = server.coverage;
  const received = scanners.length - missing.length;
  if (received === 0) {
    return 'No journal yet.';
  }
  if (!complete) {
    return `${received} of ${scanners.length} journals. The evidence is still incomplete.`;
  }
  const first = early?.scanners
    .map(({ name }) => name)
    .filter((name) => !early.server.coverage.missing.includes(name));
  return (
    `All ${WORDS[scanners.length]?.toLowerCase() ?? scanners.length} journals` +
    `${first === undefined ? '' : `, ${sentence(first)}’s first`}. ` +
    `The evidence is complete now, ${agreement(server)}.`
  );
}

/** What came of comparing the journals, once all of them are here. */
const agreement = ({ reconciliation }: Pick<ServerView, 'reconciliation'>): string =>
  ({
    RECONCILED: 'and the journals agree with each other',
    INCOMPLETE: 'but something in the journals is not explained yet',
    CONTRADICTORY: 'but the journals contradict each other',
  })[reconciliation];

/** What the visitor hears after the right answer. */
export const ANSWER =
  'Right. A stays locked, because silence cannot tell it whether its code has arrived. It can show the same code again, and E will answer with the same receipt.';

/** What a scanner would say, from nothing but its own view. */
export function scannerSays(view: ScannerView): Narration {
  const group = named(view.groups, STORY_GROUP);
  const used = group?.usedTickets ?? [];
  const known = used.length === 0 ? 'no ticket as used' : `${sentence(used)} as used`;
  const others = view.groups
    .filter(({ label, status }) => label !== STORY_GROUP && status === 'ACTIVE')
    .map(({ label }) => label);
  const goesOn =
    others.length > 0 && view.phase === 'OPEN'
      ? ` I ${group?.status === 'ACTIVE' ? 'also' : 'still'} admit ${sentence(others)}.`
      : '';
  const restarted = view.answers.some(({ kind }) => kind === 'SCANNER_RESTARTED')
    ? 'I was restarted, and my records are all there. '
    : '';
  if (!view.available) {
    return { title: 'Not running', body: 'This is what I had written down last.' };
  }
  if (view.phase === 'CLOSED') {
    return {
      title: 'Closed',
      body: `I have finished the event and signed my journal. For ${STORY_GROUP} I have ${known}.`,
    };
  }
  switch (group?.status) {
    case 'ACTIVE': {
      const received = view.others.some(({ known: facts }) =>
        facts.some(({ kind, group: label }) => kind === 'GAVE_GROUP_UP' && label === STORY_GROUP),
      );
      const offers = view.toShow.some(({ type }) => type === 'RECEIPT');
      return {
        title: `I hold ${STORY_GROUP}`,
        body:
          `${restarted}I have ${known}.` +
          (received ? ' I have the signed handover in my records.' : '') +
          (offers ? ' I can show my receipt again. I cannot see whether anybody has read it.' : '') +
          goesOn,
      };
    }
    case 'REQUESTED':
      return {
        title: `I asked for ${STORY_GROUP}`,
        body: 'I have no right to admit it yet. I do not know who holds it now, or which of its tickets were used.',
      };
    case 'SENT_UNCONFIRMED':
      return {
        title: 'No receipt yet',
        body: `${restarted}I gave ${STORY_GROUP} up and locked it here. I cannot tell whether the code has arrived. I can show the same one again.${goesOn}`,
      };
    case 'SENT_CONFIRMED':
      return {
        title: `${STORY_GROUP} has arrived`,
        body: `${restarted}I have the signed receipt. What happened to the group after that, I do not know.${goesOn}`,
      };
    case undefined:
      return {
        title: 'Standing by',
        body: 'I am a spare and hold no group. I cannot see what the other scanners do.',
      };
  }
}

/** @param first what the server had after the first upload, if that was not everything */
export function serverSays(view: ServerView, first: ServerView | null = null): ServerAccount {
  const { coverage, evidence } = view;
  if (evidence.every(({ state }) => state === 'NONE')) {
    return {
      title: 'Waiting for uploads',
      body: 'I know which groups each scanner started with. I cannot tell who holds them now, or how many tickets were admitted.',
    };
  }
  if (!coverage.complete) {
    return {
      title: 'Some journals are missing',
      body: `They report these admissions: ${reported(view)}. I am still waiting for ${sentence(coverage.missing)}.`,
    };
  }
  const early = first?.evidence.filter(({ state }) => state !== 'NONE') ?? [];
  const others = evidence.length - early.length;
  return {
    title: 'All journals are here',
    body: `They report these admissions: ${reported(view)}. I have checked the signatures, ${agreement(view)}.`,
    ...(first !== null && {
      note: `${sentence(early.map(({ scanner }) => scanner))}’s journal came first. With it alone, I only knew of ${reported(first)}. Then the other ${WORDS[others]?.toLowerCase() ?? others} arrived.`,
    }),
  };
}

interface ServerAccount extends Narration {
  readonly note?: string;
}

const reported = ({ admissions }: ServerView) =>
  sentence(admissions.map(({ ticket, scanner }) => `${ticket} at ${scanner}`)) || 'none';

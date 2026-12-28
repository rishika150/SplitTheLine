import type { ObserverView, ScannerView, ServerView } from '../api/types.ts';
import { STORY_GROUP, named, sentence } from './words.ts';

export interface Narration {
  readonly title: string;
  readonly body: string;
}

interface Told {
  /** Worked out from the results where the title states one. */
  readonly title: string | ((view: ObserverView) => string);
  readonly body: string;
  /** What the button says that goes on to the next milestone. */
  readonly next: string;
}

/**
 * The story as the observer hears it. The server compares every milestone with what the scanners
 * really did. This text is only shown for a milestone that passed, and never instead of a result.
 */
const STORY: Readonly<Record<string, Told>> = {
  offline: {
    title: 'A’s battery is at 2%',
    body: 'Scanner A looks after two lanes, Blue 01 and Blue 02. E is a spare, ready to take one over. Neither can reach the venue server.',
    next: 'Scan ticket 145',
  },
  'first-scan': {
    title: 'Ticket 145 gets in',
    body: 'A admits it and writes that down. Somebody shows a copy of the same ticket at E. E refuses, because Blue 02 is not its group, and asks A to hand it over.',
    next: 'Hand over Blue 02',
  },
  'in-transit': {
    title: 'Nobody can scan Blue 02',
    body: 'A has given Blue 02 up for good. Its code holds the record of 145. Until E reads it, that lane has to wait. Blue 01 goes on at A.',
    next: 'Show the code to E',
  },
  delivered: {
    title: 'E takes the lane',
    body: 'E has Blue 02 now, and knows that 145 was used. It has a signed receipt to show to A.',
    next: 'Lose the receipt',
  },
  'receipt-lost': {
    title: 'Should A reopen Blue 02?',
    body: 'E has taken the lane over, but A never got the receipt. Can both volunteers safely scan these tickets?',
    next: 'Try the copied 145',
  },
  'copy-refused': {
    title: 'Ticket 145 is refused',
    body: 'E never let 145 in itself. It knows about it because A’s record came along with the group.',
    next: 'Scan 146 at both',
  },
  retry: {
    title: 'Only E admits 146',
    body: 'A refuses 146, and E lets it in once. Then A is restarted and shows its code again. E answers with the same receipt, and still knows that 146 was used.',
    next: 'Show the receipt again',
  },
  confirmed: {
    title: 'A has its answer',
    body: 'The receipt tells A that Blue 02 arrived. E did not need that to go on. A stays locked for Blue 02 and still admits Blue 01.',
    next: 'Reconnect and upload',
  },
  synced: {
    title: admissionResult,
    body: 'All six scanners have uploaded their journals. These have not been reconciled.',
    next: '',
  },
};

export function told(
  milestone: string,
  view: ObserverView,
): (Narration & { readonly next: string }) | undefined {
  const story = STORY[milestone];
  return (
    story && {
      ...story,
      title: typeof story.title === 'string' ? story.title : story.title(view),
    }
  );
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

export function serverSays(view: ServerView): Narration {
  const { coverage, admissions, evidence } = view;
  if (evidence.every(({ state }) => state === 'NONE')) {
    return {
      title: 'Waiting for uploads',
      body: 'I know which groups each scanner started with. I cannot tell who holds them now, or how many tickets were admitted.',
    };
  }
  const list = sentence(admissions.map(({ ticket, scanner }) => `${ticket} at ${scanner}`));
  return {
    title: coverage.complete ? 'All journals are here' : 'Some journals are missing',
    body:
      `They report these admissions: ${list === '' ? 'none' : list}. ` +
      (coverage.complete
        ? 'Every journal has its signed end. I have checked the signatures, and have not reconciled the journals with each other.'
        : `I am still waiting for ${sentence(coverage.missing)}.`),
  };
}

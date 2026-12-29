import {
  type Conclusion,
  type EventView,
  type Incident,
  type Lane,
  NoAnswer,
  type Phase,
  type Phone,
  Refusal,
} from './api.ts';

export const count = (n: number, one: string, many = `${one}s`): string =>
  `${n.toLocaleString('en')} ${n === 1 ? one : many}`;

export function sentence(items: readonly (string | number)[]): string {
  return items.length < 2 ? items.join('') : `${items.slice(0, -1).join(', ')} and ${items.at(-1) ?? ''}`;
}

/** The first few, and how many more there are. */
export function some(items: readonly (string | number)[], most = 8): string {
  return items.length <= most
    ? sentence(items)
    : `${items.slice(0, most).join(', ')} and ${items.length - most} more`;
}

export const PHASE: Readonly<Record<Phase, string>> = {
  DRAFT: 'Planning',
  SEALED: 'Sealed',
  OPEN: 'Doors open',
  CLOSING: 'Collecting evidence',
  CONCLUDED: 'Concluded',
};

export interface IncidentText {
  readonly title: string;
  /** What the records say. */
  readonly what: string;
  /** What it means, and what it does not. */
  readonly meaning: string;
  /** What somebody can do about it. */
  readonly todo: string;
}

const pairs = (facts: readonly number[]): [number, number][] =>
  facts.flatMap((first, i) => (i % 2 === 0 ? [[first, facts[i + 1] ?? first] as [number, number]] : []));

const entries = (facts: readonly number[]) =>
  sentence(pairs(facts).map(([first, last]) => (first === last ? `${first}` : `${first} to ${last}`)));

export function describe(incident: Incident): IncidentText {
  const phone = incident.phone ?? '';
  const lane = incident.lane ?? '';
  const ticket = incident.ticket ?? 0;
  const { facts, phones, evidence } = incident;
  switch (incident.kind) {
    case 'DUPLICATE_ADMISSION':
      return {
        title: `Ticket ${ticket} was admitted ${evidence.length === 2 ? 'twice' : `${evidence.length} times`}`,
        what: `It is in ${count(evidence.length, 'journal entry', 'journal entries')}: ${sentence(evidence.map((ref) => `entry ${ref.sequence} of phone ${ref.phone}`))}.`,
        meaning:
          'More than one person may have come in with it. The records show admissions and not people. They cannot say which came first, because phones have no common clock, and not who the ticket belonged to.',
        todo:
          new Set(evidence.map((ref) => ref.phone)).size > 1
            ? `Look for an incident about ${lane} or one of these phones. It usually explains how two phones could both admit this ticket.`
            : `Look for an incident about phone ${evidence[0]?.phone ?? ''}. One phone admits a ticket once, so it was probably restored or copied.`,
      };
    case 'CONFLICTING_GRANTS':
      return {
        title: `${lane} was given to ${sentence(phones)}`,
        what: `Phone ${phone} has signed more than one handover of ${lane}, to ${sentence(phones)}.`,
        meaning:
          'Each of them could admit the lane without knowing of the other. A phone that keeps to the rules hands a lane over once, so this one was copied, restored from a backup or tampered with.',
        todo: `Ask what happened to phone ${phone}. Tickets of ${lane} that both have admitted are listed as incidents of their own.`,
      };
    case 'FORKED_JOURNAL':
      return {
        title: `Phone ${phone} has two different histories`,
        what: `Its journal exists in two versions that part at entry ${facts[0] ?? 0}. Both are intact and both are kept.`,
        meaning:
          'A phone writes one journal. Two versions mean that its storage was copied or put back to an earlier state while the event went on.',
        todo: `Ask who had phone ${phone}, and whether it was restored or replaced. What it did after entry ${(facts[0] ?? 1) - 1} is in doubt.`,
      };
    case 'CONFLICTING_END':
      return {
        title: `Phone ${phone} ended its journal in a way that does not fit`,
        what: `It has signed an end at ${count(facts.length, 'place')} (entry ${sentence(facts)}), and that does not agree with its entries.`,
        meaning: 'A phone closes once, and nothing follows. So there is another history of this phone.',
        todo: `Look for evidence of phone ${phone} that was saved at another time, and ask what happened to it.`,
      };
    case 'IMPOSSIBLE_ENTRY':
      return {
        title: `Phone ${phone} recorded something that cannot have happened`,
        what: `Entry ${sentence(facts)} breaks the rules, or the message in it is not genuine.`,
        meaning:
          'The scanner app cannot write such an entry. Its software or its storage was changed. The tickets that it says it admitted are still counted.',
        todo: `Do not rely on phone ${phone}. Keep it as it is, so that it can be examined.`,
      };
    case 'USED_TICKETS_LOST':
      return {
        title: `${lane} was handed over without ${count(facts.length, 'used ticket')}`,
        what: `Phone ${phone} gave ${lane} away. The handover does not say that ${some(facts)} had been used, although a journal says so.`,
        meaning: 'The next phone could admit these tickets again without being able to notice.',
        todo: 'Check whether any of these tickets is listed as admitted twice.',
      };
    case 'HANDOVER_NOT_RECORDED':
      return {
        title: `Phone ${phone} does not mention a handover that it has signed`,
        what: `Phone ${sentence(phones)} has ${lane} from it, with a genuine signature. The complete journal of ${phone} says nothing about it.`,
        meaning: `Phone ${phone} has another history than the one it handed in.`,
        todo: `Ask what happened to phone ${phone}, and look for other evidence of it.`,
      };
    case 'RECEIPT_WITHOUT_IMPORT':
      return {
        title: `Phone ${phone} confirmed ${lane} and does not mention it`,
        what: `Phone ${sentence(phones)} has its signed receipt. The complete journal of ${phone} does not contain the lane.`,
        meaning: `Phone ${phone} has another history than the one it handed in.`,
        todo: `Ask what happened to phone ${phone}, and look for other evidence of it.`,
      };
    case 'NO_JOURNAL':
      return {
        title: `Nothing has arrived from phone ${phone}`,
        what: 'It has not handed in a single entry.',
        meaning: 'It may have admitted many tickets or none. Without its journal nobody can say.',
        todo: `Get the evidence from phone ${phone}: "Finish the event", then show its code here or save its file. If the phone is lost, the event stays incomplete.`,
      };
    case 'MISSING_ENTRIES':
      return {
        title: `Entries of phone ${phone} are missing`,
        what: `Its journal has a gap: ${pairs(facts).length === 1 && facts[0] === facts[1] ? 'entry' : 'entries'} ${entries(facts)}.`,
        meaning: 'Later entries refer to these, so they exist. What they say is not known here.',
        todo: `Let phone ${phone} save its evidence again. The file always contains everything.`,
      };
    case 'NOT_CLOSED':
      return {
        title: `Phone ${phone} has not finished`,
        what: `Its journal is known up to entry ${facts[0] ?? 0}. It has not signed an end.`,
        meaning: 'There may be more that it has not handed in, and nothing here could show that.',
        todo: `Choose "Finish the event" on phone ${phone}, and hand in its evidence again.`,
      };
    case 'HANDOVER_NOT_RECEIVED':
      return {
        title: `${lane} was given away, and nothing shows that it arrived`,
        what: `Phone ${phones[0] ?? ''} gave it to phone ${phones[1] ?? ''}.`,
        meaning: `If ${phones[1] ?? ''} never read the code, nobody could admit this lane since then. If it did, its journal will say so.`,
        todo: `Hand in the evidence of ${phones[1] ?? ''}. If it still waits for the lane, let it scan the code on ${phones[0] ?? ''}, which is still there.`,
      };
    case 'UNEXPLAINED_USE':
      return {
        title: `${count(facts.length, 'used ticket')} of ${lane} without a record`,
        what: `When phone ${phone} gave ${lane} away, ${some(facts)} had been used. No journal here says which phone admitted them.`,
        meaning: 'That record is in a journal that is missing or incomplete. It is not a second admission.',
        todo: `Hand in the missing evidence of phone ${phone}, or of the phone that had ${lane} before it.`,
      };
    case 'OPEN_REQUEST':
      return {
        title: `Phone ${phone} still waits for ${lane}`,
        what: `It asked phone ${sentence(phones)} for the lane and never got it. A phone that waits cannot finish.`,
        meaning:
          facts[1] === 1
            ? `The lane has ended at another phone, so no answer can come any more. There is no signed message yet that could tell phone ${phone} so.`
            : 'A handover code for it may still be on its way, and only this phone could use it.',
        todo:
          facts[1] === 1
            ? `Nothing is lost: hand in what phone ${phone} has. The event stays incomplete, because this phone cannot sign the end of its journal.`
            : `Finish the phone that has ${lane}, or let phone ${phone} scan the handover code if there is one.`,
      };
    default:
      return {
        title: incident.kind,
        what: 'This page does not know this kind of incident.',
        meaning: '',
        todo: '',
      };
  }
}

export function journalText(phone: Phone): string {
  switch (phone.journal) {
    case 'COMPLETE':
      return `Complete, ${count(phone.unbrokenTo, 'entry', 'entries')}`;
    case 'OPEN':
      return `${count(phone.unbrokenTo, 'entry', 'entries')}, not finished`;
    case 'GAPS':
      return `Missing ${entries(phone.missing.flatMap(({ first, last }) => [first, last]))}`;
    case 'CONFLICTING':
      return 'Two histories';
    default:
      return 'Nothing yet';
  }
}

export function phoneText(phone: Phone, phase: Phase): string {
  if (!phone.registered) {
    return 'Not registered';
  }
  if (phase === 'DRAFT') {
    return 'Registered';
  }
  if (phone.closed) {
    return 'Finished';
  }
  if (phone.opened) {
    return 'Opened';
  }
  if (!phone.joined) {
    return 'Has not shown that it is ready';
  }
  return phase === 'SEALED' ? 'Ready' : 'Nothing since it joined';
}

export function laneText(lane: Lane): string {
  const last = lane.transfers.at(-1);
  switch (lane.state) {
    case 'FINISHED':
      return `Finished at ${lane.holder ?? ''}`;
    case 'IN_TRANSIT':
      return `Given to ${last?.to ?? ''}, not known to have arrived`;
    case 'CONFLICTING':
      return 'In conflict';
    case 'HOLDER_OPEN':
      return `Last known at ${lane.holder ?? ''}, which has not finished`;
    default:
      return `Starts at ${lane.owner}`;
  }
}

export const STATUS = {
  RECONCILED: {
    title: 'Everything adds up',
    text: 'Every phone has handed in an unbroken, signed journal. Every lane is finished, and nothing contradicts anything else.',
  },
  INCOMPLETE: {
    title: 'Evidence is still missing',
    text: 'What has arrived does not contradict itself. That is not a result yet.',
  },
  CONTRADICTORY: {
    title: 'The records contradict each other',
    text: 'More evidence cannot undo that. The event cannot be concluded.',
  },
} as const;

/** Why a conclusion does not hold any more. Null as long as it does. */
export function endedText({ endedBy, endedStatus, admitted }: Conclusion): string | null {
  if (endedBy === null || endedStatus === null) {
    return null;
  }
  const then = `It was concluded with ${count(admitted, 'ticket')} admitted. After that, new evidence arrived from phone ${sentence(endedBy.split(' '))}. `;
  switch (endedStatus) {
    case 'CONTRADICTORY':
      return `${then}It contradicts what was known, so the event cannot be concluded again.`;
    case 'INCOMPLETE':
      return `${then}It shows that something is still missing.`;
    case 'RECONCILED':
      return `${then}It adds up, but to another number. Look at it before you conclude the event again.`;
  }
}

const KINDS: Readonly<Record<string, string>> = {
  ENROLLED: 'Joined the event',
  OPENED: 'Opened',
  ADMITTED: 'Admitted',
  REQUESTED: 'Asked for a lane',
  EXPORTED: 'Gave a lane away',
  IMPORTED: 'Took a lane over',
  ACKNOWLEDGED: 'Got a receipt',
  CONFLICT: 'Refused a second handover',
  CLOSED: 'Finished',
};
export const entryText = (kind: string): string => KINDS[kind] ?? kind;

const REFUSED: Readonly<Record<string, string>> = {
  ALREADY_ADMITTED: 'Already used',
  INVALID_TICKET: 'Not genuine',
  WRONG_EVENT: 'Another event',
  WRONG_GROUP: 'Sent to its lane',
  TRANSFER_PENDING: 'Lane on its way or given away',
  AUTHORITY_TRANSFERRED: 'Lane given away',
  EVENT_NOT_OPEN: 'Before the opening',
  EVENT_CLOSED: 'After the end',
  STORAGE_FAILURE: 'Could not be saved',
  OUTCOME_UNCERTAIN: 'Uncertain, for a supervisor',
};
export const refusedText = (reason: string): string => REFUSED[reason] ?? reason;

const HISTORY: Readonly<Record<string, string>> = {
  CREATED: 'Event created',
  PHONE_REGISTERED: 'Phone registered',
  SEALED: 'Event sealed',
  OPENED: 'Doors opened',
  CLOSING: 'Collecting evidence',
  CONCLUDED: 'Event concluded',
  REOPENED: 'The conclusion was ended by new evidence',
  CONFIRMED: 'New evidence arrived, and the conclusion still holds',
  FOUND: 'Noticed',
  FOUND_AGAIN: 'Noticed again',
  CHANGED: 'More is known about it',
  CLEARED: 'Cleared up by new evidence',
  NOTE: 'Note',
};
export const historyText = (what: string): string => HISTORY[what] ?? what;

const PROBLEMS: Readonly<Record<string, string>> = {
  NO_CODE_FOUND: 'No code can be read in this picture. Take it from closer and without glare.',
  WRONG_CONTENT: 'This is not what is needed here.',
  WRONG_CREDENTIALS: 'The name or the password is wrong.',
  TOO_MANY_ATTEMPTS: 'Too many attempts. Wait five minutes.',
  NOT_SIGNED_IN: 'You were signed out. Sign in again.',
  NOT_ALLOWED: 'The page is out of date. Reload it.',
  NOT_FOUND: 'This does not exist, or it is not yours.',
  WRONG_PHASE: 'The event has moved on in the meantime. The page shows where it is now.',
  PHONES_MISSING: 'Register every phone first.',
  PHONES_NOT_READY: 'The phones that are ready have changed. Check them again.',
  NOT_RECONCILED: 'The evidence is not complete and free of contradictions.',
  EXPORT_OUT_OF_DATE:
    'This is not everything that there is now. Save the event again, and choose the new file.',
  TOO_LARGE: 'This is too large.',
  ALREADY_SET_UP: 'There is an account already. Sign in with it.',
};

const REASONS: Readonly<Record<string, string>> = {
  NAME: 'Give it a name.',
  PASSWORD: 'A password has at least 12 characters.',
  BAD_TICKET_COUNT: 'An event has 1 to 100,000 tickets.',
  BAD_GROUPS: 'The lanes do not fit the number of tickets.',
  BAD_LABEL: 'Every lane needs a name of its own, of up to 32 characters.',
  BAD_OWNER: 'Every lane needs a scanner that starts with it.',
  BAD_TRANSFER_LIMIT: 'A lane can move twice at most.',
  PHONES: 'An event has 1 to 200 phones, at least one of them a scanner.',
  PLACE: 'There is a phone in this place already.',
  PHONE: 'This phone is registered for another place at this event.',
  BAD_KEY: 'This is not the code that a new phone shows.',
  NOTE: 'Write something first.',
  BAD_SIGNATURE: 'It is not genuine, or it was changed on the way.',
  WRONG_EVENT: 'It belongs to another event.',
  UNKNOWN_DEVICE: 'It comes from a phone that is not part of this event.',
  MALFORMED: 'It is damaged, or it is something else.',
  TOO_MANY_VERSIONS: 'This phone has handed in too many versions of the same entry.',
};

export const reasonText = (reason: string | null): string =>
  (reason !== null && REASONS[reason]) || 'It was not accepted.';

export function problemText(error: unknown): string {
  if (error instanceof Refusal) {
    return (error.reason !== null && REASONS[error.reason]) || PROBLEMS[error.code] || 'It was not accepted.';
  }
  return error instanceof NoAnswer
    ? 'The service does not answer. Nothing on this page is newer than what you see.'
    : 'Something went wrong on this page.';
}

/** What has to be done next. It follows from the event alone. */
export interface Next {
  readonly title: string;
  readonly text: string;
  readonly action: 'seal' | 'open' | 'close' | 'evidence' | 'investigate' | 'conclude' | null;
}

export function nextStep(event: EventView): Next {
  const names = (phones: readonly Phone[]) => sentence(phones.map(({ name }) => name));
  switch (event.phase) {
    case 'DRAFT': {
      const missing = event.phones.filter(({ registered }) => !registered);
      return missing.length > 0
        ? {
            title: `Register phone ${names(missing)}`,
            text: 'Open the scanner app on each phone. It shows a code. Take a picture of it, or hold it in front of this computer.',
            action: null,
          }
        : {
            title: 'Seal the event',
            text: 'All phones are registered. Sealing signs the plan and issues every ticket. After that nothing can be changed.',
            action: 'seal',
          };
    }
    case 'SEALED': {
      const silent = event.phones.filter(({ joined }) => !joined);
      return silent.length > 0
        ? {
            title: `Let phone ${names(silent)} join`,
            text: 'Each phone scans the event code. Compare the numbers, then read the code that the phone shows back. Only that proves that it is ready.',
            action: 'open',
          }
        : {
            title: 'Open the doors',
            text: 'Every phone is ready. Opening gives you the code that each phone has to scan once.',
            action: 'open',
          };
    }
    case 'OPEN':
      return {
        title: 'The doors are open',
        text: 'Phones work without this computer now. What you see here is only what they have handed in. When the event is over, start collecting.',
        action: 'close',
      };
    case 'CLOSING':
      return event.report?.status === 'RECONCILED'
        ? {
            title: 'Conclude the event',
            text: 'Everything has arrived and adds up.',
            action: 'conclude',
          }
        : event.report?.status === 'CONTRADICTORY'
          ? {
              title: 'Look into the contradictions',
              text: 'Each incident says what the records show, what it means and whom to ask. Write down what you find out. Evidence that is still missing can be added.',
              action: 'investigate',
            }
          : {
              title: 'Collect the evidence',
              text: 'On each phone: "Finish the event", then show its code here or save its file and add it. The order does not matter.',
              action: 'evidence',
            };
    case 'CONCLUDED':
      return {
        title: 'The event is concluded',
        text: 'If more evidence turns up it can still be added. If it changes the result, the event opens again.',
        action: null,
      };
  }
}

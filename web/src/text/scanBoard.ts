import type { Message, ObserverView, TraceEntry } from '../api/types.ts';
import {
  type Moment,
  type ScannerName,
  groupIn,
  handover,
  isAdmission,
  isScan,
  powerOf,
  scannerIn,
} from '../sandbox/handover.ts';
import { nameOf } from '../sandbox/moves.ts';
import { scannerCard } from './cards.ts';
import { STORY_GROUP, count, named, refusal, sentence } from './words.ts';

export interface Lane {
  readonly name: ScannerName;
  readonly role: string;
  /** Simulated, and null unless the scenario gives it one. */
  readonly battery: number | null;
  /** Whether the scanner may admit the tickets of the lane, by its own records. */
  readonly ready: boolean;
  /** Whether it can be used at all. */
  readonly there: boolean;
  readonly status: string;
  readonly note: string;
  /** What it answered, if it was the last one to be shown a ticket. */
  readonly answer: Answer | null;
}

export interface Answer {
  /** Another scan is another answer, also if it says the same. */
  readonly id: number;
  readonly text: 'Admitted' | 'Refused' | 'Not saved';
  readonly tone: 'admitted' | 'refused';
}

export interface Told {
  readonly title: string;
  readonly note: string;
}

export interface BoardText extends Told {
  readonly tickets: string;
  readonly connection: { readonly text: string; readonly offline: boolean };
  readonly lanes: readonly Lane[];
}

export function boardText(moment: Moment): BoardText {
  const { view } = moment;
  const group = laneOf(view);
  const { spare } = handover(moment);
  return {
    tickets: group === undefined ? '' : `Tickets ${group.firstTicket}–${group.lastTicket}`,
    connection: connection(view, spare),
    lanes: (['A', spare] as const).map((name) => lane(moment, name)),
    ...told(moment),
  };
}

export const laneOf = (view: ObserverView) =>
  view.event.groups.find(({ label }) => label === STORY_GROUP);

/** Only of scanners that are there. One that is lost is not offline. */
function connection(view: ObserverView, spare: string): BoardText['connection'] {
  const there = view.scanners.filter(
    ({ name, power }) => (name === 'A' || name === spare) && power === 'RUNNING',
  );
  const cut = there.filter(({ connected }) => !connected);
  const names = (of: typeof there) =>
    of.length === 2 ? 'Both' : of.length === 0 ? 'Neither' : (of[0]?.name ?? '');
  return cut.length > 0
    ? { text: `${names(cut)} offline`, offline: true }
    : { text: `${names(there)} online`, offline: there.length === 0 };
}

function lane({ view, events, step }: Moment, name: ScannerName): Lane {
  const scanner = scannerIn(view, name);
  const own = named(scanner?.groups ?? [], STORY_GROUP);
  const power = powerOf(view, name);
  const last = events.findLast(isScan);
  const base = {
    name,
    role: scanner?.role === 'SPARE' ? 'Spare' : 'Scanner',
    battery: scanner?.simulatedBattery ?? null,
    ready: power === 'RUNNING' && scanner?.phase === 'OPEN' && own?.status === 'ACTIVE',
    there: power === 'RUNNING',
    answer: last?.step === step && last.scanner === name ? answer(last) : null,
  };
  const holds = groupIn(view)?.holder === name;
  if (power === 'LOST') {
    return {
      ...base,
      status: 'Lost for good',
      note: holds ? `${STORY_GROUP} went with it` : 'Its records are gone',
    };
  }
  if (power === 'OFF') {
    return {
      ...base,
      status: 'Switched off',
      note: holds ? `Still holds ${STORY_GROUP}` : 'Keeps its records',
    };
  }
  if (scanner?.phase !== 'OPEN') {
    // Nothing that can be done here leads to this. If it happens anyway, it is said as in the story.
    const card = scannerCard({ kind: 'observer', view, events: [], partial: null }, name);
    return { ...base, status: card.status, note: card.note };
  }
  switch (own?.status) {
    case undefined:
      return { ...base, status: 'Standby', note: 'No lane assigned' };
    case 'REQUESTED':
      return { ...base, status: 'Waiting', note: `Asked for ${STORY_GROUP}` };
    case 'ACTIVE': {
      const used = own.usedTickets?.length ?? 0;
      const size = laneOf(view);
      const left = size === undefined ? 0 : size.lastTicket - size.firstTicket + 1 - used;
      return {
        ...base,
        status: 'Can admit',
        note: used === 0 ? 'No tickets used' : `${used} used · ${left} left`,
      };
    }
    case 'SENT_UNCONFIRMED':
    case 'SENT_CONFIRMED': {
      const others = scanner.groups
        .filter(({ label, status }) => label !== STORY_GROUP && status === 'ACTIVE')
        .map(({ label }) => label);
      const receipt = own.status === 'SENT_CONFIRMED' ? 'Receipt saved' : 'No receipt yet';
      return {
        ...base,
        status: `${STORY_GROUP} released`,
        note: others.length === 0 ? receipt : `${receipt} · still admits ${sentence(others)}`,
      };
    }
  }
}

function answer(scan: TraceEntry): Answer {
  const id = scan.sequence;
  if (isAdmission(scan)) {
    return { id, text: 'Admitted', tone: 'admitted' };
  }
  return { id, text: scan.kind === 'SCAN_REJECTED' ? 'Refused' : 'Not saved', tone: 'refused' };
}

/** What the last action did, and whatever else came of it. */
function told(moment: Moment): Told {
  const news = moment.events
    .filter(({ step }) => step === moment.step)
    .flatMap((event) => tell(event, moment) ?? []);
  const [first, ...more] = news;
  if (first === undefined) {
    return { title: 'Scan ticket 145', note: 'Drag 145 to A or tap the scanner.' };
  }
  return {
    title: first.title,
    note: [first.note, ...more.map(({ title }) => `Meanwhile: ${title}`)].join(' '),
  };
}

/** One event in words, or null if another event of the same step says more. */
export function tell(event: TraceEntry, moment: Moment): Told | null {
  const { kind, message, outcome } = event;
  const who = event.scanner ?? 'The scanner';
  const other = event.other ?? 'the other scanner';
  const code = moment.view.messages.find(({ id }) => id === message);
  const codeName = code === undefined ? 'code' : nameOf(code);
  const refused = (title: string): Told => ({
    title,
    note:
      outcome === 'NOT_FOR_THIS_DEVICE' && code !== undefined
        ? `It is only for ${code.to}. ${code.from} can show it again.`
        : `The reason it gave: ${refusal(outcome)}.`,
  });
  if (isScan(event)) {
    return scanned(event, moment);
  }
  switch (kind) {
    case 'TRANSFER_REQUESTED':
      return {
        title: `${who} asks for ${STORY_GROUP}.`,
        note: `Its request is a code on its screen. ${other} has to read it.`,
      };
    case 'REQUEST_SHOWN_AGAIN':
      return { title: `${who} shows its request again.`, note: 'It is the same code as before.' };
    case 'REQUEST_REFUSED':
      return refused(`${who} cannot ask for ${STORY_GROUP}.`);
    case 'REQUEST_READ':
      return code !== undefined && code.to !== who
        ? {
            title: `${who} has read the request.`,
            note: `It is meant for ${code.to}, so ${who} can do nothing with it.`,
          }
        : {
            title: `${who} has read the request.`,
            note: `${who} still admits ${STORY_GROUP}. Whether to release it is for a person to decide.`,
          };
    case 'GRANT_COMMITTED':
      return {
        title: `${who} released ${STORY_GROUP}.`,
        note: `Nobody can admit it until ${other} has read the handover code.`,
      };
    case 'GRANT_SHOWN_AGAIN':
      return {
        title: `${who} shows the handover code again.`,
        note: 'It is the same code as before.',
      };
    case 'TRANSFER_REFUSED':
      return refused(`${who} did not release ${STORY_GROUP}.`);
    case 'GRANT_IMPORTED':
      return {
        title: `${who} took over ${STORY_GROUP}.`,
        note: `The code told it which tickets are used. ${who} has a receipt for ${other}.`,
      };
    case 'GRANT_REPEATED':
      return {
        title: `${who} has read this code before.`,
        note: 'It changed nothing. Every used ticket is still used.',
      };
    case 'GRANT_REFUSED':
      return refused(`${who} refused the handover code.`);
    case 'RECEIPT_RECEIVED':
      return {
        title: `${who} has the receipt.`,
        note: `It knows now that ${other} took over. Who can admit stays the same.`,
      };
    case 'RECEIPT_REPEATED':
      return { title: `${who} has read this receipt before.`, note: 'It changed nothing.' };
    case 'RECEIPT_REFUSED':
      return refused(`${who} refused the receipt.`);
    case 'MESSAGE_DROPPED':
      return { title: `Nobody read the ${codeName}.`, note: code ? unread(code) : '' };
    case 'MESSAGE_DELAYED':
      return {
        title: `The ${codeName} will be read later.`,
        note: `By itself, after ${count((code?.dueAtStep ?? moment.step) - moment.step, 'more action')}.`,
      };
    case 'MESSAGE_NOT_SHOWN':
      return {
        title: `The ${codeName} could not be read when it was due.`,
        note: 'One of the two scanners was not there. It can be shown again.',
      };
    case 'CONNECTION_RESTORED':
      return {
        title: `${who} is connected to the server.`,
        note: 'A handover goes from screen to camera, so this changes nothing about it.',
      };
    case 'CONNECTION_LOST':
      return {
        title: `${who} has no connection to the server.`,
        note: 'It admits and hands over all the same.',
      };
    case 'SCANNER_RESTARTED':
      return { title: `${who} was restarted.`, note: kept(who, moment) };
    case 'SCANNER_RESTORED':
      return { title: `${who} is on again.`, note: kept(who, moment) };
    case 'SCANNER_UNAVAILABLE':
      return { title: `${who} was switched off.`, note: 'It keeps everything that it wrote down.' };
    case 'SCANNER_LOST':
      return { title: `${who} is lost for good.`, note: 'Its records are gone with it.' };
    case 'SCANNER_REFUSED_TO_START':
      return { title: `${who} did not start.`, note: 'It found something wrong in its records.' };
    default:
      return null;
  }
}

const unread = ({ type, from, to }: Message): string =>
  ({
    REQUEST: `${to} still admits ${STORY_GROUP}. ${from} can show the same code again.`,
    GRANT: `${from} has released ${STORY_GROUP} already. It can show ${to} the same code again.`,
    RECEIPT: `${to} cannot know that ${from} took over, and stays locked. ${from} admits all the same.`,
  })[type];

/** Requests that were read are the one thing that a scanner does not write down. */
function kept(who: string, moment: Moment): string {
  const { request, point } = handover(moment);
  const forgot = who === 'A' && point === 'asked' && request?.state === 'DELIVERED';
  return `It still has everything that it wrote down.${
    forgot ? ' The request was not, so it has to be read again.' : ''
  }`;
}

/** What a scanner said to a ticket, and the reason that it gave. */
function scanned(event: TraceEntry, { view, events }: Moment): Told {
  const who = event.scanner ?? 'The scanner';
  const ticket = event.ticket ?? '';
  const own = named(scannerIn(view, who)?.groups ?? [], STORY_GROUP)?.status;
  const elsewhere = event.group !== STORY_GROUP;
  if (isAdmission(event)) {
    return {
      title: `${ticket} admitted at ${who}.`,
      note: elsewhere
        ? `It belongs to ${event.group ?? 'another lane'}, which ${who} never gave away.`
        : `${who} has it on record now. A copy of it is of no use there.`,
    };
  }
  switch (event.outcome) {
    case 'WRONG_GROUP':
      return {
        title: `${who} refused ${ticket}.`,
        note: `Wrong group. ${who} cannot tell whether this ticket was used.`,
      };
    case 'ALREADY_ADMITTED': {
      const itself = events.some(
        (one) => isAdmission(one) && one.ticket === event.ticket && one.scanner === who,
      );
      return {
        title: `${ticket} was already used.`,
        note: itself
          ? `${who} has it on record and refused it.`
          : `${who} refused it. It knows that from the handover code, and never asked anybody.`,
      };
    }
    case 'TRANSFER_PENDING':
    case 'AUTHORITY_TRANSFERRED':
      return {
        title: `${who} refused ${ticket}.`,
        note:
          own === 'REQUESTED'
            ? `${who} has asked for ${STORY_GROUP} and does not have it yet.`
            : `${who} has released ${STORY_GROUP} and can never take it back.`,
      };
    default:
      return {
        title:
          event.kind === 'SCAN_REJECTED'
            ? `${who} refused ${ticket}.`
            : `${who} did not admit ${ticket}.`,
        note: `The reason it gave: ${refusal(event.outcome)}.`,
      };
  }
}

export interface OutcomeRow {
  readonly question: string;
  readonly before: string;
  readonly now: string;
}

/** Three answers that are easily mistaken for one another, before something went wrong and now. */
export function outcome(before: Moment, now: Moment): readonly OutcomeRow[] {
  return [
    { question: 'Safe', of: safety },
    { question: 'Who can admit', of: availability },
    { question: 'What can be seen', of: evidence },
  ].map(({ question, of }) => ({ question, before: of(before.view), now: of(now.view) }));
}

function safety({ assessment, totals }: ObserverView): string {
  if (totals.duplicateAdmissions > 0) {
    return `${count(totals.duplicateAdmissions, 'ticket')} let in twice`;
  }
  return assessment.safety === 'VIOLATED' ? 'A rule was broken' : 'Nobody let in twice';
}

function availability(view: ObserverView): string {
  const group = groupIn(view);
  switch (group?.availability) {
    case 'AVAILABLE':
      return `${group.holder ?? 'Nobody'} admits ${STORY_GROUP}`;
    case 'PAUSED':
      return group.cause === 'GRANT_ON_ITS_WAY'
        ? 'Nobody until the code is read'
        : 'Nobody until it is on again';
    case 'STOPPED':
      return 'Nobody, ever again';
    case 'CLOSED':
    case undefined:
      return 'Closed';
  }
}

function evidence({ assessment }: ObserverView): string {
  if (assessment.unseen.length === 0) {
    return 'Every scanner';
  }
  const names = (forGood: boolean) =>
    sentence(assessment.unseen.filter((one) => one.forGood === forGood).map((one) => one.scanner));
  return [
    ...(names(true) === '' ? [] : [`${names(true)} is gone with its records`]),
    ...(names(false) === '' ? [] : [`${names(false)} cannot be seen while off`]),
  ].join(', ');
}

/** What people at the entrance can do about it, and what they must not do. */
export function guidance(moment: Moment): string | null {
  const { view } = moment;
  const group = groupIn(view);
  const { spare, grant } = handover(moment);
  const holder = group?.holder ?? 'A';
  const others = scannerIn(view, 'A')?.groups.some(
    ({ label, status }) => label !== STORY_GROUP && status === 'ACTIVE',
  );
  const rest = powerOf(view, 'A') === 'RUNNING' && others === true ? ' A still admits Blue 01.' : '';
  const stop = `Close this lane and send its tickets to a supervisor.`;
  switch (group?.cause) {
    case 'HOLDER_OFF':
      return `${holder} still holds the lane, so nobody else may take it. Switch ${holder} on again.`;
    case 'HOLDER_LOST':
      return `${holder} held the lane and took its records along. Nobody can know which tickets it admitted, so no other scanner may go on. ${stop}${rest}`;
    case 'GRANT_ON_ITS_WAY':
      return `Show ${spare} the code. It stays the same, however often it is shown. Until then the lane has to wait.`;
    case 'SENDER_OFF':
      return `The code is in A’s records. Switch A on again to show it.`;
    case 'RECIPIENT_OFF':
      return `The code is only for ${spare}. Switch ${spare} on again to read it.`;
    case 'GRANT_LOST':
      return `A had released the lane, and nobody had read the code when A was lost. Nobody can make another one. ${stop}`;
    case 'RECIPIENT_LOST':
      return `A had released the lane to ${spare} alone. The code is of no use to anybody else, and A cannot take the lane back. ${stop}${rest}`;
    case 'NOT_OPEN':
      return 'The event has not begun.';
    case null:
    case undefined:
      break;
  }
  if (group?.availability !== 'AVAILABLE') {
    return null;
  }
  if (powerOf(view, spare) === 'LOST' && holder === 'A') {
    return 'A never released the lane, so it goes on. Another spare can ask for it.';
  }
  if (holder !== 'A' && powerOf(view, 'A') !== 'RUNNING') {
    return `${holder} has everything that it needs. It does not matter to the lane that A is away.`;
  }
  if (holder !== 'A' && grant !== null) {
    return `${holder} admits the lane, whether A knows it or not.`;
  }
  return `The lane goes on at ${holder}.`;
}

/** Why the simulated world did not allow something. No scanner was asked. */
const OBSTACLES: Readonly<Record<string, string>> = {
  SCANNER_OFF: 'This scanner is switched off.',
  SCANNER_LOST: 'This scanner is lost.',
  SCANNER_RUNNING: 'This scanner is running already.',
  ALREADY_DISCONNECTED: 'This scanner has no connection to the server already.',
  ALREADY_CONNECTED: 'This scanner is connected to the server already.',
  NOT_CONNECTED: 'This scanner has no connection to the server.',
  SENDER_CANNOT_SHOW: 'The scanner that has this code cannot show it now.',
  RECIPIENT_CANNOT_READ: 'The scanner that should read this code is not running.',
  SAME_SCANNER: 'This code is on the scanner’s own screen. The other one has to read it.',
  REQUEST_NOT_READ: 'A has not read this request since it was started.',
  NOT_A_REQUEST: 'Only a request can be answered like this.',
};

export const obstacleText = (reason: string): string =>
  OBSTACLES[reason] ?? 'That is not possible at the moment.';

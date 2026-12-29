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
import { explain, forgeryText } from './reasons.ts';
import { STORY_GROUP, count, named, sentence } from './words.ts';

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
  readonly moves: string;
  readonly connection: { readonly text: string; readonly offline: boolean };
  readonly lanes: readonly Lane[];
}

/** @param lane the one that it is about */
export function boardText(moment: Moment, lane = STORY_GROUP): BoardText {
  const { view } = moment;
  const { from, to } = handover(moment, lane);
  return {
    tickets: ticketsOf(view, lane),
    moves: movesText(view, lane),
    connection: connection(view, [from, to]),
    lanes: [from, to].map((name) => laneCard(moment, name, lane)),
    ...told(moment),
  };
}

export const laneOf = (view: ObserverView, lane = STORY_GROUP) =>
  view.event.groups.find(({ label }) => label === lane);

export function ticketsOf(view: ObserverView, lane: string): string {
  const group = laneOf(view, lane);
  return group === undefined ? '' : `Tickets ${group.firstTicket}–${group.lastTicket}`;
}

/** How often the lane can still be handed over. */
export function movesText(view: ObserverView, lane: string): string {
  const left = groupIn(view, lane)?.movesLeft ?? 0;
  return left === 0 ? 'No handover left' : `${count(left, 'handover')} left`;
}

/** Only of scanners that are there. One that is lost is not offline. */
function connection(view: ObserverView, names: readonly string[]): BoardText['connection'] {
  const there = view.scanners.filter(
    ({ name, power }) => names.includes(name) && power === 'RUNNING',
  );
  const cut = there.filter(({ connected }) => !connected);
  const which = (of: typeof there) =>
    of.length === 2 ? 'Both' : of.length === 0 ? 'Neither' : (of[0]?.name ?? '');
  return cut.length > 0
    ? { text: `${which(cut)} offline`, offline: true }
    : { text: `${which(there)} online`, offline: there.length === 0 };
}

/** What a scanner has to do with a lane. */
export function laneCard({ view, events, step }: Moment, name: ScannerName, lane: string): Lane {
  const scanner = scannerIn(view, name);
  const own = named(scanner?.groups ?? [], lane);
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
  const holds = groupIn(view, lane)?.holder === name;
  if (power === 'LOST') {
    return {
      ...base,
      status: 'Lost for good',
      note: holds ? `${lane} went with it` : 'Its records are gone',
    };
  }
  if (power === 'OFF') {
    return {
      ...base,
      status: 'Switched off',
      note: holds ? `Still holds ${lane}` : 'Keeps its records',
    };
  }
  if (scanner?.phase === 'CLOSED') {
    return { ...base, status: 'Finished', note: 'It takes no more tickets' };
  }
  if (scanner?.phase !== 'OPEN') {
    const card = scannerCard({ kind: 'observer', view, events: [], partial: null }, name);
    return { ...base, status: card.status, note: card.note };
  }
  const others = activeLanes(view, name).filter((label) => label !== lane);
  switch (own?.status) {
    case undefined:
      return others.length === 0
        ? { ...base, status: 'Standby', note: 'No lane assigned' }
        : { ...base, status: 'Other lanes', note: sentence(others) };
    case 'REQUESTED':
      return { ...base, status: 'Waiting', note: `Asked for ${lane}` };
    case 'ACTIVE': {
      const used = own.usedTickets?.length ?? 0;
      const size = laneOf(view, lane);
      const left = size === undefined ? 0 : size.lastTicket - size.firstTicket + 1 - used;
      return {
        ...base,
        status: 'Lane active',
        note: used === 0 ? 'No tickets used' : `${used} used · ${left} left`,
      };
    }
    case 'SENT_UNCONFIRMED':
    case 'SENT_CONFIRMED': {
      const receipt = own.status === 'SENT_CONFIRMED' ? 'Receipt saved' : 'No receipt yet';
      return {
        ...base,
        status: `${lane} released`,
        note: others.length === 0 ? receipt : `${receipt} · still admits ${sentence(others)}`,
      };
    }
  }
}

/** The lanes that a scanner may admit now, by its own records. */
export const activeLanes = (view: ObserverView, name: string): readonly string[] => {
  const scanner = scannerIn(view, name);
  return scanner?.power === 'RUNNING' && scanner.phase === 'OPEN'
    ? scanner.groups.filter(({ status }) => status === 'ACTIVE').map(({ label }) => label)
    : [];
};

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

/** The name of the forgery that this event answers, or null if it is about something genuine. */
function forgeryBefore(event: TraceEntry, { events }: Moment): string | null {
  const before = events.find(({ sequence }) => sequence === event.sequence - 1);
  return before?.kind === 'FORGERY_SHOWN' ? before.reason : null;
}

/** One event in words, or null if another event of the same step says more. */
export function tell(event: TraceEntry, moment: Moment): Told | null {
  const { kind, message, outcome, reason } = event;
  const lane = event.group ?? STORY_GROUP;
  const who = event.scanner ?? 'The scanner';
  const other = event.other ?? 'the other scanner';
  const code = moment.view.messages.find(({ id }) => id === message);
  const codeName = code === undefined ? 'code' : nameOf(code);
  const refused = (title: string): Told => ({
    title,
    note:
      outcome === 'NOT_FOR_THIS_DEVICE' && code !== undefined
        ? `It is only for ${code.to}. ${code.from} can show it again.`
        : explain(outcome, reason),
  });
  const forgery = forgeryBefore(event, moment);
  if (forgery !== null) {
    const { label, aim } = forgeryText(forgery);
    return {
      title: isAdmission(event) ? `${who} accepted a forgery.` : `${who} refused it: ${lowered(label)}.`,
      note: isAdmission(event) ? aim : `${aim} ${explain(outcome, reason)} Nothing changed.`,
    };
  }
  if (isScan(event)) {
    return scanned(event, moment);
  }
  switch (kind) {
    case 'TRANSFER_REQUESTED':
      return {
        title: `${who} asks for ${lane}.`,
        note: `Its request is a code on its screen. ${other} has to read it.`,
      };
    case 'REQUEST_SHOWN_AGAIN':
      return { title: `${who} shows its request again.`, note: 'It is the same code as before.' };
    case 'REQUEST_REFUSED':
      return refused(`${who} cannot ask for ${lane}.`);
    case 'REQUEST_READ':
      return code !== undefined && code.to !== who
        ? {
            title: `${who} has read the request.`,
            note: `It is meant for ${code.to}, so ${who} can do nothing with it.`,
          }
        : {
            title: `${who} has read the request.`,
            note: `${who} still admits ${lane}. Whether to release it is for a person to decide.`,
          };
    case 'GRANT_COMMITTED':
      return {
        title: `${who} released ${lane}.`,
        note: `Nobody can admit it until ${other} has read the handover code.`,
      };
    case 'GRANT_SHOWN_AGAIN':
      return {
        title: `${who} shows the handover code again.`,
        note: 'It is the same code as before.',
      };
    case 'TRANSFER_REFUSED':
      return refused(`${who} did not release ${lane}.`);
    case 'GRANT_IMPORTED':
      return {
        title: `${who} took over ${lane}.`,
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
      return { title: `Nobody read the ${codeName}.`, note: code ? unread(code, lane) : '' };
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
    case 'SCANNER_CLOSED':
      return {
        title: `${who} finished the event.`,
        note: 'It has signed the end of its journal, and takes no more tickets.',
      };
    case 'CLOSE_REFUSED':
      return refused(`${who} cannot finish yet.`);
    case 'EVIDENCE_UPLOADED':
      return {
        title: `${who} sent its journal to the server.`,
        note: `The server got ${reason ?? 'its entries'}. It changes nothing at the entrance.`,
      };
    case 'EVIDENCE_REJECTED':
      return { title: `The server did not take the journal of ${who}.`, note: 'It did not fit.' };
    default:
      return null;
  }
}

const lowered = (text: string) => text.charAt(0).toLowerCase() + text.slice(1);


const unread = ({ type, from, to }: Message, lane: string): string =>
  ({
    REQUEST: `${to} still admits ${lane}. ${from} can show the same code again.`,
    GRANT: `${from} has released ${lane} already. It can show ${to} the same code again.`,
    RECEIPT: `${to} cannot know that ${from} took over, and stays locked. ${from} admits all the same.`,
  })[type];

/** Requests that were read are the one thing that a scanner does not write down. */
function kept(who: string, { view }: Moment): string {
  const waiting = scannerIn(view, who)?.requestsRead ?? [];
  const forgot = view.messages.some(
    ({ id, type, to, group, state }) =>
      type === 'REQUEST' &&
      to === who &&
      state === 'DELIVERED' &&
      !waiting.includes(id) &&
      groupIn(view, group)?.holder === who,
  );
  return `It still has everything that it wrote down.${
    forgot ? ' The request was not, so it has to be read again.' : ''
  }`;
}

/** What a scanner said to a ticket, and the reason that it gave. */
function scanned(event: TraceEntry, { view, events }: Moment): Told {
  const who = event.scanner ?? 'The scanner';
  const ticket = event.ticket ?? '';
  const lane = event.group ?? STORY_GROUP;
  const own = named(scannerIn(view, who)?.groups ?? [], lane)?.status;
  const elsewhere = lane !== STORY_GROUP;
  if (isAdmission(event)) {
    return {
      title: `${ticket} admitted at ${who}.`,
      note: elsewhere
        ? `It belongs to ${lane}, which ${who} has.`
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
            ? `${who} has asked for ${lane} and does not have it yet.`
            : `${who} has released ${lane} and can never take it back.`,
      };
    default:
      return {
        title:
          event.kind === 'SCAN_REJECTED'
            ? `${who} refused ${ticket}.`
            : `${who} did not admit ${ticket}.`,
        note: explain(event.outcome, event.reason),
      };
  }
}

export interface OutcomeRow {
  readonly question: string;
  readonly before: string;
  readonly now: string;
}

/** Three answers that are easily mistaken for one another, before something went wrong and now. */
export function outcome(before: Moment, now: Moment, lane = STORY_GROUP): readonly OutcomeRow[] {
  return [
    { question: 'Safe', of: safety },
    { question: 'Who can admit', of: (view: ObserverView) => availability(view, lane) },
    { question: 'What can be seen', of: evidence },
  ].map(({ question, of }) => ({ question, before: of(before.view), now: of(now.view) }));
}

export function safety({ assessment, totals }: ObserverView): string {
  if (totals.duplicateAdmissions > 0) {
    return `${count(totals.duplicateAdmissions, 'ticket')} admitted twice`;
  }
  return assessment.safety === 'VIOLATED' ? 'A rule was broken' : 'No ticket admitted twice';
}

export function availability(view: ObserverView, lane: string): string {
  const group = groupIn(view, lane);
  switch (group?.availability) {
    case 'AVAILABLE':
      return `${group.holder ?? 'Nobody'} admits ${lane}`;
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

export function evidence({ assessment }: ObserverView): string {
  if (assessment.unseen.length === 0) {
    return 'Every scanner';
  }
  const names = (forGood: boolean) =>
    assessment.unseen.filter((one) => one.forGood === forGood).map((one) => one.scanner);
  const say = (of: readonly string[], one: string, more: string) =>
    of.length === 0 ? [] : [`${sentence(of)} ${of.length === 1 ? one : more}`];
  return [
    ...say(names(true), 'is gone with its records', 'are gone with their records'),
    ...say(names(false), 'cannot be seen while off', 'cannot be seen while off'),
  ].join(', ');
}

/** What people at the entrance can do about it, and what they must not do. */
export function guidance(moment: Moment, lane = STORY_GROUP): string | null {
  const { view } = moment;
  const group = groupIn(view, lane);
  const { from, to, leg, grant } = handover(moment, lane);
  const holder = group?.holder ?? from;
  const others = activeLanes(view, from).filter((label) => label !== lane);
  const rest = others.length === 0 ? '' : ` ${from} still admits ${sentence(others)}.`;
  const stop = `Close this lane and send its tickets to a supervisor.`;
  switch (group?.cause) {
    case 'HOLDER_OFF':
      return `${holder} still holds the lane, so nobody else may take it. Switch ${holder} on again.`;
    case 'HOLDER_LOST':
      return `${holder} held the lane and took its records along. Nobody can know which tickets it admitted, so no other scanner may go on. ${stop}${rest}`;
    case 'GRANT_ON_ITS_WAY':
      return `Show ${to} the code. It stays the same, however often it is shown. Until then the lane has to wait.`;
    case 'SENDER_OFF':
      return `The code is in ${from}’s records. Switch ${from} on again to show it.`;
    case 'RECIPIENT_OFF':
      return `The code is only for ${to}. Switch ${to} on again to read it.`;
    case 'GRANT_LOST':
      return `${from} had released the lane, and nobody had read the code when ${from} was lost. Nobody can make another one. ${stop}`;
    case 'RECIPIENT_LOST':
      return `${from} had released the lane to ${to} alone. The code is of no use to anybody else, and ${from} cannot take the lane back. ${stop}${rest}`;
    case 'NOT_OPEN':
      return 'The event has not begun.';
    case null:
    case undefined:
      break;
  }
  if (group?.availability !== 'AVAILABLE') {
    return null;
  }
  if (powerOf(view, to) === 'LOST' && holder === from) {
    return leg === 1
      ? `${from} never released the lane, so it goes on. Another spare can ask for it.`
      : `${from} never released the lane, so it goes on. There is no other spare for it.`;
  }
  if (holder === to && powerOf(view, from) !== 'RUNNING') {
    return `${holder} has everything that it needs. It does not matter to the lane that ${from} is away.`;
  }
  if (holder === to && grant !== null) {
    return `${holder} admits the lane, whether ${from} knows it or not.`;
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
  REQUEST_NOT_READ: 'It has not read this request since it was started.',
  NOT_A_REQUEST: 'Only a request can be answered like this.',
  NO_GRANT_YET: 'There is no genuine handover code of this lane yet that could be changed.',
  GRANT_ACCEPTED_ALREADY:
    'This scanner has a genuine handover code of this lane. A second one that contradicts it is among the recorded demonstrations.',
};

export const obstacleText = (reason: string): string =>
  OBSTACLES[reason] ?? 'That is not possible at the moment.';

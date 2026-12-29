import type { Action } from '../api/client.ts';
import type { ActionsView, Message } from '../api/types.ts';
import { STORY_GROUP } from '../text/words.ts';
import {
  type Moment,
  NEXT_TICKET,
  OTHER_LANE_TICKET,
  POINTS,
  type Point,
  type ScannerName,
  TICKET,
  ask,
  deliver,
  groupIn,
  handover,
  isScan,
  nextSpare,
  powerOf,
  scan,
} from './handover.ts';

/** What the visitor has in hand: a ticket, or the code that one scanner shows to another one. */
export type Item =
  | { readonly kind: 'ticket'; readonly ticket: number }
  | { readonly kind: 'code'; readonly code: Message };

/** Something to do next. Only the server says whether it works. */
export interface Move {
  readonly label: string;
  readonly does: Action | 'release' | 'restart';
  readonly item: Item;
}

const ticket = (number: number): Item => ({ kind: 'ticket', ticket: number });
const holding = (code: Message): Item => ({ kind: 'code', code });

export const nameOf = ({ type }: Pick<Message, 'type'>): string =>
  ({ REQUEST: 'request', GRANT: 'handover code', RECEIPT: 'receipt' })[type];

/**
 * One suggestion for what to do next. It follows the ordinary handover, helps after something has gone
 * wrong if the server says that this is still possible, and otherwise tries the tickets once more. After
 * the first handover it suggests the second one, as long as there is one left and a spare for it.
 */
export function nextMove(moment: Moment): Move {
  const { view, events } = moment;
  const group = groupIn(view);
  const { from, to, leg, point, request, grant, receipt } = handover(moment);
  const runs = (name: string) => powerOf(view, name) === 'RUNNING';
  const since = (...kinds: string[]) =>
    events.findLast(({ kind }) => kinds.includes(kind))?.sequence ?? 0;
  const tried = (number: number, scanner: string, after: number) =>
    events.some(
      (event) =>
        isScan(event) &&
        event.ticket === number &&
        event.scanner === scanner &&
        event.sequence > after,
    );
  const test = (number: number, scanner: string, label?: string): Move => ({
    label: label ?? `Try ${number} at ${scanner}`,
    does: scan(scanner, number),
    item: ticket(number),
  });
  const untried = (after: number, ...pairs: readonly (readonly [number, string])[]) => {
    const left = pairs.find(([number, scanner]) => runs(scanner) && !tried(number, scanner, after));
    return left && test(...left);
  };
  const restart: Move = { label: 'Start again', does: 'restart', item: ticket(NEXT_TICKET) };
  const switchOn = (name: string): Move => ({
    label: `Switch ${name} on again`,
    does: { type: 'POWER_ON', scanner: name },
    item: ticket(NEXT_TICKET),
  });
  const show = (code: Message, again: boolean): Move => ({
    label: `Show the ${nameOf(code)} to ${code.to}${again ? ' again' : ''}`,
    does: deliver(code.id),
    item: holding(code),
  });
  const asks = (spare: ScannerName, source: ScannerName, label: string): Move => ({
    label,
    does: ask(spare, source),
    item: ticket(TICKET),
  });
  /** The lane was never released, so another spare can take the place of a lost one. */
  const otherSpare = () => {
    const other = nextSpare(view);
    return other === null ? restart : asks(other, from, `Ask with spare ${other}`);
  };
  /** While a code is on its way later, there is time to see that nobody can use its lane meanwhile. */
  const meanwhile = () => untried(since('MESSAGE_DELAYED'), [NEXT_TICKET, from], [NEXT_TICKET, to]);

  if (group?.availability === 'STOPPED') {
    return untried(since('SCANNER_LOST'), [NEXT_TICKET, from], [NEXT_TICKET, to]) ?? restart;
  }
  switch (group?.cause) {
    case 'HOLDER_OFF':
      return switchOn(group.holder ?? from);
    case 'SENDER_OFF':
      return switchOn(from);
    case 'RECIPIENT_OFF':
      return switchOn(to);
    default:
      break;
  }
  if (POINTS.indexOf(point) < POINTS.indexOf('released')) {
    if (leg === 1 && point === 'before' && !group?.admittedTickets.includes(TICKET)) {
      return test(TICKET, 'A', `Scan ${TICKET} at A`);
    }
    if (powerOf(view, to) === 'LOST') {
      return otherSpare();
    }
    if (point === 'read' && request !== null) {
      return { label: `Release ${STORY_GROUP}`, does: 'release', item: holding(request) };
    }
    if (powerOf(view, to) === 'OFF') {
      return switchOn(to);
    }
    if (request === null) {
      return asks(to, from, `Ask for ${STORY_GROUP} at ${to}`);
    }
    return (
      (request.state === 'DELAYED' && meanwhile()) || show(request, request.state !== 'WAITING')
    );
  }
  if (point === 'released' && grant !== null) {
    return (grant.state === 'DELAYED' && meanwhile()) || show(grant, grant.state !== 'WAITING');
  }
  const tests = untried(
    since('GRANT_IMPORTED'),
    [TICKET, to],
    [NEXT_TICKET, to],
    [NEXT_TICKET, from],
  );
  if (point === 'taken' && receipt !== null && powerOf(view, from) !== 'LOST') {
    if (runs(from) && receipt.state === 'WAITING') {
      return show(receipt, false);
    }
    return tests ?? (runs(from) ? show(receipt, true) : switchOn(from));
  }
  const next = nextSpare(view);
  return tests ?? (next === null ? restart : asks(next, to, `Ask for ${STORY_GROUP} at ${next}`));
}

/** The code that waits to be read at present, if there is one. */
export function codeIn(moment: Moment): Message | null {
  const { point, request, grant, receipt } = handover(moment);
  switch (point) {
    case 'before':
    case 'confirmed':
      return null;
    case 'asked':
    case 'read':
      return request;
    case 'released':
      return grant;
    case 'taken':
      return receipt;
  }
}

/** Everything that can be taken in hand now. */
export function itemsIn(moment: Moment): readonly Item[] {
  const code = codeIn(moment);
  const { point, leg } = handover(moment);
  const begun = groupIn(moment.view)?.admittedTickets.includes(TICKET) === true;
  return [
    ...(code === null ? [] : [holding(code)]),
    ticket(TICKET),
    ...(begun ? [ticket(NEXT_TICKET)] : []),
    ...(leg === 2 || POINTS.indexOf(point) >= POINTS.indexOf('released')
      ? [ticket(OTHER_LANE_TICKET)]
      : []),
  ];
}

export const sameItem = (one: Item, other: Item): boolean =>
  one.kind === 'ticket'
    ? other.kind === 'ticket' && one.ticket === other.ticket
    : other.kind === 'code' && one.code.id === other.code.id;

/** What holding this out to a scanner means. */
export function handOver(item: Item, scanner: ScannerName, moment: Moment): Action | 'release' {
  if (item.kind === 'ticket') {
    return scan(scanner, item.ticket);
  }
  const { from, point, request } = handover(moment);
  // It has been read already. What is left is the decision, and that is up to a person.
  if (point === 'read' && scanner === from && item.code.id === request?.id) {
    return 'release';
  }
  return deliver(item.code.id, scanner);
}

/** Which of the two scanners, or what they show each other. */
export type About = 'from' | 'to' | 'code';

/** Something that can go wrong. */
export interface Failure {
  readonly id: string;
  readonly about: About;
  readonly label: string;
  /** Made when it is carried out, because only then is it known which code there is. */
  readonly make: (now: Moment) => Action | null;
}

/** A code that is delayed is shown by itself after this many further actions. */
export const DELAY = 2;

const onScanner = (about: 'from' | 'to', type: string, label: string): Failure => ({
  id: `${type} ${about}`,
  about,
  label,
  make: (now) => ({ type, scanner: handover(now)[about] }),
});

const onCode = (id: string, label: string, make: (code: Message) => Action): Failure => ({
  id,
  about: 'code',
  label,
  make: (now) => {
    const code = codeIn(now);
    return code && make(code);
  },
});

const DROPPED = onCode('DROP', 'Nobody reads it', ({ id }) => ({ type: 'DROP', message: id }));
const DELAYED = onCode('DELAY', `It is read ${DELAY} actions later`, ({ id }) => ({
  type: 'DELAY',
  message: id,
  actions: DELAY,
}));
const MISREAD = onCode('MISREAD', 'Another scanner reads it', ({ id, from, to }) =>
  deliver(id, ['F', 'E', 'B'].find((name) => name !== from && name !== to)),
);
const REPEATED: Failure = {
  id: 'REPEAT',
  about: 'code',
  label: 'The old handover code is shown again',
  make: (now) => {
    const { grant } = handover(now);
    return grant && deliver(grant.id);
  },
};

/** The forgery that fits the code that is expected at this point, shown to whoever expects it. */
const forged = (forgery: string, reader: 'from' | 'to'): Failure => ({
  id: 'FORGED',
  about: 'code',
  label: 'A forged one is shown instead',
  make: (now) => ({
    type: 'SHOW_FORGED',
    scanner: handover(now)[reader],
    forgery,
    group: STORY_GROUP,
  }),
});

const DEVICES = (['from', 'to'] as const).flatMap((about) => [
  onScanner(about, 'RESTART', 'Restart'),
  onScanner(about, 'POWER_OFF', 'Switch off'),
  onScanner(about, 'LOSE', 'Lose for good'),
]);

/** What can go wrong at a point of a handover in which nothing has gone wrong before. */
export function failuresAt(point: Point): readonly Failure[] {
  switch (point) {
    case 'asked':
      return [...DEVICES, DROPPED, DELAYED, MISREAD, forged('REQUEST_SIGNED_BY_ANOTHER', 'from')];
    case 'released':
      return [...DEVICES, DROPPED, DELAYED, MISREAD, forged('GRANT_CHANGED_TICKETS', 'to')];
    case 'taken':
      return [
        ...DEVICES,
        DROPPED,
        DELAYED,
        REPEATED,
        forged('RECEIPT_SIGNED_BY_ANOTHER', 'from'),
      ];
    case 'confirmed':
      return [...DEVICES, REPEATED];
    case 'before':
    case 'read':
      return DEVICES;
  }
}

/** A person can still release the lane to a scanner that is lost. No failure is needed for that. */
export const RELEASE_ANYWAY = 'RELEASE';

/** What the server says is possible now. Forgeries are not in its list, and are always worth a try. */
export function isPossible(action: Action | null, options: ActionsView['options']): boolean {
  return (
    action?.type === 'SHOW_FORGED' ||
    options.some(
      ({ action: one, possible }) =>
        possible &&
        one.type === action?.type &&
        one.scanner === (action.scanner ?? null) &&
        one.message === (action.message ?? null),
    )
  );
}

/** What can go wrong now, without what the server says is not possible. */
export function failuresNow(moment: Moment, options: ActionsView['options']): readonly Failure[] {
  const { from, to, point, request } = handover(moment);
  const devices = (['from', 'to'] as const).flatMap((about) => [
    ...DEVICES.filter((one) => one.about === about),
    onScanner(about, 'POWER_ON', 'Switch on again'),
    onScanner(about, 'RECONNECT', 'Connect to the server'),
    onScanner(about, 'DISCONNECT', 'Disconnect from the server'),
  ]);
  const anyway: Failure = {
    id: RELEASE_ANYWAY,
    about: 'code',
    label: `Release ${STORY_GROUP} to ${to} all the same`,
    make: () => request && { type: 'COMMIT_TRANSFER', scanner: from, message: request.id },
  };
  const reader = point === 'released' ? to : from;
  return [
    ...devices,
    ...failuresAt(point).filter(
      ({ about, id }) =>
        about === 'code' && (id !== 'FORGED' || powerOf(moment.view, reader) === 'RUNNING'),
    ),
    ...(point === 'read' && powerOf(moment.view, to) === 'LOST' ? [anyway] : []),
  ].filter(({ make }) => isPossible(make(moment), options));
}

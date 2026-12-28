import type { LocalEntry, Message, ObserverView, ScannerView, ServerView } from '../api/types.ts';
import type { Scene } from '../story/scenes.ts';
import { STORY_GROUP, named, sentence } from './words.ts';

/** One line between the two panels. A stands on the left and E on the right. */
export interface Exchange {
  readonly text: string;
  /**
   * What goes to E is always in the upper row, and what goes to A in the lower one. So a code that is
   * waiting is in the place that it leaves from. The server only ever has one line, in the middle.
   */
  readonly row: 'upper' | 'lower' | 'alone';
  /** Null for something that is said without an arrow. */
  readonly towards: 'left' | 'right' | null;
  /** An arrow is only drawn to its end if the message is known to have arrived. */
  readonly state: 'arrived' | 'lost' | 'open';
}

const towards = (receiver: string) =>
  receiver === 'A'
    ? ({ towards: 'left', row: 'lower' } as const)
    : ({ towards: 'right', row: 'upper' } as const);

export function exchanges(scene: Scene): readonly Exchange[] {
  switch (scene.kind) {
    case 'observer':
      return observed(scene.view);
    case 'scanner':
      return remembered(scene.view, scene.events);
    case 'server':
      return received(scene.view);
  }
}

function observed(view: ObserverView): readonly Exchange[] {
  const messages = view.messages.filter(({ group }) => group === STORY_GROUP);
  const last = (type: Message['type']) => messages.findLast((message) => message.type === type);
  const [request, grant, receipt] = [last('REQUEST'), last('GRANT'), last('RECEIPT')];
  // The request and the receipt both go to A. The receipt answers what the request asked for.
  const toA = receipt ?? request;
  return [grant && describe(grant), toA && describe(toA, grant)].filter(
    (line) => line !== undefined,
  );
}

const NAMES = { REQUEST: 'Request', GRANT: 'Handover', RECEIPT: 'Receipt' } as const;

function describe(message: Message, answered?: Message): Exchange {
  const name = NAMES[message.type];
  const base = towards(message.to);
  const last = message.attempts.at(-1);
  if (message.state === 'DELIVERED') {
    const again = message.attempts.filter(({ result }) => result === 'READ').length > 1;
    const verb = message.type === 'GRANT' ? (again ? 'shown again' : 'delivered') : 'received';
    return { ...base, text: `${name} ${verb}`, state: 'arrived' };
  }
  const answeredSince = (answered?.attempts.at(-1)?.step ?? 0) > (last?.step ?? 0);
  if (last?.result === 'DROPPED' && !answeredSince) {
    return { ...base, text: `${name} lost`, state: 'lost' };
  }
  return { ...base, text: last === undefined ? `${name} ready` : `${name} ready again`, state: 'open' };
}

/** A scanner knows what it has shown and what it has read. It cannot see what became of the rest. */
function remembered(view: ScannerView, events: readonly LocalEntry[]): readonly Exchange[] {
  const own = view.name;
  const other = own === 'A' ? 'E' : 'A';
  const now = (kind: string) => events.some((event) => event.kind === kind);
  const heard = (view.others.find(({ name }) => name === other)?.known ?? []).some(
    ({ group }) => group === STORY_GROUP,
  );
  const lines: Exchange[] = view.toShow
    .filter(({ group }) => group === STORY_GROUP)
    .map(({ type, to }) => ({
      ...towards(to),
      text: `${NAMES[type as keyof typeof NAMES]} ${shown(view, type) ? 'shown' : 'ready'}`,
      state: 'open',
    }));
  if (heard) {
    const text =
      own === 'A'
        ? 'Receipt received'
        : `Handover received${now('GRANT_REPEATED') ? ' again' : ''}`;
    lines.push({ ...towards(own), text, state: 'arrived' });
  } else if (named(view.groups, STORY_GROUP)?.status === 'SENT_UNCONFIRMED') {
    lines.push(
      now('REQUEST_READ')
        ? { ...towards(own), text: 'Request received', state: 'arrived' }
        : { row: 'lower', towards: null, text: 'No receipt so far', state: 'open' },
    );
  }
  return lines.sort((one, two) => (one.row === two.row ? 0 : one.row === 'upper' ? -1 : 1));
}

/** Whether the scanner has shown a code since it last had a reason to. That is all it can know. */
function shown({ answers }: ScannerView, type: string): boolean {
  const last = (matches: (event: LocalEntry) => boolean) => answers.findLastIndex(matches);
  const reason = last(({ kind }) => kind === 'GRANT_IMPORTED' || kind === 'GRANT_REPEATED');
  return (
    last(({ kind, reason: what }) => kind === 'MESSAGE_PRESENTED' && what === type) >
    (type === 'RECEIPT' ? reason : -1)
  );
}

function received(view: ServerView): readonly Exchange[] {
  return view.transfers
    .filter(({ group }) => group === STORY_GROUP)
    .map(({ to, reportedBy }) => ({
      ...towards(to),
      row: 'alone',
      text: `Handover reported by ${sentence(reportedBy)}`,
      state: 'arrived',
    }));
}

/** What stands between the panels if there is nothing to draw. */
export function nothingBetween(scene: Scene): string {
  switch (scene.kind) {
    case 'observer':
      return 'No exchange yet';
    case 'scanner':
      return 'Only its own records';
    case 'server':
      return 'Nothing uploaded';
  }
}

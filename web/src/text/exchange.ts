import type { Message, ObserverView, ScannerView, ServerView } from '../api/types.ts';
import type { Scene } from '../story/scenes.ts';
import { STORY_GROUP, named, sentence } from './words.ts';

/** One line between the two panels. A stands on the left and E on the right. */
export interface Exchange {
  readonly text: string;
  /** Null for something that is said without an arrow. */
  readonly towards: 'left' | 'right' | null;
  /** An arrow is only drawn to its end if the message is known to have arrived. */
  readonly state: 'arrived' | 'lost' | 'open';
  /** Whether it happened in this milestone, and not before. */
  readonly fresh: boolean;
}

const towards = (receiver: string) => (receiver === 'A' ? 'left' : 'right');

/** @param after the step at which the milestone before ended */
export function exchanges(scene: Scene, after: number): readonly Exchange[] {
  switch (scene.kind) {
    case 'observer':
      return observed(scene.view, after);
    case 'scanner':
      return remembered(scene.view, scene.events.map(({ kind, reason }) => `${kind} ${reason ?? ''}`));
    case 'server':
      return received(scene.view);
  }
}

function observed(view: ObserverView, after: number): readonly Exchange[] {
  const messages = view.messages.filter(({ group }) => group === STORY_GROUP);
  const last = (type: Message['type']) => messages.findLast((message) => message.type === type);
  const [request, grant, receipt] = [last('REQUEST'), last('GRANT'), last('RECEIPT')];
  if (request === undefined) {
    return [];
  }
  if (grant === undefined || receipt === undefined) {
    return [request, grant].flatMap((message) =>
      message === undefined ? [] : [describe(message, after)],
    );
  }
  return [describe(grant, after), describe(receipt, after, grant)];
}

const NAMES = { REQUEST: 'Request', GRANT: 'Handover', RECEIPT: 'Receipt' } as const;

function describe(message: Message, after: number, answered?: Message): Exchange {
  const name = NAMES[message.type];
  const base = { towards: towards(message.to) } as const;
  const last = message.attempts.at(-1);
  const fresh = (last?.step ?? message.createdAtStep) > after;
  if (message.state === 'DELIVERED') {
    const again = message.attempts.filter(({ result }) => result === 'READ').length > 1;
    const verb = message.type === 'GRANT' ? (again ? 'shown again' : 'delivered') : 'received';
    return { ...base, text: `${name} ${verb}`, state: 'arrived', fresh };
  }
  const answeredSince = (answered?.attempts.at(-1)?.step ?? 0) > (last?.step ?? 0);
  if (last?.result === 'DROPPED' && !answeredSince) {
    return { ...base, text: `${name} lost`, state: 'lost', fresh };
  }
  return {
    ...base,
    text: last === undefined ? `${name} ready` : `${name} ready again`,
    state: 'open',
    fresh: fresh || answeredSince,
  };
}

/** A scanner knows what it has shown and what it has read. It cannot see what became of the rest. */
function remembered(view: ScannerView, events: readonly string[]): readonly Exchange[] {
  const own = view.name;
  const other = own === 'A' ? 'E' : 'A';
  const group = named(view.groups, STORY_GROUP);
  const facts = view.others.find(({ name }) => name === other)?.known ?? [];
  const heard = facts.some(({ group: label }) => label === STORY_GROUP);
  const lines: Exchange[] = [];
  if (heard) {
    lines.push({
      text: own === 'A' ? 'Receipt received' : 'Handover received',
      towards: towards(own),
      state: 'arrived',
      fresh: events.some((event) => /^(GRANT_IMPORTED|RECEIPT_RECEIVED) /.test(event)),
    });
  }
  for (const { type, to } of view.toShow.filter(({ group: label }) => label === STORY_GROUP)) {
    const name = NAMES[type as keyof typeof NAMES];
    const shown = events.includes(`MESSAGE_PRESENTED ${type}`);
    lines.push({
      text: shown ? `${name} shown` : `${name} ready`,
      towards: towards(to),
      state: 'open',
      fresh: shown,
    });
  }
  if (group?.status === 'SENT_UNCONFIRMED') {
    lines.push({ text: 'No receipt so far', towards: null, state: 'open', fresh: false });
  }
  return own === 'A' ? lines : lines.slice(0, 2);
}

function received(view: ServerView): readonly Exchange[] {
  return view.transfers
    .filter(({ group }) => group === STORY_GROUP)
    .map(({ to, reportedBy }) => ({
      text: `Handover reported by ${sentence(reportedBy)}`,
      towards: towards(to),
      state: 'arrived',
      fresh: true,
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

import type { GroupAuthority, TraceEntry } from '../api/types.ts';

/** The group that the story is about. Everything said about a scanner's authority names its group. */
export const STORY_GROUP = 'Blue 02';

const REFUSALS: Readonly<Record<string, string>> = {
  ALREADY_ADMITTED: 'already used',
  WRONG_GROUP: 'not its group',
  TRANSFER_PENDING: 'group locked',
  AUTHORITY_TRANSFERRED: 'group handed over',
  WRONG_EVENT: 'another event',
  INVALID_TICKET: 'not genuine',
  EVENT_NOT_OPEN: 'event not open',
  EVENT_CLOSED: 'event closed',
  STORAGE_FAILURE: 'could not be saved',
  OUTCOME_UNCERTAIN: 'ask a supervisor',
};

export const refusal = (outcome: string | null): string =>
  (outcome !== null && REFUSALS[outcome]) || 'not accepted';

/** Which kind of answer it was, as a symbol next to the words. */
export type ScanSymbol = 'admitted' | 'elsewhere' | 'locked' | 'refused' | 'restarted';

export interface ScanResult {
  /** Null for a restart, which is no answer to a ticket. */
  readonly ticket: number | null;
  readonly text: string;
  readonly tone: 'admitted' | 'refused' | 'failed' | 'restarted';
  readonly symbol: ScanSymbol;
}

/**
 * What a scanner answered to tickets, and whether it was restarted, in the order in which it happened.
 * Only an admission that was written down counts as one.
 */
export function scanResults(events: readonly TraceEntry[], scanner: string): ScanResult[] {
  return events
    .filter((event) => event.scanner === scanner)
    .flatMap(({ kind, ticket, outcome, journalSequence }): ScanResult[] => {
      const say = (text: string) => ({ ticket, text: `${ticket ?? ''} ${text}` });
      switch (kind) {
        case 'SCAN_ADMITTED':
          return journalSequence === null
            ? [{ ...say('not written down'), tone: 'failed', symbol: 'refused' }]
            : [{ ...say('admitted'), tone: 'admitted', symbol: 'admitted' }];
        case 'SCAN_REJECTED':
          return [
            {
              ...say(`refused, ${refusal(outcome)}`),
              tone: 'refused',
              symbol:
                outcome === 'WRONG_GROUP'
                  ? 'elsewhere'
                  : outcome === 'TRANSFER_PENDING'
                    ? 'locked'
                    : 'refused',
            },
          ];
        case 'SCAN_FAILED':
          return [
            { ticket, text: `${ticket ?? ''}: ${refusal(outcome)}`, tone: 'failed', symbol: 'refused' },
          ];
        case 'SCANNER_RESTARTED':
          return [{ ticket: null, text: 'Restarted', tone: 'restarted', symbol: 'restarted' }];
        default:
          return [];
      }
    });
}

/** Keeps words on one line that would read badly apart. */
export const whole = (text: string) =>
  text.replace(/(Blue|No) (?=\d|duplicates)/g, '$1\u00a0');

export const named = (groups: readonly GroupAuthority[], label: string) =>
  groups.find((group) => group.label === label);

export function sentence(items: readonly (string | number)[]): string {
  return items.length < 2
    ? items.join('')
    : `${items.slice(0, -1).join(', ')} and ${items.at(-1) ?? ''}`;
}

export const count = (n: number, one: string, many = `${one}s`): string =>
  `${n} ${n === 1 ? one : many}`;

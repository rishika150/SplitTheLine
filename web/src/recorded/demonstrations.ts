import {
  type Decoded,
  integer,
  list,
  nullable,
  object,
  oneOf,
  string,
} from '../api/decode.ts';
import demonstrations from '../../../docs/recorded/demonstrations.json';

const onRecord = object({ lane: nullable(string), used: list(integer), journal: integer });

const step = (value: unknown, path: string) => {
  const more = value as Record<string, unknown>;
  const base = object({
    do: string,
    scanner: string,
    fault: nullable(string),
    answer: nullable(string),
    detail: nullable(string),
  })(value, path);
  return {
    ...base,
    /** The ticket, or the other scanner, if the command has one. */
    ticket: more['ticket'] === undefined ? null : integer(more['ticket'], `${path}.ticket`),
    other:
      more['from'] === undefined && more['to'] === undefined
        ? null
        : string(more['from'] ?? more['to'], `${path}.other`),
    /** What each scanner that took part had on record afterwards, or null if it did not start. */
    records:
      more['records'] === null
        ? null
        : Object.entries(more['records'] as Record<string, unknown>).map(
            ([scanner, records]) =>
              [scanner, onRecord(records, `${path}.records.${scanner}`)] as const,
          ),
  };
};

const demonstration = object({
  id: string,
  kind: oneOf('UNSAFE_DESIGN', 'STORAGE', 'PROCESS', 'DISHONEST_SENDER', 'CONFLICTING_HISTORY'),
  runs: list(object({ engine: oneOf('UNSAFE', 'REAL'), steps: list(step) })),
});
export type Demonstration = Decoded<typeof demonstration>;
export type RecordedStep = Demonstration['runs'][number]['steps'][number];

/** Written down by a test of the engine, which fails if they are not what happens. */
export const DEMONSTRATIONS = list(demonstration)(demonstrations, 'demonstrations');

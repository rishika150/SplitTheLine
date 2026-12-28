import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { examples, raw } from '../test/examples.ts';
import { DecodeError } from './decode.ts';
import { observerView, runView, scannerView } from './types.ts';

/** The fields that a decoded value has, in the notation of the server's contract file. */
function fields(value: unknown, path: string): string[] {
  if (Array.isArray(value)) {
    return [path, ...value.flatMap((element) => fields(element, `${path}[]`))];
  }
  if (typeof value === 'object' && value !== null) {
    return [path, ...Object.entries(value).flatMap(([key, v]) => fields(v, `${path}.${key}`))];
  }
  return [path];
}

describe('the types of the responses', () => {
  it('only use fields that the server has agreed to', () => {
    const contract = new Set(
      readFileSync('../server/src/test/resources/contract.txt', 'utf8')
        .split('\n')
        .map((line) => line.split(':')[0]),
    );
    const used = new Set([
      ...fields(examples.created, 'run'),
      ...fields(examples.advance, 'command'),
      ...fields(examples.observer, 'observer'),
      ...fields(examples.completed, 'observer'),
      ...fields(examples.scannerA, 'scanner'),
      ...fields(examples.scannerE, 'scanner'),
      ...fields(examples.server, 'server'),
      ...fields(examples.traceOfA, 'localTrace'),
      ...fields(examples.copied, 'run'),
      ...fields(examples.stopped, 'observer'),
      ...fields(examples.actions, 'actions'),
      ...fields(examples.stale, 'error'),
    ]);
    expect(used.size).toBeGreaterThan(100);
    expect([...used].filter((field) => !contract.has(field))).toEqual([]);
  });

  it('refuse what is missing, of another type or not among the agreed values', () => {
    const run = raw.created.response;
    expect(() => runView({ ...run, step: '0' }, 'run')).toThrow(DecodeError);
    expect(() => runView({ ...run, status: 'FINE' }, 'run')).toThrow('run.status');
    expect(() => runView(null, 'run')).toThrow(DecodeError);
    expect(() => scannerView(raw.observer.response, 'view')).toThrow(DecodeError);
    expect(() => observerView(raw.scannerA.response, 'view')).toThrow('view.perspective');
  });

  it('put up with fields that were added later', () => {
    expect(runView({ ...raw.created.response, extra: 1 }, 'run')).toEqual(examples.created);
  });
});

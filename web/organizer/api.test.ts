import { afterEach, expect, it, vi } from 'vitest';
import { api } from './api.ts';

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it('waits longer for the signing of every ticket than for anything else', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn(() => Promise.resolve(new Response(null, { status: 204 }))),
  );
  const timeout = vi.spyOn(AbortSignal, 'timeout');
  await api.close('one');
  await api.seal('one');
  expect(timeout.mock.calls).toEqual([[30_000], [300_000]]);
});

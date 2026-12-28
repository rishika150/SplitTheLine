import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Refusal } from '../api/client.ts';
import { Story } from '../story/store.ts';
import { FakeServer, sharedMemory } from '../test/fakeApi.ts';
import { Sandbox } from './store.ts';

describe('the sandbox', () => {
  let server: FakeServer;
  let story: Story;
  let memory: ReturnType<typeof sharedMemory>;
  let sandbox: Sandbox;
  const tab = () => new Sandbox(server, memory, () => story.start());
  const outcomes = (of = sandbox) => of.getState().shown?.scans.map(({ outcome }) => outcome);
  /** Later than any press that was meant for the answer before. */
  const wait = () => vi.advanceTimersByTimeAsync(400);
  const scan = async (scanner: 'A' | 'E', of = sandbox) => {
    await wait();
    await of.scan(scanner);
  };

  beforeEach(async () => {
    vi.useFakeTimers();
    server = new FakeServer();
    story = new Story(server, sharedMemory());
    memory = sharedMemory();
    sandbox = tab();
    await sandbox.open();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('shows the start of the guided run, and makes no run for that', () => {
    expect(outcomes()).toEqual([]);
    expect(sandbox.getState()).toMatchObject({ run: null, problem: null, loading: false });
    expect(server.count('create')).toBe(1);
    expect(server.count('advance')).toBe(1);
    expect(server.count('branch')).toBe(0);
  });

  it('copies the run before its first scan, and leaves the story where it is', async () => {
    await story.next();
    await story.next();
    const before = story.getState();
    await scan('A');
    expect(server.calls.filter((call) => call.startsWith('branch'))).toEqual([
      `branch ${before.run?.id ?? ''} 3`,
    ]);
    expect(outcomes()).toEqual(['ADMITTED']);
    expect(story.getState()).toEqual(before);
    expect(server.count('advance')).toBe(3);
  });

  it('sends one action for one press, and makes one run in all', async () => {
    await scan('E');
    await scan('A');
    await scan('A');
    expect(outcomes()).toEqual(['WRONG_GROUP', 'ADMITTED', 'ALREADY_ADMITTED']);
    expect(server.count('branch')).toBe(1);
    expect(server.count('scan')).toBe(3);
  });

  it('takes no second press while a scan is on its way or has only just been answered', async () => {
    const release = server.hold('scan');
    await wait();
    const first = sandbox.scan('A');
    await sandbox.scan('A');
    await sandbox.scan('E');
    expect(sandbox.getState().asking).toBe('A');
    expect(outcomes()).toEqual([]);
    release();
    await first;
    await sandbox.scan('A');
    await vi.advanceTimersByTimeAsync(399);
    await sandbox.scan('A');
    expect(outcomes()).toEqual(['ADMITTED']);
    await vi.advanceTimersByTimeAsync(1);
    await sandbox.scan('A');
    expect(outcomes()).toEqual(['ADMITTED', 'ALREADY_ADMITTED']);
  });

  it('counts nothing before the server has confirmed it', async () => {
    server.fail('scan', 'lost-request');
    await scan('A');
    expect(sandbox.getState().problem).toEqual({ kind: 'unreachable' });
    expect(outcomes()).toEqual([]);
    await sandbox.retry();
    expect(outcomes()).toEqual(['ADMITTED']);
  });

  it('repeats the same command after a lost answer, which is carried out once', async () => {
    server.fail('scan', 'lost-answer');
    await scan('A');
    expect(outcomes()).toEqual([]);
    await sandbox.retry();
    const sent = server.calls.filter((call) => call.startsWith('scan'));
    expect(sent).toHaveLength(2);
    expect(sent[0]).toBe(sent[1]);
    expect(outcomes()).toEqual(['ADMITTED']);
    expect(server.count('branch')).toBe(1);
  });

  it('leaves no run behind when the answer to the request for it is lost', async () => {
    server.fail('branch', 'lost-answer');
    await scan('A');
    expect(server.sandboxes.size).toBe(1);
    expect(memory.stored).toBeNull();
    await sandbox.retry();
    expect(server.sandboxes.size).toBe(1);
    expect([...server.sandboxes.keys()]).toEqual([memory.stored]);
    expect(outcomes()).toEqual(['ADMITTED']);
  });

  it('finds that run again after a refresh as well', async () => {
    server.fail('branch', 'lost-answer');
    await scan('A');
    const again = tab();
    await again.open();
    await scan('A', again);
    expect(server.sandboxes.size).toBe(1);
    expect(outcomes(again)).toEqual(['ADMITTED']);
  });

  it('asks for another run if the unanswered request was about another story', async () => {
    server.fail('branch', 'lost-answer');
    await scan('A');
    await story.restart();
    await sandbox.restart();
    await scan('A');
    expect(outcomes()).toEqual(['ADMITTED']);
    expect(sandbox.getState().problem).toBeNull();
  });

  it('shows the answer in the end if only the look at it failed', async () => {
    server.fail('trace observer 4', 'lost-answer');
    await scan('A');
    expect(sandbox.getState().problem?.kind).toBe('unreachable');
    await sandbox.retry();
    expect(outcomes()).toEqual(['ADMITTED']);
  });

  it('goes back to the start and gives its run up', async () => {
    await scan('A');
    const old = memory.stored;
    await sandbox.restart();
    expect(outcomes()).toEqual([]);
    expect(memory.stored).toBeNull();
    expect(server.calls).toContain(`remove ${old ?? ''}`);
    expect(server.sandboxes.size).toBe(0);
    await scan('A');
    expect(outcomes()).toEqual(['ADMITTED']);
    expect(server.sandboxes.size).toBe(1);
  });

  it('forgets a scan that was on its way when the visitor started again', async () => {
    await scan('E');
    const release = server.hold('scan');
    await wait();
    const late = sandbox.scan('A');
    await sandbox.restart();
    release();
    await late;
    expect(outcomes()).toEqual([]);
    expect(sandbox.getState()).toMatchObject({ run: null, problem: null, asking: null });
  });

  it('keeps no run that nobody waits for any more', async () => {
    const release = server.hold('branch');
    await wait();
    const late = sandbox.scan('A');
    await vi.advanceTimersByTimeAsync(0);
    await sandbox.restart();
    release();
    await late;
    expect(server.sandboxes.size).toBe(0);
    expect(memory.stored).toBeNull();
    expect(outcomes()).toEqual([]);
  });

  it('continues after a refresh', async () => {
    await scan('E');
    await scan('A');
    const again = tab();
    await again.open();
    expect(outcomes(again)).toEqual(['WRONG_GROUP', 'ADMITTED']);
    expect(server.count('branch')).toBe(1);
  });

  it('says so if its run had expired before the refresh', async () => {
    await scan('A');
    server.fail('describe', new Refusal('RUN_EXPIRED', null));
    const again = tab();
    await again.open();
    expect(outcomes(again)).toEqual([]);
    expect(again.getState()).toMatchObject({ run: null, notice: 'expired', problem: null });
  });

  it('does not play on in a new run as if it were the old one', async () => {
    await scan('A');
    server.sandboxes.clear();
    await scan('A');
    expect(sandbox.getState().problem).toEqual({ kind: 'ended' });
    expect(outcomes()).toEqual(['ADMITTED']);
    await sandbox.restart();
    expect(outcomes()).toEqual([]);
    expect(sandbox.getState().problem).toBeNull();
  });

  it('copies another guided run if the first one has expired', async () => {
    server.runs.clear();
    await scan('A');
    expect(outcomes()).toEqual(['ADMITTED']);
    expect(server.count('create')).toBe(2);
    expect(sandbox.getState().problem).toBeNull();
  });

  it.each([
    [new Refusal('LIMIT_REACHED', 'TOO_MANY_RUNS_IN_SESSION'), 'busy'],
    [new Refusal('LIMIT_REACHED', null), 'full'],
    [new Refusal('INTERNAL_FAILURE', null), 'broken'],
  ])('tells the visitor what %s means', async (refusal, kind) => {
    server.fail(kind === 'busy' ? 'branch' : 'scan', refusal);
    await scan('A');
    expect(sandbox.getState().problem).toEqual({ kind });
    expect(outcomes()).toEqual([]);
  });

  it('starts nowhere if the start is not what it should be', async () => {
    server.unmetAt = 1;
    story = new Story(server, sharedMemory());
    const other = tab();
    await other.open();
    expect(other.getState()).toMatchObject({ shown: null, problem: { kind: 'broken' } });
    await other.scan('A');
    expect(server.count('branch')).toBe(0);
    server.unmetAt = null;
    await other.restart();
    expect(outcomes(other)).toEqual([]);
  });

  it('waits for the simulator if there is none at first', async () => {
    story = new Story(server, sharedMemory());
    server.fail('create', 'lost-request');
    const other = tab();
    await other.open();
    expect(other.getState()).toMatchObject({ shown: null, problem: { kind: 'unreachable' } });
    await other.retry();
    expect(outcomes(other)).toEqual([]);
    expect(other.getState().problem).toBeNull();
  });

  describe('in two tabs', () => {
    let second: Sandbox;

    beforeEach(async () => {
      second = tab();
      await second.open();
      await wait();
    });

    it('makes one run, and no scan that was meant for another state', async () => {
      await Promise.all([sandbox.scan('A'), second.scan('A')]);
      expect(server.count('branch')).toBe(1);
      expect(server.count('scan')).toBe(1);
      expect(outcomes()).toEqual(['ADMITTED']);
      expect(outcomes(second)).toEqual(['ADMITTED']);
      expect(second.getState().notice).toBe('moved-on');
    });

    it('looks again if the other one was quicker', async () => {
      await sandbox.scan('E');
      second.followOtherTab(memory.stored);
      await vi.advanceTimersByTimeAsync(400);
      expect(outcomes(second)).toEqual(['WRONG_GROUP']);
      await scan('A');
      await second.scan('E');
      expect(outcomes(second)).toEqual(['WRONG_GROUP', 'ADMITTED']);
      expect(second.getState().notice).toBe('moved-on');
      expect(server.count('branch')).toBe(1);
    });

    it('follows when the other one starts again', async () => {
      await sandbox.scan('A');
      second.followOtherTab(memory.stored);
      await vi.advanceTimersByTimeAsync(0);
      await sandbox.restart();
      second.followOtherTab(null);
      await vi.advanceTimersByTimeAsync(0);
      expect(outcomes(second)).toEqual([]);
      expect(second.getState().notice).toBe('replaced');
    });
  });
});

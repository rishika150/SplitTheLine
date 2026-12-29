import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Refusal } from '../api/client.ts';
import { Story } from '../story/store.ts';
import { FakeServer, sharedMemory } from '../test/fakeApi.ts';
import { TICKET, scan as scanning } from './handover.ts';
import { Sandbox } from './store.ts';

describe('the sandbox', () => {
  let server: FakeServer;
  let story: Story;
  let memory: ReturnType<typeof sharedMemory>;
  let sandbox: Sandbox;
  const tab = () => new Sandbox(server, memory, () => story.start());
  /** What the scanners answered, and what else happened, in their order. */
  const outcomes = (of = sandbox) =>
    of.getState().now?.events.map(({ outcome, kind }) => outcome ?? kind);
  /** Later than any press that was meant for the answer before. */
  const wait = () => vi.advanceTimersByTimeAsync(400);
  const scan = async (scanner: 'A' | 'E', of = sandbox) => {
    await wait();
    await of.act(scanning(scanner, TICKET));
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
    expect(server.count('act ')).toBe(3);
  });

  it('takes no second press while a scan is on its way or has only just been answered', async () => {
    const release = server.hold('act ');
    await wait();
    const first = sandbox.act(scanning('A', TICKET));
    await sandbox.act(scanning('A', TICKET));
    await sandbox.act(scanning('E', TICKET));
    expect(sandbox.getState().asking).toMatchObject({ scanner: 'A' });
    expect(outcomes()).toEqual([]);
    release();
    await first;
    await sandbox.act(scanning('A', TICKET));
    await vi.advanceTimersByTimeAsync(399);
    await sandbox.act(scanning('A', TICKET));
    expect(outcomes()).toEqual(['ADMITTED']);
    await vi.advanceTimersByTimeAsync(1);
    await sandbox.act(scanning('A', TICKET));
    expect(outcomes()).toEqual(['ADMITTED', 'ALREADY_ADMITTED']);
  });

  it('counts nothing before the server has confirmed it', async () => {
    server.fail('act ', 'lost-request');
    await scan('A');
    expect(sandbox.getState().problem).toEqual({ kind: 'unreachable' });
    expect(outcomes()).toEqual([]);
    await sandbox.retry();
    expect(outcomes()).toEqual(['ADMITTED']);
  });

  it('repeats the same command after a lost answer, which is carried out once', async () => {
    server.fail('act ', 'lost-answer');
    await scan('A');
    expect(outcomes()).toEqual([]);
    await sandbox.retry();
    const sent = server.calls.filter((call) => call.startsWith('act '));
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

  it('goes back to the start in a run that takes the place of the old one', async () => {
    await scan('A');
    const old = memory.stored;
    await sandbox.restart();
    expect(outcomes()).toEqual([]);
    expect(server.calls).toContain(`reset ${old ?? ''}`);
    expect([...server.sandboxes.keys()]).toEqual([memory.stored]);
    expect(memory.stored).not.toBe(old);
    expect(server.count('branch')).toBe(1);
    await scan('A');
    expect(outcomes()).toEqual(['ADMITTED']);
  });

  it('finds the replacement when the answer to a restart is lost', async () => {
    await scan('A');
    server.fail('reset', 'lost-answer');
    await sandbox.restart();
    expect(sandbox.getState().problem).toEqual({ kind: 'unreachable' });
    await sandbox.retry();
    expect(outcomes()).toEqual([]);
    expect([...server.sandboxes.keys()]).toEqual([memory.stored]);
  });

  it('forgets a scan that was on its way when the visitor started again', async () => {
    await scan('E');
    const release = server.hold('act ');
    await wait();
    const late = sandbox.act(scanning('A', TICKET));
    await sandbox.restart();
    release();
    await late;
    expect(outcomes()).toEqual([]);
    expect(sandbox.getState()).toMatchObject({ problem: null, asking: null });
  });

  it('keeps no run that nobody waits for any more', async () => {
    const release = server.hold('branch');
    await wait();
    const late = sandbox.act(scanning('A', TICKET));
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
    server.fail(kind === 'busy' ? 'branch' : 'act ', refusal);
    await scan('A');
    expect(sandbox.getState().problem).toEqual({ kind });
    expect(outcomes()).toEqual([]);
  });

  it('starts nowhere if the start is not what it should be', async () => {
    server.unmetAt = 1;
    story = new Story(server, sharedMemory());
    const other = tab();
    await other.open();
    expect(other.getState()).toMatchObject({ now: null, problem: { kind: 'broken' } });
    await other.act(scanning('A', TICKET));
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
    expect(other.getState()).toMatchObject({ now: null, problem: { kind: 'unreachable' } });
    await other.retry();
    expect(outcomes(other)).toEqual([]);
    expect(other.getState().problem).toBeNull();
  });

  it('says why something is not possible, and nothing has happened then', async () => {
    await scan('A');
    await wait();
    await sandbox.act({ type: 'POWER_ON', scanner: 'A' });
    expect(sandbox.getState()).toMatchObject({ obstacle: 'SCANNER_RUNNING', problem: null });
    expect(outcomes()).toEqual(['ADMITTED']);
    await scan('E');
    expect(sandbox.getState().obstacle).toBeNull();
  });

  it('keeps the last moment before anything went wrong', async () => {
    await scan('A');
    expect(sandbox.getState().before).toBeNull();
    await wait();
    await sandbox.act({ type: 'LOSE', scanner: 'A' });
    const { before, now } = sandbox.getState();
    expect(before?.view.groups.find(({ label }) => label === 'Blue 02')?.availability).toBe('AVAILABLE');
    expect(now?.view.groups.find(({ label }) => label === 'Blue 02')?.availability).toBe('STOPPED');
    await sandbox.restart();
    expect(sandbox.getState().before).toBeNull();
  });

  describe('an experiment', () => {
    const lose = { point: 'before', leg: 1, failure: () => ({ type: 'LOSE', scanner: 'A' }) } as const;

    it('starts again, and takes every step as an action of its own', async () => {
      await scan('E');
      await wait();
      await sandbox.experiment(lose);
      expect(outcomes()).toEqual(['ADMITTED', 'SCANNER_LOST']);
      expect(server.count('reset')).toBe(1);
      expect(server.count('act ')).toBe(3);
    });

    it('needs no fresh run if nothing has happened yet', async () => {
      await sandbox.experiment(lose);
      expect(outcomes()).toEqual(['ADMITTED', 'SCANNER_LOST']);
      expect(server.count('branch')).toBe(1);
      expect(server.count('reset')).toBe(0);
    });

    it.each(['lost-answer', 'lost-request'] as const)(
      'goes on where it was after a %s, and does nothing twice',
      async (fault) => {
        await scan('E');
        await wait();
        server.fail(`act own-`, fault);
        await sandbox.experiment(lose);
        expect(sandbox.getState().problem).toEqual({ kind: 'unreachable' });
        server.fail(`trace`, fault);
        await sandbox.retry();
        await sandbox.retry();
        expect(outcomes()).toEqual(['ADMITTED', 'SCANNER_LOST']);
        expect(server.count('reset')).toBe(1);
        expect([...server.sandboxes.values()].map(({ events }) => events.length)).toEqual([2]);
      },
    );
  });

  describe('two endings', () => {
    const kinds = () => sandbox.getState().other?.done.map(({ action }) => action.scanner);

    it('keeps how the last run came out when another one takes its place', async () => {
      await scan('E');
      expect(kinds()).toBeUndefined();
      await sandbox.restart();
      expect(kinds()).toEqual(['E']);
      // Starting again from the start says nothing new.
      await sandbox.restart();
      expect(kinds()).toEqual(['E']);
      await scan('A');
      await scan('A');
      await wait();
      await sandbox.look(4);
      await sandbox.goOnFromHere();
      expect(kinds()).toEqual(['A', 'A']);
      expect(server.sandboxes.size).toBe(1);
    });

    it('lets nothing happen in the old run once another one is asked for', async () => {
      await scan('A');
      await wait();
      const restarting = sandbox.restart();
      // It still asks what was done, and must not look ready meanwhile.
      expect(sandbox.getState().loading).toBe(true);
      void sandbox.act({ type: 'SCAN', scanner: 'E', ticket: 145 });
      await restarting;
      expect(outcomes()).toEqual([]);
      expect(kinds()).toEqual(['A']);
    });

    it('does without it if the server does not say what was done', async () => {
      await scan('A');
      server.fail('steps', 'lost-request');
      await sandbox.restart();
      expect(sandbox.getState()).toMatchObject({ other: null, problem: null });
      expect(outcomes()).toEqual([]);
    });
  });

  it('can make its run before anything is done in it', async () => {
    await sandbox.begin();
    await wait();
    await sandbox.begin();
    expect(server.count('branch')).toBe(1);
    expect(outcomes()).toEqual([]);
    expect(sandbox.getState().choices?.scanners).toHaveLength(6);
    await scan('A');
    expect(server.count('branch')).toBe(1);
  });

  it('repeats what was done without touching the run', async () => {
    await scan('A');
    expect(await sandbox.replay()).toMatchObject({ equivalent: true, steps: 1 });
    server.fail('replay', 'lost-answer');
    expect(await sandbox.replay()).toBeNull();
    expect(sandbox.getState().problem).toBeNull();
    expect(outcomes()).toEqual(['ADMITTED']);
  });

  describe('looking back', () => {
    beforeEach(async () => {
      await scan('E');
      await scan('A');
      await scan('A');
      await wait();
    });

    it('shows an earlier moment, and carries nothing out in it', async () => {
      const acts = server.count('act ');
      await sandbox.look(4);
      expect(sandbox.getState().past?.events).toHaveLength(1);
      await sandbox.act(scanning('A', TICKET));
      expect(server.count('act ')).toBe(acts);
      expect(outcomes()).toHaveLength(3);
      await sandbox.look(6);
      expect(sandbox.getState().past).toBeNull();
    });

    it('shows only the last one that was asked for', async () => {
      const release = server.hold('observer 4');
      const slow = sandbox.look(4);
      await sandbox.look(5);
      release();
      await slow;
      expect(sandbox.getState().past?.step).toBe(5);
    });

    it('goes on differently from there, and starting again still means from the start', async () => {
      await sandbox.look(4);
      await sandbox.goOnFromHere();
      expect(outcomes()).toEqual(['WRONG_GROUP']);
      expect(sandbox.getState()).toMatchObject({ past: null, run: { origin: { step: 3 } } });
      expect([...server.sandboxes.keys()]).toEqual([memory.stored]);
      await scan('E');
      expect(outcomes()).toEqual(['WRONG_GROUP', 'WRONG_GROUP']);
      await sandbox.restart();
      expect(outcomes()).toEqual([]);
    });

    it('keeps what there was if that fails, and can try again', async () => {
      await sandbox.look(4);
      server.fail('branch', 'lost-answer');
      await sandbox.goOnFromHere();
      expect(sandbox.getState().problem).toEqual({ kind: 'unreachable' });
      expect(outcomes()).toHaveLength(3);
      await sandbox.retry();
      expect(outcomes()).toEqual(['WRONG_GROUP']);
      expect(server.sandboxes.size).toBe(1);
    });
  });

  it('clears away runs that no page shows any more when there is no place left', async () => {
    server.sandboxes.set('lost', { origin: null, from: 1, events: [], done: new Set() });
    server.full = true;
    await scan('A');
    expect(outcomes()).toEqual(['ADMITTED']);
    expect(server.calls).toContain('remove lost');
    expect(server.runs.size).toBe(1);
  });

  describe('in two tabs', () => {
    let second: Sandbox;

    beforeEach(async () => {
      second = tab();
      await second.open();
      await wait();
    });

    it('makes one run, and no scan that was meant for another state', async () => {
      await Promise.all([sandbox.act(scanning('A', TICKET)), second.act(scanning('A', TICKET))]);
      expect(server.count('branch')).toBe(1);
      expect(server.count('act ')).toBe(1);
      expect(outcomes()).toEqual(['ADMITTED']);
      expect(outcomes(second)).toEqual(['ADMITTED']);
      expect(second.getState().notice).toBe('moved-on');
    });

    it('looks again if the other one was quicker', async () => {
      await sandbox.act(scanning('E', TICKET));
      second.followOtherTab(memory.stored);
      await vi.advanceTimersByTimeAsync(400);
      expect(outcomes(second)).toEqual(['WRONG_GROUP']);
      await scan('A');
      await second.act(scanning('E', TICKET));
      expect(outcomes(second)).toEqual(['WRONG_GROUP', 'ADMITTED']);
      expect(second.getState().notice).toBe('moved-on');
      expect(server.count('branch')).toBe(1);
    });

    it('follows when the other one starts again', async () => {
      await sandbox.act(scanning('A', TICKET));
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

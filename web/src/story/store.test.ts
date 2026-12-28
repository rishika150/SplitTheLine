import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Refusal } from '../api/client.ts';
import { FakeServer, sharedMemory } from '../test/fakeApi.ts';
import { Story } from './store.ts';

const settle = () => vi.advanceTimersByTimeAsync(0);
const pass = (millis: number) => vi.advanceTimersByTimeAsync(millis);

describe('a story', () => {
  let server: FakeServer;
  let memory: ReturnType<typeof sharedMemory>;
  let story: Story;
  const at = () => story.getState().shown?.milestone;
  const goTo = async (milestone: number) => {
    while (at() !== milestone) {
      await story.next();
    }
  };

  beforeEach(async () => {
    vi.useFakeTimers();
    server = new FakeServer();
    memory = sharedMemory();
    story = new Story(server, memory);
    await story.open();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('starts at the first milestone, stands still and has made one run', async () => {
    void story.open();
    await story.open();
    await pass(60_000);
    expect(at()).toBe(1);
    expect(server.count('create')).toBe(1);
    expect(server.count('advance')).toBe(1);
    expect(story.getState()).toMatchObject({ playing: false, problem: null, ends: [3] });
  });

  it('makes one run however often and wherever it is opened at once', async () => {
    const fresh = new FakeServer();
    const shared = sharedMemory();
    const tabs = [new Story(fresh, shared), new Story(fresh, shared)];
    await Promise.all(tabs.flatMap((tab) => [tab.open(), tab.open()]));
    expect(fresh.count('create')).toBe(1);
    expect(tabs.map((tab) => tab.getState().shown?.milestone)).toEqual([1, 1]);
  });

  it('continues where it was after a refresh', async () => {
    await goTo(4);
    const again = new Story(server, memory);
    await again.open();
    expect(again.getState()).toMatchObject({ shown: { milestone: 4 }, ends: [3, 6, 8, 9] });
    expect(server.count('create')).toBe(1);
    expect(server.count('advance')).toBe(4);
  });

  it('looks back without carrying anything out', async () => {
    await goTo(5);
    const advances = server.count('advance');
    await story.select(2);
    await story.back();
    expect(at()).toBe(1);
    await story.back();
    expect(at()).toBe(1);
    await story.next();
    await story.look('A');
    expect(story.getState().shown).toMatchObject({ milestone: 2, perspective: 'A' });
    await story.select(9);
    expect(at()).toBe(2);
    expect(server.count('advance')).toBe(advances);
  });

  it('asks for each view once', async () => {
    await goTo(3);
    const calls = server.calls.length;
    await story.select(2);
    await story.select(3);
    expect(server.calls).toHaveLength(calls);
  });

  it('carries out one milestone for many clicks', async () => {
    const release = server.hold('advance');
    const clicks = [story.next(), story.next(), story.next()];
    await settle();
    expect(story.getState().working).toBe(true);
    release();
    await Promise.all(clicks);
    expect(at()).toBe(2);
    expect(server.count('advance')).toBe(2);
  });

  it('says what it waits for if that takes a while', async () => {
    const release = server.hold('advance');
    const going = story.next();
    await pass(399);
    expect(story.getState()).toMatchObject({ working: true, slow: false });
    await pass(1);
    expect(story.getState().slow).toBe(true);
    release();
    await going;
    expect(story.getState()).toMatchObject({ working: false, slow: false });
    await story.next();
    expect(story.getState().slow).toBe(false);
  });

  it('repeats a command that got no answer with the same ID', async () => {
    const id = server.calls.find((call) => call.startsWith('advance'))?.split(' ')[1] ?? '';
    server.fail('advance', 'lost-answer');
    await story.next();
    expect(story.getState()).toMatchObject({ problem: { kind: 'unreachable' }, working: false });
    expect(at()).toBe(1);
    await story.retry();
    expect(at()).toBe(2);
    expect(story.getState().problem).toBeNull();
    expect(server.calls.filter((call) => call === `advance ${id} milestone-2`)).toHaveLength(2);
    expect(server.runs.get(id)?.milestone).toBe(2);
  });

  it('gives no run up only because the server is silent', async () => {
    server.fail('describe', 'lost-request');
    const again = new Story(server, memory);
    await again.open();
    expect(again.getState().problem).toEqual({ kind: 'unreachable' });
    expect(server.count('create')).toBe(1);
    await again.retry();
    expect(again.getState()).toMatchObject({ problem: null, shown: { milestone: 1 } });
    expect(server.count('create')).toBe(1);
  });

  it('starts a new run if the old one had expired, and says so', async () => {
    server.fail('describe', new Refusal('RUN_EXPIRED', null));
    server.runs.clear();
    const again = new Story(server, memory);
    await again.open();
    expect(again.getState()).toMatchObject({ notice: 'expired', shown: { milestone: 1 } });
    expect(server.count('create')).toBe(2);
  });

  it.each(['create', 'reset'])('leaves no run behind when the answer to %s is lost', async (request) => {
    if (request === 'create') {
      memory = sharedMemory();
      server.runs.clear();
      story = new Story(server, memory);
      server.fail(request, 'lost-answer');
      await story.open();
    } else {
      server.fail(request, 'lost-answer');
      await story.restart();
    }
    expect(server.runs.size).toBe(1);
    // A refresh, and not another try, so nothing is left but what the browser remembers.
    const again = new Story(server, memory);
    await again.open();
    expect(again.getState()).toMatchObject({ problem: null, shown: { milestone: 1 } });
    expect(server.runs.size).toBe(1);
    expect([...server.runs.keys()]).toEqual([memory.stored]);
  });

  it('says when its run has gone, and starts a new one only when told to', async () => {
    await goTo(2);
    server.runs.clear();
    await story.next();
    expect(story.getState()).toMatchObject({ problem: { kind: 'ended' }, shown: { milestone: 2 } });
    expect(server.count('create')).toBe(1);
    await story.restart();
    expect(story.getState()).toMatchObject({ problem: null, shown: { milestone: 1 } });
    expect(server.count('create')).toBe(2);
  });

  it.each([
    ['LIMIT_REACHED', 'busy'],
    ['INTERNAL_FAILURE', 'broken'],
  ])('tells %s apart', async (code, kind) => {
    server.fail('advance', new Refusal(code, null));
    await story.next();
    expect(story.getState().problem).toEqual({ kind });
  });

  it('asks where the run is if a command came too late', async () => {
    server.fail('advance', new Refusal('STALE_COMMAND', null));
    await story.next();
    expect(story.getState()).toMatchObject({ notice: 'moved-on', shown: { milestone: 1 } });
    server.fail('advance', new Refusal('STALE_COMMAND', null));
    server.fail('describe', new Refusal('STALE_COMMAND', null));
    await story.next();
    expect(story.getState().problem).toEqual({ kind: 'broken' });
  });

  it('shares the run with another tab', async () => {
    const other = new Story(server, memory);
    await other.open();
    await Promise.all([story.next(), other.next()]);
    expect([at(), other.getState().shown?.milestone]).toEqual([2, 2]);
    await other.restart();
    story.followOtherTab(memory.stored);
    await settle();
    expect(story.getState()).toMatchObject({ notice: 'replaced', shown: { milestone: 1 } });
    expect(story.getState().run?.id).toBe(other.getState().run?.id);
    expect(server.count('create')).toBe(1);
  });

  it('shows the view that was asked for last, whichever comes first', async () => {
    const release = server.hold('scanner A');
    const slow = story.look('A');
    const fast = story.look('server');
    await fast;
    release();
    await slow;
    expect(story.getState()).toMatchObject({ shown: { perspective: 'server' }, wanted: null });
  });

  it('keeps the old view until the new one is there', async () => {
    const release = server.hold('scanner E');
    const looking = story.look('E');
    await settle();
    expect(story.getState()).toMatchObject({
      shown: { perspective: 'observer', scene: { kind: 'observer' } },
      wanted: { perspective: 'E' },
    });
    release();
    await looking;
    expect(story.getState().shown).toMatchObject({ perspective: 'E', scene: { kind: 'scanner' } });
  });

  describe('motion', () => {
    const moving = () => story.getState().shown?.motion ?? null;

    it('explains what has just happened, and is then forgotten', async () => {
      await goTo(4);
      expect(moving()).toBeNull();
      await story.next();
      expect(moving()?.travels).toEqual([{ row: 'lower', way: 'lost', at: 0, end: 420 }]);
      const { scene } = story.getState().shown ?? {};
      await pass(819);
      expect(moving()).not.toBeNull();
      await pass(1);
      expect(moving()).toBeNull();
      expect(story.getState().shown).toMatchObject({ milestone: 5, scene });
      expect(vi.getTimerCount()).toBe(0);
    });

    it('does not come back with a perspective, the past or a refresh', async () => {
      await goTo(5);
      for (let i = 0; i < 20; i++) {
        await story.look(i % 2 === 0 ? 'A' : 'observer');
        expect(moving()).toBeNull();
      }
      await story.back();
      expect(moving()).toBeNull();
      await story.select(1);
      await story.select(5);
      expect(moving()).toBeNull();
      const again = new Story(server, memory);
      await again.open();
      expect(again.getState().shown).toMatchObject({ milestone: 5, motion: null });
      expect(vi.getTimerCount()).toBe(0);
    });

    it('is the same object for as long as it lasts, whatever else changes', async () => {
      await goTo(5);
      const motion = moving();
      expect(motion).not.toBeNull();
      story.decide();
      story.setSpeed(2);
      expect(moving()).toBe(motion);
      // It runs twice as fast now, and is forgotten that much sooner.
      await pass(459);
      expect(moving()).toBe(motion);
      await pass(1);
      expect(moving()).toBeNull();
    });

    it('is not there for somebody who wants less of it', async () => {
      const still = new Story(server, memory, () => true);
      await still.open();
      for (let i = 1; i < 5; i++) {
        await still.next();
      }
      expect(still.getState().shown).toMatchObject({ milestone: 5, motion: null });
    });

    it('can be completed at once, which does nothing else', async () => {
      await goTo(5);
      const calls = server.calls.length;
      const { milestone, scene } = story.getState().shown ?? {};
      story.settle();
      story.settle();
      expect(story.getState().shown).toEqual({
        milestone,
        scene,
        perspective: 'observer',
        motion: null,
        played: false,
      });
      expect(server.calls).toHaveLength(calls);
      expect(vi.getTimerCount()).toBe(0);
    });

    it('ends with the run, and leaves no timer', async () => {
      for (let i = 0; i < 50; i++) {
        await goTo(5);
        expect(moving()).not.toBeNull();
        await story.restart();
        expect(moving()).toBeNull();
        expect(vi.getTimerCount()).toBe(0);
      }
    });

    it('does not start with an answer that was lost, and starts once with the second one', async () => {
      await goTo(4);
      server.fail('advance', 'lost-answer');
      await story.next();
      expect(moving()).toBeNull();
      await story.retry();
      expect(moving()).not.toBeNull();
      expect(at()).toBe(5);
    });
  });

  describe('a new start', () => {
    it('is one, however often it is asked for', async () => {
      await goTo(3);
      await Promise.all([story.restart(), story.restart(), story.restart()]);
      expect(server.count('reset')).toBe(1);
      expect(server.count('create')).toBe(1);
      expect(server.runs.size).toBe(1);
      await story.restart();
      expect(server.count('reset')).toBe(2);
      expect(server.runs.size).toBe(1);
    });

    it('ignores the answer to a command of the old run', async () => {
      await goTo(3);
      const release = server.hold('advance');
      const old = story.next();
      await settle();
      await story.restart();
      release();
      await old;
      expect(story.getState()).toMatchObject({
        shown: { milestone: 1, perspective: 'observer' },
        ends: [3],
        working: false,
        decided: false,
      });
    });

    it('that fails leaves everything as it was', async () => {
      await goTo(3);
      server.fail('reset', 'lost-request');
      await story.restart();
      expect(story.getState()).toMatchObject({
        problem: { kind: 'unreachable' },
        shown: { milestone: 3 },
        working: false,
      });
      await story.retry();
      expect(story.getState()).toMatchObject({ problem: null, shown: { milestone: 1 } });
    });

    it('works even if the server had done it and the answer was lost', async () => {
      server.fail('reset', 'lost-answer');
      await story.restart();
      await story.retry();
      expect(story.getState()).toMatchObject({ problem: null, shown: { milestone: 1 } });
    });
  });

  describe('playback', () => {
    it('goes on every eight seconds and waits at the decision', async () => {
      story.play();
      await pass(7_999);
      expect(at()).toBe(1);
      await pass(1);
      expect(at()).toBe(2);
      await pass(24_000);
      expect(story.getState()).toMatchObject({ shown: { milestone: 5 }, playing: false });
      await pass(60_000);
      expect(at()).toBe(5);
    });

    it('does not wait for a scanner that is asked nothing', async () => {
      await story.look('E');
      story.play();
      await pass(40_000);
      expect(story.getState()).toMatchObject({
        shown: { milestone: 6, perspective: 'E' },
        playing: true,
        decided: false,
      });
    });

    it('stops with another perspective, and is not started by one', async () => {
      await story.look('E');
      story.play();
      await pass(16_000);
      await story.look('observer');
      await pass(60_000);
      expect(story.getState()).toMatchObject({ shown: { milestone: 3 }, playing: false });
      await goTo(5);
      await story.look('A');
      await story.look('observer');
      await pass(60_000);
      expect(story.getState()).toMatchObject({
        shown: { milestone: 5 },
        playing: false,
        decided: false,
      });
    });

    it('keeps to the chosen speed, also in the middle', async () => {
      story.setSpeed(2);
      story.play();
      await pass(4_000);
      expect(at()).toBe(2);
      story.setSpeed(0.5);
      await pass(15_999);
      expect(at()).toBe(2);
      await pass(1);
      expect(at()).toBe(3);
    });

    it('counts a part of the time as the same part at another speed', async () => {
      story.play();
      await pass(6_000); // Three quarters. The last quarter takes one second at double speed.
      story.setSpeed(2);
      await pass(999);
      expect(at()).toBe(1);
      await pass(1);
      expect(at()).toBe(2);
      await pass(1_000); // One quarter. The other three take twelve seconds at half speed.
      story.setSpeed(0.5);
      await pass(11_999);
      expect(at()).toBe(2);
      await pass(1);
      expect(at()).toBe(3);
    });

    it('does not wait again for what has been there for long enough', async () => {
      await pass(3_000);
      story.play();
      await pass(4_999);
      expect(at()).toBe(1);
      await pass(1);
      expect(at()).toBe(2);
      await pass(1_000);
      story.pause();
      await pass(60_000);
      expect(at()).toBe(2);
      story.play();
      await settle();
      await pass(0);
      expect(at()).toBe(3);
      await pass(7_999);
      expect(at()).toBe(3);
    });

    it('never has two timers', async () => {
      story.play();
      story.play();
      story.play();
      await pass(8_000);
      expect(at()).toBe(2);
      expect(server.count('advance')).toBe(2);
    });

    it('stands still after a pause, even if an answer is on its way', async () => {
      const release = server.hold('advance');
      story.play();
      await pass(8_000);
      story.pause();
      release();
      await pass(60_000);
      expect(story.getState()).toMatchObject({ shown: { milestone: 1 }, playing: false });
      // It has happened, and is there to be looked at.
      expect(story.getState().ends).toHaveLength(2);
      const advances = server.count('advance');
      await story.next();
      expect(at()).toBe(2);
      expect(server.count('advance')).toBe(advances);
      story.play();
      await pass(8_000);
      expect(at()).toBe(3);
    });

    it('shows how the receipt is lost before it waits, and a pause shows the result', async () => {
      await goTo(4);
      story.play();
      await pass(8_000);
      expect(story.getState()).toMatchObject({ playing: false, shown: { milestone: 5 } });
      expect(story.getState().shown?.motion).not.toBeNull();
      await pass(820);
      expect(story.getState().shown?.motion).toBeNull();

      await story.back();
      story.play();
      await pass(8_000);
      story.play();
      expect(story.getState().playing).toBe(true);
      story.pause();
      expect(story.getState()).toMatchObject({
        playing: false,
        shown: { milestone: 5, motion: null },
      });
      expect(vi.getTimerCount()).toBe(0);
    });

    it('rests when nobody sees the page, and does not go on by itself', async () => {
      story.play();
      await pass(8_000);
      story.rest();
      await pass(600_000);
      expect(story.getState()).toMatchObject({ shown: { milestone: 2 }, playing: false });
      expect(vi.getTimerCount()).toBe(0);
    });

    it('stops when the server does not answer', async () => {
      server.fail('advance', 'lost-request');
      story.play();
      await pass(60_000);
      expect(story.getState()).toMatchObject({
        playing: false,
        problem: { kind: 'unreachable' },
        shown: { milestone: 1 },
      });
    });

    it('at the end shows the recording again, and carries nothing out', async () => {
      await goTo(9);
      expect(story.getState().run?.status).toBe('COMPLETED');
      const advances = server.count('advance');
      story.play();
      await settle();
      expect(at()).toBe(1);
      await pass(32_000);
      expect(story.getState()).toMatchObject({ shown: { milestone: 5 }, playing: false });
      story.play();
      await pass(60_000);
      expect(story.getState()).toMatchObject({ shown: { milestone: 9 }, playing: false });
      expect(server.count('advance')).toBe(advances);
      expect(server.count('create')).toBe(1);
      await story.next();
      expect(at()).toBe(9);
    });
  });

  it('stops where the server says that something went wrong', async () => {
    server.unmetAt = 3;
    await goTo(3);
    expect(story.getState().unmet.length).toBeGreaterThan(0);
    const advances = server.count('advance');
    await story.next();
    story.play();
    await pass(60_000);
    expect(at()).toBe(3);
    expect(server.count('advance')).toBe(advances);
  });
});

import { NoAnswer, Refusal, type SimulatorApi } from '../api/client.ts';
import type { Expectation, Guide, RunView } from '../api/types.ts';
import { type Motion, motionTo } from '../motion/plan.ts';
import { type Perspective, type Scene, loadScene } from './scenes.ts';

export const SPEEDS = [0.5, 1, 2] as const;
export type Speed = (typeof SPEEDS)[number];

const MILLIS_PER_MILESTONE = 4_000;

export interface MilestoneInfo {
  readonly number: number;
  readonly id: string;
  readonly name: string;
  readonly decision: boolean;
}

/** What is on the screen. It is replaced as a whole, so its parts always belong together. */
export interface Shown {
  readonly milestone: number;
  readonly perspective: Perspective;
  readonly scene: Scene;
  /**
   * What moves because this has just happened. Null for everything that is only looked at: the past,
   * another perspective, a run that was there already.
   */
  readonly motion: Motion | null;
}

export type Problem =
  /** No answer. The simulation may well still be there. */
  | { kind: 'unreachable' }
  | { kind: 'busy' }
  | { kind: 'ended' }
  | { kind: 'broken' };

export type Notice = 'expired' | 'replaced' | 'moved-on';

export interface StoryState {
  readonly run: RunView | null;
  readonly milestones: readonly MilestoneInfo[];
  /** The step at which each completed milestone ended. Their number is how far the story has come. */
  readonly ends: readonly number[];
  /** What did not happen as it should have, if the server has stopped the story. */
  readonly unmet: readonly Expectation[];
  readonly shown: Shown | null;
  /** What has been asked for and is not on the screen yet. */
  readonly wanted: { readonly milestone: number; readonly perspective: Perspective } | null;
  /** Whether the server is carrying something out. */
  readonly working: boolean;
  readonly playing: boolean;
  readonly speed: Speed;
  /** Whether the visitor has decided at the milestone that asks for it. */
  readonly decided: boolean;
  readonly problem: Problem | null;
  readonly notice: Notice | null;
}

const NOTHING: StoryState = {
  run: null,
  milestones: [],
  ends: [],
  unmet: [],
  shown: null,
  wanted: null,
  working: false,
  playing: false,
  speed: 1,
  decided: false,
  problem: null,
  notice: null,
};

/** Remembers which run this browser is looking at, for a refresh and for other tabs. */
export interface RunMemory {
  read(): string | null;
  write(run: string): void;
  /** Lets one tab at a time decide whether a new run is needed. */
  exclusively<T>(work: () => Promise<T>): Promise<T>;
}

const GONE = new Set(['UNKNOWN_RUN', 'RUN_EXPIRED', 'RUN_ACCESS_DENIED']);

/**
 * One visitor's story. It asks the server to go on, and chooses which recorded moment and whose
 * perspective is shown. It never works out what a scanner did or may do.
 *
 * It lives outside of React, so that components can come and go without creating or losing a run.
 */
export class Story {
  private state = NOTHING;
  private readonly listeners = new Set<() => void>();
  private readonly scenes = new Map<string, Scene>();
  private opening: Promise<void> | null = null;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private motionTimer: ReturnType<typeof setTimeout> | undefined;
  private lastAttempt: () => Promise<void> = () => this.open();
  /** Changes with the run. Answers that belong to an earlier one are ignored. */
  private epoch = 0;
  /** Changes when the visitor goes somewhere else in the story, or stops it. */
  private course = 0;
  /** Changes with every scene that is asked for. Only the last one may appear. */
  private request = 0;

  constructor(
    private readonly api: SimulatorApi,
    private readonly memory: RunMemory,
  ) {}

  readonly getState = (): StoryState => this.state;

  readonly subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  /** Continues the run that this browser has, or starts one. Calling it twice does it once. */
  open(notice: Notice | null = null): Promise<void> {
    this.opening ??= this.attempt(() => this.openRun(notice)).finally(() => {
      this.opening = null;
    });
    return this.opening;
  }

  private async openRun(earlier: Notice | null): Promise<void> {
    const epoch = this.startOver();
    let notice = earlier;
    const run = await this.memory.exclusively(async () => {
      const known = this.memory.read();
      if (known !== null) {
        try {
          return await this.api.describe(known);
        } catch (error) {
          // Without an answer the run may still be there, so it must not be given up.
          if (!(error instanceof Refusal && GONE.has(error.code))) {
            throw error;
          }
          notice = error.code === 'RUN_EXPIRED' ? 'expired' : notice;
        }
      }
      const created = await this.api.create();
      this.memory.write(created.id);
      return created;
    });
    await this.enter(run, epoch, notice);
  }

  /** Shows a run where it is. A run that has not begun is brought to its first milestone. */
  private async enter(run: RunView, epoch: number, notice: Notice | null): Promise<void> {
    if (epoch !== this.epoch) {
      return;
    }
    this.set({ run, notice });
    if (run.milestone === 0) {
      await this.carryOut(1);
      return;
    }
    await this.readGuide(run);
    await this.show(this.state.ends.length, 'observer');
    if (run.status === 'BROKEN') {
      this.set({ problem: { kind: 'broken' } });
    }
  }

  /** The server knows which step each milestone ended with, and what each of them is called. */
  private async readGuide(run: RunView): Promise<void> {
    const epoch = this.epoch;
    const { guide } = await this.api.observer(run.id, run.step);
    if (epoch !== this.epoch || guide === null) {
      return;
    }
    this.set({
      milestones: guide.milestones.map(({ number, id, name, decision }) => ({
        number,
        id,
        name,
        decision,
      })),
      ends: guide.milestones.flatMap(({ step }) => (step === null ? [] : [step])),
      unmet: unmetIn(guide),
    });
  }

  /** Goes on by one milestone: a recorded one if there is one, and a new one otherwise. */
  next(): Promise<void> {
    this.pause();
    return this.forward(false);
  }

  private async forward(byPlayback: boolean): Promise<void> {
    const { run, shown, wanted, working, ends, milestones } = this.state;
    const from = wanted?.milestone ?? shown?.milestone;
    if (run === null || from === undefined || from >= milestones.length) {
      return;
    }
    if (from < ends.length) {
      await this.attempt(() => this.show(from + 1, this.perspective(), byPlayback));
    } else if (!working && run.status === 'ACTIVE') {
      await this.attempt(() => this.carryOut(from + 1, byPlayback));
    }
  }

  /**
   * Has the server carry out a milestone. The ID follows from the milestone, so a second attempt, a
   * second tab and a second click are all the same command, which the server carries out once.
   */
  private async carryOut(milestone: number, byPlayback = false): Promise<void> {
    const { run, ends } = this.state;
    if (run === null) {
      return;
    }
    const epoch = this.epoch;
    const course = this.course;
    this.set({ working: true });
    try {
      const answer = await this.api.advance(
        run.id,
        `milestone-${milestone}`,
        ends[milestone - 2] ?? 0,
      );
      if (epoch !== this.epoch) {
        return;
      }
      this.set({
        run: answer.run.step >= run.step ? answer.run : run,
        ends: [...ends.slice(0, milestone - 1), answer.run.step],
      });
      if (this.state.milestones.length === 0 || answer.run.status === 'SCENARIO_FAILED') {
        await this.readGuide(answer.run);
      }
    } finally {
      if (epoch === this.epoch) {
        this.set({ working: false });
      }
    }
    if (epoch === this.epoch && course === this.course) {
      await this.show(milestone, this.perspective(), byPlayback);
    }
  }

  back(): Promise<void> {
    const milestone = this.state.wanted?.milestone ?? this.state.shown?.milestone ?? 1;
    return this.select(milestone - 1);
  }

  /** Looks at a milestone that has been recorded. Nothing is carried out. */
  select(milestone: number): Promise<void> {
    this.pause();
    if (milestone < 1 || milestone > this.state.ends.length) {
      return Promise.resolve();
    }
    this.course++;
    return this.attempt(() => this.show(milestone, this.perspective()));
  }

  look(perspective: Perspective): Promise<void> {
    this.pause();
    const milestone = this.state.wanted?.milestone ?? this.state.shown?.milestone;
    return milestone === undefined
      ? Promise.resolve()
      : this.attempt(() => this.show(milestone, perspective));
  }

  decide(): void {
    this.pause();
    this.set({ decided: true });
  }

  /** Plays on from here. At the end it shows the recording again from the beginning. */
  play(): void {
    const { shown, milestones, unmet } = this.state;
    if (shown === null || unmet.length > 0) {
      return;
    }
    this.set({ playing: true, notice: null });
    if (shown.milestone === milestones.length) {
      this.course++;
      void this.attempt(() => this.show(1, this.perspective(), true));
    } else {
      this.schedule();
    }
  }

  pause(): void {
    clearTimeout(this.timer);
    if (this.state.playing) {
      this.course++;
      this.set({ playing: false });
    }
  }

  setSpeed(speed: Speed): void {
    this.set({ speed });
    if (this.state.playing && this.state.wanted === null && !this.state.working) {
      this.schedule();
    }
  }

  private schedule(): void {
    clearTimeout(this.timer);
    this.timer = setTimeout(
      () => void this.forward(true),
      MILLIS_PER_MILESTONE / this.state.speed,
    );
  }

  /** Replaces the run with a new one, which plays the story again from the start. */
  restart(): Promise<void> {
    return this.attempt(() => this.replaceRun());
  }

  private async replaceRun(): Promise<void> {
    const old = this.state.run?.id ?? this.memory.read();
    const before = this.state;
    const epoch = ++this.epoch;
    this.pause();
    this.set({ working: true, wanted: null });
    try {
      const run = await this.memory.exclusively(async () => {
        const fresh = old === null ? await this.api.create() : await this.replacementFor(old);
        this.memory.write(fresh.id);
        return fresh;
      });
      if (epoch === this.epoch) {
        await this.enter(run, this.startOver(), null);
      }
    } catch (error) {
      if (epoch === this.epoch) {
        // The old run is still there unless the server has said otherwise.
        this.set({ ...before, working: false, playing: false, wanted: null });
      }
      throw error;
    }
  }

  private async replacementFor(old: string): Promise<RunView> {
    try {
      return await this.api.reset(old);
    } catch (error) {
      if (error instanceof Refusal && GONE.has(error.code)) {
        return this.api.create();
      }
      throw error;
    }
  }

  /** Another tab has started a new run, and this one's is gone. */
  followOtherTab(run: string | null): void {
    if (run !== null && this.state.run !== null && run !== this.state.run.id) {
      void this.open('replaced');
    }
  }

  retry(): Promise<void> {
    this.set({ problem: null });
    return this.attempt(this.lastAttempt);
  }

  dismissNotice(): void {
    this.set({ notice: null });
  }

  private startOver(): number {
    clearTimeout(this.timer);
    clearTimeout(this.motionTimer);
    this.scenes.clear();
    this.course++;
    this.request++;
    this.set({ ...NOTHING, speed: this.state.speed });
    return ++this.epoch;
  }

  private perspective(): Perspective {
    return this.state.wanted?.perspective ?? this.state.shown?.perspective ?? 'observer';
  }

  private async show(
    milestone: number,
    perspective: Perspective,
    byPlayback = false,
  ): Promise<void> {
    const { run, ends } = this.state;
    const step = ends[milestone - 1];
    if (run === null || step === undefined) {
      return;
    }
    const request = ++this.request;
    const course = this.course;
    this.set({ wanted: { milestone, perspective } });
    try {
      const key = `${perspective} ${step}`;
      const scene =
        this.scenes.get(key) ??
        (await loadScene(this.api, run.id, perspective, step, ends[milestone - 2] ?? 0));
      if (request !== this.request) {
        return;
      }
      this.scenes.set(key, scene);
      if (byPlayback && course !== this.course) {
        return;
      }
      const earlier = this.state.shown;
      this.set({
        shown: { milestone, perspective, scene, motion: motionFrom(earlier, milestone, scene) },
        problem: null,
        notice: earlier !== null && earlier.milestone !== milestone ? null : this.state.notice,
      });
      this.forgetMotion();
      this.afterShowing(milestone);
    } finally {
      if (request === this.request) {
        this.set({ wanted: null });
      }
    }
  }

  /**
   * Motion explains a moment and then goes, so that nothing can bring it back later. The page says the
   * same with it, without it and in the middle of it, so nothing depends on when this happens.
   */
  private forgetMotion(): void {
    clearTimeout(this.motionTimer);
    const motion = this.state.shown?.motion;
    if (motion) {
      this.motionTimer = setTimeout(() => {
        const { shown } = this.state;
        if (shown?.motion === motion) {
          this.set({ shown: { ...shown, motion: null } });
        }
      }, motion.end + 100);
    }
  }

  /** Playback waits where the visitor is asked something, and ends with the story. */
  private afterShowing(milestone: number): void {
    if (!this.state.playing) {
      return;
    }
    const { milestones, unmet } = this.state;
    if (
      milestones[milestone - 1]?.decision === true ||
      milestone === milestones.length ||
      unmet.length > 0
    ) {
      this.pause();
    } else {
      this.schedule();
    }
  }

  /** Turns a failure into something that the visitor can act on, and remembers what to repeat. */
  private async attempt(work: () => Promise<void>): Promise<void> {
    this.lastAttempt = work;
    try {
      await work();
    } catch (error) {
      const code = error instanceof Refusal ? error.code : null;
      const stored = this.memory.read();
      if (code !== null && GONE.has(code) && stored !== null && stored !== this.state.run?.id) {
        await this.openAgain('replaced');
      } else if (code === 'STALE_COMMAND' || code === 'COMMAND_ID_CONFLICT') {
        // The run is not where this page thought it was. The server knows, so ask it again.
        await this.openAgain('moved-on');
      } else {
        this.fail(error);
      }
    }
  }

  /** Asks once. If that does not help either, the visitor is told. */
  private async openAgain(notice: Notice): Promise<void> {
    this.lastAttempt = () => this.openRun(notice);
    try {
      await this.openRun(notice);
    } catch (error) {
      this.fail(error);
    }
  }

  private fail(error: unknown): void {
    this.pause();
    if (error instanceof NoAnswer) {
      this.set({ problem: { kind: 'unreachable' } });
    } else if (error instanceof Refusal) {
      const kind = GONE.has(error.code)
        ? 'ended'
        : error.code === 'LIMIT_REACHED'
          ? 'busy'
          : 'broken';
      this.set({ problem: { kind } });
    } else {
      throw error;
    }
  }

  private set(change: Partial<StoryState>): void {
    this.state = { ...this.state, ...change };
    this.listeners.forEach((listener) => {
      listener();
    });
  }
}

/** Something has just happened only if the same perspective goes on by one milestone. */
function motionFrom(earlier: Shown | null, milestone: number, scene: Scene): Motion | null {
  return earlier !== null &&
    earlier.milestone === milestone - 1 &&
    sameViewer(earlier.scene, scene)
    ? motionTo(scene, earlier.scene)
    : null;
}

const sameViewer = (one: Scene, other: Scene) => one.view.perspective === other.view.perspective;

function unmetIn(guide: Guide): readonly Expectation[] {
  return guide.milestones.flatMap(({ results }) => results.filter(({ met }) => !met));
}

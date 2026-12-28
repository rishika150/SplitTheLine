import { NoAnswer, Refusal, type SimulatorApi } from '../api/client.ts';
import type { Expectation, Guide, ObserverView, RunView } from '../api/types.ts';
import { type Motion, motionTo } from '../motion/plan.ts';
import { type Perspective, type Scene, loadScene } from './scenes.ts';

export const SPEEDS = [0.5, 1, 2] as const;
export type Speed = (typeof SPEEDS)[number];

/** How long playback stays with a milestone. It is long enough to read what is said about it. */
export const MILLIS_PER_MILESTONE = 8_000;
/** After this long without an answer, the page says what it is waiting for. */
const MILLIS_UNTIL_SLOW = 400;

/**
 * How fast things move at a speed. At half speed they do not take twice as long, because nothing should
 * move for more than five seconds. Movements are always over long before playback goes on.
 */
export const motionRate = (speed: Speed): number => Math.max(speed, 2 / 3);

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
  /** Whether playback has brought it here, and not the visitor. */
  readonly played: boolean;
}

export type Problem =
  /** No answer. The simulation may well still be there. */
  | { kind: 'unreachable' }
  | { kind: 'busy' }
  /** This run has carried out as many actions as a run can. */
  | { kind: 'full' }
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
  /** Whether that takes long enough to say so. */
  readonly slow: boolean;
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
  slow: false,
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
  /**
   * The ID for the next request for a run. It stays the same until there is an answer, also after a
   * refresh, so that a request that got lost never leaves a run behind that nobody knows of.
   */
  request(): string;
  /** The next request is another one. */
  answered(): void;
  /** Lets one tab at a time decide whether a new run is needed. */
  exclusively<T>(work: () => Promise<T>): Promise<T>;
}

const GONE = new Set(['UNKNOWN_RUN', 'RUN_EXPIRED', 'RUN_ACCESS_DENIED']);

/** Whether the server says that there is no such run, or not any more. */
export const isGone = (error: unknown): error is Refusal =>
  error instanceof Refusal && GONE.has(error.code);

/** The recorded moment before the first scan, from which a run of the visitor's own can start. */
export interface Start {
  readonly run: string;
  readonly step: number;
  readonly view: ObserverView;
}

/** There is no such moment, for a reason that the visitor can be told. */
export class NoStart extends Error {
  override name = 'NoStart';

  constructor(readonly problem: Problem) {
    super(problem.kind);
  }
}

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
  private restarting: Promise<void> | null = null;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private motionTimer: ReturnType<typeof setTimeout> | undefined;
  private slowTimer: ReturnType<typeof setTimeout> | undefined;
  /** How much of the time for the present milestone had passed, from 0 to 1, and when that was. */
  private read = { share: 0, at: 0 };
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
    /** Whether the visitor wants less motion. Then things are shown as they are at once. */
    private readonly still: () => boolean = () => false,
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
          if (!isGone(error)) {
            throw error;
          }
          notice = error.code === 'RUN_EXPIRED' ? 'expired' : notice;
        }
      }
      // It may have been replaced by a request whose answer never came. Then this finds the new one.
      const created = await (known === null ? this.make() : this.replacementFor(known));
      this.memory.write(created.id);
      this.memory.answered();
      return created;
    });
    await this.enter(run, epoch, notice);
  }

  /**
   * The end of the first milestone, if the server says that everything in it went as expected. Asking
   * for it leaves the story where it is, however far it has come. Only a run that has gone is replaced.
   */
  async start(): Promise<Start> {
    await (this.restarting ?? this.opening);
    const { run, unmet, ends } = this.state;
    if (run === null) {
      await this.open();
    } else if (run.status === 'BROKEN' || (unmet.length > 0 && ends.length === 1)) {
      await this.restart();
    }
    try {
      return await this.readStart();
    } catch (error) {
      if (!isGone(error)) {
        throw error;
      }
      await this.open();
      return this.readStart();
    }
  }

  private async readStart(): Promise<Start> {
    const {
      run,
      ends: [step],
      problem,
    } = this.state;
    if (run === null || step === undefined) {
      throw new NoStart(problem ?? { kind: 'unreachable' });
    }
    const view = await this.api.observer(run.id, step);
    const first = view.guide?.milestones[0];
    if (first?.step !== step || first.results.length === 0 || first.results.some(({ met }) => !met)) {
      throw new NoStart({ kind: 'broken' });
    }
    return { run: run.id, step, view };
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
    this.rest();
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
    this.work(true);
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
        this.work(false);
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
    this.rest();
    if (milestone < 1 || milestone > this.state.ends.length) {
      return Promise.resolve();
    }
    this.course++;
    return this.attempt(() => this.show(milestone, this.perspective()));
  }

  look(perspective: Perspective): Promise<void> {
    this.rest();
    const milestone = this.state.wanted?.milestone ?? this.state.shown?.milestone;
    return milestone === undefined
      ? Promise.resolve()
      : this.attempt(() => this.show(milestone, perspective));
  }

  decide(): void {
    this.pause();
    this.set({ decided: true });
  }

  /**
   * Plays on from here. A milestone that has been there for long enough is not waited for again. At the
   * end it shows the recording again from the beginning.
   */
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

  /** Stops playback where it is. A code that stood still on its way would be nowhere, so it arrives. */
  pause(): void {
    if (this.state.playing) {
      this.stop();
      this.settle();
    }
  }

  /** Playback goes no further. What has just begun to move goes on to its end. */
  private stop(): void {
    clearTimeout(this.timer);
    if (this.state.playing) {
      this.course++;
      this.set({ playing: false });
    }
  }

  /** Shows the present milestone as it is in the end, without the way to it. */
  settle(): void {
    clearTimeout(this.motionTimer);
    const { shown } = this.state;
    if (shown?.motion) {
      this.set({ shown: { ...shown, motion: null } });
    }
  }

  /** Nothing goes on by itself, and nothing is on its way. Also for a page that nobody sees. */
  rest(): void {
    this.pause();
    this.settle();
  }

  /** The part of a milestone that has been shown already stays the same part of it. */
  setSpeed(speed: Speed): void {
    this.read = { share: this.shareRead(), at: performance.now() };
    this.set({ speed });
    this.forgetMotion();
    if (this.state.playing && this.state.wanted === null && !this.state.working) {
      this.schedule();
    }
  }

  private shareRead(): number {
    const { share, at } = this.read;
    const passed = ((performance.now() - at) * this.state.speed) / MILLIS_PER_MILESTONE;
    return Math.min(1, share + passed);
  }

  private schedule(): void {
    clearTimeout(this.timer);
    this.timer = setTimeout(
      () => void this.forward(true),
      ((1 - this.shareRead()) * MILLIS_PER_MILESTONE) / this.state.speed,
    );
  }

  private work(working: boolean): void {
    clearTimeout(this.slowTimer);
    this.set({ working, slow: false });
    if (working) {
      this.slowTimer = setTimeout(() => {
        this.set({ slow: true });
      }, MILLIS_UNTIL_SLOW);
    }
  }

  /** Replaces the run with a new one, which plays the story again from the start. */
  restart(): Promise<void> {
    // A second click must not make a second run, which nobody would look at.
    this.restarting ??= this.attempt(() => this.replaceRun()).finally(() => {
      this.restarting = null;
    });
    return this.restarting;
  }

  private async replaceRun(): Promise<void> {
    const old = this.state.run?.id ?? this.memory.read();
    const epoch = ++this.epoch;
    this.rest();
    const before = this.state;
    this.set({ wanted: null });
    this.work(true);
    try {
      const run = await this.memory.exclusively(async () => {
        const fresh = old === null ? await this.make() : await this.replacementFor(old);
        this.memory.write(fresh.id);
        this.memory.answered();
        return fresh;
      });
      if (epoch === this.epoch) {
        await this.enter(run, this.startOver(), null);
      }
    } catch (error) {
      if (epoch === this.epoch) {
        // The old run is still there unless the server has said otherwise.
        this.work(false);
        this.set({ ...before, working: false, slow: false, playing: false, wanted: null });
      }
      throw error;
    }
  }

  private make(): Promise<RunView> {
    return this.api.create(this.memory.request());
  }

  private async replacementFor(old: string): Promise<RunView> {
    try {
      return await this.api.reset(old, this.memory.request());
    } catch (error) {
      if (isGone(error)) {
        return this.make();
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
    clearTimeout(this.slowTimer);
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
        shown: {
          milestone,
          perspective,
          scene,
          motion: this.still() ? null : motionFrom(earlier, milestone, scene),
          played: byPlayback,
        },
        problem: null,
        notice: earlier !== null && earlier.milestone !== milestone ? null : this.state.notice,
      });
      this.read = { share: 0, at: performance.now() };
      this.forgetMotion();
      this.afterShowing(milestone, perspective);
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
      this.motionTimer = setTimeout(
        () => {
          this.settle();
        },
        motion.end / motionRate(this.state.speed) + 100,
      );
    }
  }

  /**
   * Playback waits where the visitor is asked something, and ends with the story. Only the observer is
   * asked. To stop for a scanner as well would tell it that something has happened somewhere else.
   */
  private afterShowing(milestone: number, perspective: Perspective): void {
    if (!this.state.playing) {
      return;
    }
    const { milestones, unmet } = this.state;
    if (
      (perspective === 'observer' && milestones[milestone - 1]?.decision === true) ||
      milestone === milestones.length ||
      unmet.length > 0
    ) {
      this.stop();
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

import { type Action, NoAnswer, Refusal, type SimulatorApi } from '../api/client.ts';
import type {
  ActionView,
  ActionsView,
  ReplayView,
  RunView,
  ScannerView,
  ServerView,
  SignedRecord,
} from '../api/types.ts';
import {
  NoStart,
  type Notice,
  type Problem,
  type RunMemory,
  type Start,
  isGone,
} from '../story/store.ts';
import { type Moment, type Point, firstFailure, towards } from './handover.ts';

/** Another press within this time was meant for what was there before. */
const MILLIS_TO_SETTLE = 400;
/** After this long without an answer, the page says what it is waiting for. */
const MILLIS_UNTIL_SLOW = 400;

/** One action of the visitor's own, with the step that it made. */
export interface Done {
  readonly step: number;
  readonly action: ActionView;
}

/** A run that is over, kept without the run itself. */
export interface Ending {
  readonly done: readonly Done[];
  readonly moment: Moment;
}

export interface SandboxState {
  /** The visitor's own run. There is none before the first action. */
  readonly run: RunView | null;
  /** The present, exactly as the server gives it. */
  readonly now: Moment | null;
  /** What can be done at present, by the server's account. Null as long as there is no run. */
  readonly options: ActionsView['options'] | null;
  /** The lanes, scanners and prepared forgeries that there are. */
  readonly choices: ActionsView['choices'] | null;
  /** The last moment before anything went wrong in this run, or null if nothing has. */
  readonly before: Moment | null;
  /** How the visitor's last run had come out when this one took its place. */
  readonly other: Ending | null;
  /** An earlier moment that the visitor looks at. Nothing can be done in it. */
  readonly past: Moment | null;
  /** What is shown is about to be replaced, so nothing can be done with it. */
  readonly loading: boolean;
  /** Something that has not been answered yet. */
  readonly asking: Action | null;
  readonly slow: boolean;
  /** An answer has only just appeared, so a press may still be meant for what was there before. */
  readonly settling: boolean;
  /** Why the simulated world did not allow the last thing. Nothing has happened then. */
  readonly obstacle: string | null;
  readonly problem: Problem | null;
  readonly notice: Notice | null;
}

const NOTHING: SandboxState = {
  run: null,
  now: null,
  options: null,
  choices: null,
  before: null,
  other: null,
  past: null,
  loading: false,
  asking: null,
  slow: false,
  settling: false,
  obstacle: null,
  problem: null,
  notice: null,
};

export interface SandboxMemory extends RunMemory {
  forget(): void;
}

/** Another tab has started a run for this browser in the meantime. */
class OtherRun extends Error {
  override name = 'OtherRun';
}

/** What to do next, from what there is. It is asked again after every answer, until there is nothing. */
interface Plan {
  readonly next: (now: Moment) => Action | null;
  readonly done: () => void;
}

/** Where an experiment is to happen, and what is to go wrong there. */
export interface Experiment {
  readonly point: Point;
  /** In the first handover of the lane, or in the second one. */
  readonly leg: 1 | 2;
  readonly failure: (now: Moment) => Action | null;
}

/**
 * What the visitor does with the scanners. It sends one action at a time and shows what the server says
 * afterwards. It never works out what a scanner answers, and counts nothing itself.
 *
 * The first action makes a run of the visitor's own, as a copy of the guided one before anything was
 * scanned in it. Until then that recorded moment is shown. So looking costs no run, and nothing that is
 * done here changes the guided story.
 */
export class Sandbox {
  private state = NOTHING;
  private readonly listeners = new Set<() => void>();
  private beginning: Start | null = null;
  private opening: Promise<void> | null = null;
  private lastAttempt: () => Promise<void> = () => this.open();
  private slowTimer: ReturnType<typeof setTimeout> | undefined;
  private settleTimer: ReturnType<typeof setTimeout> | undefined;
  private readonly moments = new Map<number, Moment>();
  /** Changes with the run. Answers that belong to an earlier one are ignored. */
  private epoch = 0;
  /** Changes with every moment that is asked for. Only the last one may appear. */
  private glance = 0;

  constructor(
    private readonly api: SimulatorApi,
    private readonly memory: SandboxMemory,
    private readonly start: () => Promise<Start>,
  ) {}

  readonly getState = (): SandboxState => this.state;

  readonly subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  /** Shows the run that this browser has, or the moment from which one can start. */
  open(): Promise<void> {
    if (this.state.run !== null) {
      return Promise.resolve();
    }
    this.opening ??= this.attempt(() => this.load(null)).finally(() => {
      this.opening = null;
    });
    return this.opening;
  }

  private load(notice: Notice | null): Promise<void> {
    return this.replacing(async (epoch) => {
      const instead = await this.resume(epoch, notice);
      if (instead === null || epoch !== this.epoch) {
        return;
      }
      this.beginning = await this.start();
      if (epoch === this.epoch) {
        this.set({ now: atStart(this.beginning), notice: instead.notice });
      }
    });
  }

  /**
   * For everything after which another run is shown. What was shown stays until there is something else,
   * so that nothing that has the focus goes away in between. Nothing can be done with it meanwhile.
   */
  private async replacing(work: (epoch: number) => Promise<void>): Promise<void> {
    clearTimeout(this.slowTimer);
    clearTimeout(this.settleTimer);
    this.moments.clear();
    this.glance++;
    const { run, now, options, choices, before, other } = this.state;
    this.set({ ...NOTHING, run, now, options, choices, before, other, loading: true });
    const epoch = ++this.epoch;
    try {
      await work(epoch);
    } catch (error) {
      if (epoch === this.epoch) {
        throw error;
      }
    } finally {
      if (epoch === this.epoch) {
        this.set({ loading: false });
      }
    }
  }

  /** Shows the run that this browser remembers. If there is none, the answer is what to say instead. */
  private async resume(
    epoch: number,
    notice: Notice | null,
  ): Promise<{ notice: Notice | null } | null> {
    const known = this.memory.read();
    if (known === null) {
      this.set({ run: null, options: null, before: null });
      return { notice };
    }
    try {
      const run = await this.api.describe(known);
      await this.show(run, epoch, notice);
      if (run.status === 'BROKEN' && epoch === this.epoch) {
        this.set({ problem: { kind: 'broken' } });
      }
      return null;
    } catch (error) {
      // Without an answer the run may still be there, so it must not be given up.
      if (!isGone(error)) {
        throw error;
      }
      if (epoch === this.epoch) {
        this.memory.forget();
        this.set({ run: null, options: null, before: null });
      }
      return { notice: error.code === 'RUN_EXPIRED' ? 'expired' : notice };
    }
  }

  /** Makes the visitor's own run without doing anything in it, for whoever wants to see all of it. */
  begin(): Promise<void> {
    if (!this.isFree() || this.state.run !== null) {
      return Promise.resolve();
    }
    return this.attempt(async () => {
      const { epoch } = this;
      const run = this.state.run ?? (await this.makeRun(epoch));
      if (run !== null) {
        await this.show(run, epoch, null);
      }
    });
  }

  /** Carries out one action. Whatever is pressed meanwhile, it happens once. */
  act(action: Action): Promise<void> {
    if (!this.isFree() || this.state.past !== null) {
      return Promise.resolve();
    }
    let left: Action | null = action;
    return this.carryOut({
      next: () => left,
      done: () => {
        left = null;
      },
    });
  }

  /**
   * Starts again, takes the ordinary steps to a point, and lets something go wrong there. Each of them is
   * an action of its own, which the server carries out and the history shows.
   */
  experiment({ point, leg, failure }: Experiment): Promise<void> {
    if (!this.isFree()) {
      return Promise.resolve();
    }
    let fresh = false;
    let arrived = false;
    let over = false;
    const plan: Plan = {
      next: (now) => {
        const step = arrived ? null : towards(now, point, leg);
        arrived ||= step === null;
        return step ?? (over ? null : failure(now));
      },
      done: () => {
        over = arrived;
      },
    };
    return this.attempt(async () => {
      if (!fresh && this.state.now?.events.length !== 0) {
        await this.backToStart();
      }
      fresh = true;
      await this.follow(plan);
    });
  }

  private isFree(): boolean {
    const { now, loading, asking, settling, problem } = this.state;
    return now !== null && !loading && asking === null && !settling && problem === null;
  }

  private carryOut(plan: Plan): Promise<void> {
    return this.attempt(() => this.follow(plan));
  }

  /**
   * The ID of a command follows from the step and the action. A second attempt after a lost answer is the
   * same command, which the server carries out once. If another tab was quicker, the server refuses it.
   */
  private async follow(plan: Plan): Promise<void> {
    const { epoch } = this;
    this.set({ obstacle: null });
    try {
      for (;;) {
        const { now } = this.state;
        const action = now && plan.next(now);
        if (action === null) {
          return;
        }
        this.ask(action);
        const run = this.state.run ?? (await this.makeRun(epoch));
        if (run === null) {
          return;
        }
        const answer = await this.api.act(run.id, idOf(run.step, action), run.step, action);
        if (epoch !== this.epoch) {
          return;
        }
        await this.show(answer.run, epoch, null);
        plan.done();
      }
    } catch (error) {
      // What became of a run that was given up concerns nobody any more.
      if (epoch === this.epoch) {
        throw error;
      }
    } finally {
      if (epoch === this.epoch) {
        this.ask(null);
      }
    }
  }

  /** Copies the guided run at the moment that is on the screen. Null if nobody waits for it any more. */
  private makeRun(epoch: number): Promise<RunView | null> {
    return this.memory.exclusively(async () => {
      if (this.memory.read() !== null) {
        throw new OtherRun();
      }
      const run = await this.withRoom(() => this.copy());
      this.memory.answered();
      if (epoch !== this.epoch) {
        this.discard(run.id);
        return null;
      }
      this.memory.write(run.id);
      this.set({ run });
      return run;
    });
  }

  private async copy(): Promise<RunView> {
    this.beginning ??= await this.start();
    const branch = ({ run, step }: Start) => this.api.branch(run, step, this.memory.request());
    try {
      return await branch(this.beginning);
    } catch (error) {
      if (isGone(error)) {
        // The guided run was not used for too long. Another one begins in the same way.
        this.beginning = await this.start();
      } else if (error instanceof Refusal && error.code === 'COMMAND_ID_CONFLICT') {
        // An unanswered request from before was about another guided run, and is of no use any more.
        this.memory.answered();
      } else {
        throw error;
      }
      return branch(this.beginning);
    }
  }

  /**
   * A session may have a few runs only. If there is no place left, runs of the visitor that no page shows
   * any more are cleared away. This happens while no other tab can be making one.
   */
  private async withRoom(make: () => Promise<RunView>): Promise<RunView> {
    try {
      return await make();
    } catch (error) {
      if (!(error instanceof Refusal && error.reason === 'TOO_MANY_RUNS_IN_SESSION')) {
        throw error;
      }
      const shown = this.memory.read();
      const lost = (await this.api.list()).filter(
        ({ id, mode }) => mode === 'SANDBOX' && id !== shown,
      );
      if (lost.length === 0) {
        throw error;
      }
      await Promise.all(lost.map(({ id }) => this.api.remove(id).catch(ignore)));
      return make();
    }
  }

  /** The view, the events and the options are all of one step, so they belong together. */
  private async show(run: RunView, epoch: number, notice: Notice | null): Promise<void> {
    const [now, { options, choices }] = await Promise.all([
      this.momentOf(run, run.step),
      this.api.actions(run.id),
    ]);
    const failure = firstFailure(now.events);
    const before = failure === null ? null : await this.momentOf(run, failure.step - 1);
    if (epoch !== this.epoch) {
      return;
    }
    this.set({
      run,
      now,
      options,
      choices,
      before,
      past: null,
      notice,
      obstacle: null,
      problem: null,
      settling: true,
    });
    clearTimeout(this.settleTimer);
    this.settleTimer = setTimeout(() => {
      this.set({ settling: false });
    }, MILLIS_TO_SETTLE);
  }

  private async momentOf(run: RunView, step: number): Promise<Moment> {
    const known = this.moments.get(step);
    if (known !== undefined) {
      return known;
    }
    const { epoch } = this;
    const [view, events] = await Promise.all([
      this.api.observer(run.id, step),
      this.api.trace(run.id, step),
    ]);
    const copied = run.origin?.step ?? 0;
    const moment = { step, view, events: events.filter((event) => event.step > copied) };
    if (epoch === this.epoch) {
      this.moments.set(step, moment);
    }
    return moment;
  }

  /** Looks at an earlier step of the run. Nothing is carried out, and the present stays as it is. */
  look(step: number): Promise<void> {
    const { run } = this.state;
    if (run === null || this.state.asking !== null || this.state.loading) {
      return Promise.resolve();
    }
    const glance = ++this.glance;
    if (step >= run.step) {
      this.set({ past: null });
      return Promise.resolve();
    }
    return this.attempt(async () => {
      const past = await this.momentOf(run, Math.max(step, run.origin?.step ?? 0));
      if (glance === this.glance) {
        this.set({ past, obstacle: null });
      }
    });
  }

  /** Every action of the visitor's own so far, as the server has recorded it. */
  readonly done = async (): Promise<readonly Done[] | null> => {
    const { run } = this.state;
    if (run === null) {
      return [];
    }
    try {
      return (await this.api.steps(run.id)).filter(({ step }) => step > (run.origin?.step ?? 0));
    } catch {
      return null;
    }
  };

  /** Lets the server do all of it again with new scanners and new keys. Null if there is no answer. */
  readonly replay = async (): Promise<ReplayView | null> => {
    const { run } = this.state;
    try {
      return run && (await this.api.replay(run.id));
    } catch {
      return null;
    }
  };

  /** The signed records of one party at a step, read and checked by the server. */
  readonly signed = async (of: string, step: number): Promise<readonly SignedRecord[] | null> => {
    const run = this.state.run?.id ?? this.beginning?.run;
    try {
      return run === undefined ? null : await this.api.records(run, of, step);
    } catch {
      return null;
    }
  };

  /** Keeps how the present run has come out, before another one takes its place. */
  private async ending(): Promise<Ending | null> {
    const { now, other } = this.state;
    const done = now !== null && now.events.length > 0 ? await this.done() : null;
    return now !== null && done !== null ? { done, moment: now } : other;
  }

  /** What a scanner or the server has at a step, in its own words and not in the observer's. */
  readonly records = async (
    of: string,
    step: number,
  ): Promise<ScannerView | ServerView | null> => {
    const run = this.state.run?.id ?? this.beginning?.run;
    if (run === undefined) {
      return null;
    }
    try {
      return await (of === 'server'
        ? this.api.server(run, step)
        : this.api.scanner(run, of, step, step));
    } catch {
      return null; // The page itself will say so with the next action.
    }
  };

  /** Goes on differently from the step that is looked at, in a copy that ends there. */
  goOnFromHere(): Promise<void> {
    const { run, past } = this.state;
    if (run === null || past === null || !this.isFree()) {
      return Promise.resolve();
    }
    return this.attempt(async () => {
      await this.replacing(async (epoch) => {
        const other = await this.ending();
        await this.memory.exclusively(async () => {
          const copy = await this.withRoom(() =>
            this.api.branch(run.id, past.step, this.memory.request()),
          );
          this.memory.answered();
          this.memory.write(copy.id);
          this.discard(run.id);
          await this.show(copy, epoch, null);
          this.keep(other, epoch);
        });
      });
    });
  }

  /** Back to the moment before the first scan, in a new run that takes the place of the old one. */
  restart(): Promise<void> {
    return this.attempt(() => this.backToStart());
  }

  private async backToStart(): Promise<void> {
    const old = this.memory.read();
    if (old === null) {
      return this.load(null);
    }
    try {
      await this.replacing(async (epoch) => {
        const other = await this.ending();
        await this.memory.exclusively(async () => {
          const run = await this.api.reset(old, this.memory.request());
          this.memory.answered();
          this.memory.write(run.id);
          await this.show(run, epoch, null);
          this.keep(other, epoch);
        });
      });
    } catch (error) {
      if (!isGone(error)) {
        throw error;
      }
      this.memory.answered();
      this.memory.forget();
      await this.load(null);
    }
  }

  private keep(other: Ending | null, epoch: number): void {
    if (epoch === this.epoch) {
      this.set({ other });
    }
  }

  /** If this fails, the server removes the run itself after a while. */
  private discard(run: string): void {
    this.api.remove(run).catch(ignore);
  }

  /** Another tab has begun a run, or has replaced the one that both were showing. */
  followOtherTab(run: string | null): void {
    const mine = this.state.run?.id ?? null;
    if (run !== mine) {
      void this.attempt(() => this.load(mine === null ? 'moved-on' : 'replaced'));
    }
  }

  retry(): Promise<void> {
    this.set({ problem: null });
    return this.attempt(this.lastAttempt);
  }

  dismissNotice(): void {
    this.set({ notice: null });
  }

  private ask(asking: Action | null): void {
    clearTimeout(this.slowTimer);
    this.set({ asking, slow: false });
    if (asking !== null) {
      this.slowTimer = setTimeout(() => {
        this.set({ slow: true });
      }, MILLIS_UNTIL_SLOW);
    }
  }

  /** Turns a failure into something that the visitor can act on, and remembers what to repeat. */
  private async attempt(work: () => Promise<void>): Promise<void> {
    this.lastAttempt = work;
    try {
      await work();
    } catch (error) {
      const code = error instanceof Refusal ? error.code : null;
      if (error instanceof OtherRun || code === 'STALE_COMMAND' || code === 'COMMAND_ID_CONFLICT') {
        // The run is not where this page thought it was. The server knows, so ask it again.
        await this.attempt(() => this.load('moved-on'));
      } else if (error instanceof Refusal && code === 'ACTION_NOT_POSSIBLE') {
        this.set({ obstacle: error.reason });
      } else {
        this.fail(error);
      }
    }
  }

  private fail(error: unknown): void {
    if (error instanceof NoStart) {
      this.set({ problem: error.problem });
    } else if (error instanceof NoAnswer) {
      this.set({ problem: { kind: 'unreachable' } });
    } else if (error instanceof Refusal) {
      this.set({ problem: { kind: problemOf(error) } });
    } else {
      throw error;
    }
  }

  private set(change: Partial<SandboxState>): void {
    this.state = { ...this.state, ...change };
    this.listeners.forEach((listener) => {
      listener();
    });
  }
}

const ignore = () => undefined;

const atStart = ({ view, step }: Start): Moment => ({ step, view, events: [] });

/** Different for everything that can be done at one step, and the same for the same thing. */
function idOf(step: number, { type, ...fields }: Action): string {
  return [`step-${step}`, type, ...Object.values(fields)].join('-').replace(/[^A-Za-z0-9-]/g, '');
}

function problemOf(refusal: Refusal): Problem['kind'] {
  const { code, reason } = refusal;
  if (isGone(refusal)) {
    return 'ended';
  }
  if (code === 'LIMIT_REACHED') {
    // Too many runs has a reason of its own. Without one it is about the steps of this run.
    return reason === null ? 'full' : 'busy';
  }
  return 'broken';
}

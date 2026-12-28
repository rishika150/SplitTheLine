import { NoAnswer, Refusal, type SimulatorApi } from '../api/client.ts';
import type { ObserverView, RunView, TraceEntry } from '../api/types.ts';
import {
  NoStart,
  type Notice,
  type Problem,
  type RunMemory,
  type Start,
  isGone,
} from '../story/store.ts';

/** The ticket that the visitor has in hand. */
export const TICKET = 145;
/** Another press within this time was meant for what was there before. */
const MILLIS_TO_SETTLE = 400;
/** After this long without an answer, the page says what it is waiting for. */
const MILLIS_UNTIL_SLOW = 400;

export type ScannerName = 'A' | 'E';

export interface Shown {
  /** Exactly as the server gives it. */
  readonly view: ObserverView;
  /** The scans of the visitor's own run, in the order in which the scanners answered them. */
  readonly scans: readonly TraceEntry[];
}

export interface SandboxState {
  /** The visitor's own run. There is none before the first scan. */
  readonly run: RunView | null;
  readonly shown: Shown | null;
  /** What is shown is about to be replaced, so nothing can be done with it. */
  readonly loading: boolean;
  /** The scanner that has been shown the ticket and has not answered yet. */
  readonly asking: ScannerName | null;
  readonly slow: boolean;
  /** An answer has only just appeared, so a press may still be meant for what was there before. */
  readonly settling: boolean;
  readonly problem: Problem | null;
  readonly notice: Notice | null;
}

const NOTHING: SandboxState = {
  run: null,
  shown: null,
  loading: false,
  asking: null,
  slow: false,
  settling: false,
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

/**
 * What the visitor does with the scanners. It sends one action at a time and shows what the server says
 * afterwards. It never works out what a scanner answers, and counts nothing itself.
 *
 * The first scan makes a run of the visitor's own, as a copy of the guided one before anything was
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
  /** Changes with the run. Answers that belong to an earlier one are ignored. */
  private epoch = 0;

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

  private async load(notice: Notice | null): Promise<void> {
    const epoch = this.startOver();
    this.set({ loading: true });
    try {
      const instead = await this.resume(epoch, notice);
      if (instead === null || epoch !== this.epoch) {
        return;
      }
      this.beginning = await this.start();
      if (epoch === this.epoch) {
        this.set({ shown: atStart(this.beginning), notice: instead.notice });
      }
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
      }
      return { notice: error.code === 'RUN_EXPIRED' ? 'expired' : notice };
    }
  }

  /** Shows the ticket to a scanner. Whatever is pressed meanwhile, this happens once. */
  scan(scanner: ScannerName): Promise<void> {
    const { shown, loading, asking, settling, problem } = this.state;
    if (shown === null || loading || asking !== null || settling || problem !== null) {
      return Promise.resolve();
    }
    return this.attempt(() => this.carryOut(scanner));
  }

  /**
   * The ID of the command follows from the step and the scan. A second attempt after a lost answer is the
   * same command, which the server carries out once. If another tab was quicker, the server refuses it.
   */
  private async carryOut(scanner: ScannerName): Promise<void> {
    const { epoch } = this;
    this.ask(scanner);
    try {
      const run = this.state.run ?? (await this.makeRun(epoch));
      if (run === null) {
        return;
      }
      const answer = await this.api.scan(
        run.id,
        `scan-at-${run.step}-${scanner}-${TICKET}`,
        run.step,
        { scanner, ticket: TICKET },
      );
      if (epoch === this.epoch) {
        await this.show(answer.run, epoch, null);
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
      const run = await this.copy();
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

  /** The view and the events are both of one step, so they belong together. */
  private async show(run: RunView, epoch: number, notice: Notice | null): Promise<void> {
    const [view, events] = await Promise.all([
      this.api.observer(run.id, run.step),
      this.api.trace(run.id, 'observer', run.step),
    ]);
    if (epoch !== this.epoch) {
      return;
    }
    const scans = events.filter(({ kind }) => kind.startsWith('SCAN_'));
    this.set({ run, shown: { view, scans }, notice, problem: null, settling: true });
    clearTimeout(this.settleTimer);
    this.settleTimer = setTimeout(() => {
      this.set({ settling: false });
    }, MILLIS_TO_SETTLE);
  }

  /** Back to the moment before the first scan. The run is given up, and its place becomes free. */
  restart(): Promise<void> {
    const old = this.state.run?.id ?? this.memory.read();
    this.memory.forget();
    if (old !== null) {
      this.discard(old);
    }
    this.set({ shown: this.beginning && atStart(this.beginning) });
    return this.attempt(() => this.load(null));
  }

  /** If this fails, the server removes the run itself after a while. */
  private discard(run: string): void {
    this.api.remove(run).catch(() => undefined);
  }

  /** Another tab has begun a run, or has given up the one that both were showing. */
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

  private startOver(): number {
    clearTimeout(this.slowTimer);
    clearTimeout(this.settleTimer);
    // What was shown stays until there is something else to show.
    this.set({ ...NOTHING, shown: this.state.shown });
    return ++this.epoch;
  }

  private ask(asking: ScannerName | null): void {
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

const atStart = ({ view }: Start): Shown => ({ view, scans: [] });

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

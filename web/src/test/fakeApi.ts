import { NoAnswer, Refusal, type SimulatorApi } from '../api/client.ts';
import type { RunView, TraceEntry } from '../api/types.ts';
import type { RunMemory } from '../story/store.ts';
import { examples } from './examples.ts';

export const LAST = 9;
/** The steps at which the milestones of a real run end. */
export const ENDS = [3, 6, 8, 9, 10, 11, 16, 17, 31];

const event = { step: 10, scanner: 'E', other: 'A', group: 'Blue 02', message: 'm3', journalSequence: null };
/** How the server records at step 10 that the receipt is lost. */
const LOSS: readonly TraceEntry[] = [
  { ...event, sequence: 1, kind: 'MESSAGE_PRESENTED', reason: 'RECEIPT', ticket: null, outcome: null },
  { ...event, sequence: 2, kind: 'MESSAGE_DROPPED', reason: 'RECEIPT', ticket: null, outcome: null },
];

/**
 * Behaves like the server as far as commands, steps and runs are concerned. What scanners do is taken
 * from recorded responses, and is not the subject of tests that use this.
 */
export class FakeServer implements SimulatorApi {
  readonly calls: string[] = [];
  readonly runs = new Map<string, { milestone: number; done: Set<string> }>();
  /** Makes the next matching call fail, or wait until it is let go. */
  private readonly faults: { match: string; fault: 'lost-request' | 'lost-answer' | Error }[] = [];
  private readonly gates: { match: string; opened: Promise<void> }[] = [];
  unmetAt: number | null = null;

  fail(match: string, fault: 'lost-request' | 'lost-answer' | Error): void {
    this.faults.push({ match, fault });
  }

  hold(match: string): () => void {
    let open: () => void = () => undefined;
    this.gates.push({
      match,
      opened: new Promise((resolve) => {
        open = resolve;
      }),
    });
    return open;
  }

  count(match: string): number {
    return this.calls.filter((call) => call.startsWith(match)).length;
  }

  private async answer<T>(call: string, work: () => T): Promise<T> {
    this.calls.push(call);
    const gate = this.gates.findIndex(({ match }) => call.startsWith(match));
    const [held] = gate < 0 ? [] : this.gates.splice(gate, 1);
    const index = this.faults.findIndex(({ match }) => call.startsWith(match));
    const [failing] = index < 0 ? [] : this.faults.splice(index, 1);
    if (failing?.fault === 'lost-request') {
      throw new NoAnswer('injected');
    }
    if (failing?.fault instanceof Error) {
      throw failing.fault;
    }
    const result = work();
    await held?.opened;
    if (failing !== undefined) {
      throw new NoAnswer('injected');
    }
    return result;
  }

  private find(id: string) {
    const run = this.runs.get(id);
    if (run === undefined) {
      throw new Refusal('UNKNOWN_RUN', null);
    }
    return run;
  }

  private view(id: string, milestone = this.find(id).milestone): RunView {
    const failed = this.unmetAt !== null && milestone >= this.unmetAt;
    return {
      ...examples.created,
      id,
      milestone,
      step: ENDS[milestone - 1] ?? 0,
      status: failed ? 'SCENARIO_FAILED' : milestone === LAST ? 'COMPLETED' : 'ACTIVE',
    };
  }

  private make(): RunView {
    const id = `run-${this.calls.length}`;
    this.runs.set(id, { milestone: 0, done: new Set() });
    return this.view(id);
  }

  create = () => this.answer('create', () => this.make());

  reset = (id: string) =>
    this.answer(`reset ${id}`, () => {
      this.find(id);
      this.runs.delete(id);
      return this.make();
    });

  describe = (id: string) => this.answer(`describe ${id}`, () => this.view(id));

  advance = (id: string, commandId: string, expectedStep: number) =>
    this.answer(`advance ${id} ${commandId}`, () => {
      const run = this.find(id);
      const milestone = Number(commandId.replace('milestone-', ''));
      if (!run.done.has(commandId)) {
        if (expectedStep !== (ENDS[run.milestone - 1] ?? 0)) {
          throw new Refusal('STALE_COMMAND', null);
        }
        run.done.add(commandId);
        run.milestone = milestone;
      }
      return { commandId, fromStep: expectedStep, run: this.view(id, milestone) };
    });

  observer = (id: string, step: number) =>
    this.answer(`observer ${step}`, () => {
      this.find(id);
      const guide = examples.completed.guide;
      return {
        ...(step >= 31 ? examples.completed : examples.observer),
        step,
        guide: guide && {
          ...guide,
          milestones: guide.milestones.map((milestone) => {
            const reached = (milestone.step ?? 0) <= step;
            const results = milestone.results.map((result) =>
              milestone.number === this.unmetAt ? { ...result, met: false, actual: 'x' } : result,
            );
            return {
              ...milestone,
              step: reached ? milestone.step : null,
              results: reached ? results : [],
            };
          }),
        },
      };
    });

  trace = (_: string, perspective: string, step: number) =>
    this.answer(`trace ${perspective} ${step}`, () =>
      step < 10 || perspective === 'server' ? [] : LOSS,
    );


  scanner = (_: string, name: string, step: number) =>
    this.answer(`scanner ${name} ${step}`, () => ({
      ...(name === 'A' ? examples.scannerA : examples.scannerE),
      step,
    }));

  server = (_: string, step: number) =>
    this.answer(`server ${step}`, () => ({ ...examples.server, step }));
}

/** What tabs of one browser share. */
export function sharedMemory(): RunMemory & { stored: string | null } {
  let queue: Promise<unknown> = Promise.resolve();
  return {
    stored: null,
    read() {
      return this.stored;
    },
    write(run) {
      this.stored = run;
    },
    exclusively(work) {
      const turn = queue.then(work, work);
      queue = turn.catch(() => undefined);
      return turn;
    },
  };
}

import { NoAnswer, Refusal, type SimulatorApi } from '../api/client.ts';
import type { ObserverView, RunView, TraceEntry } from '../api/types.ts';
import type { SandboxMemory } from '../sandbox/store.ts';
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

/** What a real run has before the first scan, and after some of 145. */
function boardAt(scans: readonly TraceEntry[]): Pick<ObserverView, 'scanners' | 'groups' | 'totals'> {
  const { scanners, groups, totals } = examples.observer;
  const used = scans.some(({ kind }) => kind === 'SCAN_ADMITTED') ? [145] : [];
  return {
    scanners: scanners.map((scanner) => ({
      ...scanner,
      groups:
        scanner.name === 'E'
          ? []
          : scanner.groups.map((group) =>
              group.label === 'Blue 02' ? { ...group, status: 'ACTIVE', usedTickets: used } : group,
            ),
    })),
    groups: groups.map((group) =>
      group.label === 'Blue 02'
        ? { ...group, state: 'HELD', holder: 'A', admittedTickets: used }
        : group,
    ),
    totals: { ...totals, admitted: used.length, rejected: scans.length - used.length, transfers: 0 },
  };
}

/** As recorded at a real server in e2e/sandbox.spec.ts. Here it only gives the store something to show. */
function answerTo(scanner: string, step: number, before: readonly TraceEntry[]): TraceEntry {
  const first = !before.some(({ kind }) => kind === 'SCAN_ADMITTED');
  const outcome = scanner === 'E' ? 'WRONG_GROUP' : first ? 'ADMITTED' : 'ALREADY_ADMITTED';
  return {
    sequence: 10 + step,
    step,
    kind: outcome === 'ADMITTED' ? 'SCAN_ADMITTED' : 'SCAN_REJECTED',
    scanner,
    group: 'Blue 02',
    ticket: 145,
    message: null,
    other: null,
    outcome,
    reason: null,
    journalSequence: outcome === 'ADMITTED' ? 3 : null,
  };
}

/**
 * Behaves like the server as far as commands, steps and runs are concerned. What scanners do is taken
 * from recorded responses, and is not the subject of tests that use this.
 */
export class FakeServer implements SimulatorApi {
  readonly calls: string[] = [];
  readonly runs = new Map<string, { milestone: number; done: Set<string> }>();
  readonly sandboxes = new Map<string, { scans: TraceEntry[]; done: Map<string, string> }>();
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

  private sandboxAt(id: string, step: number): RunView {
    return { ...examples.created, id, mode: 'SANDBOX', milestone: null, milestones: null, step };
  }

  private sandbox(id: string) {
    const run = this.sandboxes.get(id);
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

  /** The same request gets the same run, as long as it is there. */
  private readonly requested = new Map<string, { about: string; run: string }>();

  private once(requestId: string, about: string, make: () => RunView): RunView {
    const earlier = this.requested.get(requestId);
    if (earlier !== undefined && (this.runs.has(earlier.run) || this.sandboxes.has(earlier.run))) {
      if (earlier.about !== about) {
        throw new Refusal('COMMAND_ID_CONFLICT', null);
      }
      return this.lookAt(earlier.run);
    }
    const made = make();
    this.requested.set(requestId, { about, run: made.id });
    return made;
  }

  private lookAt(id: string): RunView {
    const own = this.sandboxes.get(id);
    return own === undefined ? this.view(id) : this.sandboxAt(id, 3 + own.scans.length);
  }

  private make(): RunView {
    const id = `run-${this.calls.length}`;
    this.runs.set(id, { milestone: 0, done: new Set() });
    return this.view(id);
  }

  create = (requestId: string) =>
    this.answer('create', () => this.once(requestId, 'create', () => this.make()));

  reset = (id: string, requestId: string) =>
    this.answer(`reset ${id}`, () =>
      this.once(requestId, `reset ${id}`, () => {
        this.find(id);
        this.runs.delete(id);
        return this.make();
      }),
    );

  describe = (id: string) =>
    this.answer(`describe ${id}`, () => this.lookAt(id));

  branch = (id: string, step: number, requestId: string) =>
    this.answer(`branch ${id} ${step}`, () =>
      this.once(requestId, `branch ${id} ${step}`, () => {
        this.find(id);
        const own = `own-${this.calls.length}`;
        this.sandboxes.set(own, { scans: [], done: new Map() });
        return this.sandboxAt(own, step);
      }),
    );

  scan = (
    id: string,
    commandId: string,
    expectedStep: number,
    { scanner }: { readonly scanner: string },
  ) =>
    this.answer(`scan ${id} ${commandId}`, () => {
      const run = this.sandbox(id);
      const known = run.done.get(commandId);
      if (known === undefined) {
        if (expectedStep !== 3 + run.scans.length) {
          throw new Refusal('STALE_COMMAND', null);
        }
        run.scans.push(answerTo(scanner, expectedStep + 1, run.scans));
        run.done.set(commandId, scanner);
      }
      return { commandId, fromStep: expectedStep, run: this.sandboxAt(id, expectedStep + 1) };
    });

  remove = (id: string) =>
    this.answer(`remove ${id}`, () => {
      this.sandbox(id);
      this.sandboxes.delete(id);
    });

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
      const own = this.sandboxes.get(id);
      if (own !== undefined) {
        const scans = own.scans.filter((scan) => scan.step <= step);
        return { ...examples.observer, ...boardAt(scans), step, guide: null };
      }
      this.find(id);
      const guide = examples.completed.guide;
      return {
        ...(step >= 31 ? examples.completed : examples.observer),
        ...(step <= 3 && boardAt([])),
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

  trace = (id: string, step: number) =>
    this.answer(`trace observer ${step}`, () => {
      const own = this.sandboxes.get(id);
      if (own !== undefined) {
        return own.scans.filter((scan) => scan.step <= step);
      }
      return step < 10 ? [] : LOSS;
    });

  steps = (id: string) =>
    this.answer(`steps ${id}`, () => {
      const empty = { scanner: null, ticket: null, group: null, from: null, message: null, to: null };
      return Array.from({ length: 31 }, (_, index) => ({
        step: index + 1,
        // The first upload of the real story is its 26th action.
        action: { ...empty, type: index + 1 >= 26 ? 'UPLOAD' : 'SCAN', actions: null },
      }));
    });

  serverEvents = (id: string, step: number, since: number) =>
    this.answer(`server events ${id} ${step} ${since}`, () => []);


  scanner = (_: string, name: string, step: number) =>
    this.answer(`scanner ${name} ${step}`, () => ({
      ...(name === 'A' ? examples.scannerA : examples.scannerE),
      recent: 0,
    }));

  server = (_: string, step: number) =>
    this.answer(`server ${step}`, () => examples.server);
}

let requests = 0;

/** What tabs of one browser share. */
export function sharedMemory(): RunMemory & SandboxMemory & { stored: string | null } {
  let queue: Promise<unknown> = Promise.resolve();
  let pending: string | null = null;
  return {
    stored: null,
    request: () => (pending ??= `request-${++requests}`),
    answered: () => {
      pending = null;
    },
    read() {
      return this.stored;
    },
    write(run) {
      this.stored = run;
    },
    forget() {
      this.stored = null;
    },
    exclusively(work) {
      const turn = queue.then(work, work);
      queue = turn.catch(() => undefined);
      return turn;
    },
  };
}

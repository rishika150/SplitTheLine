import { type Action, NoAnswer, Refusal, type SimulatorApi } from '../api/client.ts';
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

/** What a real run has before the first scan, and after some of 145 and some failures. */
function boardAt(events: readonly TraceEntry[]): Partial<ObserverView> {
  const { scanners, groups, totals } = examples.observer;
  const used = events.some(({ kind }) => kind === 'SCAN_ADMITTED') ? [145] : [];
  const scans = events.filter(({ kind }) => kind.startsWith('SCAN_'));
  const lost = (name: string) =>
    events.some(({ kind, scanner }) => kind === 'SCANNER_LOST' && scanner === name);
  return {
    messages: [],
    scanners: scanners.map((scanner) => ({
      ...scanner,
      power: lost(scanner.name) ? 'LOST' : 'RUNNING',
      groups:
        scanner.name === 'E'
          ? []
          : scanner.groups.map((group) =>
              group.label === 'Blue 02' ? { ...group, status: 'ACTIVE', usedTickets: used } : group,
            ),
    })),
    groups: groups.map((group) =>
      group.label === 'Blue 02'
        ? {
            ...group,
            state: 'HELD',
            holder: 'A',
            admittedTickets: used,
            path: ['A'],
            movesLeft: 2,
            ...(lost('A') && { availability: 'STOPPED', cause: 'HOLDER_LOST' }),
          }
        : group,
    ),
    totals: { ...totals, admitted: used.length, rejected: scans.length - used.length, transfers: 0 },
  };
}

const KINDS: Readonly<Record<string, string>> = {
  RESTART: 'SCANNER_RESTARTED',
  LOSE: 'SCANNER_LOST',
};

/** As recorded at a real server in e2e/sandbox.spec.ts. Here it only gives the store something to show. */
function answerTo(action: Action, step: number, before: readonly TraceEntry[]): TraceEntry {
  const { type, scanner = null, ticket = null } = action;
  const first = !before.some(({ kind }) => kind === 'SCAN_ADMITTED');
  const outcome =
    type !== 'SCAN' ? null : scanner === 'E' ? 'WRONG_GROUP' : first ? 'ADMITTED' : 'ALREADY_ADMITTED';
  return {
    sequence: 10 + step,
    step,
    kind: KINDS[type] ?? (outcome === 'ADMITTED' ? 'SCAN_ADMITTED' : 'SCAN_REJECTED'),
    scanner,
    group: 'Blue 02',
    ticket,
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
  readonly sandboxes = new Map<
    string,
    { origin: RunView['origin']; from: number; events: TraceEntry[]; done: Set<string> }
  >();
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
    const origin = this.sandboxes.get(id)?.origin ?? null;
    return {
      ...examples.created,
      id,
      mode: 'SANDBOX',
      milestone: null,
      milestones: null,
      origin,
      step,
    };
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
    return own === undefined ? this.view(id) : this.sandboxAt(id, own.from + own.events.length);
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
        const own = this.sandboxes.get(id);
        if (own !== undefined) {
          this.sandboxes.delete(id);
          return this.makeSandbox(own.origin, own.origin?.step ?? 1, []);
        }
        this.find(id);
        this.runs.delete(id);
        return this.make();
      }),
    );

  private makeSandbox(origin: RunView['origin'], from: number, events: TraceEntry[]): RunView {
    const id = `own-${this.calls.length}`;
    this.sandboxes.set(id, { origin, from, events, done: new Set() });
    return this.lookAt(id);
  }

  describe = (id: string) =>
    this.answer(`describe ${id}`, () => this.lookAt(id));

  /** Set by a test that wants to see what happens when the session has no place left. */
  full = false;

  branch = (id: string, step: number, requestId: string) =>
    this.answer(`branch ${id} ${step}`, () =>
      this.once(requestId, `branch ${id} ${step}`, () => {
        if (this.full && this.sandboxes.size > 0) {
          throw new Refusal('LIMIT_REACHED', 'TOO_MANY_RUNS_IN_SESSION');
        }
        const own = this.sandboxes.get(id);
        if (own !== undefined) {
          const events = own.events.filter((event) => event.step <= step);
          return this.makeSandbox(own.origin, own.from, events);
        }
        this.find(id);
        return this.makeSandbox({ run: id, step }, step, []);
      }),
    );

  act = (id: string, commandId: string, expectedStep: number, action: Action) =>
    this.answer(`act ${id} ${commandId}`, () => {
      const run = this.sandbox(id);
      if (!run.done.has(commandId)) {
        if (expectedStep !== run.from + run.events.length) {
          throw new Refusal('STALE_COMMAND', null);
        }
        if (action.type === 'POWER_ON') {
          throw new Refusal('ACTION_NOT_POSSIBLE', 'SCANNER_RUNNING');
        }
        run.events.push(answerTo(action, expectedStep + 1, run.events));
        run.done.add(commandId);
      }
      return { commandId, fromStep: expectedStep, run: this.sandboxAt(id, expectedStep + 1) };
    });

  actions = (id: string) =>
    this.answer(`actions ${id}`, () => {
      const { from, events } = this.sandbox(id);
      return {
        step: from + events.length,
        accepted: true,
        choices: examples.actions.choices,
        options: [],
      };
    });

  records = (id: string, perspective: string, step: number) =>
    this.answer(`records ${id} ${perspective} ${step}`, () => []);

  replay = (id: string) =>
    this.answer(`replay ${id}`, () => {
      const own = this.sandboxes.get(id);
      const events = own?.events.length ?? 0;
      return { equivalent: true, steps: events, events, differences: [] };
    });

  list = () =>
    this.answer('list', () => [...this.sandboxes.keys(), ...this.runs.keys()].map((id) => this.lookAt(id)));

  steps = (id: string) =>
    this.answer(`steps ${id}`, () => {
      const empty = {
        scanner: null,
        ticket: null,
        group: null,
        from: null,
        message: null,
        to: null,
        forgery: null,
      };
      const own = this.sandboxes.get(id);
      if (own !== undefined) {
        const action = { ...empty, actions: null };
        const before = Array.from({ length: own.from }, (_, index) => ({
          step: index + 1,
          action: { ...action, type: 'OPEN_EVENT' },
        }));
        return [
          ...before,
          ...own.events.map(({ step, kind, scanner, ticket }) => ({
            step,
            action: { ...action, type: ticket === null ? kind : 'SCAN', scanner, ticket },
          })),
        ];
      }
      return Array.from({ length: 31 }, (_, index) => ({
        step: index + 1,
        // The first upload of the real story is its 26th action.
        action: { ...empty, type: index + 1 >= 26 ? 'UPLOAD' : 'SCAN', actions: null },
      }));
    });

  serverEvents = (id: string, step: number, since: number) =>
    this.answer(`server events ${id} ${step} ${since}`, () => []);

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
        const events = own.events.filter((event) => event.step <= step);
        return { ...examples.observer, ...boardAt(events), step, guide: null };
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
        return own.events.filter((event) => event.step <= step);
      }
      return step < 10 ? [] : LOSS;
    });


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

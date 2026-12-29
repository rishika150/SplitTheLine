import { type Decoder, DecodeError } from './decode.ts';
import {
  type ActionView,
  type ActionsView,
  type CommandView,
  type LocalEntry,
  type ReplayView,
  type ObserverView,
  type RunView,
  type ScannerView,
  type ServerView,
  type SignedRecord,
  type TraceEntry,
  actionsView,
  apiError,
  commandView,
  localTraceView,
  observerView,
  recordsView,
  replayView,
  runView,
  runsView,
  scannerView,
  serverView,
  stepsView,
  traceView,
} from './types.ts';

const BASE = '/v1/demo/runs';
const TIMEOUT_MILLIS = 15_000;

/** The server has answered, and the answer is no. Nothing was carried out. */
export class Refusal extends Error {
  override name = 'Refusal';

  constructor(
    readonly code: string,
    readonly reason: string | null,
  ) {
    super(code);
  }
}

/** There is no answer that can be relied on. Whether a command was carried out is not known. */
export class NoAnswer extends Error {
  override name = 'NoAnswer';
}

/** An action with only the fields that it needs. */
export type Action = Pick<ActionView, 'type'> & Partial<ActionView>;

export interface SimulatorApi {
  /** The same request ID gives the same run, however often it is sent. So do the other two below. */
  create(requestId: string): Promise<RunView>;
  reset(run: string, requestId: string): Promise<RunView>;
  describe(run: string): Promise<RunView>;
  /** The same command ID with the same step is carried out once, however often it is sent. */
  advance(run: string, commandId: string, expectedStep: number): Promise<CommandView>;
  observer(run: string, step: number): Promise<ObserverView>;
  trace(run: string, step: number): Promise<readonly TraceEntry[]>;
  /** @param since the answer says how much of it is newer than this step */
  scanner(run: string, name: string, step: number, since: number): Promise<ScannerView>;
  server(run: string, step: number): Promise<ServerView>;
  /** What the server noticed after a step. */
  serverEvents(run: string, step: number, since: number): Promise<readonly LocalEntry[]>;
  /** Every action with its step. This is for the controls of the page, and for no perspective. */
  steps(run: string): Promise<readonly { step: number; action: ActionView }[]>;
  /** A new run in which the same actions as in another one, up to a step, have been carried out. */
  branch(run: string, step: number, requestId: string): Promise<RunView>;
  /** Carries out one action. That a scanner refuses something is an ordinary answer. */
  act(run: string, commandId: string, expectedStep: number, action: Action): Promise<CommandView>;
  /** What is possible now, and what stands in the way of the rest. */
  actions(run: string): Promise<ActionsView>;
  /** The signed records that a perspective has, read and checked again by the server. */
  records(run: string, perspective: string, step: number): Promise<readonly SignedRecord[]>;
  /** Does everything again with new scanners and new keys, and compares. The run stays as it is. */
  replay(run: string): Promise<ReplayView>;
  /** Everything that this browser has. */
  list(): Promise<readonly RunView[]>;
  remove(run: string): Promise<void>;
}

async function request<T>(
  decoder: Decoder<T>,
  path: string,
  method: 'GET' | 'POST' | 'DELETE' = 'GET',
  body?: object,
): Promise<T> {
  let response: Response;
  let content: unknown;
  try {
    response = await fetch(BASE + path, {
      method,
      credentials: 'same-origin',
      signal: AbortSignal.timeout(TIMEOUT_MILLIS),
      ...(body && {
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      }),
    });
    content = response.status === 204 ? null : await response.json();
  } catch (cause) {
    throw new NoAnswer('the simulator did not answer', { cause });
  }
  try {
    if (response.ok) {
      return decoder(content, 'response');
    }
    // A proxy in between may fail with something that is not one of the simulator's own answers.
    const error = apiError(content, 'error');
    throw new Refusal(error.code, error.reason);
  } catch (cause) {
    if (cause instanceof DecodeError) {
      throw new NoAnswer('the answer is not one of the simulator', { cause });
    }
    throw cause;
  }
}

const nothing: Decoder<void> = () => undefined;

const at = (run: string, path = '') => `/${encodeURIComponent(run)}${path}`;

export const simulatorApi: SimulatorApi = {
  create: (commandId) => request(runView, '', 'POST', { mode: 'GUIDED', commandId }),
  reset: (run, commandId) => request(runView, at(run, '/reset'), 'POST', { commandId }),
  describe: (run) => request(runView, at(run)),
  advance: (run, commandId, expectedStep) =>
    request(commandView, at(run, '/guide/advance'), 'POST', { commandId, expectedStep }),
  observer: (run, step) => request(observerView, at(run, `/views/observer?step=${step}`)),
  trace: async (run, step) =>
    (await request(traceView, at(run, `/trace?perspective=observer&step=${step}`))).events,
  scanner: (run, name, step, since) =>
    request(scannerView, at(run, `/views/${encodeURIComponent(name)}?step=${step}&since=${since}`)),
  serverEvents: async (run, step, since) => {
    const { events, recent } = await request(
      localTraceView,
      at(run, `/trace?perspective=server&step=${step}&since=${since}`),
    );
    return events.slice(events.length - recent);
  },
  steps: async (run) => (await request(stepsView, at(run, '/steps'))).steps,
  server: (run, step) => request(serverView, at(run, `/views/server?step=${step}`)),
  branch: (run, step, commandId) =>
    request(runView, '', 'POST', { mode: 'SANDBOX', from: { run, step }, commandId }),
  act: (run, commandId, expectedStep, action) =>
    request(commandView, at(run, '/commands'), 'POST', { commandId, expectedStep, action }),
  actions: (run) => request(actionsView, at(run, '/actions')),
  records: async (run, perspective, step) =>
    (
      await request(
        recordsView,
        at(run, `/records?perspective=${encodeURIComponent(perspective)}&step=${step}`),
      )
    ).records,
  replay: (run) => request(replayView, at(run, '/replay'), 'POST'),
  list: async () => (await request(runsView, '')).runs,
  remove: (run) => request(nothing, at(run), 'DELETE'),
};

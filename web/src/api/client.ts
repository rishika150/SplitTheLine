import { type Decoder, DecodeError } from './decode.ts';
import {
  type CommandView,
  type ObserverView,
  type RunView,
  type ScannerView,
  type ServerView,
  type TraceEntry,
  apiError,
  commandView,
  observerView,
  runView,
  scannerView,
  serverView,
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

export interface SimulatorApi {
  /** The same request ID gives the same run, however often it is sent. So do the other two below. */
  create(requestId: string): Promise<RunView>;
  reset(run: string, requestId: string): Promise<RunView>;
  describe(run: string): Promise<RunView>;
  /** The same command ID with the same step is carried out once, however often it is sent. */
  advance(run: string, commandId: string, expectedStep: number): Promise<CommandView>;
  observer(run: string, step: number): Promise<ObserverView>;
  trace(
    run: string,
    perspective: 'observer' | 'server',
    step: number,
  ): Promise<readonly TraceEntry[]>;
  scanner(run: string, name: string, step: number): Promise<ScannerView>;
  server(run: string, step: number): Promise<ServerView>;
  /** A new run in which the same actions as in another one, up to a step, have been carried out. */
  branch(run: string, step: number, requestId: string): Promise<RunView>;
  /** Shows a ticket to a scanner. A refusal by the scanner is an ordinary answer. */
  scan(
    run: string,
    commandId: string,
    expectedStep: number,
    scan: { readonly scanner: string; readonly ticket: number },
  ): Promise<CommandView>;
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
  trace: async (run, perspective, step) =>
    (await request(traceView, at(run, `/trace?perspective=${perspective}&step=${step}`))).events,
  scanner: (run, name, step) =>
    request(scannerView, at(run, `/views/${encodeURIComponent(name)}?step=${step}`)),
  server: (run, step) => request(serverView, at(run, `/views/server?step=${step}`)),
  branch: (run, step, commandId) =>
    request(runView, '', 'POST', { mode: 'SANDBOX', from: { run, step }, commandId }),
  scan: (run, commandId, expectedStep, scan) =>
    request(commandView, at(run, '/commands'), 'POST', {
      commandId,
      expectedStep,
      action: { type: 'SCAN', ...scan },
    }),
  remove: (run) => request(nothing, at(run), 'DELETE'),
};

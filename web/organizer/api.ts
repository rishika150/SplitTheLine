import {
  type Decoded,
  type Decoder,
  DecodeError,
  boolean,
  integer,
  list,
  nullable,
  object,
  oneOf,
  string,
} from '../src/api/decode.ts';

const TIMEOUT_MILLIS = 30_000;
/** Every ticket is signed on its own. For the largest event a small computer needs more than half a minute. */
const SEALING_MILLIS = 300_000;

/** The service has answered, and the answer is no. Nothing was carried out. */
export class Refusal extends Error {
  override name = 'Refusal';

  constructor(
    readonly code: string,
    readonly reason: string | null,
  ) {
    super(code);
  }
}

/** There is no answer that can be relied on. */
export class NoAnswer extends Error {
  override name = 'NoAnswer';
}

const PHASES = ['DRAFT', 'SEALED', 'OPEN', 'CLOSING', 'CONCLUDED'] as const;
export type Phase = (typeof PHASES)[number];

const range = object({ first: integer, last: integer });

const evidenceRef = object({
  phone: string,
  device: integer,
  sequence: integer,
  kind: string,
  digest: string,
});

const incident = object({
  key: string,
  kind: string,
  weight: oneOf('CONTRADICTION', 'MISSING'),
  phone: nullable(string),
  lane: nullable(string),
  ticket: nullable(integer),
  facts: list(integer),
  phones: list(string),
  evidence: list(evidenceRef),
});
export type Incident = Decoded<typeof incident>;

const phone = object({
  device: integer,
  name: string,
  role: oneOf('SCANNER', 'SPARE'),
  registered: boolean,
  fingerprint: nullable(string),
  joined: boolean,
  opened: boolean,
  closed: boolean,
  heardAt: nullable(string),
  journal: nullable(oneOf('NONE', 'OPEN', 'GAPS', 'COMPLETE', 'CONFLICTING')),
  unbrokenTo: integer,
  missing: list(range),
  admissions: integer,
  waitingFor: list(string),
});
export type Phone = Decoded<typeof phone>;

const transfer = object({
  from: string,
  to: string,
  used: integer,
  released: boolean,
  received: boolean,
  confirmed: boolean,
});

const lane = object({
  position: integer,
  label: string,
  firstTicket: integer,
  lastTicket: integer,
  owner: string,
  state: nullable(oneOf('FINISHED', 'HOLDER_OPEN', 'IN_TRANSIT', 'CONFLICTING')),
  holder: nullable(string),
  admitted: integer,
  usedAtHandover: nullable(integer),
  transfers: list(transfer),
});
export type Lane = Decoded<typeof lane>;

const report = object({
  status: oneOf('RECONCILED', 'INCOMPLETE', 'CONTRADICTORY'),
  evidenceRevision: integer,
  totals: object({
    tickets: integer,
    admitted: integer,
    admittedAgain: integer,
    unexplained: integer,
  }),
  completeJournals: integer,
  finishedLanes: integer,
  incidents: list(incident),
});
export type Report = Decoded<typeof report>;

const eventSummary = object({
  id: string,
  name: string,
  phase: oneOf(...PHASES),
  reopened: boolean,
  tickets: integer,
  phones: integer,
  createdAt: string,
});
export type EventSummary = Decoded<typeof eventSummary>;

const conclusion = object({
  at: string,
  by: string,
  admitted: integer,
  endedAt: nullable(string),
  endedBy: nullable(string),
  endedStatus: nullable(oneOf('RECONCILED', 'INCOMPLETE', 'CONTRADICTORY')),
});
export type Conclusion = Decoded<typeof conclusion>;

const eventView = object({
  id: string,
  name: string,
  phase: oneOf(...PHASES),
  tickets: integer,
  maxTransfers: integer,
  createdAt: string,
  fingerprint: nullable(string),
  fitsOneCode: boolean,
  phones: list(phone),
  lanes: list(lane),
  report: nullable(report),
  refused: nullable(object({ total: integer, reasons: list(object({ reason: string, count: integer })) })),
  conclusion: nullable(conclusion),
});
export type EventView = Decoded<typeof eventView>;

const historyItem = object({
  id: integer,
  incident: nullable(string),
  at: string,
  what: string,
  evidenceRevision: integer,
  by: nullable(string),
  note: nullable(string),
});
export type HistoryItem = Decoded<typeof historyItem>;

const entry = object({
  phone: string,
  device: integer,
  sequence: integer,
  kind: string,
  digest: string,
  previousDigest: string,
  ticket: nullable(integer),
  lane: nullable(string),
  from: nullable(string),
  to: nullable(string),
  used: nullable(integer),
  message: nullable(string),
  verified: nullable(boolean),
  submission: integer,
});
export type Entry = Decoded<typeof entry>;

const state = oneOf('OPEN', 'CLEARED');
const incidentRow = object({ incident, state });
export type IncidentRow = Decoded<typeof incidentRow>;

const incidentDetail = object({
  incident,
  state,
  evidence: list(entry),
  history: list(historyItem),
});
export type IncidentDetail = Decoded<typeof incidentDetail>;

const batch = object({
  outcome: oneOf('ACCEPTED', 'REPEATED', 'CONFLICTING', 'REJECTED'),
  device: nullable(integer),
  reason: nullable(string),
  newEntries: integer,
  repeatedEntries: integer,
  newRefusals: integer,
});
export type Batch = Decoded<typeof batch>;

const submission = object({
  id: integer,
  receivedAt: string,
  channel: oneOf('FILE', 'PICTURE', 'PHONE'),
  outcome: oneOf('ACCEPTED', 'REPEATED', 'CONFLICTING', 'REJECTED'),
  phone: nullable(string),
  reason: nullable(string),
  newEntries: integer,
  repeatedEntries: integer,
  newRefusals: integer,
});
export type Submission = Decoded<typeof submission>;

const refusals = object({
  total: integer,
  scans: list(
    object({
      phone: string,
      number: integer,
      afterSequence: integer,
      reason: string,
      ticket: nullable(integer),
      lane: nullable(string),
    }),
  ),
});
export type Refusals = Decoded<typeof refusals>;

const session = object({ name: nullable(string), setUp: boolean });
export type Session = Decoded<typeof session>;

export interface Plan {
  readonly name: string;
  readonly tickets: number;
  readonly maxTransfers: number;
  readonly scanners: number;
  readonly spares: number;
  readonly lanes: readonly { position: number; label: string; owner: number }[];
}

const failure = object({ code: string, reason: nullable(string) });
const nothing: Decoder<void> = () => undefined;

/** The service gives this to pages of its own site only, and wants it back with every change. */
function token(): Record<string, string> {
  const found = /(?:^|; )XSRF-TOKEN=([^;]*)/.exec(document.cookie);
  return found?.[1] === undefined ? {} : { 'X-XSRF-TOKEN': decodeURIComponent(found[1]) };
}

async function request<T>(
  decoder: Decoder<T>,
  path: string,
  method: 'GET' | 'POST' | 'PUT' | 'DELETE' = 'GET',
  body?: object,
  timeout = TIMEOUT_MILLIS,
): Promise<T> {
  let response: Response;
  let content: unknown;
  try {
    const raw = body instanceof Blob || body instanceof URLSearchParams;
    response = await fetch(`/v1${path}`, {
      method,
      credentials: 'same-origin',
      signal: AbortSignal.timeout(timeout),
      headers: {
        ...(method !== 'GET' && token()),
        ...(body !== undefined && !raw && { 'Content-Type': 'application/json' }),
        ...(body instanceof Blob && {
          'Content-Type': body.type === '' ? 'application/octet-stream' : body.type,
        }),
      },
      ...(body !== undefined && { body: raw ? body : JSON.stringify(body) }),
    });
    content = response.status === 204 ? null : await response.json();
  } catch (cause) {
    throw new NoAnswer('the service did not answer', { cause });
  }
  try {
    if (response.ok) {
      return decoder(content, 'response');
    }
    const error = failure(content, 'error');
    throw new Refusal(error.code, error.reason);
  } catch (cause) {
    if (cause instanceof DecodeError) {
      throw new NoAnswer('the answer is not one of the service', { cause });
    }
    throw cause;
  }
}

const at = (event: string, path = '') => `/events/${encodeURIComponent(event)}${path}`;

export const api = {
  session: () => request(session, '/session'),
  signIn: (name: string, password: string) =>
    request(nothing, '/session', 'POST', new URLSearchParams({ name, password })),
  signOut: () => request(nothing, '/session/end', 'POST'),
  setUp: (code: string, name: string, password: string) =>
    request(nothing, '/setup', 'POST', { code, name, password }),

  events: () => request(list(eventSummary), '/events'),
  event: (id: string) => request(eventView, at(id)),
  create: async (plan: Plan) => (await request(object({ id: string }), '/events', 'POST', plan)).id,
  change: (id: string, plan: Plan) => request(nothing, at(id), 'PUT', plan),
  discard: (id: string) => request(nothing, at(id), 'DELETE'),

  register: (id: string, device: number, code: Blob) =>
    request(nothing, at(id, `/phones/${device}`), 'POST', code),
  unregister: (id: string, device: number) => request(nothing, at(id, `/phones/${device}`), 'DELETE'),

  seal: (id: string) => request(nothing, at(id, '/seal'), 'POST', undefined, SEALING_MILLIS),
  open: (id: string, without: readonly number[]) => request(nothing, at(id, '/open'), 'POST', { without }),
  close: (id: string) => request(nothing, at(id, '/close'), 'POST'),
  conclude: (id: string) => request(nothing, at(id, '/conclude'), 'POST'),
  /** @param saved the export as the organizer has saved it, to show that it is there and complete */
  remove: async (id: string, saved: Blob) => {
    const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', await saved.arrayBuffer()));
    const hex = Array.from(digest, (byte) => byte.toString(16).padStart(2, '0')).join('');
    await request(nothing, at(id, '/removal'), 'POST', { export: hex });
  },

  addEvidence: async (id: string, content: Blob) =>
    (await request(object({ batches: list(batch) }), at(id, '/evidence/files'), 'POST', content)).batches,
  submissions: (id: string) => request(list(submission), at(id, '/submissions')),
  refusals: (id: string) => request(refusals, at(id, '/refusals')),
  journal: (id: string, device: number, after: number) =>
    request(list(entry), at(id, `/journals/${device}?after=${after}`)),
  history: (id: string) => request(list(historyItem), at(id, '/history')),

  incidents: (id: string) => request(list(incidentRow), at(id, '/incidents')),
  incident: (id: string, key: string) =>
    request(incidentDetail, at(id, `/incidents/${encodeURIComponent(key)}`)),
  addNote: (id: string, key: string, text: string) =>
    request(nothing, at(id, `/incidents/${encodeURIComponent(key)}/notes`), 'POST', { text }),
};

/** Pictures and files that the browser loads by itself. */
export const links = {
  eventCode: (id: string) => `/v1${at(id, '/codes/event.png')}`,
  eventFile: (id: string) => `/v1${at(id, '/codes/event.file')}`,
  startCode: (id: string) => `/v1${at(id, '/codes/start.png')}`,
  ticket: (id: string, number: number) => `/v1${at(id, `/tickets/${number}.png`)}`,
  export: (id: string) => `/v1${at(id, '/export')}`,
};

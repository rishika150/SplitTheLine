import { type ReactNode, type RefObject, useEffect, useState } from 'react';
import type { ReplayView, ScannerView, ServerView, SignedRecord } from '../api/types.ts';
import { type Moment, SCANNERS, groupIn, handover, isAdmission } from '../sandbox/handover.ts';
import type { Done, Sandbox } from '../sandbox/store.ts';
import { actionText } from '../text/actions.ts';
import { explain, forgeryText, problemText } from '../text/reasons.ts';
import { laneOf } from '../text/scanBoard.ts';
import { STORY_GROUP, count } from '../text/words.ts';
import { Dialog } from './Dialog.tsx';
import styles from './Inspect.module.css';

interface Props {
  readonly dialog: RefObject<HTMLDialogElement | null>;
  readonly moment: Moment | null;
  readonly ownRun: boolean;
  /** Whether all six scanners can be chosen, or only the two of the board. */
  readonly everybody: boolean;
  readonly sandbox: Sandbox;
}

/** The records behind the board, in the words of the server, and what each party has of its own. */
export function Inspect({ dialog, moment, ownRun, everybody, sandbox }: Props) {
  const [of, setOf] = useState('observer');
  if (moment === null) {
    return (
      <Dialog dialog={dialog} title="Records">
        <p>There are no records yet.</p>
      </Dialog>
    );
  }
  const { from, to } = handover(moment);
  const parties = ['observer', ...(everybody ? SCANNERS : [from, to]), 'server'];
  const chosen = parties.includes(of) ? of : 'observer';
  return (
    <Dialog dialog={dialog} title="As recorded">
      <div className={styles.parties} role="group" aria-label="Whose records">
        {parties.map((party) => (
          <button
            key={party}
            type="button"
            aria-pressed={party === chosen}
            onClick={() => {
              setOf(party);
            }}
          >
            {party === 'observer' ? 'Observer' : party === 'server' ? 'Server' : party}
          </button>
        ))}
      </div>
      {chosen === 'observer' ? (
        <Everything moment={moment} ownRun={ownRun} sandbox={sandbox} />
      ) : (
        <Own key={`${chosen} ${moment.step}`} of={chosen} step={moment.step} sandbox={sandbox} />
      )}
    </Dialog>
  );
}

function Everything({
  moment,
  ownRun,
  sandbox,
}: {
  moment: Moment;
  ownRun: boolean;
  sandbox: Sandbox;
}) {
  const { view, events, step } = moment;
  /** Counted as in the history, where the visitor's own first action is the first. */
  const first = sandbox.getState().run?.origin?.step ?? 0;
  const lane = laneOf(view);
  const group = groupIn(view);
  if (lane === undefined || group === undefined) {
    return null;
  }
  const used = group.admittedTickets;
  const { admitted, duplicateAdmissions, rejected } = view.totals;
  return (
    <>
      <p>
        {ownRun
          ? 'This is your own run. It began as a copy of the guided story before its first scan.'
          : 'Nothing has been scanned. Your first scan makes a run of your own from here.'}{' '}
        An observer sees all of it. The scanners do not see each other’s records.
      </p>
      <div className={styles.tickets} aria-hidden="true">
        {Array.from({ length: lane.lastTicket - lane.firstTicket + 1 }, (_, index) => (
          <i key={index} data-used={used.includes(lane.firstTicket + index)} />
        ))}
      </div>
      <p>
        {STORY_GROUP}, tickets {lane.firstTicket}–{lane.lastTicket}. Used:{' '}
        <strong>{used.length === 0 ? 'none' : used.join(', ')}</strong>. Held by:{' '}
        <strong>{group.holder ?? 'nobody'}</strong>.
      </p>
      <p>
        {count(admitted, 'admission')}, {count(rejected, 'refused scan')},{' '}
        {count(duplicateAdmissions, 'duplicate admission')}.{' '}
        {view.assessment.safety === 'VIOLATED'
          ? `An independent check found a broken rule: ${view.assessment.brokenRules.join(', ')}.`
          : 'An independent check of the rules found nothing wrong in what it could see. This is one example and no proof.'}
      </p>
      {events.length > 0 && (
        <Section title="What happened" open>
          <Table
            name="What happened"
            columns={['Step', 'Scanner', 'Event', 'Answer', 'Journal']}
            rows={events.map((event) => ({
              key: event.sequence,
              admitted: isAdmission(event),
              cells: [
                event.step - first,
                event.ticket === null ? event.scanner : `${event.scanner ?? ''} · ${event.ticket}`,
                <code key="kind">{event.kind}</code>,
                <code key="answer">{event.outcome ?? event.reason ?? ''}</code>,
                event.journalSequence === null ? 'not written' : `entry ${event.journalSequence}`,
              ],
            }))}
          />
        </Section>
      )}
      <Refused view={view} first={first} />
      <Signed of="observer" step={step} sandbox={sandbox} />
      {ownRun && events.length > 0 && <Again moment={moment} sandbox={sandbox} />}
    </>
  );
}

/** Why each scan was refused. Only the observer can tell which of them stopped a second entry. */
function Refused({
  view: { rejected },
  first,
}: {
  view: Moment['view'];
  first: number;
}) {
  if (rejected.length === 0) {
    return null;
  }
  const copies = rejected.filter(({ usedBefore }) => usedBefore === true).length;
  return (
    <Section title={`Refused scans (${rejected.length})`}>
      <p>
        {copies === 0
          ? 'None of these tickets had been used before.'
          : `${copies} of ${rejected.length} had been used before, so admitting them would have been a second admission.`}{' '}
        No scanner writes these down, and the server never hears of them.
      </p>
      <Table
        name="Refused scans"
        wraps
        columns={['Step', 'Scan', 'Why', 'Used before']}
        rows={rejected.map((one) => ({
          key: one.event,
          cells: [
            one.step - first,
            `${one.ticket} at ${one.scanner}`,
            one.forgery === null
              ? explain(one.outcome, one.reason)
              : `${forgeryText(one.forgery).label}. ${explain(one.outcome, one.reason)}`,
            one.usedBefore === null ? 'not genuine' : one.usedBefore ? 'yes' : 'no',
          ],
        }))}
      />
    </Section>
  );
}

const FIELDS: Readonly<Record<string, string>> = {
  thisEvent: 'Event',
  otherEvent: 'Event (another one)',
  ticket: 'Ticket',
  group: 'Lane',
  transfer: 'Handover number',
  from: 'From',
  to: 'To',
  nonce: 'Request number',
  parent: 'Follows',
  usedTickets: 'Used tickets',
  grant: 'Confirms',
};

const TYPES = {
  TICKET: 'Ticket',
  REQUEST: 'Request',
  GRANT: 'Handover code',
  RECEIPT: 'Receipt',
} as const;

/** What is signed, in words. Digests are long, so their beginning has to do. */
function Signed({ of, step, sandbox }: { of: string; step: number; sandbox: Sandbox }) {
  const [records, setRecords] = useState<readonly SignedRecord[] | 'none' | null>(null);
  return (
    <Section
      title="Signed records"
      onOpen={() => {
        void sandbox.signed(of, step).then((found) => {
          setRecords(found ?? 'none');
        });
      }}
    >
      {records === null || records === 'none' ? (
        <p>{records === null ? 'Reading the records.' : 'The simulator did not answer.'}</p>
      ) : records.length === 0 ? (
        <p>There are none here.</p>
      ) : (
        <>
          <p>
            The server has read these from their bytes, and has checked them again with the code that the
            scanners use. They have no secrets in them.
          </p>
          <ul className={styles.records}>
            {records.map((record, index) => (
              <li key={index} data-valid={record.valid}>
                <h3>
                  {record.forgery === null ? TYPES[record.type] : forgeryText(record.forgery).label}
                  {record.message !== null && ` ${record.message}`}
                  {record.entry !== null && `, journal entry ${record.entry}`}
                </h3>
                <p>
                  {count(record.size, 'byte')}.{' '}
                  <strong>{record.valid ? 'Valid.' : 'Not valid.'}</strong>{' '}
                  {problemText(record.problem)}
                </p>
                {record.parts.map((part) => (
                  <dl key={part.digest}>
                    <div>
                      <dt>Signed as</dt>
                      <dd>{part.signer}</dd>
                    </div>
                    <div>
                      <dt>SHA-256</dt>
                      <dd>
                        <code>{short(part.digest)}</code>
                      </dd>
                    </div>
                    {part.fields.map(({ name, value }) => (
                      <div key={name}>
                        <dt>{FIELDS[name] ?? name}</dt>
                        <dd>{fieldValue(value)}</dd>
                      </div>
                    ))}
                  </dl>
                ))}
              </li>
            ))}
          </ul>
        </>
      )}
    </Section>
  );
}

const short = (hex: string) => (hex.length > 20 ? `${hex.slice(0, 16)}…` : hex);

/** Only the first handover follows nothing, and has zeros there. */
const fieldValue = (value: string): ReactNode =>
  value === ''
    ? 'none'
    : /^0{32,}$/.test(value)
      ? 'nothing'
      : /^[0-9a-f]{32,}$/.test(value)
        ? <code>{short(value)}</code>
        : value;

/** The same actions once more, by new scanners. It takes no place of its own and changes nothing here. */
function Again({ moment, sandbox }: { moment: Moment; sandbox: Sandbox }) {
  const [done, setDone] = useState<readonly Done[] | null>(null);
  const [result, setResult] = useState<ReplayView | 'busy' | 'none' | null>(null);
  return (
    <Section
      title="What was done"
      onOpen={() => {
        void sandbox.done().then(setDone);
      }}
    >
      <ol className={styles.done}>
        {done?.map(({ step, action }) => <li key={step}>{actionText(action, moment.view)}</li>)}
      </ol>
      <button
        type="button"
        aria-disabled={result === 'busy'}
        onClick={() => {
          if (result !== 'busy') {
            setResult('busy');
            void sandbox.replay().then((found) => {
              setResult(found ?? 'none');
            });
          }
        }}
      >
        Do all of it again
      </button>
      <p role="status">
        {result === null
          ? 'New scanners with new keys carry out the same actions, and the answers are compared.'
          : result === 'busy'
            ? 'New scanners are doing it.'
            : result === 'none'
              ? 'The simulator did not answer.'
              : result.equivalent
                ? `Done. ${count(result.steps, 'action')} and ${count(result.events, 'event')} from the very beginning, and everything came out the same. Only keys, signatures and digests are new.`
                : `It came out differently: ${result.differences.join('; ')}`}
      </p>
    </Section>
  );
}

/** Closed at first, so that nobody has to read all of it. */
function Section({
  title,
  open = false,
  onOpen,
  children,
}: {
  title: string;
  open?: boolean;
  onOpen?: () => void;
  children: ReactNode;
}) {
  return (
    <details
      className={styles.section}
      open={open}
      onToggle={(event) => {
        if (event.currentTarget.open) {
          onOpen?.();
        }
      }}
    >
      <summary>{title}</summary>
      {children}
    </details>
  );
}

/** Loaded for this party alone, so that nothing of the observer's can slip into it. */
function Own({ of, step, sandbox }: { of: string; step: number; sandbox: Sandbox }) {
  const [view, setView] = useState<ScannerView | ServerView | 'none' | null>(null);
  const { records } = sandbox;
  useEffect(() => {
    let current = true;
    void records(of, step).then((found) => {
      if (current) {
        setView(found ?? 'none');
      }
    });
    return () => {
      current = false;
    };
  }, [of, step, records]);
  if (view === null) {
    return <p>Reading the records.</p>;
  }
  if (view === 'none') {
    return <p>The simulator did not answer.</p>;
  }
  return (
    <>
      {'evidence' in view ? <OfServer view={view} /> : <OfScanner view={view} />}
      <Signed of={of} step={step} sandbox={sandbox} />
    </>
  );
}

const UNKNOWN: Readonly<Record<string, string>> = {
  GRANT_ISSUED: 'whether the lane was released',
  GRANT_ARRIVED: 'whether its code has arrived',
  CURRENT_HOLDER: 'who has the lane now',
  LATER_ADMISSIONS: 'which tickets were admitted since',
};

function OfScanner({ view }: { view: ScannerView }) {
  const lane = view.groups.find(({ label }) => label === STORY_GROUP);
  const unknown = lane?.unknown.map((one) => UNKNOWN[one] ?? one) ?? [];
  return (
    <>
      <p>
        {view.available
          ? `What ${view.name} has written down itself. It numbers its entries on its own, and cannot tell that anything happened elsewhere.`
          : `${view.name} is not running. This is what it had written down when it was last seen.`}
      </p>
      <p>
        {STORY_GROUP}: <code>{lane?.status ?? 'NOT_HELD'}</code>. Used:{' '}
        <strong>
          {lane === undefined || lane.usedTickets === null
            ? 'unknown'
            : lane.usedTickets.length === 0
              ? 'none'
              : lane.usedTickets.join(', ')}
        </strong>
        .{unknown.length > 0 && ` It cannot know ${unknown.join(', ')}.`}
      </p>
      <Table
        name={`Journal of ${view.name}`}
        columns={['Entry', 'Kind', 'Lane', 'Ticket']}
        rows={view.journal.map((entry) => ({
          key: entry.sequence,
          admitted: entry.kind === 'ADMITTED',
          cells: [
            entry.sequence,
            <code key="kind">{entry.kind}</code>,
            entry.group ?? '',
            entry.ticket ?? '',
          ],
        }))}
      />
    </>
  );
}

function OfServer({ view }: { view: ServerView }) {
  const received = view.evidence.filter(({ state }) => state !== 'NONE');
  return (
    <>
      <p>
        The server knows the plan of the event, and the journals that were sent to it. It has{' '}
        {received.length} of {count(view.evidence.length, 'journal')}, and gives nobody permission.
      </p>
      <Table
        name="Journals at the server"
        columns={['Scanner', 'Journal', 'Entries', 'Connection']}
        rows={view.evidence.map((one) => ({
          key: one.scanner,
          cells: [
            one.scanner,
            <code key="state">{one.state}</code>,
            one.entries,
            one.reachable ? 'connected' : 'none',
          ],
        }))}
      />
      <p>
        {
          {
            RECONCILED: 'The journals agree with each other, and nothing is missing.',
            INCOMPLETE: 'It cannot say yet whether everything adds up.',
            CONTRADICTORY: 'The journals contradict each other. It keeps both, and decides for neither.',
          }[view.reconciliation]
        }
      </p>
    </>
  );
}

function Table({
  name,
  columns,
  rows,
  wraps = false,
}: {
  name: string;
  /** For sentences. Everything else stays on one line and can be scrolled to. */
  wraps?: boolean;
  columns: readonly string[];
  rows: readonly { key: string | number; admitted?: boolean; cells: readonly ReactNode[] }[];
}) {
  return (
    <div className={styles.scroll} tabIndex={0} role="group" aria-label={name}>
      <table className={styles.scans} data-wraps={wraps}>
        <thead>
          <tr>
            {columns.map((column) => (
              <th key={column} scope="col">
                {column}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map(({ key, admitted = false, cells }) => (
            <tr key={key} data-admitted={admitted}>
              {cells.map((cell, index) => (
                <td key={columns[index]}>{cell}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

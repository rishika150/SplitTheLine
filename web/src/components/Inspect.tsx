import { type ReactNode, type RefObject, useEffect, useState } from 'react';
import type { ScannerView, ServerView } from '../api/types.ts';
import { type Moment, groupIn, handover, isAdmission } from '../sandbox/handover.ts';
import { laneOf } from '../text/scanBoard.ts';
import { STORY_GROUP, count } from '../text/words.ts';
import { Dialog } from './Dialog.tsx';
import styles from './Inspect.module.css';

interface Props {
  readonly dialog: RefObject<HTMLDialogElement | null>;
  readonly moment: Moment | null;
  readonly ownRun: boolean;
  readonly records: (of: string, step: number) => Promise<ScannerView | ServerView | null>;
}

/** The records behind the board, in the words of the server, and what each party has of its own. */
export function Inspect({ dialog, moment, ownRun, records }: Props) {
  const [of, setOf] = useState('observer');
  if (moment === null) {
    return (
      <Dialog dialog={dialog} title="Records">
        <p>There are no records yet.</p>
      </Dialog>
    );
  }
  const { spare } = handover(moment);
  const parties = [
    ['observer', 'Observer'],
    ['A', 'A'],
    [spare, spare],
    ['server', 'Server'],
  ] as const;
  const chosen = parties.some(([id]) => id === of) ? of : 'observer';
  return (
    <Dialog dialog={dialog} title={`${STORY_GROUP}, as recorded`}>
      <div className={styles.parties} role="group" aria-label="Whose records">
        {parties.map(([id, name]) => (
          <button
            key={id}
            type="button"
            aria-pressed={id === chosen}
            onClick={() => {
              setOf(id);
            }}
          >
            {name}
          </button>
        ))}
      </div>
      {chosen === 'observer' ? (
        <Everything moment={moment} ownRun={ownRun} />
      ) : (
        <Own key={`${chosen} ${moment.step}`} of={chosen} step={moment.step} records={records} />
      )}
    </Dialog>
  );
}

function Everything({ moment, ownRun }: { moment: Moment; ownRun: boolean }) {
  const { view, events } = moment;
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
        Tickets {lane.firstTicket}–{lane.lastTicket}. Used:{' '}
        <strong>{used.length === 0 ? 'none' : used.join(', ')}</strong>. Held by:{' '}
        <strong>{group.holder ?? 'nobody'}</strong>.
      </p>
      {events.length > 0 && (
        <Table
          name="What happened"
          columns={['Step', 'Scanner', 'Event', 'Answer', 'Journal']}
          rows={events.map((event) => ({
            key: event.sequence,
            admitted: isAdmission(event),
            cells: [
              event.step,
              event.ticket === null ? event.scanner : `${event.scanner ?? ''} · ${event.ticket}`,
              <code key="kind">{event.kind}</code>,
              <code key="answer">{event.outcome ?? event.reason ?? ''}</code>,
              event.journalSequence === null ? 'not written' : `entry ${event.journalSequence}`,
            ],
          }))}
        />
      )}
      {view.messages.length > 0 && (
        <Table
          name="Codes"
          columns={['Code', 'Kind', 'Way', 'State', 'Signed bytes']}
          rows={view.messages.map((message) => ({
            key: message.id,
            cells: [
              message.id,
              <code key="kind">{message.type}</code>,
              `${message.from} → ${message.to}`,
              <code key="state">{message.state}</code>,
              message.size,
            ],
          }))}
        />
      )}
      <p>
        {count(admitted, 'admission')}, {count(rejected, 'refused scan')},{' '}
        {count(duplicateAdmissions, 'duplicate admission')}.{' '}
        {view.assessment.safety === 'VIOLATED'
          ? `An independent check found a broken rule: ${view.assessment.brokenRules.join(', ')}.`
          : 'An independent check of the rules found nothing wrong in what it could see. This is one example and no proof.'}
      </p>
    </>
  );
}

/** Loaded for this party alone, so that nothing of the observer's can slip into it. */
function Own({ of, step, records }: { of: string; step: number; records: Props['records'] }) {
  const [view, setView] = useState<ScannerView | ServerView | 'none' | null>(null);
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
  return 'evidence' in view ? <OfServer view={view} /> : <OfScanner view={view} />;
}

const UNKNOWN: Readonly<Record<string, string>> = {
  GRANT_ISSUED: 'whether the lane was released',
  GRANT_ARRIVED: 'whether its code has arrived',
  CURRENT_HOLDER: 'who has the lane now',
  LATER_ADMISSIONS: 'who was let in since',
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
      <p>Nothing here is reconciled.</p>
    </>
  );
}

function Table({
  name,
  columns,
  rows,
}: {
  name: string;
  columns: readonly string[];
  rows: readonly { key: string | number; admitted?: boolean; cells: readonly ReactNode[] }[];
}) {
  return (
    <div className={styles.scroll} tabIndex={0} role="group" aria-label={name}>
      <table className={styles.scans}>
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

import type { RefObject } from 'react';
import { type Shown, TICKET } from '../sandbox/store.ts';
import { admitted, laneOf } from '../text/scanBoard.ts';
import { STORY_GROUP, count } from '../text/words.ts';
import { Dialog } from './Dialog.tsx';
import styles from './Inspect.module.css';

/** The records behind the board, in the words of the server. */
export function Inspect({
  dialog,
  shown,
  ownRun,
}: {
  dialog: RefObject<HTMLDialogElement | null>;
  shown: Shown | null;
  ownRun: boolean;
}) {
  return (
    <Dialog dialog={dialog} title={`${STORY_GROUP}, as recorded`}>
      {shown === null ? (
        <p>There are no records yet.</p>
      ) : (
        <>
          <p>
            {ownRun
              ? 'This is your own run. It began as a copy of the guided story before its first scan, and the story itself has not changed.'
              : `Nothing has been scanned. Your first scan of ${TICKET} makes a run of your own from here.`}{' '}
            You see it as an observer. The scanners do not see each other’s records.
          </p>
          <Tickets shown={shown} />
          <Scans shown={shown} />
          <Totals shown={shown} />
        </>
      )}
    </Dialog>
  );
}

function Tickets({ shown: { view } }: { shown: Shown }) {
  const lane = laneOf(view);
  const group = view.groups.find(({ label }) => label === STORY_GROUP);
  if (lane === undefined || group === undefined) {
    return null;
  }
  const used = group.admittedTickets;
  const size = lane.lastTicket - lane.firstTicket + 1;
  return (
    <>
      <div className={styles.tickets} aria-hidden="true">
        {Array.from({ length: size }, (_, index) => (
          <i key={index} data-used={used.includes(lane.firstTicket + index)} />
        ))}
      </div>
      <p>
        Tickets {lane.firstTicket}–{lane.lastTicket}. Used:{' '}
        <strong>{used.length === 0 ? 'none' : used.join(', ')}</strong>. Held by:{' '}
        <strong>{group.holder ?? 'nobody'}</strong>.
      </p>
    </>
  );
}

function Scans({ shown: { scans } }: { shown: Shown }) {
  if (scans.length === 0) {
    return null;
  }
  return (
    <div className={styles.scroll} tabIndex={0} role="group" aria-label="Scans in this run">
      <table className={styles.scans}>
        <thead>
          <tr>
            <th scope="col">Step</th>
            <th scope="col">Scanner</th>
            <th scope="col">Ticket</th>
            <th scope="col">Answer</th>
            <th scope="col">Journal</th>
          </tr>
        </thead>
        <tbody>
          {scans.map((scan) => (
            <tr key={scan.sequence}>
              <td>{scan.step}</td>
              <td>{scan.scanner}</td>
              <td>{scan.ticket}</td>
              <td data-admitted={admitted(scan)}>{scan.outcome}</td>
              <td>{scan.journalSequence === null ? 'not written' : `entry ${scan.journalSequence}`}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

const CHECKS = {
  VERIFIED: 'found nothing wrong so far',
  INSUFFICIENT_EVIDENCE: 'cannot see enough to tell',
  VIOLATED: 'found a broken rule',
} as const;

function Totals({ shown: { view } }: { shown: Shown }) {
  const { admitted: first, duplicateAdmissions, rejected } = view.totals;
  return (
    <p>
      {count(first, 'admission')}, {count(rejected, 'refused scan')},{' '}
      {count(duplicateAdmissions, 'duplicate admission')}. An independent check of the rules{' '}
      {CHECKS[view.monitor.status]}.
    </p>
  );
}

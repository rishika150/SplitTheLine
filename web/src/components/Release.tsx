import type { RefObject } from 'react';
import type { Message } from '../api/types.ts';
import { type Moment, groupIn, powerOf } from '../sandbox/handover.ts';
import { laneOf } from '../text/scanBoard.ts';
import { count } from '../text/words.ts';
import { Dialog } from './Dialog.tsx';
import styles from './Dialog.module.css';

/** The one step that nobody can take back, so somebody has to mean it. */
export function Release({
  dialog,
  now,
  request,
  onRelease,
}: {
  dialog: RefObject<HTMLDialogElement | null>;
  now: Moment | null;
  /** What it answers. It says which lane goes where. */
  request: Message | null;
  onRelease: () => void;
}) {
  if (now === null || request === null) {
    return null;
  }
  const { group: name, from: to, to: from } = request;
  const group = groupIn(now.view, name);
  const lane = laneOf(now.view, name);
  if (group === undefined || lane === undefined) {
    return null;
  }
  const used = group.admittedTickets.length;
  const unused = lane.lastTicket - lane.firstTicket + 1 - used;
  const after = group.movesLeft - 1;
  const lost = powerOf(now.view, to) === 'LOST';
  const close = () => {
    dialog.current?.close();
  };
  return (
    <Dialog
      dialog={dialog}
      title={`Release ${name} to ${to}?`}
      actions={
        <div className={styles.actions}>
          <button
            type="button"
            className="primary"
            onClick={() => {
              close();
              onRelease();
            }}
          >
            Release {name}
          </button>
          <button type="button" onClick={close}>
            Keep it at {from}
          </button>
        </div>
      }
    >
      <p>
        {from} stops admitting this lane at once and can never take it back. Until {to} has read the
        handover code, nobody can admit it.
      </p>
      <ul>
        <li>
          {count(unused, 'unused ticket')}, {used} used
        </li>
        <li>The code is for {to} alone</li>
        <li>
          {after === 0
            ? 'After this, the lane cannot be handed over again'
            : `After this, the lane can be handed over ${count(after, 'more time')}`}
        </li>
      </ul>
      {lost && (
        <p className={styles.warning}>
          {to} is lost for good. If {from} releases the lane now, nobody can ever admit it again.
        </p>
      )}
    </Dialog>
  );
}

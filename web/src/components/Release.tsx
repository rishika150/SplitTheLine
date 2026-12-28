import type { RefObject } from 'react';
import { type Moment, groupIn, handover, powerOf } from '../sandbox/handover.ts';
import { laneOf } from '../text/scanBoard.ts';
import { STORY_GROUP, count } from '../text/words.ts';
import { Dialog } from './Dialog.tsx';
import styles from './Dialog.module.css';

/** The one step that nobody can take back, so somebody has to mean it. */
export function Release({
  dialog,
  now,
  onRelease,
}: {
  dialog: RefObject<HTMLDialogElement | null>;
  now: Moment | null;
  onRelease: () => void;
}) {
  const group = now && groupIn(now.view);
  const lane = now && laneOf(now.view);
  if (!group || !lane) {
    return null;
  }
  const { spare } = handover(now);
  const used = group.admittedTickets.length;
  const unused = lane.lastTicket - lane.firstTicket + 1 - used;
  const after = group.movesLeft - 1;
  const lost = powerOf(now.view, spare) === 'LOST';
  const close = () => {
    dialog.current?.close();
  };
  return (
    <Dialog
      dialog={dialog}
      title={`Release ${STORY_GROUP} to ${spare}?`}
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
            Release {STORY_GROUP}
          </button>
          <button type="button" onClick={close}>
            Keep it at A
          </button>
        </div>
      }
    >
      <p>
        A stops admitting this lane at once and can never take it back. Until {spare} has read the
        handover code, nobody can admit it.
      </p>
      <ul>
        <li>
          {count(unused, 'unused ticket')}, {used} used
        </li>
        <li>The code is for {spare} alone</li>
        <li>
          {after === 0
            ? 'After this, the lane cannot be handed over again'
            : `After this, the lane can be handed over ${count(after, 'more time')}`}
        </li>
      </ul>
      {lost && (
        <p className={styles.warning}>
          {spare} is lost for good. If A releases the lane now, nobody can ever admit it again.
        </p>
      )}
    </Dialog>
  );
}

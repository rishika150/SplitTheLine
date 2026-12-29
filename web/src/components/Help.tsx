import type { RefObject } from 'react';
import { type PageName, linkTo } from '../routes.ts';
import { TICKET } from '../sandbox/handover.ts';
import { Dialog } from './Dialog.tsx';
import styles from './Dialog.module.css';

const MORE: readonly (readonly [PageName, string])[] = [
  ['story', 'Guided story'],
  ['entrance', 'Whole entrance'],
  ['recorded', 'Recorded demonstrations'],
  ['walkthrough', 'Text walkthrough'],
];

export function Help({ dialog }: { dialog: RefObject<HTMLDialogElement | null> }) {
  return (
    <Dialog dialog={dialog} title="How it works">
      <p>
        A admits tickets 126 to 250, the lane called Blue 02. E is a spare without a lane. They have no
        network, so each one knows only its own records and the codes that it has read.
      </p>
      <ul>
        <li>Drag what is in the middle to a scanner, tap a scanner, or use the button.</li>
        <li>With a keyboard, go to a scanner with Tab and press Enter.</li>
        <li>
          After the first scan of {TICKET}, “What could go wrong?” lets you choose a failure and the
          moment for it.
        </li>
        <li>Slide back to any action to look at it, or to go on differently from there.</li>
      </ul>
      <p>
        Every answer comes from the real scanner engine, which runs on the server. The scanners, the
        tickets, the failures and the battery levels are simulated. No phone was measured.
      </p>
      <p>
        The guided story is a separate run. The whole entrance shows all six scanners in the run that you
        have here. The recorded demonstrations cannot be changed, and are what tests of the engine have
        written down.
      </p>
      <p className={styles.links}>
        {MORE.map(([page, name]) => (
          <a
            key={page}
            href={linkTo(page)}
            onClick={() => {
              dialog.current?.close();
            }}
          >
            {name}
          </a>
        ))}
      </p>
    </Dialog>
  );
}

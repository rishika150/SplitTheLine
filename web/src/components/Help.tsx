import type { RefObject } from 'react';
import { TICKET } from '../sandbox/handover.ts';
import { Dialog } from './Dialog.tsx';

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
        The guided story tells one such handover step by step. It is a separate run, and what you do here
        does not change it.
      </p>
    </Dialog>
  );
}

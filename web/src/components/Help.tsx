import type { RefObject } from 'react';
import { TICKET } from '../sandbox/store.ts';
import { Dialog } from './Dialog.tsx';

export function Help({ dialog }: { dialog: RefObject<HTMLDialogElement | null> }) {
  return (
    <Dialog dialog={dialog} title="How it works">
      <p>
        A admits tickets 126 to 250, the lane called Blue 02. E is a spare without a lane. They have no
        network, so each one knows only its own records.
      </p>
      <ul>
        <li>Drag ticket {TICKET} to a scanner, tap a scanner, or use the button.</li>
        <li>With a keyboard, go to a scanner with Tab and press Enter.</li>
        <li>Try E first, or show the same ticket to A twice.</li>
      </ul>
      <p>
        Every answer comes from the real scanner engine, which runs on the server. The scanners, the
        tickets and the battery levels are simulated. No phone was measured.
      </p>
      <p>
        The handover from A to E is in the guided story. That is a separate run, and what you do here does
        not change it.
      </p>
    </Dialog>
  );
}

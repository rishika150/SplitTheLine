import type { RefObject } from 'react';
import { Dialog } from '../../src/components/Dialog.tsx';
import { type Batch, type EventView, api } from '../api.ts';
import { count, reasonText, sentence } from '../words.ts';
import { CodeInput } from './CodeInput.tsx';

/** What came of one file or picture, in one line. */
export function resultText(batches: readonly Batch[], event: EventView): string {
  if (batches.length === 0) {
    return 'The file is empty.';
  }
  const names = [
    ...new Set(
      batches.flatMap(({ device }) =>
        event.phones.filter((phone) => phone.device === device).map(({ name }) => name),
      ),
    ),
  ];
  const sum = (field: 'newEntries' | 'newRefusals') =>
    batches.reduce((total, batch) => total + batch[field], 0);
  const refused = batches.filter(({ outcome }) => outcome === 'REJECTED');
  const parts: string[] = [];
  if (names.length > 0) {
    const from = `Phone ${sentence(names)}`;
    const news = [
      ...(sum('newEntries') > 0 ? [count(sum('newEntries'), 'new entry', 'new entries')] : []),
      ...(sum('newRefusals') > 0 ? [count(sum('newRefusals'), 'refused scan')] : []),
    ];
    const isNew = batches.some(({ outcome }) => outcome === 'ACCEPTED' || outcome === 'CONFLICTING');
    parts.push(
      `${from}: ${news.length > 0 ? sentence(news) : isNew ? 'the signed end' : 'nothing new, all of it was here already'}.`,
    );
  }
  if (batches.some(({ outcome }) => outcome === 'CONFLICTING')) {
    parts.push('It contradicts earlier evidence of the same phone. Both are kept.');
  }
  if (refused.length > 0) {
    parts.push(
      `${refused.length === batches.length ? 'Turned away' : `${count(refused.length, 'part')} turned away`}. ${reasonText(refused[0]?.reason ?? null)}`,
    );
  }
  return parts.join(' ');
}

/** Stays while the page around it changes with what has arrived, so that every answer can be read. */
export function EvidenceDialog({
  dialog,
  event,
  reload,
}: {
  dialog: RefObject<HTMLDialogElement | null>;
  event: EventView;
  reload: () => Promise<void>;
}) {
  return (
    <Dialog dialog={dialog} title="Add evidence">
      <p>
        Everything is checked against the signatures of the phones. The order does not matter, and adding the
        same again changes nothing.
      </p>
      <CodeInput
        what="Files that a phone has saved, or pictures of the code that it shows"
        accept=".evidence,image/*,application/octet-stream"
        multiple
        send={async (content) => {
          const batches = await api.addEvidence(event.id, content);
          await reload();
          return resultText(batches, event);
        }}
      />
    </Dialog>
  );
}

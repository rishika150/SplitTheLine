import type { RefObject } from 'react';
import type { Ending } from '../sandbox/store.ts';
import { compare } from '../text/compare.ts';
import { count } from '../text/words.ts';
import { Dialog } from './Dialog.tsx';
import table from './Outcome.module.css';

/** How the last run came out, next to the present one. */
export function Compare({
  dialog,
  other,
  now,
}: {
  dialog: RefObject<HTMLDialogElement | null>;
  other: Ending | null;
  now: Ending | null;
}) {
  if (other === null || now === null) {
    return null;
  }
  const { same, otherThen, nowThen, rows } = compare(other, now);
  return (
    <Dialog dialog={dialog} title="Two endings">
      <p>
        Both began at the same moment.{' '}
        {same === 0
          ? 'They differ from the first action on.'
          : `The first ${count(same, 'action')} were the same.`}
      </p>
      <div className={table.compared}>
        <table>
          <thead>
            <tr>
              <th scope="col">
                <span className="visually-hidden">Question</span>
              </th>
              <th scope="col">Last time</th>
              <th scope="col">This time</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <th scope="row">Then</th>
              <td>{otherThen ?? 'Nothing more'}</td>
              <td>{nowThen ?? 'Nothing more'}</td>
            </tr>
            {rows.map((row) => (
              <tr key={row.question} data-changed={row.other !== row.now}>
                <th scope="row">{row.question}</th>
                <td>{row.other}</td>
                <td>{row.now}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </Dialog>
  );
}

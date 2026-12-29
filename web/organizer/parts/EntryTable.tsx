import type { Entry } from '../api.ts';
import styles from '../workspace.module.css';
import { count, entryText } from '../words.ts';
import { Tag } from './Parts.tsx';

function about({ ticket, lane, from, to, used }: Entry): string {
  if (ticket !== null) {
    return `Ticket ${ticket}${lane === null ? '' : `, ${lane}`}`;
  }
  const path = from !== null && to !== null ? `, ${from} to ${to}` : to !== null ? `, signed by ${to}` : '';
  return lane === null ? '' : `${lane}${path}${used === null ? '' : `, ${count(used, 'ticket')} used`}`;
}

export function EntryTable({
  entries,
  withPhone = false,
}: {
  entries: readonly Entry[];
  withPhone?: boolean;
}) {
  return (
    <div className={styles.scroll}>
      <table className={styles.table}>
        <thead>
          <tr>
            {withPhone && <th scope="col">Phone</th>}
            <th scope="col">Entry</th>
            <th scope="col">What</th>
            <th scope="col">About</th>
            <th scope="col">Signed message</th>
            <th scope="col">Upload</th>
            <th scope="col">Digest</th>
          </tr>
        </thead>
        <tbody>
          {entries.map((entry) => (
            <tr key={`${entry.device} ${entry.digest}`}>
              {withPhone && <td>{entry.phone}</td>}
              <td>{entry.sequence}</td>
              <td>{entryText(entry.kind)}</td>
              <td>{about(entry)}</td>
              <td>
                {entry.verified === null ? (
                  <span className={styles.quiet}>None</span>
                ) : (
                  <Tag icon={entry.verified ? 'check' : 'cross'} tone={entry.verified ? 'plain' : 'bad'}>
                    {entry.verified ? 'Genuine' : 'Not genuine'}
                  </Tag>
                )}
              </td>
              <td>{entry.submission}</td>
              <td className={styles.code} title={entry.digest}>
                {entry.digest.slice(0, 12)}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

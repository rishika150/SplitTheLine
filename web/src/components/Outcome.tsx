import type { Moment } from '../sandbox/handover.ts';
import { guidance, outcome } from '../text/scanBoard.ts';
import styles from './Outcome.module.css';

/** What a failure has changed, and what can still be done. Being safe and going on are not the same. */
export function Outcome({ before, now }: { before: Moment; now: Moment }) {
  const advice = guidance(now);
  return (
    <section className={styles.outcome} aria-label="What it changed">
      <table>
        <thead>
          <tr>
            <th scope="col">
              <span className="visually-hidden">Question</span>
            </th>
            <th scope="col">Before</th>
            <th scope="col">Now</th>
          </tr>
        </thead>
        <tbody>
          {outcome(before, now).map((row) => (
            <tr key={row.question} data-changed={row.before !== row.now}>
              <th scope="row">{row.question}</th>
              <td>{row.before}</td>
              <td>{row.now}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {advice !== null && <p>{advice}</p>}
    </section>
  );
}

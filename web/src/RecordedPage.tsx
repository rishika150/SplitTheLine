import { StaticPage } from './components/StaticPage.tsx';
import styles from './components/StaticPage.module.css';
import { DEMONSTRATIONS, type RecordedStep } from './recorded/demonstrations.ts';
import {
  answerText,
  demonstrationText,
  forgotten,
  isDouble,
  recordsText,
  stepText,
} from './text/recorded.ts';

/** What no visitor can do with the live scanners, as a test of the engine has written it down. */
export default function RecordedPage() {
  return (
    <StaticPage
      title="Recorded demonstrations"
      recorded="A test of the engine wrote down what happened in each of these, and fails if it ever comes out differently. Nothing on this page can be changed or carried out."
      links={[
        { page: 'walkthrough', name: 'Text walkthrough' },
        { page: 'entrance', name: 'Whole entrance' },
      ]}
    >
      {DEMONSTRATIONS.map((demonstration) => {
        const { title, idea, shows, limit, kind } = demonstrationText(demonstration);
        return (
          <section key={demonstration.id} className={styles.part} aria-label={title}>
            <p className={styles.kind}>{kind}</p>
            <h2>{title}</h2>
            <p>{idea}</p>
            {demonstration.runs.map(({ engine, steps }) => {
              const name =
                engine === 'UNSAFE' ? 'With this design' : 'With the real engine';
              return (
                <div key={engine} className={styles.run}>
                  <h3>{name}</h3>
                  <Steps name={`${title}. ${name}`} steps={steps} />
                </div>
              );
            })}
            <p className={styles.shows}>{shows}</p>
            <p className={styles.limit}>{limit}</p>
          </section>
        );
      })}
    </StaticPage>
  );
}

function Steps({ name, steps }: { name: string; steps: readonly RecordedStep[] }) {
  const seen = new Set<number>();
  /** A ticket that is admitted a second time. */
  const again = steps.map(({ answer, ticket }) => {
    const twice = answer === 'ADMITTED' && ticket !== null && seen.has(ticket);
    if (answer === 'ADMITTED' && ticket !== null) {
      seen.add(ticket);
    }
    return twice;
  });
  return (
    <div className={styles.scroll} tabIndex={0} role="group" aria-label={name}>
      <table>
        <thead>
          <tr>
            <th scope="col">What was done</th>
            <th scope="col">Answer</th>
            <th scope="col">On record afterwards</th>
          </tr>
        </thead>
        <tbody>
          {steps.map((step, index) => {
            const lost = forgotten(steps[index - 1], step);
            return (
            <tr
              key={index}
              data-wrong={again[index] === true || lost.length > 0 || isDouble(step)}
            >
              <td>{stepText(step)}</td>
              <td>
                {answerText(step)}
                {again[index] === true && <strong> a second time</strong>}
              </td>
              <td>
                {recordsText(step)}
                {lost.length > 0 && <strong>. {lost.join(', ')} is forgotten</strong>}
              </td>
            </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

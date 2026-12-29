import { StaticPage } from './components/StaticPage.tsx';
import styles from './components/StaticPage.module.css';
import { STORY } from './recorded/story.ts';
import { scannerCard } from './text/cards.ts';
import { ANSWER, told } from './text/narration.ts';
import { summary } from './text/summary.ts';

/** The guided story in words, for reading, for screen readers, and for when there is no simulator. */
export default function WalkthroughPage() {
  return (
    <StaticPage
      title="The missing receipt, in words"
      recorded="These are the results of a real run of the simulator, written down by a test. They are the same as in the guided story, and need no server."
      links={[
        { page: 'story', name: 'Guided story' },
        { page: 'recorded', name: 'Recorded demonstrations' },
      ]}
    >
      <p className={styles.opening}>
        Two lanes, one scanner with an almost empty battery, a spare, and no network. Can the same ticket
        be admitted twice?
      </p>
      <ol>
        {STORY.map(({ view, events }, index) => {
          const milestone = view.guide?.milestones[index];
          const scene = { kind: 'observer', view, events, partial: null } as const;
          const chapter = milestone && told(milestone.id, view);
          if (milestone === undefined || chapter === undefined) {
            return null;
          }
          const { used, connection } = summary(scene);
          return (
            <li key={milestone.id} className={styles.part}>
              <p className={styles.kind}>
                Step {milestone.number} of {STORY.length}
              </p>
              <h2>{chapter.title}</h2>
              <p>{chapter.body}</p>
              <ul className={styles.facts}>
                {['A', 'E'].map((name) => {
                  const { status, note, scans } = scannerCard(scene, name);
                  return (
                    <li key={name}>
                      Scanner {name}: {status}. {note}.
                      {scans.length > 0 && ` In this step: ${scans.map(({ text }) => text).join('; ')}.`}
                    </li>
                  );
                })}
                <li>
                  Blue 02: {used}. {connection}.
                </li>
              </ul>
              {milestone.decision && <p className={styles.shows}>{ANSWER.replace('Right.', 'No.')}</p>}
            </li>
          );
        })}
      </ol>
    </StaticPage>
  );
}

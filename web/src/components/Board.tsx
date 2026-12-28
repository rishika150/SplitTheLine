import type { ReactNode } from 'react';
import type { Perspective } from '../story/scenes.ts';
import { STORY_GROUP } from '../text/words.ts';
import type { Summary } from '../text/summary.ts';
import styles from './Board.module.css';

const PERSPECTIVES: readonly { id: Perspective; name: string }[] = [
  { id: 'observer', name: 'Observer' },
  { id: 'A', name: 'Scanner A' },
  { id: 'E', name: 'Scanner E' },
  { id: 'server', name: 'Server' },
];

interface Props {
  readonly perspective: Perspective | null;
  readonly pending: Perspective | null;
  readonly summary: Summary | null;
  readonly onLook: (perspective: Perspective) => void;
  readonly children: ReactNode;
}

export function Board({ perspective, pending, summary, onLook, children }: Props) {
  return (
    <section className={styles.board} aria-label="Handover view" aria-busy={pending !== null}>
      <div className={styles.bar}>
        <h2 className={styles.title}>Handover view</h2>
        <div className={styles.tabs} role="group" aria-label="Whose view">
          {PERSPECTIVES.map(({ id, name }) => (
            <button
              key={id}
              type="button"
              aria-pressed={perspective === id}
              data-pending={pending === id && perspective !== id}
              onClick={() => {
                onLook(id);
              }}
            >
              {name}
            </button>
          ))}
        </div>
      </div>
      <div className={styles.stage}>{children}</div>
      <p className={styles.summary}>
        <strong>{STORY_GROUP}</strong>
        {summary !== null && (
          <>
            <span>{summary.tickets}</span>
            <span>{summary.used}</span>
            <span className={styles.connection}>{summary.connection}</span>
          </>
        )}
      </p>
    </section>
  );
}

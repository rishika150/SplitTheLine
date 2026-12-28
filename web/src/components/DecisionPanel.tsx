import type { ReactNode } from 'react';
import type { Expectation } from '../api/types.ts';
import type { PanelText } from '../text/panel.ts';
import { whole } from '../text/words.ts';
import { Icon } from './Icon.tsx';
import styles from './DecisionPanel.module.css';

export interface PanelAction {
  readonly label: string;
  readonly forward?: boolean;
  readonly onClick: () => void;
}

interface Props {
  readonly text: PanelText;
  readonly results?: ReactNode;
  readonly primary: PanelAction | null;
  readonly secondary: PanelAction | null;
  /** The server is at work. The button stays where it is, so that focus does too. */
  readonly working: boolean;
}

export function DecisionPanel(props: Props) {
  const { text, results, primary, secondary, working } = props;
  const body = (
    <p className={text.kind === 'answered' ? styles.answer : undefined}>{whole(text.body)}</p>
  );
  return (
    <section className={styles.panel} aria-label="What is happening" data-panel="">
      <div>
        <p className={styles.label}>{text.label}</p>
        <h2 className={styles.title}>{whole(text.title)}</h2>
        {text.kind !== 'end' && body}
        {results}
        {text.kind === 'end' && (
          <div className={styles.evidence}>
            <p className={styles.label}>What the server has</p>
            {body}
          </div>
        )}
        {text.note !== undefined && <Feedback>{text.note}</Feedback>}
      </div>
      <div className={styles.actions}>
        {primary !== null && (
          <button
            type="button"
            className={styles.primary}
            aria-disabled={working}
            onClick={primary.onClick}
          >
            {whole(primary.label)}
            {primary.forward === true && <Icon name="forward" size={14} />}
          </button>
        )}
        {secondary !== null && (
          <button type="button" onClick={secondary.onClick}>
            {secondary.label}
          </button>
        )}
      </div>
    </section>
  );
}

export function Feedback({ children }: { children: ReactNode }) {
  return <p className={styles.feedback}>{children}</p>;
}

/** What the server expected of the scanners, and what they did instead. */
export function Unmet({ results }: { results: readonly Expectation[] }) {
  return (
    <ul className={styles.unmet}>
      {results.map(({ what, expected, actual }) => (
        <li key={what}>
          {what}: expected {expected}, got {actual}
        </li>
      ))}
    </ul>
  );
}

export function Results({ rows }: { rows: readonly (readonly [string, number])[] }) {
  return (
    <dl className={styles.results}>
      {rows.map(([name, value]) => (
        <div key={name}>
          <dt>{name}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}

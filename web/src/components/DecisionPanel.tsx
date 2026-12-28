import type { ReactNode } from 'react';
import type { Expectation } from '../api/types.ts';
import { whole } from '../text/words.ts';
import { Icon } from './Icon.tsx';
import styles from './DecisionPanel.module.css';

export interface PanelAction {
  readonly label: string;
  readonly forward?: boolean;
  readonly onClick: () => void;
}

interface Props {
  readonly label: string;
  readonly title: string;
  readonly body: string;
  readonly children?: ReactNode;
  readonly primary: PanelAction | null;
  readonly secondary: PanelAction | null;
  /** The server is at work. The button stays where it is, so that focus does too. */
  readonly working: boolean;
}

export function DecisionPanel(props: Props) {
  const { label, title, body, children, primary, secondary, working } = props;
  return (
    <section className={styles.panel} aria-label="What is happening">
      <div>
        <p className={styles.label}>{label}</p>
        <h2 className={styles.title}>{whole(title)}</h2>
        <p>{whole(body)}</p>
        {children}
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

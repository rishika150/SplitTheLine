import type { ReactNode } from 'react';
import type { SandboxState } from '../sandbox/store.ts';
import { tell } from '../text/scanBoard.ts';
import styles from './History.module.css';

/** Every action so far. Looking back changes nothing. */
export function History({
  state: { run, now, past, asking, loading },
  onLook,
  children,
}: {
  state: SandboxState;
  onLook: (step: number) => void;
  children?: ReactNode;
}) {
  if (run === null || now === null || now.events.length === 0) {
    return null;
  }
  const first = run.origin?.step ?? 0;
  const step = past?.step ?? now.step;
  const name = (of: number) =>
    of === first
      ? 'The start'
      : (now.events.flatMap((event) => (event.step === of ? (tell(event, now)?.title ?? []) : []))[0] ??
        'An action');
  return (
    <div className={styles.history}>
      <span className={styles.where}>
        {past === null ? 'Now' : 'Past'} {step - first}/{now.step - first}
      </span>
      <input
        type="range"
        aria-label="Look back at each action"
        aria-valuetext={`${step - first} of ${now.step - first}. ${name(step)}`}
        min={first}
        max={now.step}
        value={step}
        disabled={asking !== null || loading}
        onChange={(event) => {
          onLook(event.target.valueAsNumber);
        }}
      />
      {children}
    </div>
  );
}

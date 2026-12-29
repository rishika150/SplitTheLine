import { type RefObject, useId } from 'react';
import styles from './Counterexample.module.css';

/**
 * What would go wrong, told and not carried out. The browser keeps focus inside, closes it with
 * Escape and gives focus back. Nothing in here reaches the simulation.
 */
export function Counterexample({ dialog }: { dialog: RefObject<HTMLDialogElement | null> }) {
  const title = useId();
  const body = useId();
  return (
    <dialog ref={dialog} className={styles.dialog} aria-labelledby={title} aria-describedby={body}>
      <p className={styles.label}>Counterexample · hypothetical, not simulated</p>
      <h2 id={title} className={styles.title}>
        One ticket, two green screens
      </h2>
      <div id={body}>
        <p>
          E already has Blue 02. If A opened it again on its own, both would accept ticket 146.
          Neither can hear about the other’s scan.
        </p>
        <ol className={styles.steps}>
          <li>
            <strong>At A</strong> somebody shows 146, and it would be admitted.
          </li>
          <li>
            <strong>At E</strong> somebody shows a copy of 146, and it would be admitted too.
          </li>
        </ol>
        <p>
          So A stays locked for Blue 02, however long it takes. It can safely show E the same code
          again, and get the receipt that way.
        </p>
      </div>
      <button
        type="button"
        className={styles.close}
        onClick={() => {
          dialog.current?.close();
        }}
      >
        Back to the decision
      </button>
    </dialog>
  );
}

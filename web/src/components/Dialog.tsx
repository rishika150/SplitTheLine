import { type ReactNode, type RefObject, useId } from 'react';
import styles from './Dialog.module.css';

/** The browser keeps focus inside, closes it with Escape and gives focus back. */
export function Dialog({
  dialog,
  title,
  children,
  actions,
}: {
  dialog: RefObject<HTMLDialogElement | null>;
  title: string;
  children: ReactNode;
  /** Something to decide. Without it the dialog can only be closed. */
  actions?: ReactNode;
}) {
  const id = useId();
  return (
    <dialog ref={dialog} className={styles.dialog} aria-labelledby={id}>
      <h2 id={id} className={styles.title}>
        {title}
      </h2>
      {children}
      {actions ?? (
        <button
          type="button"
          className="primary"
          onClick={() => {
            dialog.current?.close();
          }}
        >
          Close
        </button>
      )}
    </dialog>
  );
}

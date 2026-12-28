import { type ReactNode, type RefObject, useId } from 'react';
import styles from './Dialog.module.css';

/** The browser keeps focus inside, closes it with Escape and gives focus back. */
export function Dialog({
  dialog,
  title,
  children,
}: {
  dialog: RefObject<HTMLDialogElement | null>;
  title: string;
  children: ReactNode;
}) {
  const id = useId();
  return (
    <dialog ref={dialog} className={styles.dialog} aria-labelledby={id}>
      <h2 id={id} className={styles.title}>
        {title}
      </h2>
      {children}
      <button
        type="button"
        className="primary"
        onClick={() => {
          dialog.current?.close();
        }}
      >
        Close
      </button>
    </dialog>
  );
}

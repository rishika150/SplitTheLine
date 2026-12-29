import { type ReactNode, useRef, useState } from 'react';
import { Dialog } from '../../src/components/Dialog.tsx';
import dialogStyles from '../../src/components/Dialog.module.css';
import { Icon, type IconName } from '../../src/components/Icon.tsx';
import styles from '../workspace.module.css';
import { problemText } from '../words.ts';

/** Something that went wrong, said at once by screen readers. */
export function Problem({ text }: { text: string | null }) {
  return (
    <div role="alert">
      {text !== null && (
        <p className={styles.problem}>
          <Icon name="unknown" />
          {text}
        </p>
      )}
    </div>
  );
}

/** A state in words, with a shape that says the same. */
export function Tag({
  icon,
  tone = 'plain',
  children,
}: {
  icon: IconName;
  tone?: 'plain' | 'good' | 'waiting' | 'bad';
  children: ReactNode;
}) {
  return (
    <span className={styles.tag} data-tone={tone}>
      <Icon name={icon} size={16} />
      {children}
    </span>
  );
}

export function Letter({ name }: { name: string }) {
  return <span className={styles.letter}>{name}</span>;
}

/**
 * A button for something that cannot be undone. It asks first, and stays open if it did not work.
 */
export function Decision({
  label,
  title,
  confirm,
  children,
  run,
  primary = true,
  disabled = false,
}: {
  label: string;
  title: string;
  confirm: string;
  children: ReactNode;
  run: () => Promise<void>;
  primary?: boolean;
  disabled?: boolean;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [isRunning, setRunning] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const carryOut = async () => {
    setRunning(true);
    setProblem(null);
    try {
      await run();
      dialog.current?.close();
    } catch (error) {
      setProblem(problemText(error));
    } finally {
      setRunning(false);
    }
  };
  return (
    <>
      <button
        type="button"
        className={primary ? 'primary' : ''}
        disabled={disabled}
        onClick={() => {
          setProblem(null);
          dialog.current?.showModal();
        }}
      >
        {label}
      </button>
      <Dialog
        dialog={dialog}
        title={title}
        actions={
          <div className={dialogStyles.actions}>
            <button
              type="button"
              className="primary"
              disabled={isRunning}
              onClick={() => {
                void carryOut();
              }}
            >
              {confirm}
            </button>
            <button
              type="button"
              disabled={isRunning}
              onClick={() => {
                dialog.current?.close();
              }}
            >
              Not now
            </button>
          </div>
        }
      >
        {children}
        <Problem text={problem} />
      </Dialog>
    </>
  );
}

const TIME = new Intl.DateTimeFormat('en', { dateStyle: 'medium', timeStyle: 'short' });

export function Time({ at }: { at: string }) {
  return <time dateTime={at}>{TIME.format(new Date(at))}</time>;
}

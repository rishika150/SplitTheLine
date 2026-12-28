import type { ReactNode } from 'react';
import styles from './Header.module.css';
import { Mark } from './Mark.tsx';

/** @param children the one thing that can be done from here: a link or a button */
export function Header({ children }: { children: ReactNode }) {
  return (
    <header className={styles.header}>
      <Mark />
      <span className={styles.name}>Split the Line</span>
      <span className={styles.context}>Admission simulator</span>
      <div className={styles.action}>{children}</div>
    </header>
  );
}

import styles from './Header.module.css';

export function Header({ event }: { event: string | null }) {
  return (
    <header className={styles.header}>
      <svg
        aria-hidden="true"
        width="29"
        height="27"
        viewBox="0 0 30 28"
        fill="none"
        strokeWidth="3.6"
        strokeLinecap="round"
      >
        <path stroke="#5d47bd" d="M3 22h5C17 22 12 6 22 6h5" />
        <path stroke="#ec885d" d="M3 6h5c3 0 4 2 5 4m4 8q2 4 6 4h4" />
      </svg>
      <span className={styles.name}>Split the Line</span>
      <span className={styles.divider} aria-hidden="true">
        /
      </span>
      <span className={styles.context}>Admission simulator</span>
      <span className={styles.event}>{event}</span>
    </header>
  );
}

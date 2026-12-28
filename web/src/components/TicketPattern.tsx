import styles from './TicketPattern.module.css';

const THREADS = 33;

/** The flowing threads on a ticket: one curve, drawn again and again while its ends move. */
const PATHS = Array.from({ length: THREADS }, (_, index) => {
  const t = index / (THREADS - 1);
  return (
    `M${55 + t * 115} 118 C${115 + t * 90} ${109 - t * 134},` +
    `${146 + t * 118} ${106 - t * 168},286 ${-28 + t * 134}`
  );
});

/** @param mirrored turns the same pattern upside down, for the second scanner */
export function TicketPattern({ mirrored }: { mirrored: boolean }) {
  return (
    <svg
      aria-hidden="true"
      className={styles.pattern}
      viewBox="0 0 268 102"
      preserveAspectRatio="none"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.15"
    >
      <g transform={mirrored ? 'translate(0 102) scale(1 -1)' : undefined}>
        {PATHS.map((path) => (
          <path key={path} d={path} opacity="0.69" />
        ))}
      </g>
    </svg>
  );
}

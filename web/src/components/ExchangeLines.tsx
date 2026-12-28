import type { Exchange } from '../text/exchange.ts';
import styles from './ExchangeLines.module.css';

/** What passed between the two scanners, as far as the chosen perspective knows. */
export function ExchangeLines({
  lines,
  otherwise,
}: {
  lines: readonly Exchange[];
  otherwise: string;
}) {
  if (lines.length === 0) {
    return <p className={styles.nothing}>{otherwise}</p>;
  }
  return (
    <ul className={styles.lines}>
      {lines.map((line) => (
        <li key={line.text} data-state={line.state}>
          {line.text}
          {line.towards !== null && <Arrow line={line} towards={line.towards} />}
        </li>
      ))}
    </ul>
  );
}

/** Goes all the way if the message arrived, breaks off if it was lost, and stays open otherwise. */
function Arrow({ line, towards }: { line: Exchange; towards: 'left' | 'right' }) {
  const { state, fresh } = line;
  return (
    <svg aria-hidden="true" viewBox="0 0 240 24">
      <g transform={towards === 'left' ? 'translate(240 0) scale(-1 1)' : undefined}>
        <path
          d={state === 'open' ? 'M0 12H112' : 'M0 12H235'}
          stroke="currentColor"
          strokeWidth="1.5"
          opacity="0.65"
          strokeDasharray={state === 'arrived' ? undefined : state === 'lost' ? '4 5' : '1.5 5'}
          strokeLinecap="round"
        />
        {state !== 'open' && (
          <path d="M228 7L235 12 228 17" stroke="currentColor" strokeWidth="1.6" fill="none" />
        )}
        {state === 'open' && <circle cx="4" cy="12" r="4" fill="currentColor" />}
        {fresh && state !== 'open' && (
          <circle className={styles.packet} data-state={state} cx="4" cy="12" r="4" />
        )}
        {state === 'lost' && (
          <g>
            <circle cx="120" cy="12" r="10" className={styles.mark} />
            <path d="M116 8l8 8m-8 0 8-8" stroke="currentColor" strokeWidth="1.7" />
          </g>
        )}
      </g>
    </svg>
  );
}

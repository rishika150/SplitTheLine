import { type Past, type Until, coming, going, layers, moving } from '../motion/layers.tsx';
import motion from '../motion/motion.module.css';
import { TIMES, type Travel } from '../motion/plan.ts';
import type { Exchange } from '../text/exchange.ts';
import styles from './ExchangeLines.module.css';

interface Props {
  readonly lines: readonly Exchange[];
  readonly otherwise: string;
  /** What each row was before, and what stood there while there was no line at all. */
  readonly before: (row: Exchange['row']) => readonly Until<Exchange>[];
  readonly nothing: Until<{ text: string }> | null;
  readonly travels: readonly Travel[];
}

/** What passed between the two scanners, as far as the chosen perspective knows. */
export function ExchangeLines({ lines, otherwise, before, nothing, travels }: Props) {
  if (lines.length === 0) {
    return <p className={styles.nothing}>{otherwise}</p>;
  }
  return (
    <ul className={styles.lines}>
      {nothing !== null && (
        <li className={`${motion.was} ${styles.before}`} {...going(nothing.until)}>
          <span data-was={nothing.text} />
        </li>
      )}
      {lines.map((line) => (
        <Line
          key={line.row}
          line={line}
          before={before(line.row)}
          travel={travels.find(({ row }) => row === line.row)}
        />
      ))}
    </ul>
  );
}

function Line({
  line,
  before,
  travel,
}: {
  line: Exchange;
  before: readonly Until<Exchange>[];
  travel: Travel | undefined;
}) {
  const { past, since } = layers(line, before, ({ text, state }) => `${state} ${text}`);
  return (
    <li data-row={line.row}>
      {past.map((one: Past<Exchange>) => (
        <div
          key={one.until}
          className={motion.was}
          {...going(one.until)}
          data-state={one.state}
        >
          <div {...coming(one.since)}>
            <span data-was={one.text} />
            <Arrow line={one} />
          </div>
        </div>
      ))}
      <div {...coming(since)} data-state={line.state}>
        {line.text}
        <Arrow line={line} />
      </div>
      {travel !== undefined && line.towards !== null && (
        <Code towards={line.towards} travel={travel} />
      )}
    </li>
  );
}

const mirror = (towards: 'left' | 'right') =>
  towards === 'left' ? 'translate(240 0) scale(-1 1)' : undefined;

/** Goes all the way if the message arrived, breaks off if it was lost, and stays open otherwise. */
function Arrow({ line: { state, towards } }: { line: Exchange }) {
  if (towards === null) {
    return null;
  }
  return (
    <svg aria-hidden="true" viewBox="0 0 240 24">
      <g transform={mirror(towards)}>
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
        {/* The sender still has it. */}
        {state !== 'arrived' && <circle cx="4" cy="12" r="4" fill="currentColor" />}
        {state === 'lost' && <Cross />}
      </g>
    </svg>
  );
}

const Cross = () => (
  <>
    <circle cx="120" cy="12" r="10" className={styles.mark} />
    <path d="M116 8l8 8m-8 0 8-8" stroke="currentColor" strokeWidth="1.7" />
  </>
);

/** The code on its way. It looks the same whatever will become of it. */
function Code({ towards, travel }: { towards: 'left' | 'right'; travel: Travel }) {
  const { way, at, end } = travel;
  return (
    <svg aria-hidden="true" viewBox="0 0 240 24" className={styles.over}>
      <g transform={mirror(towards)}>
        <circle
          className={motion.code}
          style={moving(at, end)}
          data-way={way}
          cx="4"
          cy="12"
          r="4"
          fill="currentColor"
        />
        {way === 'lost' && (
          <g className={`${motion.mark} ${styles.lost}`} style={moving(end, end + TIMES.mark)}>
            <Cross />
          </g>
        )}
      </g>
    </svg>
  );
}

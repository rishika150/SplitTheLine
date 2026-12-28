import type { ScannerCard } from '../text/cards.ts';
import type { ScanResult, ScanSymbol } from '../text/words.ts';
import { whole } from '../text/words.ts';
import { Icon, type IconName } from './Icon.tsx';
import styles from './ScannerPanel.module.css';
import { TicketPattern } from './TicketPattern.tsx';

export type Tint = 'lavender' | 'apricot';

const SYMBOLS: Readonly<Record<ScanSymbol, IconName>> = {
  admitted: 'check',
  elsewhere: 'closed',
  locked: 'locked',
  refused: 'cross',
  restarted: 'restart',
};

export function ScannerPanel({ card, tint }: { card: ScannerCard; tint: Tint }) {
  const { scans, because } = card;
  // An answer takes the place of the note, unless the note is the reason for it.
  const noted = because !== null || !scans.some(({ tone }) => tone !== 'restarted');
  return (
    <section className={styles.panel} data-tint={tint} aria-label={`Scanner ${card.name}`}>
      <div className={styles.band}>
        <TicketPattern mirrored={tint === 'apricot'} />
        <span className={styles.kind}>Scanner</span>
        <strong className={styles.letter}>{card.name}</strong>
        {card.battery !== null && <Battery percent={card.battery} />}
      </div>
      <div className={styles.info}>
        <p className={styles.status} data-icon={card.icon}>
          <span data-line="">
            <Icon name={card.icon} />
            {whole(card.status)}
          </span>
        </p>
        {noted && (
          <p className={styles.note}>
            {because === null ? card.note : <Known note={card.note} ticket={because} />}
          </p>
        )}
        {scans.length > 0 && (
          <ul className={styles.scans} aria-label="In this step">
            {scans.map((scan) => (
              <Row key={scan.text} scan={scan} known={because} />
            ))}
          </ul>
        )}
        {card.others !== null && <p className={styles.others}>{whole(card.others)}</p>}
      </div>
    </section>
  );
}

function Row({
  scan: { text, tone, symbol, ticket },
  known,
}: {
  scan: ScanResult;
  known: number | null;
}) {
  return (
    <li data-tone={tone}>
      <span data-line="">
        <Icon name={SYMBOLS[symbol]} size={13} />
        <span>
          {ticket !== null && ticket === known ? <Known note={text} ticket={ticket} /> : text}
        </span>
      </span>
    </li>
  );
}

/** The scanner had this ticket on record already. The same mark is on the record and on the refusal. */
function Known({ note, ticket }: { note: string; ticket: number }) {
  const [before = '', after = ''] = note.split(String(ticket));
  return (
    <>
      {before}
      <span className={styles.known}>
        <span data-mark="" aria-hidden="true" />
        {ticket}
      </span>
      {after}
    </>
  );
}

function Battery({ percent }: { percent: number }) {
  return (
    <span className={styles.battery}>
      <svg aria-hidden="true" width="17" height="9" viewBox="0 0 17 9">
        <rect
          x="0.5"
          y="0.5"
          width="16"
          height="8"
          rx="2"
          fill="none"
          stroke="currentColor"
        />
        <rect x="2" y="2" width={(13 * percent) / 100} height="5" fill="currentColor" />
      </svg>
      <span className="visually-hidden">Battery </span>
      {percent}%<span className={styles.simulated}> simulated</span>
    </span>
  );
}

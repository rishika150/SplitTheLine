import type { ScannerCard } from '../text/cards.ts';
import { whole } from '../text/words.ts';
import { Icon } from './Icon.tsx';
import styles from './ScannerPanel.module.css';
import { TicketPattern } from './TicketPattern.tsx';

export type Tint = 'lavender' | 'apricot';

export function ScannerPanel({ card, tint }: { card: ScannerCard; tint: Tint }) {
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
          <Icon name={card.icon} />
          {whole(card.status)}
        </p>
        {card.scans.length === 0 ? (
          <p className={styles.note}>{card.note}</p>
        ) : (
          <ul className={styles.scans} aria-label="Scans in this step">
            {card.scans.map(({ text, tone }) => (
              <li key={text} data-tone={tone}>
                <Icon name={tone === 'admitted' ? 'check' : 'cross'} size={13} />
                {text}
              </li>
            ))}
          </ul>
        )}
        {card.others !== null && <p className={styles.others}>{whole(card.others)}</p>}
      </div>
    </section>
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

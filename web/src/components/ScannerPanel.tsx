import { Changing, type Until, Words, coming, covering, going, moving } from '../motion/layers.tsx';
import motion from '../motion/motion.module.css';
import { type Answer, TIMES } from '../motion/plan.ts';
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

type Earlier = readonly Until<ScannerCard>[];

interface Props {
  readonly card: ScannerCard;
  readonly tint: Tint;
  /** What the panel said before. The note can stay for longer than the status. */
  readonly before: { readonly status: Earlier; readonly note: Earlier };
  /** When each answer of the card is given. Empty if they have been there for a while. */
  readonly answers: readonly Answer[];
  /** Another moment or another perspective. Its texts are new elements, and nothing old moves on. */
  readonly moment: string;
}

export function ScannerPanel({ card, tint, before, answers, moment }: Props) {
  const { scans, because } = card;
  // An answer takes the place of the note, unless the note is the reason for it.
  const noted = because !== null || !scans.some(({ tone }) => tone !== 'restarted');
  const reason = answers[scans.findIndex(({ ticket }) => ticket !== null && ticket === because)];
  const [first] = answers;
  const [replaced] = before.note;
  return (
    <section className={styles.panel} data-tint={tint} aria-label={`Scanner ${card.name}`}>
      <div className={styles.band}>
        <TicketPattern mirrored={tint === 'apricot'} />
        <span className={styles.kind}>Scanner</span>
        <strong className={styles.letter}>{card.name}</strong>
        {card.battery !== null && <Battery percent={card.battery} />}
      </div>
      <div className={styles.info} key={moment}>
        <Changing
          as="p"
          now={card}
          before={before.status}
          text={({ status }) => whole(status)}
          look={({ icon }) => ({ className: styles.status, 'data-icon': icon })}
          symbol={({ icon }) => <Icon name={icon} />}
        />
        {noted && because === null && (
          <Changing
            as="p"
            now={card}
            before={before.note}
            text={({ note }) => note}
            look={() => ({ className: styles.note })}
          />
        )}
        {because !== null && (
          <p className={styles.note}>
            <Known note={card.note} ticket={because} since={reason?.turn ?? null} />
          </p>
        )}
        {scans.length > 0 && (
          <div className={motion.changing}>
            {!noted && first !== undefined && replaced !== undefined && (
              <p className={`${styles.note} ${motion.was}`} {...going(first.at)}>
                <Words of={replaced.note} />
              </p>
            )}
            <ul className={styles.scans} aria-label="In this step">
              {scans.map((scan, index) => (
                <Row key={scan.text} scan={scan} answer={answers[index]} known={because} />
              ))}
            </ul>
          </div>
        )}
        {card.others !== null && (
          <Changing
            as="p"
            now={card}
            before={before.status}
            text={({ others }) => whole(others ?? '')}
            look={() => ({ className: styles.others })}
          />
        )}
      </div>
    </section>
  );
}

/** The ticket is there first, and says nothing yet. The answer comes with its symbol and colour. */
function Row({
  scan: { text, tone, symbol, ticket },
  answer,
  known,
}: {
  scan: ScanResult;
  answer: Answer | undefined;
  known: number | null;
}) {
  const icon = <Icon name={SYMBOLS[symbol]} size={13} />;
  const content = (
    <>
      {icon}
      <span>
        {ticket !== null && ticket === known ? (
          <Known note={text} ticket={ticket} since={null} />
        ) : (
          text
        )}
      </span>
    </>
  );
  if (answer === undefined) {
    return (
      <li data-tone={tone}>
        <span data-line="">{content}</span>
      </li>
    );
  }
  return (
    <li data-tone={tone}>
      {ticket !== null && (
        <span className={motion.was} data-held="" {...going(answer.turn + TIMES.leave)}>
          <span className={motion.enter} style={moving(answer.at, answer.turn)} data-line="">
            {icon}
            <Words of={String(ticket)} />
          </span>
        </span>
      )}
      <span {...(ticket === null ? coming(answer.turn) : covering(answer.turn))} data-line="">
        {content}
      </span>
    </li>
  );
}

/** The scanner had this ticket on record already. The same mark is on the record and on the refusal. */
function Known({ note, ticket, since }: { note: string; ticket: number; since: number | null }) {
  const [before = '', after = ''] = note.split(String(ticket));
  return (
    <>
      {before}
      <span className={styles.known}>
        <span {...coming(since)} data-mark="" aria-hidden="true" />
        {ticket}
      </span>
      {after}
    </>
  );
}

function Battery({ percent }: { percent: number }) {
  return (
    <span className={styles.battery} data-low={percent <= 20}>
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

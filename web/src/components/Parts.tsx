import type { ReactNode } from 'react';
import { type Moment, TICKET } from '../sandbox/handover.ts';
import { type Item, nameOf } from '../sandbox/moves.ts';
import type { SandboxState } from '../sandbox/store.ts';
import { type Lane, type Told, obstacleText } from '../text/scanBoard.ts';
import { Icon } from './Icon.tsx';
import styles from './ScanBoard.module.css';

/** What the board has to say at the moment, whatever the reason. */
export function said({ slow, obstacle, problem }: SandboxState, told: Told | null): Told {
  if (slow) {
    return { title: 'Waiting for an answer', note: 'There is no result yet.' };
  }
  if (obstacle !== null) {
    return {
      title: 'That is not possible',
      note: `${obstacleText(obstacle)} Nothing has happened.`,
    };
  }
  if (told === null && problem !== null) {
    return { title: 'Not ready', note: 'There is nothing to show yet.' };
  }
  return told ?? { title: 'Getting ready', note: 'The scanners are being set up.' };
}

/** Read out once for every answer, also if it is the same one again. */
export function Said({
  state,
  told,
  moment,
}: {
  state: SandboxState;
  told: Told | null;
  moment: Moment | null;
}) {
  const { title, note } = said(state, told);
  return (
    <div className={styles.message} role="status">
      <div key={`${moment?.step ?? ''} ${state.obstacle ?? ''} ${state.slow}`}>
        <h2>{title}</h2>
        <p>{note}</p>
      </div>
    </div>
  );
}

/** What is drawn in the middle. A number that was admitted already can only be a copy. */
export function faceOf(item: Item | null, moment: Moment | null) {
  const [kind, value] =
    item?.kind === 'code'
      ? [{ REQUEST: 'Request', GRANT: 'Handover', RECEIPT: 'Receipt' }[item.code.type], `${item.code.from} → ${item.code.to}`]
      : [
          moment !== null &&
          item !== null &&
          moment.view.groups.some(({ admittedTickets }) => admittedTickets.includes(item.ticket))
            ? 'Copy of'
            : 'Ticket',
          String(item?.ticket ?? TICKET),
        ];
  return (
    <>
      <span>{kind}</span> <strong>{value}</strong>
    </>
  );
}

export const whatFor = (item: Item, scanner: string): string =>
  item.kind === 'ticket'
    ? `Scan ticket ${item.ticket} at ${scanner}`
    : `Show the ${nameOf(item.code)} to ${scanner}`;

export function LaneCard({
  lane: { name, role, battery, ready, there, status, note, answer },
  side,
  blocked,
  does,
  onPress,
  children,
}: {
  lane: Lane;
  /** Where it stands on the board. In the whole entrance they simply follow one another. */
  side?: 'left' | 'right';
  blocked: boolean;
  does: string | null;
  onPress: (scanner: string) => void;
  children?: ReactNode;
}) {
  return (
    <section
      className={styles.lane}
      aria-label={`Scanner ${name}`}
      data-side={side}
      data-drop={there && does !== null ? name : undefined}
      data-ready={ready}
      data-there={there}
    >
      <p className={styles.device}>
        <span>{role}</span>
        {battery !== null && there && <Battery percent={battery} />}
      </p>
      <p className={styles.letter} aria-hidden="true">
        {name}
      </p>
      {answer !== null && (
        <p key={answer.id} className={styles.answer} data-tone={answer.tone}>
          <Icon name={answer.tone === 'admitted' ? 'check' : 'cross'} size={13} />
          {answer.text}
        </p>
      )}
      <p className={styles.status}>{status}</p>
      <p className={styles.note}>{note}</p>
      {children}
      {/* All of the card can be pressed. The words on it stay ordinary text. */}
      {there && does !== null && (
        <button
          type="button"
          className={styles.press}
          aria-disabled={blocked}
          onClick={() => {
            onPress(name);
          }}
        >
          <span className="visually-hidden">{does}</span>
        </button>
      )}
    </section>
  );
}

function Battery({ percent }: { percent: number }) {
  return (
    <span className={styles.battery} data-low={percent <= 20}>
      <span className="visually-hidden">Simulated battery </span>
      {percent}%
      <svg aria-hidden="true" viewBox="0 0 24 12">
        <rect x="1" y="1" width="19" height="10" rx="2" fill="none" stroke="currentColor" strokeWidth="1.5" />
        <rect x="3" y="3" width={Math.max(2, (15 * percent) / 100)} height="6" fill="currentColor" />
        <path d="M23 4v4" stroke="currentColor" strokeWidth="2" />
      </svg>
    </span>
  );
}

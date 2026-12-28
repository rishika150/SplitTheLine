import type { ScannerName, SandboxState } from '../sandbox/store.ts';
import { TICKET } from '../sandbox/store.ts';
import type { BoardText, Lane } from '../text/scanBoard.ts';
import { STORY_GROUP } from '../text/words.ts';
import { Icon } from './Icon.tsx';
import styles from './ScanBoard.module.css';
import { useTicketDrag } from './useTicketDrag.ts';

interface Props {
  readonly state: SandboxState;
  /** Null until the server has said where things are. */
  readonly text: BoardText | null;
  readonly onScan: (scanner: ScannerName) => void;
  readonly onHandover: () => void;
  readonly onHelp: () => void;
}

/** One ticket, two scanners, and what the last one of them said. */
export function ScanBoard({ state, text, onScan, onHandover, onHelp }: Props) {
  const { asking, slow, loading, settling, problem } = state;
  const blocked = text === null || loading || asking !== null || problem !== null;
  const ticket = useTicketDrag((target) => {
    if (target === 'A' || target === 'E') {
      onScan(target);
    }
  }, onHelp);
  const [a, e] = text?.lanes ?? [gettingReady('A'), gettingReady('E')];
  return (
    <section
      className={styles.surface}
      aria-label="Scanner board"
      aria-busy={asking !== null || loading}
      data-settling={settling}
      onKeyDown={(event) => {
        // A key that is held down is one press.
        if (event.repeat && (event.key === 'Enter' || event.key === ' ')) {
          event.preventDefault();
        }
      }}
    >
      <p className={styles.bar}>
        <strong>{STORY_GROUP}</strong>
        <span>{text?.tickets}</span>
        {text !== null && (
          <span className={styles.connection}>
            <Icon name={text.connection.offline ? 'offline' : 'online'} size={18} />
            {text.connection.text}
          </span>
        )}
      </p>
      <div className={styles.board}>
        <Flow />
        <div className={styles.place}>
          <button type="button" className={styles.ticket} {...ticket}>
            <span>Ticket</span>
            <strong>{TICKET}</strong>
            <span className="visually-hidden">, how to scan it</span>
          </button>
        </div>
        {a && <LaneCard lane={a} blocked={blocked} onScan={onScan} />}
        {e && <LaneCard lane={e} blocked={blocked} onScan={onScan} />}
      </div>
      <div className={styles.lower}>
        <div className={styles.message} role="status">
          {/* The same answer again is a new one, for screen readers as well. */}
          <div key={slow ? 'slow' : text?.moment}>
            <h2>{slow ? `Waiting for ${asking ?? 'the simulator'}` : (text?.title ?? 'Getting ready')}</h2>
            <p>{slow ? 'There is no answer yet.' : (text?.note ?? 'The scanners are being set up.')}</p>
          </div>
        </div>
        <Main next={text?.next ?? 'scan'} blocked={blocked} onScan={onScan} onHandover={onHandover} />
      </div>
    </section>
  );
}

/** Always the same button in the same place, so that focus stays on it. */
function Main({
  next,
  blocked,
  onScan,
  onHandover,
}: {
  next: BoardText['next'];
  blocked: boolean;
  onScan: Props['onScan'];
  onHandover: () => void;
}) {
  const label = {
    scan: 'Scan at A',
    'scan-again': 'Scan again at A',
    handover: 'Open the guided story',
  }[next];
  return (
    <button
      type="button"
      className={`primary ${styles.main ?? ''}`}
      aria-disabled={blocked && next !== 'handover'}
      onClick={() => {
        if (next === 'handover') {
          onHandover();
        } else {
          onScan('A');
        }
      }}
    >
      {label}
      <Icon name="forward" size={15} />
    </button>
  );
}

function LaneCard({
  lane: { name, role, battery, ready, status, note, answer },
  blocked,
  onScan,
}: {
  lane: Lane;
  blocked: boolean;
  onScan: Props['onScan'];
}) {
  return (
    <section
      className={styles.lane}
      aria-label={`Scanner ${name}`}
      data-lane={name}
      data-drop={name}
      data-ready={ready}
    >
      <p className={styles.device}>
        <span>{role}</span>
        {battery !== null && <Battery percent={battery} />}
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
      {/* All of the card can be pressed. The words on it stay ordinary text. */}
      <button
        type="button"
        className={styles.press}
        aria-disabled={blocked}
        onClick={() => {
          onScan(name);
        }}
      >
        <span className="visually-hidden">
          Scan ticket {TICKET} at {name}
        </span>
      </button>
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

const LINES = Array.from({ length: 15 }, (_, index) => {
  const middle = 136 + 2 * index;
  return `M0 150Q250 ${70 + 6 * index} 375 ${middle}T625 ${middle}Q750 ${220 - 5 * index} 1000 150`;
});

/** The lane, from one side to the other. It stands still and says nothing. */
function Flow() {
  return (
    <svg className={styles.flow} viewBox="0 0 1000 300" preserveAspectRatio="none" aria-hidden="true">
      {LINES.map((line) => (
        <path key={line} d={line} fill="none" stroke="currentColor" />
      ))}
    </svg>
  );
}

const gettingReady = (name: ScannerName): Lane => ({
  name,
  role: name === 'A' ? 'Scanner' : 'Spare',
  battery: null,
  ready: false,
  status: 'Getting ready',
  note: 'No records yet',
  answer: null,
});

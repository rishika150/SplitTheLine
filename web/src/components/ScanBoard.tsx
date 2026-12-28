import { useId, useRef, useState } from 'react';
import type { Action } from '../api/client.ts';
import { type Moment, type Point, type ScannerName, TICKET, groupIn } from '../sandbox/handover.ts';
import {
  type Failure,
  type Item,
  type Move,
  RELEASE_ANYWAY,
  handOver,
  itemsIn,
  nameOf,
  nextMove,
  sameItem,
} from '../sandbox/moves.ts';
import type { SandboxState } from '../sandbox/store.ts';
import { type Lane, boardText, obstacleText } from '../text/scanBoard.ts';
import { STORY_GROUP } from '../text/words.ts';
import { Failures } from './Failures.tsx';
import { Icon } from './Icon.tsx';
import { Outcome } from './Outcome.tsx';
import { Release } from './Release.tsx';
import styles from './ScanBoard.module.css';
import { useTicketDrag } from './useTicketDrag.ts';

interface Props {
  readonly state: SandboxState;
  readonly onAct: (action: Action) => void;
  readonly onExperiment: (point: Point, failure: Failure) => void;
  readonly onRestart: () => void;
  readonly onGoOn: () => void;
  readonly onLook: (step: number) => void;
  readonly onHelp: () => void;
}

/** Two scanners, what one can hold out to them, and what the last one of them said. */
export function ScanBoard(props: Props) {
  const { state, onAct, onExperiment, onRestart, onGoOn, onLook, onHelp } = props;
  const { now, options, past, before, asking, slow, loading, settling, problem, obstacle } = state;
  const release = useRef<HTMLDialogElement>(null);
  const toggle = useRef<HTMLButtonElement>(null);
  const [open, setOpen] = useState(false);
  const [picked, setPicked] = useState<Item | null>(null);
  const failures = useId();
  const shown = past ?? now;
  const text = shown && boardText(shown);
  const move = now && nextMove(now);
  const items = now === null ? [] : itemsIn(now);
  const item =
    past !== null
      ? nextMove(past).item // What was there to be held out then.
      : (items.find((one) => picked !== null && sameItem(one, picked)) ?? move?.item ?? null);
  const waiting = now === null || loading || asking !== null || problem !== null;
  const blocked = waiting || past !== null;

  const carryOut = (does: Move['does']) => {
    if (blocked || settling) {
      return; // The answer has only just come, so this press was meant for what was there before.
    }
    if (does === 'release') {
      release.current?.showModal();
    } else if (does === 'restart') {
      onRestart();
    } else {
      onAct(does);
    }
  };
  const holdOut = (scanner: string) => {
    if (now !== null && item !== null && isName(scanner)) {
      carryOut(handOver(item, scanner, now));
    }
  };
  /** The result is above the choices, so they make room, and focus goes to what opens them. */
  const close = () => {
    setOpen(false);
    toggle.current?.focus();
  };
  const drag = useTicketDrag(holdOut, onHelp);
  const lanes = text?.lanes ?? [gettingReady('A'), gettingReady('E')];
  const said = slow
    ? { title: 'Waiting for an answer', note: 'There is no result yet.' }
    : obstacle !== null
      ? { title: 'That is not possible', note: `${obstacleText(obstacle)} Nothing has happened.` }
      : (text ?? { title: 'Getting ready', note: 'The scanners are being set up.' });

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
      <div className={styles.board} data-past={past !== null}>
        <Flow />
        <div className={styles.place}>
          <button type="button" className={styles.ticket} data-kind={item?.kind} {...drag}>
            {faceOf(item, shown)}
            <span className="visually-hidden">, how to use it</span>
          </button>
          {past === null && items.length > 1 && (
            <div className={styles.items} role="group" aria-label="What to hold out">
              {items.map((one) => (
                <button
                  key={one.kind === 'ticket' ? one.ticket : one.code.id}
                  type="button"
                  aria-pressed={item !== null && sameItem(one, item)}
                  onClick={() => {
                    setPicked(one);
                  }}
                >
                  {one.kind === 'ticket' ? (
                    <>
                      <span className="visually-hidden">Ticket </span>
                      {one.ticket}
                    </>
                  ) : (
                    <>
                      Code<span className="visually-hidden"> of the {nameOf(one.code)}</span>
                    </>
                  )}
                </button>
              ))}
            </div>
          )}
        </div>
        {lanes.map((lane, index) => (
          <LaneCard
            key={index}
            lane={lane}
            side={index === 0 ? 'left' : 'right'}
            blocked={blocked}
            does={past === null && item !== null ? whatFor(item, lane.name) : null}
            onPress={holdOut}
          />
        ))}
      </div>
      <div className={styles.lower}>
        <div className={styles.message} role="status">
          {/* The same answer again is a new one, for screen readers as well. */}
          <div key={`${shown?.step ?? ''} ${obstacle ?? ''} ${slow}`}>
            <h2>{said.title}</h2>
            <p>{said.note}</p>
          </div>
        </div>
        <div className={styles.actions}>
          {past !== null ? (
            <button
              type="button"
              onClick={() => {
                onLook(Infinity);
              }}
            >
              Back to now
            </button>
          ) : (
            options !== null && (
              <button
                ref={toggle}
                type="button"
                aria-expanded={open}
                aria-controls={open ? failures : undefined}
                onClick={() => {
                  setOpen(!open);
                }}
              >
                What could go wrong?
              </button>
            )
          )}
          {/* Always the same button in the same place, so that focus stays on it. */}
          <button
            type="button"
            className="primary"
            aria-disabled={waiting}
            onClick={() => {
              if (past !== null) {
                onGoOn();
              } else if (move !== null) {
                setPicked(null);
                carryOut(move.does);
              }
            }}
          >
            {past !== null ? 'Continue from here' : (move?.label ?? `Scan ${TICKET} at A`)}
            <Icon name="forward" size={15} />
          </button>
        </div>
      </div>
      {open && past === null && now !== null && options !== null && (
        <Failures
          key={now.step}
          id={failures}
          now={now}
          options={options}
          onNow={(failure) => {
            if (failure.id === RELEASE_ANYWAY) {
              carryOut('release');
              return;
            }
            const action = failure.make(now);
            if (action !== null) {
              carryOut(action);
              close();
            }
          }}
          onElsewhere={(point, failure) => {
            if (!blocked && !settling) {
              onExperiment(point, failure);
              close();
            }
          }}
        />
      )}
      {past === null && before !== null && now !== null && <Outcome before={before} now={now} />}
      <Release
        dialog={release}
        now={now}
        onRelease={() => {
          const request = move?.item.kind === 'code' ? move.item.code : requestIn(now);
          if (request !== null) {
            onAct({ type: 'COMMIT_TRANSFER', scanner: 'A', message: request.id });
          }
        }}
      />
    </section>
  );
}

const isName = (name: string): name is ScannerName => ['A', 'E', 'F'].includes(name);

const requestIn = (now: Moment | null) =>
  now?.view.messages.findLast(({ type, group }) => type === 'REQUEST' && group === STORY_GROUP) ??
  null;

/** What is drawn in the middle. A number that was admitted already can only be a copy. */
function faceOf(item: Item | null, moment: Moment | null) {
  const [kind, value] =
    item?.kind === 'code'
      ? [{ REQUEST: 'Request', GRANT: 'Handover', RECEIPT: 'Receipt' }[item.code.type], `${item.code.from} → ${item.code.to}`]
      : [
          moment !== null &&
          item !== null &&
          groupIn(moment.view)?.admittedTickets.includes(item.ticket) === true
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

const whatFor = (item: Item, scanner: string): string =>
  item.kind === 'ticket'
    ? `Scan ticket ${item.ticket} at ${scanner}`
    : `Show the ${nameOf(item.code)} to ${scanner}`;

function LaneCard({
  lane: { name, role, battery, ready, there, status, note, answer },
  side,
  blocked,
  does,
  onPress,
}: {
  lane: Lane;
  side: 'left' | 'right';
  blocked: boolean;
  does: string | null;
  onPress: (scanner: string) => void;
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
  there: true,
  status: 'Getting ready',
  note: 'No records yet',
  answer: null,
});

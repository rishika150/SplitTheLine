import { useId, useRef, useState } from 'react';
import type { Action } from '../api/client.ts';
import {
  type Point,
  type ScannerName,
  TICKET,
  handover,
  isScanner,
} from '../sandbox/handover.ts';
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
import { type Lane, boardText } from '../text/scanBoard.ts';
import { STORY_GROUP } from '../text/words.ts';
import { Failures } from './Failures.tsx';
import { Icon } from './Icon.tsx';
import { Outcome } from './Outcome.tsx';
import { LaneCard, Said, faceOf, whatFor } from './Parts.tsx';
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
  const { now, options, past, before, asking, loading, settling, problem } = state;
  const release = useRef<HTMLDialogElement>(null);
  const toggle = useRef<HTMLButtonElement>(null);
  const [open, setOpen] = useState(false);
  const [picked, setPicked] = useState<Item | null>(null);
  const failures = useId();
  const request = now && handover(now).request;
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
    if (now !== null && item !== null && isScanner(scanner)) {
      carryOut(handOver(item, scanner, now));
    }
  };
  /** The result is above the choices, so they make room, and focus goes to what opens them. */
  const close = () => {
    setOpen(false);
    toggle.current?.focus();
  };
  const drag = useTicketDrag(holdOut, onHelp);
  const lanes = text?.lanes ?? [notReady('A', problem !== null), notReady('E', problem !== null)];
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
        {options !== null && <span className={styles.moves}>{text?.moves}</span>}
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
        <Said state={state} told={text} moment={shown} />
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
        request={request}
        onRelease={() => {
          if (request !== null) {
            onAct({ type: 'COMMIT_TRANSFER', scanner: request.to, message: request.id });
          }
        }}
      />
    </section>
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

const notReady = (name: ScannerName, failed: boolean): Lane => ({
  name,
  role: name === 'A' ? 'Scanner' : 'Spare',
  battery: null,
  ready: false,
  there: true,
  status: failed ? 'Not ready' : 'Getting ready',
  note: 'No records yet',
  answer: null,
});

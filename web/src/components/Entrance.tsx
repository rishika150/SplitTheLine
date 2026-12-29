import { type ReactNode, useId, useRef, useState } from 'react';
import type { Action } from '../api/client.ts';
import type { Message, ObserverView } from '../api/types.ts';
import {
  type Moment,
  SCANNERS,
  type ScannerName,
  TICKET,
  ask,
  deliver,
  groupIn,
  handover,
  isScanner,
  powerOf,
  scan,
  scannerIn,
} from '../sandbox/handover.ts';
import { DELAY, isPossible, nameOf } from '../sandbox/moves.ts';
import type { SandboxState } from '../sandbox/store.ts';
import { forgeryText } from '../text/reasons.ts';
import {
  activeLanes,
  availability,
  boardText,
  evidence,
  guidance,
  laneCard,
  movesText,
  safety,
  ticketsOf,
} from '../text/scanBoard.ts';
import { STORY_GROUP, sentence } from '../text/words.ts';
import styles from './Entrance.module.css';
import { Icon } from './Icon.tsx';
import { LaneCard, Said } from './Parts.tsx';
import { Release } from './Release.tsx';
import board from './ScanBoard.module.css';

interface Props {
  readonly state: SandboxState;
  readonly onAct: (action: Action) => void;
  readonly onGoOn: () => void;
  readonly onLook: (step: number) => void;
}

const PANELS = [
  ['handover', 'Handover'],
  ['scanners', 'Scanners'],
  ['codes', 'Codes'],
] as const;
type PanelName = (typeof PANELS)[number][0];

const START = {
  title: 'Nothing has happened yet.',
  note: 'Choose what to hold out, and tap a scanner.',
};

/** All six scanners and all eight lanes. What is held out is chosen once, and then goes to any of them. */
export function Entrance({ state, onAct, onGoOn, onLook }: Props) {
  const { now, options, choices, past, asking, loading, settling, problem } = state;
  const id = useId();
  const release = useRef<HTMLDialogElement>(null);
  const [lane, setLane] = useState(STORY_GROUP);
  const [holding, setHolding] = useState('ticket');
  const [typed, setTyped] = useState(String(TICKET));
  const [panel, setPanel] = useState<PanelName>('handover');
  const [answered, setAnswered] = useState<Message | null>(null);
  const shown = past ?? now;
  if (shown === null || options === null || choices === null) {
    return (
      <section className={board.surface} aria-label="Whole entrance" aria-busy="true">
        <div className={board.lower}>
          <Said state={state} told={null} moment={null} />
        </div>
      </section>
    );
  }
  const { view } = shown;
  const waiting = loading || asking !== null || problem !== null;
  const blocked = waiting || past !== null;
  const code = view.messages.find(({ id }) => id === holding);
  const forgery = choices.forgeries.find(({ name }) => name === holding);
  const number = Number(typed);
  const isTicket = code === undefined && (forgery === undefined || forgery.kind === 'TICKET');
  const wrong =
    isTicket &&
    !(Number.isInteger(number) && number >= choices.firstTicket && number <= choices.lastTicket);

  const carryOut = (action: Action) => {
    // The answer has only just come, so this press was meant for what was there before.
    if (!blocked && !settling) {
      onAct(action);
    }
  };
  const holdOut = (scanner: string) => {
    if (code !== undefined) {
      carryOut(deliver(code.id, scanner));
    } else if (forgery !== undefined) {
      carryOut({
        type: 'SHOW_FORGED',
        scanner,
        forgery: forgery.name,
        ...(forgery.kind === 'TICKET' ? { ticket: number } : { group: lane }),
      });
    } else {
      carryOut(scan(scanner, number));
    }
  };
  const what =
    code !== undefined
      ? `the ${nameOf(code)}`
      : forgery !== undefined
        ? forgeryText(forgery.name).label.toLowerCase()
        : `ticket ${typed}`;

  return (
    <section
      className={board.surface}
      aria-label="Whole entrance"
      aria-busy={waiting && problem === null}
      data-settling={settling}
      onKeyDown={(event) => {
        // A key that is held down is one press.
        if (event.repeat && (event.key === 'Enter' || event.key === ' ')) {
          event.preventDefault();
        }
      }}
    >
      <Lanes view={view} chosen={lane} onChoose={setLane} />
      <LaneLine moment={shown} lane={lane} />
      <div className={styles.hand}>
        <div className={styles.field}>
          <label htmlFor={`${id} what`}>Hold out</label>
          <select
            id={`${id} what`}
            value={code === undefined && forgery === undefined ? 'ticket' : holding}
            onChange={(event) => {
              setHolding(event.target.value);
            }}
          >
            <option value="ticket">A ticket</option>
            {view.messages.length > 0 && (
              <optgroup label="Codes on a screen">
                {view.messages.map((one) => (
                  <option key={one.id} value={one.id}>
                    {codeName(one)}
                  </option>
                ))}
              </optgroup>
            )}
            <optgroup label="Not genuine">
              {choices.forgeries.map(({ name }) => (
                <option key={name} value={name}>
                  {forgeryText(name).label}
                </option>
              ))}
            </optgroup>
          </select>
        </div>
        {isTicket && (
          <div className={styles.field}>
            <label htmlFor={`${id} number`}>Number</label>
            <input
              id={`${id} number`}
              type="number"
              inputMode="numeric"
              min={choices.firstTicket}
              max={choices.lastTicket}
              value={typed}
              aria-invalid={wrong}
              onChange={(event) => {
                setTyped(event.target.value);
              }}
            />
          </div>
        )}
        <p>
          {wrong
            ? `Tickets go from ${choices.firstTicket} to ${choices.lastTicket}.`
            : code !== undefined
              ? `For ${code.to}. Anybody can read it.`
              : forgery !== undefined
                ? forgeryText(forgery.name).aim
                : `It belongs to ${laneOfTicket(view, number)}.`}{' '}
          Tap a scanner.
        </p>
      </div>
      <div className={styles.scanners} data-past={past !== null}>
        {SCANNERS.map((name) => (
          <LaneCard
            key={name}
            lane={laneCard(shown, name, lane)}
            blocked={blocked || wrong}
            does={past === null ? `Show ${what} to ${name}` : null}
            onPress={holdOut}
          >
            <Also view={view} name={name} lane={lane} />
          </LaneCard>
        ))}
      </div>
      <div className={board.lower}>
        <Said state={state} told={shown.events.length === 0 ? START : boardText(shown, lane)} moment={shown} />
        {past !== null && (
          <div className={board.actions}>
            <button
              type="button"
              onClick={() => {
                onLook(Infinity);
              }}
            >
              Back to now
            </button>
            <button type="button" className="primary" aria-disabled={waiting} onClick={onGoOn}>
              Continue from here
              <Icon name="forward" size={15} />
            </button>
          </div>
        )}
      </div>
      {past === null && (
        <div className={styles.more}>
          <div className={styles.tabs} role="group" aria-label="What else to do">
            {PANELS.map(([name, label]) => (
              <button
                key={name}
                type="button"
                aria-pressed={panel === name}
                onClick={() => {
                  setPanel(name);
                }}
              >
                {label}
              </button>
            ))}
          </div>
          {panel === 'handover' && (
            <Handing
              key={lane}
              moment={shown}
              lane={lane}
              onAct={carryOut}
              onRelease={(request) => {
                if (!blocked && !settling) {
                  setAnswered(request);
                  // The dialog is about this request once it has been drawn.
                  requestAnimationFrame(() => {
                    release.current?.showModal();
                  });
                }
              }}
            />
          )}
          {panel === 'scanners' && <Power view={view} options={options} onAct={carryOut} />}
          {panel === 'codes' && (
            <Codes messages={view.messages} options={options} onAct={carryOut} onHold={setHolding} />
          )}
        </div>
      )}
      <Summary view={view} />
      <Release
        dialog={release}
        now={now}
        request={answered}
        onRelease={() => {
          if (answered !== null) {
            onAct({ type: 'COMMIT_TRANSFER', scanner: answered.to, message: answered.id });
          }
        }}
      />
    </section>
  );
}

const codeName = (code: Message): string =>
  `${capital(nameOf(code))} ${code.from} → ${code.to}, ${code.group}`;

const capital = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);

const laneOfTicket = (view: ObserverView, ticket: number): string =>
  view.event.groups.find(
    ({ firstTicket, lastTicket }) => ticket >= firstTicket && ticket <= lastTicket,
  )?.label ?? 'no lane';

/** Every lane with whoever has it. */
function Lanes({
  view,
  chosen,
  onChoose,
}: {
  view: ObserverView;
  chosen: string;
  onChoose: (lane: string) => void;
}) {
  const short = {
    AVAILABLE: (holder: string) => holder,
    PAUSED: () => 'waits',
    STOPPED: () => 'stopped',
    CLOSED: () => 'closed',
  };
  return (
    <div className={styles.lanes} role="group" aria-label="Lanes">
      {view.groups.map(({ label, availability: state, holder }) => (
        <button
          key={label}
          type="button"
          aria-pressed={label === chosen}
          data-state={state}
          onClick={() => {
            onChoose(label);
          }}
        >
          <strong>{label}</strong> <span>{short[state](holder ?? '')}</span>
        </button>
      ))}
    </div>
  );
}

function LaneLine({ moment, lane }: { moment: Moment; lane: string }) {
  const { view } = moment;
  const stuck = groupIn(view, lane)?.availability !== 'AVAILABLE';
  return (
    <p className={styles.line}>
      {ticketsOf(view, lane)} · {availability(view, lane)} · {movesText(view, lane)}
      {stuck && <strong> {guidance(moment, lane)}</strong>}
    </p>
  );
}

/** The other lanes of a scanner that has the chosen one. The rest of them say it already. */
function Also({ view, name, lane }: { view: ObserverView; name: ScannerName; lane: string }) {
  const lanes = activeLanes(view, name);
  const others = lanes.filter((label) => label !== lane);
  return lanes.includes(lane) && others.length > 0 ? (
    <p className={styles.also}>Also {sentence(others)}</p>
  ) : null;
}

/** Any scanner can ask any other one. Whether that makes sense is for the scanners to say. */
function Handing({
  moment: { view },
  lane,
  onAct,
  onRelease,
}: {
  moment: Moment;
  lane: string;
  onAct: (action: Action) => void;
  onRelease: (request: Message) => void;
}) {
  const { from, to } = handover({ view }, lane);
  const [asking, setAsking] = useState<string>(to);
  const [asked, setAsked] = useState<string>(from);
  const requests = view.messages.filter(
    ({ type, group }) => type === 'REQUEST' && group === lane,
  );
  const left = groupIn(view, lane)?.movesLeft ?? 0;
  return (
    <div className={styles.panel}>
      <div className={styles.fields}>
        <Choose label="Who asks" value={asking} onChange={setAsking} />
        <Choose label="Whom" value={asked} onChange={setAsked} />
        <button
          type="button"
          onClick={() => {
            onAct(ask(asking, asked, lane));
          }}
        >
          Ask for {lane}
        </button>
      </div>
      {requests.length > 0 && (
        <ul className={styles.list} aria-label="Requests">
          {requests.map((request) => {
            const { from: asker, to: holder } = request;
            const read = scannerIn(view, holder)?.requestsRead.includes(request.id) === true;
            const released = view.messages.some(
              (one) =>
                one.type === 'GRANT' &&
                one.group === lane &&
                one.from === holder &&
                one.to === asker,
            );
            return (
              <li key={request.id}>
                <span>
                  {asker} has asked {holder}.{' '}
                  {released
                    ? `${holder} has released it.`
                    : read
                      ? `${holder} has read it.`
                      : `${holder} has yet to read it.`}
                </span>
                {read && !released && (
                  <button
                    type="button"
                    onClick={() => {
                      onRelease(request);
                    }}
                  >
                    Release {lane} to {asker}
                  </button>
                )}
              </li>
            );
          })}
        </ul>
      )}
      <p>
        {left === 0
          ? 'This lane was handed over twice, and cannot go any further. Whoever had it before never gets it back.'
          : 'A spare asks, the other one reads the request, and then a person decides. To show a code, choose it under “Hold out”.'}
      </p>
    </div>
  );
}

const CONTROLS: readonly (readonly [string, string])[] = [
  ['RESTART', 'Restart'],
  ['POWER_OFF', 'Switch off'],
  ['POWER_ON', 'Switch on'],
  ['LOSE', 'Lose for good'],
  ['RECONNECT', 'Connect to the server'],
  ['DISCONNECT', 'Disconnect from the server'],
  ['UPLOAD', 'Send its journal'],
  ['CLOSE', 'Finish the event'],
];

function Power({
  view,
  options,
  onAct,
}: {
  view: ObserverView;
  options: NonNullable<SandboxState['options']>;
  onAct: (action: Action) => void;
}) {
  const [name, setName] = useState<string>('A');
  const possible = CONTROLS.filter(([type]) => isPossible({ type, scanner: name }, options));
  return (
    <div className={styles.panel}>
      <div className={styles.fields}>
        <Choose label="Scanner" value={name} onChange={setName} />
      </div>
      {possible.length === 0 ? (
        <p>{name} is lost for good. Nothing more can be done with it.</p>
      ) : (
        <div className={styles.buttons}>
          {possible.map(([type, label]) => (
            <button
              key={type}
              type="button"
              onClick={() => {
                onAct({ type, scanner: name });
              }}
            >
              {label}
            </button>
          ))}
        </div>
      )}
      {powerOf(view, name) === 'RUNNING' && (
        <p>Losing a scanner and finishing the event cannot be undone. “Restart” above begins again.</p>
      )}
    </div>
  );
}

function Codes({
  messages,
  options,
  onAct,
  onHold,
}: {
  messages: readonly Message[];
  options: NonNullable<SandboxState['options']>;
  onAct: (action: Action) => void;
  onHold: (id: string) => void;
}) {
  if (messages.length === 0) {
    return (
      <div className={styles.panel}>
        <p>There are no codes yet. The first one is a request.</p>
      </div>
    );
  }
  const states = {
    WAITING: 'not shown yet',
    DELAYED: 'read later',
    MISSED: 'shown, and not read',
    DELIVERED: 'read',
  } as const;
  return (
    <div className={styles.panel}>
      <ul className={styles.list} aria-label="Codes">
        {messages.map((code) => {
          const { id } = code;
          return (
            <li key={id}>
              <span>
                {codeName(code)}: {states[code.state]}
              </span>
              {isPossible({ type: 'DELIVER', message: id }, options) && (
                <button
                  type="button"
                  onClick={() => {
                    onHold(id);
                  }}
                >
                  Hold it out
                </button>
              )}
              {isPossible({ type: 'DROP', message: id }, options) && (
                <>
                  <button
                    type="button"
                    onClick={() => {
                      onAct({ type: 'DROP', message: id });
                    }}
                  >
                    Nobody reads it
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      onAct({ type: 'DELAY', message: id, actions: DELAY });
                    }}
                  >
                    {DELAY} actions later
                  </button>
                </>
              )}
            </li>
          );
        })}
      </ul>
    </div>
  );
}

/** Three answers that have nothing to do with each other. */
function Summary({ view }: { view: ObserverView }) {
  const { stopped, paused } = view.assessment;
  const rows: readonly (readonly [string, ReactNode])[] = [
    ['Safe', safety(view)],
    [
      'Lanes',
      [
        ...(stopped.length > 0 ? [`${sentence(stopped)} stopped for good`] : []),
        ...(paused.length > 0 ? [`${sentence(paused)} waiting`] : []),
      ].join(', ') || 'All of them can go on',
    ],
    ['What can be seen', evidence(view)],
  ];
  return (
    <dl className={styles.summary}>
      {rows.map(([name, value]) => (
        <div key={name}>
          <dt>{name}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}

function Choose({
  label,
  value,
  onChange,
}: {
  label: string;
  value: string;
  onChange: (name: string) => void;
}) {
  const id = useId();
  return (
    <div className={styles.field}>
      <label htmlFor={id}>{label}</label>
      <select
        id={id}
        value={value}
        onChange={(event) => {
          if (isScanner(event.target.value)) {
            onChange(event.target.value);
          }
        }}
      >
        {SCANNERS.map((name) => (
          <option key={name}>{name}</option>
        ))}
      </select>
    </div>
  );
}

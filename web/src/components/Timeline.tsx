import { SPEEDS, type Speed } from '../story/store.ts';
import { Icon } from './Icon.tsx';
import styles from './Timeline.module.css';

interface Props {
  /** Null where the name would tell something that this perspective does not know. */
  readonly names: readonly (string | null)[];
  readonly current: number;
  /** How many milestones have been played. */
  readonly recorded: number;
  /** Whether the current one is still being shown, and not all there yet. */
  readonly presenting: boolean;
  readonly playing: boolean;
  readonly speed: Speed;
  readonly onPlay: () => void;
  readonly onPause: () => void;
  readonly onSpeed: (speed: Speed) => void;
  readonly onBack: () => void;
  readonly onNext: () => void;
  readonly onSelect: (milestone: number) => void;
}

export function Timeline(props: Props) {
  const { names, current, recorded, presenting, playing, speed } = props;
  const atEnd = names.length > 0 && current === names.length;
  return (
    <section className={styles.timeline} aria-label="Event replay">
      <div className={styles.row}>
        <h2 className={styles.title}>Event replay</h2>
        <span className={styles.stage}>
          {names.length > 0 &&
            `${playing ? 'Playing' : 'Step'} ${current} of ${names.length}` +
              (current < recorded ? ' · recorded' : '')}
        </span>
        {/* On small screens these stay at the bottom, in reach while the scanners are in view. */}
        <div className={styles.controls} data-playback="" role="group" aria-label="Playback">
          <button
            type="button"
            className={styles.play}
            onClick={playing ? props.onPause : props.onPlay}
          >
            <Icon name={playing ? 'pause' : atEnd ? 'restart' : 'play'} size={14} />
            {playing ? 'Pause' : atEnd ? 'Watch again' : 'Play'}
          </button>
          <select
            aria-label="Playback speed"
            value={speed}
            onChange={(event) => {
              const chosen = SPEEDS.find((option) => String(option) === event.target.value);
              if (chosen !== undefined) {
                props.onSpeed(chosen);
              }
            }}
          >
            {SPEEDS.map((option) => (
              <option key={option} value={option}>
                {option}×
              </option>
            ))}
          </select>
          <button type="button" aria-disabled={current <= 1} onClick={props.onBack}>
            <Icon name="backward" size={14} />
            <span className={styles.word}>Back</span>
          </button>
          {names.length > 0 && (
            <span className={styles.count} aria-hidden="true">
              {current}/{names.length}
            </span>
          )}
          <button type="button" aria-disabled={atEnd} onClick={props.onNext}>
            <span className={styles.word}>Next</span>
            <Icon name="forward" size={14} />
          </button>
        </div>
      </div>
      <ol className={styles.track}>
        {names.map((name, index) => {
          const number = index + 1;
          const reached = number <= recorded;
          return (
            <li key={number}>
              <button
                type="button"
                data-state={
                  number === current
                    ? 'current'
                    : number < current
                      ? 'done'
                      : reached
                        ? 'recorded'
                        : 'ahead'
                }
                data-presenting={number === current && presenting}
                aria-current={number === current ? 'step' : undefined}
                aria-disabled={!reached}
                onClick={() => {
                  props.onSelect(number);
                }}
              >
                <span className={styles.number} aria-hidden="true">
                  {number}
                </span>
                <span>
                  {name !== null && <span className="visually-hidden">{`Step ${number}: `}</span>}
                  {name ?? `Step ${number}`}
                  {!reached && <span className="visually-hidden">, not reached yet</span>}
                </span>
              </button>
            </li>
          );
        })}
      </ol>
    </section>
  );
}

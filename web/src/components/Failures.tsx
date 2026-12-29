import { useState } from 'react';
import { type Moment, POINTS, type Point, handover } from '../sandbox/handover.ts';
import { type About, type Failure, failuresAt, failuresNow } from '../sandbox/moves.ts';
import type { SandboxState } from '../sandbox/store.ts';
import styles from './Failures.module.css';

const NAMES: Readonly<Record<Point, string>> = {
  before: 'Before',
  asked: 'Asked',
  read: 'Read',
  released: 'Released',
  taken: 'Taken over',
  confirmed: 'Confirmed',
};

const ABOUT: Readonly<Record<Point, string>> = {
  before: 'Nobody has asked for the lane.',
  asked: 'The spare shows its request, and nobody has read it.',
  read: 'The request has been read, and nothing has been released.',
  released: 'The lane has been released, and the spare has not read the code.',
  taken: 'The spare has the lane, and its receipt has not been read.',
  confirmed: 'The receipt has been read. The handover is complete.',
};

/** Where in the handover, and what. Both are chosen by the visitor, and the scanners do the rest. */
export function Failures({
  id,
  now,
  options,
  onNow,
  onElsewhere,
}: {
  id: string;
  now: Moment;
  options: NonNullable<SandboxState['options']>;
  onNow: (failure: Failure) => void;
  onElsewhere: (point: Point, failure: Failure) => void;
}) {
  const { point: here, from, to } = handover(now);
  const [chosen, setChosen] = useState<Point | null>(null);
  const point = chosen ?? here;
  const elsewhere = point !== here;
  const failures = elsewhere ? failuresAt(point) : failuresNow(now, options);
  const names: Readonly<Record<About, string>> = {
    from: from === 'A' ? 'Scanner A' : `Spare ${from}`,
    to: `Spare ${to}`,
    code: 'The code',
  };
  return (
    <section className={styles.panel} id={id} aria-label="What could go wrong">
      <fieldset className={styles.points}>
        <legend>When in the handover</legend>
        <div>
          {POINTS.map((one) => (
            <label key={one} data-here={one === here}>
              <input
                type="radio"
                name="point"
                checked={one === point}
                onChange={() => {
                  setChosen(one);
                }}
              />
              <span>{NAMES[one]}</span>
              {one === here && <small>now</small>}
            </label>
          ))}
        </div>
      </fieldset>
      <p className={styles.about}>
        {ABOUT[point]}
        {elsewhere && ' This starts again and takes the ordinary steps up to there.'}
      </p>
      <div className={styles.choices}>
        {(['from', 'to', 'code'] as const).map((about) => {
          const some = failures.filter((failure) => failure.about === about);
          return some.length === 0 ? null : (
            <div key={about} role="group" aria-label={names[about]}>
              <h3 aria-hidden="true">{names[about]}</h3>
              {some.map((failure) => (
                <button
                  key={failure.id}
                  type="button"
                  onClick={() => {
                    if (elsewhere) {
                      onElsewhere(point, failure);
                    } else {
                      onNow(failure);
                    }
                  }}
                >
                  {failure.label}
                </button>
              ))}
            </div>
          );
        })}
      </div>
    </section>
  );
}

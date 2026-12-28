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
  before: 'A holds the lane, and nobody has asked for it.',
  asked: 'The spare shows its request, and A has not read it.',
  read: 'A has read the request, and nothing has been released.',
  released: 'A has released the lane, and the spare has not read the code.',
  taken: 'The spare has the lane, and A has no receipt.',
  confirmed: 'A has the receipt. The handover is complete.',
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
  const { point: here, spare } = handover(now);
  const [chosen, setChosen] = useState<Point | null>(null);
  const point = chosen ?? here;
  const elsewhere = point !== here;
  const failures = elsewhere ? failuresAt(point) : failuresNow(now, options);
  const names: Readonly<Record<About, string>> = {
    A: 'Scanner A',
    spare: `Spare ${elsewhere ? 'E' : spare}`,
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
        {(['A', 'spare', 'code'] as const).map((about) => {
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

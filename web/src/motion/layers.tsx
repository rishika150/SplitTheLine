import type { CSSProperties, ReactNode } from 'react';
import type { Scene } from '../story/scenes.ts';
import styles from './motion.module.css';
import { type Motion, TIMES, lastTurn, turnOf } from './plan.ts';

/** Something as it was painted until a certain moment. */
export type Until<T> = T & { readonly until: number };
/** And since when. Null if it was there from the beginning. */
export type Past<T> = Until<T> & { readonly since: number | null };

export interface Layers<T> {
  readonly past: readonly Past<T>[];
  /** When the present one comes, or null if nothing has to come. */
  readonly since: number | null;
}

/** Puts what was painted in order. What did not change stays, and does not go and come again. */
export function layers<T>(
  now: T,
  earlier: readonly Until<T>[],
  key: (of: T) => string,
): Layers<T> {
  const past: Past<T>[] = [];
  let since: number | null = null;
  for (const one of [...earlier].sort((a, b) => a.until - b.until)) {
    const last = past.at(-1);
    if (last !== undefined && key(last) === key(one)) {
      past[past.length - 1] = { ...last, until: one.until };
    } else {
      past.push({ ...one, since });
    }
    since = one.until;
  }
  const last = past.at(-1);
  return last !== undefined && key(last) === key(now)
    ? { past: past.slice(0, -1), since: last.since }
    : { past, since };
}

/**
 * What was painted before the present scene, made from the scenes that the server had then.
 *
 * @param at when it ends. Null if nothing is known that ends it, and then it is over already.
 */
export function earlier<T>(
  scene: Scene,
  motion: Motion | null,
  make: (scene: Scene) => T,
  at: number | null,
): readonly Until<T>[] {
  if (motion === null) {
    return [];
  }
  const ends =
    scene.kind === 'server'
      ? ([
          [motion.before, turnOf(motion, 'first upload')],
          [scene.partial && { ...scene, view: scene.partial, partial: null }, lastTurn(motion)],
        ] as const)
      : ([[motion.before, at]] as const);
  return ends.flatMap(([was, until]) =>
    was === null || until === null ? [] : [{ ...make(was), until }],
  );
}

const time = (at: number, duration: number) =>
  ({ '--at': at, '--for': duration }) as CSSProperties;

/** Something comes at a moment, once what was there before it has gone. */
export const coming = (since: number | null): { className?: string | undefined; style?: CSSProperties } =>
  since === null
    ? {}
    : { className: styles.reveal, style: time(since + TIMES.leave, TIMES.reveal) };

/** The same, but on top of something that it takes the place of without a gap. */
export const covering = (since: number) => ({
  className: styles.appear,
  style: time(since + TIMES.leave, TIMES.reveal),
});

export const going = (until: number) => ({
  style: time(until, TIMES.leave),
  'aria-hidden': true as const,
});

export const moving = (at: number, end: number) => time(at, end - at);

/**
 * Words that are drawn and are no text. Whoever reads the page in another way than by looking only
 * ever finds what is true now.
 */
export const Words = ({ of }: { of: string }) => <span data-was={of} />;

interface Props<T> {
  readonly as: 'p' | 'span';
  readonly now: T;
  readonly before: readonly Until<T>[];
  readonly text: (of: T) => string;
  /** How it looks, if that depends on what it says. */
  readonly look?: (of: T) => { className?: string | undefined; 'data-icon'?: string };
  readonly symbol?: (of: T) => ReactNode;
}

/** A text that stays painted as it was until the event that changes it. */
export function Changing<T>({ as: Tag, now, before, text, look, symbol }: Props<T>) {
  const { past, since } = layers(now, before, text);
  const looks = look?.(now) ?? {};
  const { className: comes = '', style } = coming(since);
  // The whole element comes, with its border if it has one, and not only the words in it.
  const tag = (
    <Tag {...looks} className={`${looks.className ?? ''} ${comes}`.trim()} style={style}>
      {symbol === undefined ? (
        text(now)
      ) : (
        <span data-line="">
          {symbol(now)}
          {text(now)}
        </span>
      )}
    </Tag>
  );
  if (since === null) {
    return tag;
  }
  const Around = Tag === 'span' ? 'span' : 'div';
  return (
    <Around className={styles.changing}>
      {past.map((one) => {
        if (text(one) === '') {
          return null;
        }
        const { className, ...rest } = look?.(one) ?? {};
        return (
          <Tag
            key={one.until}
            {...rest}
            {...going(one.until)}
            className={`${className ?? ''} ${styles.was}`}
          >
            <span {...coming(one.since)} data-line="">
              {symbol?.(one)}
              <Words of={text(one)} />
            </span>
          </Tag>
        );
      })}
      {tag}
    </Around>
  );
}

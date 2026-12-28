import { Fragment, type ReactNode } from 'react';
import type { Expectation } from '../api/types.ts';
import { Changing, type Until, Words, coming, going, layers } from '../motion/layers.tsx';
import motions from '../motion/motion.module.css';
import { type Motion, lastTurn, turnOf } from '../motion/plan.ts';
import type { PanelText } from '../text/panel.ts';
import { whole } from '../text/words.ts';
import { Icon } from './Icon.tsx';
import styles from './DecisionPanel.module.css';

export interface PanelAction {
  readonly label: string;
  readonly forward?: boolean;
  readonly onClick: () => void;
}

interface Props {
  readonly text: PanelText;
  /** What the panel said before. It stays until the event that makes the present text true. */
  readonly before: readonly Until<PanelText>[];
  readonly motion: Motion | null;
  /** Results belong to the title, and come with it. */
  readonly results?: ReactNode;
  /** What the server had before it had what the body says. Null if the body is about something else. */
  readonly evidence: readonly Until<{ text: string }>[] | null;
  /** The main button has just become another one. */
  readonly fresh: boolean;
  readonly primary: PanelAction | null;
  readonly secondary: PanelAction | null;
  /** The server is at work. The button stays where it is, so that focus does too. */
  readonly working: boolean;
  readonly slow: boolean;
  /** Keeps the place of a second button that is not there yet, so that the first one stays in its own. */
  readonly reserved: boolean;
}

export function DecisionPanel(props: Props) {
  const { text, before, motion, results, evidence, primary, secondary, fresh } = props;
  const { working, slow, reserved } = props;
  const { past, since } = layers(text, before, ({ title, body }) => `${title} ${body}`);
  return (
    <section className={styles.panel} aria-label="What is happening" data-panel="">
      {/* Another text is another element, so that nothing old moves on in it. */}
      <div key={`${text.label} ${text.title} ${text.body}`}>
        {slow ? (
          <p className={styles.label}>Asking the simulator</p>
        ) : (
          <Changing
            as="p"
            now={text}
            before={before}
            text={({ label }) => label}
            look={() => ({ className: styles.label })}
          />
        )}
        <div className={motions.changing}>
          {past.map((one) => (
            // One block, because its title can have more or fewer lines than the present one.
            <div key={one.until} className={`${motions.was} ${styles.before}`} {...going(one.until)}>
              <div {...coming(one.since)}>
                <h2 className={styles.title}>
                  <Words of={whole(one.title)} />
                </h2>
                <p className={bodyOf(one)} data-body="">
                  <Words of={whole(one.body)} />
                </p>
              </div>
            </div>
          ))}
          <h2 className={styles.title}>
            {since === null ? whole(text.title) : <span {...coming(since)}>{whole(text.title)}</span>}
          </h2>
          {evidence === null && (
            <p className={bodyOf(text)} data-body="">
              <Sentences text={text} since={since} motion={motion} />
            </p>
          )}
        </div>
        {results !== undefined && <div {...coming(since)}>{results}</div>}
        {evidence !== null && (
          <div className={styles.evidence}>
            <div {...coming(since)}>
              <p className={styles.label}>What the server has</p>
              <Evidence now={whole(text.body)} before={evidence} />
            </div>
          </div>
        )}
        {text.note !== undefined && (
          <div {...coming(since)}>
            <Feedback>{text.note}</Feedback>
          </div>
        )}
      </div>
      <div className={styles.actions} data-two={reserved}>
        {primary !== null && (
          <button
            type="button"
            className={styles.primary}
            aria-disabled={working}
            data-fresh={fresh}
            // A key that is held down has been pressed once.
            onKeyDown={(event) => {
              if (event.repeat) {
                event.preventDefault();
              }
            }}
            onClick={primary.onClick}
          >
            {whole(primary.label)}
            {primary.forward === true && <Icon name="forward" size={14} />}
          </button>
        )}
        {reserved && secondary === null && <span className={styles.place} />}
        {secondary !== null && (
          <button type="button" onClick={secondary.onClick}>
            {secondary.label}
          </button>
        )}
      </div>
    </section>
  );
}

const bodyOf = ({ kind }: PanelText) => (kind === 'answered' ? styles.answer : undefined);

/** Goes from what the server had to what it has, and is there in full for everybody who reads it. */
function Evidence({ now, before }: { now: string; before: readonly Until<{ text: string }>[] }) {
  const { past, since } = layers({ text: now }, before, ({ text }) => text);
  return (
    <div className={motions.changing}>
      {past.map((one) => (
        <p key={one.until} className={motions.was} {...going(one.until)} data-body="">
          <span {...coming(one.since)}>
            <Words of={one.text} />
          </span>
        </p>
      ))}
      <p data-body="">{since === null ? now : <span {...coming(since)}>{now}</span>}</p>
    </div>
  );
}

/** Every sentence is painted with the event that it tells of, and never before the title. */
function Sentences({
  text: { body, sentences },
  since,
  motion,
}: {
  text: PanelText;
  since: number | null;
  motion: Motion | null;
}) {
  if (since === null) {
    return whole(body);
  }
  if (motion === null || sentences === undefined) {
    return <span {...coming(since)}>{whole(body)}</span>;
  }
  return sentences.map(([sentence, event], index) => (
    <Fragment key={event}>
      {index > 0 && ' '}
      <span {...coming(Math.max(since, turnOf(motion, event) ?? lastTurn(motion)))}>
        {whole(sentence)}
      </span>
    </Fragment>
  ));
}

export function Feedback({ children }: { children: ReactNode }) {
  return <p className={styles.feedback}>{children}</p>;
}

/** What the server expected of the scanners, and what they did instead. */
export function Unmet({ results }: { results: readonly Expectation[] }) {
  return (
    <ul className={styles.unmet}>
      {results.map(({ what, expected, actual }) => (
        <li key={what}>
          {what}: expected {expected}, got {actual}
        </li>
      ))}
    </ul>
  );
}

export function Results({ rows }: { rows: readonly (readonly [string, number])[] }) {
  return (
    <dl className={styles.results}>
      {rows.map(([name, value]) => (
        <div key={name}>
          <dt>{name}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}

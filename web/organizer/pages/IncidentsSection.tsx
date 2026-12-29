import { type SyntheticEvent, useCallback, useState } from 'react';
import { type EventView, api } from '../api.ts';
import { EntryTable } from '../parts/EntryTable.tsx';
import { Problem, Tag, Time } from '../parts/Parts.tsx';
import { toEvent, toIncident } from '../routes.ts';
import { useLive } from '../useLive.ts';
import styles from '../workspace.module.css';
import { describe, historyText, problemText } from '../words.ts';

export function IncidentsSection({ event }: { event: EventView }) {
  const load = useCallback(() => api.incidents(event.id), [event.id]);
  const { value: rows, problem } = useLive(load);
  const open = rows?.filter(({ state }) => state === 'OPEN') ?? [];
  const groups = [
    ['Contradictions', open.filter(({ incident }) => incident.weight === 'CONTRADICTION')],
    ['Missing evidence', open.filter(({ incident }) => incident.weight === 'MISSING')],
    ['Cleared up', rows?.filter(({ state }) => state === 'CLEARED') ?? []],
  ] as const;
  return (
    <>
      <Problem text={problem} />
      {rows?.length === 0 && (
        <p className={styles.empty}>
          {event.phase === 'OPEN' || event.phase === 'SEALED'
            ? 'Nothing contradicts anything so far. What is missing is only pointed out once you start collecting.'
            : 'Nothing is missing, and nothing contradicts anything.'}
        </p>
      )}
      {groups.map(
        ([title, group]) =>
          group.length > 0 && (
            <section key={title} aria-label={title}>
              <h2>{title}</h2>
              <ul className={styles.list}>
                {group.map(({ incident, state }) => {
                  const text = describe(incident);
                  return (
                    <li key={incident.key}>
                      <a href={toIncident(event.id, incident.key)} className={styles.row}>
                        <Tag
                          icon={
                            state === 'CLEARED'
                              ? 'check'
                              : incident.weight === 'CONTRADICTION'
                                ? 'cross'
                                : 'waiting'
                          }
                          tone={
                            state === 'CLEARED'
                              ? 'good'
                              : incident.weight === 'CONTRADICTION'
                                ? 'bad'
                                : 'waiting'
                          }
                        >
                          {state === 'CLEARED'
                            ? 'Cleared'
                            : incident.weight === 'CONTRADICTION'
                              ? 'Contradiction'
                              : 'Missing'}
                        </Tag>
                        <strong>{text.title}</strong>
                        <span className={styles.quiet}>{text.what}</span>
                      </a>
                    </li>
                  );
                })}
              </ul>
            </section>
          ),
      )}
    </>
  );
}

export function IncidentSection({ event, name }: { event: EventView; name: string }) {
  const load = useCallback(() => api.incident(event.id, name), [event.id, name]);
  const { value: detail, problem, reload } = useLive(load);
  const [note, setNote] = useState('');
  const [refused, setRefused] = useState<string | null>(null);
  if (detail === null) {
    return problem === null ? <p className="loading">One moment.</p> : <Problem text={problem} />;
  }
  const { incident, state, evidence, history } = detail;
  const text = describe(incident);
  const add = async (submitted: SyntheticEvent) => {
    submitted.preventDefault();
    setRefused(null);
    try {
      await api.addNote(event.id, name, note);
      setNote('');
      await reload();
    } catch (error) {
      setRefused(problemText(error));
    }
  };
  return (
    <article className={styles.incident}>
      <a href={toEvent(event.id, 'incidents')} className={styles.more}>
        All incidents
      </a>
      <Problem text={problem} />
      <h2>{text.title}</h2>
      <Tag
        icon={state === 'CLEARED' ? 'check' : incident.weight === 'CONTRADICTION' ? 'cross' : 'waiting'}
        tone={state === 'CLEARED' ? 'good' : incident.weight === 'CONTRADICTION' ? 'bad' : 'waiting'}
      >
        {state === 'CLEARED'
          ? 'Cleared up by later evidence'
          : incident.weight === 'CONTRADICTION'
            ? 'Contradiction. It prevents a conclusion for good'
            : 'Missing evidence. It clears up by itself when that arrives'}
      </Tag>
      <dl className={styles.explained}>
        <dt>What the records say</dt>
        <dd>{text.what}</dd>
        <dt>What it means</dt>
        <dd>{text.meaning}</dd>
        {state === 'OPEN' && (
          <>
            <dt>What to do</dt>
            <dd>{text.todo}</dd>
          </>
        )}
      </dl>
      {evidence.length > 0 && (
        <section aria-labelledby="evidence">
          <h3 id="evidence">Entries that show it</h3>
          <EntryTable entries={evidence} withPhone />
        </section>
      )}
      <section aria-labelledby="investigation">
        <h3 id="investigation">Investigation</h3>
        <ol className={styles.timeline}>
          {history.map((item) => (
            <li key={item.id}>
              <strong>{historyText(item.what)}</strong>
              <span className={styles.quiet}>
                {item.by !== null && `${item.by}, `}
                <Time at={item.at} />
              </span>
              {item.note !== null && <p>{item.note}</p>}
            </li>
          ))}
        </ol>
        <form className={styles.note} onSubmit={(submitted) => void add(submitted)}>
          <label>
            What have you found out?
            <textarea
              required
              maxLength={2000}
              rows={3}
              value={note}
              onChange={({ target }) => {
                setNote(target.value);
              }}
            />
          </label>
          <p className={styles.hint}>
            A note stays as it is and cannot be removed. It explains the incident and does not settle it.
          </p>
          <Problem text={refused} />
          <button type="submit">Add the note</button>
        </form>
      </section>
    </article>
  );
}

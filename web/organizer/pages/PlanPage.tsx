import { type SyntheticEvent, useState } from 'react';
import { type EventView, api } from '../api.ts';
import { Problem } from '../parts/Parts.tsx';
import { type Draft, EMPTY, TICKETS_PER_LANE, lanes, nameOf, toDraft, toPlan } from '../plan.ts';
import { toEvent } from '../routes.ts';
import styles from '../workspace.module.css';
import { count, problemText } from '../words.ts';

const SHOWN = 40;

/** @param event the draft that is changed, or null for a new one */
export function PlanPage({ event, onDone }: { event: EventView | null; onDone?: () => void }) {
  const [draft, setDraft] = useState<Draft>(() => (event === null ? EMPTY : toDraft(event)));
  const [problem, setProblem] = useState<string | null>(null);
  const [isBusy, setBusy] = useState(false);
  const change = (part: Partial<Draft>) => {
    setDraft((before) => ({ ...before, ...part }));
  };
  const number = (name: 'tickets' | 'scanners' | 'spares', label: string, min: number, max: number) => (
    <label>
      {label}
      <input
        type="number"
        inputMode="numeric"
        required
        min={min}
        max={max}
        value={Number.isNaN(draft[name]) ? '' : draft[name]}
        onChange={({ target }) => {
          change({ [name]: target.valueAsNumber });
        }}
      />
    </label>
  );
  const planned = lanes(draft);
  const submit = async (submitted: SyntheticEvent) => {
    submitted.preventDefault();
    setBusy(true);
    setProblem(null);
    try {
      if (event === null) {
        location.hash = toEvent(await api.create(toPlan(draft)), 'phones');
      } else {
        await api.change(event.id, toPlan(draft));
        onDone?.();
      }
    } catch (error) {
      setProblem(problemText(error));
      setBusy(false);
    }
  };
  return (
    <form className={styles.plan} onSubmit={(submitted) => void submit(submitted)}>
      <div className={styles.heading}>
        <h1 tabIndex={-1}>{event === null ? 'Plan an event' : 'Change the plan'}</h1>
      </div>
      <div className={styles.fields}>
        <label className={styles.wide}>
          Name of the event
          <input
            required
            maxLength={80}
            value={draft.name}
            onChange={({ target }) => {
              change({ name: target.value });
            }}
          />
        </label>
        {number('tickets', 'Tickets', 1, 100_000)}
        {number('scanners', 'Scanners', 1, 200)}
        {number('spares', 'Spare phones', 0, 199)}
        <label>
          A lane can be handed over
          <select
            value={draft.maxTransfers}
            onChange={({ target }) => {
              change({ maxTransfers: Number(target.value) });
            }}
          >
            <option value={2}>twice</option>
            <option value={1}>once</option>
            <option value={0}>never</option>
          </select>
        </label>
        <label>
          Lanes are called
          <input
            maxLength={24}
            value={draft.prefix}
            onChange={({ target }) => {
              change({ prefix: target.value, labels: {} });
            }}
          />
        </label>
      </div>
      <p className={styles.hint}>
        Every {TICKETS_PER_LANE} tickets are one lane with a sign of its own. Each lane starts at one scanner.
        A spare starts with none, and can take over a lane if a scanner fails.
      </p>
      <div className={styles.scroll}>
        <table className={styles.table}>
          <caption>{count(planned.length, 'lane')}</caption>
          <thead>
            <tr>
              <th scope="col">Name on the sign</th>
              <th scope="col">Tickets</th>
              <th scope="col">Starts at</th>
            </tr>
          </thead>
          <tbody>
            {planned.slice(0, SHOWN).map(({ position, label, owner }) => (
              <tr key={position}>
                <td>
                  <input
                    aria-label={`Name of lane ${position + 1}`}
                    required
                    maxLength={32}
                    value={label}
                    onChange={({ target }) => {
                      change({ labels: { ...draft.labels, [position]: target.value } });
                    }}
                  />
                </td>
                <td>
                  {position * TICKETS_PER_LANE + 1} to{' '}
                  {Math.min(draft.tickets, (position + 1) * TICKETS_PER_LANE)}
                </td>
                <td>
                  <select
                    aria-label={`Scanner of lane ${position + 1}`}
                    value={owner}
                    onChange={({ target }) => {
                      change({ owners: { ...draft.owners, [position]: Number(target.value) } });
                    }}
                  >
                    {Array.from({ length: Math.max(1, draft.scanners || 1) }, (_, i) => (
                      <option key={i} value={i + 1}>
                        {nameOf(i + 1)}
                      </option>
                    ))}
                  </select>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {planned.length > SHOWN && (
        <p className={styles.hint}>
          {count(planned.length - SHOWN, 'more lane')} in the same way, up to {planned.at(-1)?.label}.
        </p>
      )}
      <Problem text={problem} />
      <div className={styles.buttons}>
        <button type="submit" className="primary" disabled={isBusy}>
          {event === null ? 'Go on to the phones' : 'Save the plan'}
        </button>
        {event === null ? (
          <a href="#">Cancel</a>
        ) : (
          <button type="button" onClick={onDone}>
            Cancel
          </button>
        )}
      </div>
    </form>
  );
}

import { api } from '../api.ts';
import { Problem, Tag, Time } from '../parts/Parts.tsx';
import { toEvent } from '../routes.ts';
import { useLive } from '../useLive.ts';
import styles from '../workspace.module.css';
import { PHASE, count } from '../words.ts';

export function EventsPage() {
  const { value: events, problem } = useLive(api.events);
  return (
    <>
      <div className={styles.heading}>
        <h1 tabIndex={-1}>Events</h1>
        <a href="#new" className="primary">
          Plan an event
        </a>
      </div>
      <Problem text={problem} />
      {events?.length === 0 && (
        <p className={styles.empty}>
          There is no event yet. Plan one: how many tickets, which lanes, and which phones scan them.
        </p>
      )}
      <ul className={styles.list}>
        {events?.map((event) => (
          <li key={event.id}>
            <a href={toEvent(event.id)} className={styles.row}>
              <strong>{event.name}</strong>
              <Tag
                icon={
                  event.reopened
                    ? 'cross'
                    : event.phase === 'OPEN'
                      ? 'admits'
                      : event.phase === 'CONCLUDED'
                        ? 'check'
                        : 'waiting'
                }
                tone={event.reopened ? 'bad' : 'plain'}
              >
                {event.reopened ? 'The conclusion no longer holds' : PHASE[event.phase]}
              </Tag>
              <span>
                {count(event.tickets, 'ticket')}, {count(event.phones, 'phone')}
              </span>
              <span className={styles.quiet}>
                Planned <Time at={event.createdAt} />
              </span>
            </a>
          </li>
        ))}
      </ul>
    </>
  );
}

import { useState } from 'react';
import { type EventView, links } from '../api.ts';
import styles from '../workspace.module.css';

const MOST = 200;

export function CodesSection({ event }: { event: EventView }) {
  const [first, setFirst] = useState(1);
  const [last, setLast] = useState(Math.min(event.tickets, 12));
  const from = Math.min(Math.max(1, first || 1), event.tickets);
  const to = Math.min(Math.max(from, last || from), event.tickets, from + MOST - 1);
  const laneOf = (ticket: number) =>
    event.lanes.find(({ firstTicket, lastTicket }) => ticket >= firstTicket && ticket <= lastTicket)?.label;
  return (
    <>
      <div className={styles.codes}>
        <section aria-labelledby="event-code">
          <h2 id="event-code">1. Event code</h2>
          <p>Every phone scans it once. The phone and this page then show the same number:</p>
          <p className={styles.fingerprint}>{event.fingerprint}</p>
          {event.fitsOneCode ? (
            <img src={links.eventCode(event.id)} alt="Event code" className={styles.qr} />
          ) : (
            <p>This event is too large for one code. Copy the file to the phones and open it there.</p>
          )}
          <a href={links.eventFile(event.id)} className={styles.more}>
            Save it as a file
          </a>
        </section>
        <section aria-labelledby="start-code">
          <h2 id="start-code">2. Opening code</h2>
          {event.phase === 'SEALED' ? (
            <p>It appears when you open the doors. A phone admits nobody before it has scanned it.</p>
          ) : (
            <>
              <p>Every phone scans it once, before it goes to its door.</p>
              <img src={links.startCode(event.id)} alt="Opening code" className={styles.qr} />
            </>
          )}
        </section>
      </div>
      <section aria-labelledby="tickets" className={styles.printable}>
        <h2 id="tickets">Tickets</h2>
        <div className={styles.fields}>
          <label>
            From
            <input
              type="number"
              min={1}
              max={event.tickets}
              value={Number.isNaN(first) ? '' : first}
              onChange={({ target }) => {
                setFirst(target.valueAsNumber);
              }}
            />
          </label>
          <label>
            To
            <input
              type="number"
              min={1}
              max={event.tickets}
              value={Number.isNaN(last) ? '' : last}
              onChange={({ target }) => {
                setLast(target.valueAsNumber);
              }}
            />
          </label>
          <button
            type="button"
            onClick={() => {
              print();
            }}
          >
            Print these
          </button>
        </div>
        <p className={styles.hint}>
          Up to {MOST} at a time. Whoever shows a ticket first is admitted with it, so hand each one to one
          person only.
        </p>
        <ul className={styles.tickets}>
          {Array.from({ length: to - from + 1 }, (_, i) => from + i).map((ticket) => (
            <li key={ticket}>
              <img src={links.ticket(event.id, ticket)} alt={`Code of ticket ${ticket}`} loading="lazy" />
              <strong>{ticket}</strong>
              <span>{laneOf(ticket)}</span>
            </li>
          ))}
        </ul>
      </section>
    </>
  );
}

import { useCallback, useState } from 'react';
import { type EventView, type Submission, api, links } from '../api.ts';
import { EntryTable } from '../parts/EntryTable.tsx';
import { Decision, Problem, Tag, Time } from '../parts/Parts.tsx';
import { useLive } from '../useLive.ts';
import styles from '../workspace.module.css';
import { count, historyText, reasonText, refusedText } from '../words.ts';

const VIEWS = [
  ['journals', 'Journals'],
  ['refused', 'Refused scans'],
  ['uploads', 'Uploads'],
  ['history', 'History'],
] as const;

export function RecordsSection({ event }: { event: EventView }) {
  const [view, setView] = useState<(typeof VIEWS)[number][0]>('journals');
  return (
    <>
      <div className={styles.toolbar}>
        <div role="group" aria-label="Kind of records" className={styles.choice}>
          {VIEWS.map(([name, label]) => (
            <button
              key={name}
              type="button"
              aria-pressed={view === name}
              onClick={() => {
                setView(name);
              }}
            >
              {label}
            </button>
          ))}
        </div>
        <a href={links.export(event.id)} className={styles.more}>
          Save everything as a file
        </a>
      </div>
      {view === 'journals' && <Journals event={event} />}
      {view === 'refused' && <Refused event={event} />}
      {view === 'uploads' && <Uploads event={event} />}
      {view === 'history' && <Events event={event} />}
      {(event.phase === 'CLOSING' || event.phase === 'CONCLUDED') && <Removal event={event} />}
    </>
  );
}

/** Only with the saved export at hand, because afterwards that is all there is. */
function Removal({ event }: { event: EventView }) {
  const [saved, setSaved] = useState<File | null>(null);
  return (
    <section className={styles.removal} aria-labelledby="removal">
      <h2 id="removal">Remove this event</h2>
      <p>
        Its journals, tickets and the key that signed them are deleted from this service for good. Save
        everything as a file first, and choose that file here.
      </p>
      <label>
        The saved file
        <input
          type="file"
          accept="application/json,.json"
          onChange={({ target }) => {
            setSaved(target.files?.[0] ?? null);
          }}
        />
      </label>
      <Decision
        label="Remove the event"
        title="Remove this event for good?"
        confirm="Remove it"
        primary={false}
        disabled={saved === null}
        run={async () => {
          if (saved !== null) {
            await api.remove(event.id, saved);
            location.hash = '';
          }
        }}
      >
        <p>
          Nobody can bring {event.name} back. Evidence that arrives later cannot be compared with anything any
          more.
        </p>
      </Decision>
    </section>
  );
}

const PAGE = 200;

function Journals({ event }: { event: EventView }) {
  const [device, setDevice] = useState(event.phones[0]?.device ?? 1);
  const [after, setAfter] = useState(0);
  const load = useCallback(() => api.journal(event.id, device, after), [event.id, device, after]);
  const { value: entries, problem } = useLive(load);
  return (
    <section aria-label="Journals">
      <div className={styles.fields}>
        <label>
          Phone
          <select
            value={device}
            onChange={({ target }) => {
              setDevice(Number(target.value));
              setAfter(0);
            }}
          >
            {event.phones.map((phone) => (
              <option key={phone.device} value={phone.device}>
                {phone.name}
              </option>
            ))}
          </select>
        </label>
        {after > 0 && (
          <button
            type="button"
            onClick={() => {
              setAfter(0);
            }}
          >
            Back to the first entry
          </button>
        )}
      </div>
      <Problem text={problem} />
      {entries?.length === 0 && <p className={styles.empty}>Nothing has arrived from this phone.</p>}
      {entries !== null && entries.length > 0 && <EntryTable entries={entries} />}
      {entries?.length === PAGE && (
        <button
          type="button"
          onClick={() => {
            setAfter(entries.at(-1)?.sequence ?? 0);
          }}
        >
          Next entries
        </button>
      )}
    </section>
  );
}

function Refused({ event }: { event: EventView }) {
  const load = useCallback(() => api.refusals(event.id), [event.id]);
  const { value: refusals, problem } = useLive(load);
  return (
    <section aria-label="Refused scans">
      <p className={styles.hint}>
        Phones report what they turned away. They keep it beside their journal and not in it, so nothing here
        could show that a report is missing. It never counts as an admission.
      </p>
      <Problem text={problem} />
      {refusals?.total === 0 && <p className={styles.empty}>No phone has reported a refused scan.</p>}
      {refusals !== null && refusals.total > 0 && (
        <div className={styles.scroll}>
          <table className={styles.table}>
            <caption>
              {count(refusals.total, 'refused scan')}
              {refusals.total > refusals.scans.length && `, the first ${refusals.scans.length} of them`}
            </caption>
            <thead>
              <tr>
                <th scope="col">Phone</th>
                <th scope="col">Number</th>
                <th scope="col">Why</th>
                <th scope="col">Ticket</th>
                <th scope="col">After entry</th>
              </tr>
            </thead>
            <tbody>
              {refusals.scans.map((scan) => (
                <tr key={`${scan.phone} ${scan.number}`}>
                  <td>{scan.phone}</td>
                  <td>{scan.number}</td>
                  <td>{refusedText(scan.reason)}</td>
                  <td>
                    {scan.ticket === null
                      ? 'Unknown'
                      : `${scan.ticket}${scan.lane === null ? '' : `, ${scan.lane}`}`}
                  </td>
                  <td>{scan.afterSequence}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

const OUTCOMES: Readonly<
  Record<Submission['outcome'], readonly [string, 'check' | 'cross' | 'waiting', 'plain' | 'good' | 'bad']>
> = {
  ACCEPTED: ['Accepted', 'check', 'good'],
  REPEATED: ['Known already', 'check', 'plain'],
  CONFLICTING: ['Kept, contradicts earlier evidence', 'cross', 'bad'],
  REJECTED: ['Turned away', 'cross', 'bad'],
};
const CHANNELS = { FILE: 'File', PICTURE: 'Picture of a code', PHONE: 'The phone itself' } as const;

function Uploads({ event }: { event: EventView }) {
  const load = useCallback(() => api.submissions(event.id), [event.id]);
  const { value: uploads, problem } = useLive(load);
  return (
    <section aria-label="Uploads">
      <Problem text={problem} />
      {uploads?.length === 0 && <p className={styles.empty}>Nobody has added anything yet.</p>}
      {uploads !== null && uploads.length > 0 && (
        <div className={styles.scroll}>
          <table className={styles.table}>
            <thead>
              <tr>
                <th scope="col">Upload</th>
                <th scope="col">Received</th>
                <th scope="col">From</th>
                <th scope="col">Result</th>
                <th scope="col">What was new</th>
              </tr>
            </thead>
            <tbody>
              {uploads.map((upload) => {
                const [text, icon, tone] = OUTCOMES[upload.outcome];
                return (
                  <tr key={upload.id}>
                    <td>{upload.id}</td>
                    <td>
                      <Time at={upload.receivedAt} />
                    </td>
                    <td>
                      {upload.phone === null ? 'Unknown' : `Phone ${upload.phone}`}
                      <small className={styles.under}>{CHANNELS[upload.channel]}</small>
                    </td>
                    <td>
                      <Tag icon={icon} tone={tone}>
                        {text}
                      </Tag>
                      {upload.reason !== null && (
                        <small className={styles.under}>{reasonText(upload.reason)}</small>
                      )}
                    </td>
                    <td>
                      {count(upload.newEntries, 'entry', 'entries')},{' '}
                      {count(upload.newRefusals, 'refused scan')}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function Events({ event }: { event: EventView }) {
  const load = useCallback(() => api.history(event.id), [event.id]);
  const { value: history, problem } = useLive(load);
  return (
    <section aria-label="History">
      <p className={styles.hint}>
        When this service noticed something, by its own clock. That is not when it happened at a door.
      </p>
      <Problem text={problem} />
      <ol className={styles.timeline}>
        {history?.map((item) => (
          <li key={item.id}>
            <strong>
              {historyText(item.what)}
              {item.incident !== null &&
                `: ${item.incident.replaceAll(':', ', ').replaceAll('_', ' ').toLowerCase()}`}
            </strong>
            <span className={styles.quiet}>
              {item.by !== null && `${item.by}, `}
              <Time at={item.at} />
            </span>
            {item.note !== null && <p>{item.note}</p>}
          </li>
        ))}
      </ol>
    </section>
  );
}

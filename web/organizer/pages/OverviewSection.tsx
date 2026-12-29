import type { EventView, Lane } from '../api.ts';
import { Letter, Tag } from '../parts/Parts.tsx';
import { toEvent, toIncident } from '../routes.ts';
import styles from '../workspace.module.css';
import { STATUS, count, describe, laneText } from '../words.ts';

const SHOWN = 4;

export function OverviewSection({ event }: { event: EventView }) {
  const { report } = event;
  return (
    <>
      {report !== null && event.phase !== 'SEALED' && (
        <>
          <Result event={event} />
          <dl className={styles.facts}>
            <Fact name="Admitted" value={report.totals.admitted} of={event.tickets}>
              {event.phase === 'OPEN' ? 'as far as phones have reported' : 'different tickets'}
            </Fact>
            <Fact name="Complete journals" value={report.completeJournals} of={event.phones.length}>
              signed to the end
            </Fact>
            <Fact name="Finished lanes" value={report.finishedLanes} of={event.lanes.length}>
              closed by their last phone
            </Fact>
            <Fact name="Refused scans" value={event.refused?.total ?? 0}>
              as reported, counted apart
            </Fact>
          </dl>
          {report.incidents.length > 0 && (
            <section aria-labelledby="attention">
              <h2 id="attention">What stands in the way</h2>
              <ul className={styles.list}>
                {report.incidents.slice(0, SHOWN).map((incident) => (
                  <li key={incident.key}>
                    <a href={toIncident(event.id, incident.key)} className={styles.row}>
                      <Tag
                        icon={incident.weight === 'CONTRADICTION' ? 'cross' : 'waiting'}
                        tone={incident.weight === 'CONTRADICTION' ? 'bad' : 'waiting'}
                      >
                        {incident.weight === 'CONTRADICTION' ? 'Contradiction' : 'Missing'}
                      </Tag>
                      <strong>{describe(incident).title}</strong>
                    </a>
                  </li>
                ))}
              </ul>
              {report.incidents.length > SHOWN && (
                <a href={toEvent(event.id, 'incidents')} className={styles.more}>
                  All {count(report.incidents.length, 'incident')}
                </a>
              )}
            </section>
          )}
        </>
      )}
      <section aria-labelledby="lanes">
        <h2 id="lanes">Lanes</h2>
        <div className={styles.scroll}>
          <table className={styles.table}>
            <thead>
              <tr>
                <th scope="col">Lane</th>
                <th scope="col">Tickets</th>
                <th scope="col">{event.phase === 'DRAFT' ? 'Starts at' : 'Went through'}</th>
                {event.phase !== 'DRAFT' && event.phase !== 'SEALED' && (
                  <>
                    <th scope="col">Now known</th>
                    <th scope="col" className={styles.number}>
                      Admitted
                    </th>
                  </>
                )}
              </tr>
            </thead>
            <tbody>
              {event.lanes.map((lane) => (
                <tr key={lane.position}>
                  <th scope="row">{lane.label}</th>
                  <td>
                    {lane.firstTicket} to {lane.lastTicket}
                  </td>
                  <td>
                    <Path lane={lane} />
                  </td>
                  {event.phase !== 'DRAFT' && event.phase !== 'SEALED' && (
                    <>
                      <td>
                        <Tag
                          icon={
                            lane.state === 'FINISHED'
                              ? 'check'
                              : lane.state === 'CONFLICTING'
                                ? 'cross'
                                : 'waiting'
                          }
                          tone={
                            lane.state === 'FINISHED'
                              ? 'good'
                              : lane.state === 'CONFLICTING'
                                ? 'bad'
                                : 'plain'
                          }
                        >
                          {laneText(lane)}
                        </Tag>
                      </td>
                      <td className={styles.number}>{lane.admitted}</td>
                    </>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    </>
  );
}

function Result({ event }: { event: EventView }) {
  const { report, phase } = event;
  if (report === null) {
    return null;
  }
  if (phase === 'OPEN' && report.status !== 'CONTRADICTORY') {
    return (
      <p className={styles.result} data-status="INCOMPLETE">
        <strong>The event is still running</strong>
        <span>These numbers are only what phones have handed in so far. They are not a result.</span>
      </p>
    );
  }
  const { title, text } = STATUS[report.status];
  return (
    <p className={styles.result} data-status={report.status} role="status">
      <strong>{title}</strong>
      <span>
        {text}
        {report.totals.admittedAgain > 0 &&
          ` ${count(report.totals.admittedAgain, 'admission')} too many ${report.totals.admittedAgain === 1 ? 'is' : 'are'} on record.`}
        {report.totals.unexplained > 0 &&
          ` ${count(report.totals.unexplained, 'used ticket')} ${report.totals.unexplained === 1 ? 'has' : 'have'} no record of which phone admitted ${report.totals.unexplained === 1 ? 'it' : 'them'}.`}
      </span>
    </p>
  );
}

function Fact({ name, value, of, children }: { name: string; value: number; of?: number; children: string }) {
  return (
    <div>
      <dt>{name}</dt>
      <dd>
        <strong>{value.toLocaleString('en')}</strong>
        {of !== undefined && ` of ${of.toLocaleString('en')}`}
        <small>{children}</small>
      </dd>
    </div>
  );
}

/** The phones that a lane went through, in order. */
function Path({ lane }: { lane: Lane }) {
  return (
    <span className={styles.path}>
      <Letter name={lane.owner} />
      {lane.transfers.map(({ from, to, received }, i) => (
        <span key={i} data-received={received}>
          <span className="visually-hidden">
            , {from} gave it to{received ? '' : ', not known to have arrived,'}{' '}
          </span>
          <span aria-hidden="true">{received ? '→' : '⇢'}</span>
          <Letter name={to} />
        </span>
      ))}
    </span>
  );
}

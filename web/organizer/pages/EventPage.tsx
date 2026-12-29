import { useCallback, useEffect, useRef, useState } from 'react';
import { type Conclusion, type EventView, type Phase, api } from '../api.ts';
import { EvidenceDialog } from '../parts/AddEvidence.tsx';
import { Decision, Problem, Time } from '../parts/Parts.tsx';
import { type Route, type Section, toEvent } from '../routes.ts';
import { useLive } from '../useLive.ts';
import styles from '../workspace.module.css';
import { PHASE, count, endedText, nextStep, sentence } from '../words.ts';
import { CodesSection } from './CodesSection.tsx';
import { IncidentSection, IncidentsSection } from './IncidentsSection.tsx';
import { OverviewSection } from './OverviewSection.tsx';
import { PhonesSection } from './PhonesSection.tsx';
import { PlanPage } from './PlanPage.tsx';
import { RecordsSection } from './RecordsSection.tsx';

const PHASES: readonly Phase[] = ['DRAFT', 'SEALED', 'OPEN', 'CLOSING', 'CONCLUDED'];

export function EventPage({
  route,
  onSignedOut,
}: {
  route: Extract<Route, { page: 'event' }>;
  onSignedOut: () => Promise<void>;
}) {
  const { id } = route;
  const load = useCallback(() => api.event(id), [id]);
  const { value: event, problem, reload } = useLive(load);
  const [isPlanning, setPlanning] = useState(false);
  const evidence = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    if (problem?.startsWith('You were signed out') === true) {
      void onSignedOut();
    }
  }, [problem, onSignedOut]);
  useEffect(() => {
    if (event !== null) {
      document.title = `${event.name} · Organizer`;
    }
    return () => {
      document.title = 'Split the Line · Organizer';
    };
  }, [event]);

  if (event === null) {
    return problem === null ? <p className="loading">One moment.</p> : <Problem text={problem} />;
  }
  if (isPlanning && event.phase === 'DRAFT') {
    return (
      <PlanPage
        event={event}
        onDone={() => {
          setPlanning(false);
          void reload();
        }}
      />
    );
  }
  const incidents = event.report?.incidents.length ?? 0;
  const sections: readonly (readonly [Section, string])[] =
    event.phase === 'DRAFT'
      ? [
          ['overview', 'Plan'],
          ['phones', 'Phones'],
        ]
      : [
          ['overview', 'Overview'],
          ['phones', 'Phones'],
          ['incidents', incidents === 0 ? 'Incidents' : `Incidents (${incidents})`],
          ['codes', 'Codes and tickets'],
          ['records', 'Records'],
        ];
  const section = sections.some(([name]) => name === route.section) ? route.section : 'overview';
  return (
    <>
      <div className={styles.heading}>
        <h1 tabIndex={-1}>{event.name}</h1>
        {event.phase === 'DRAFT' && (
          <div className={styles.buttons}>
            <button
              type="button"
              onClick={() => {
                setPlanning(true);
              }}
            >
              Change the plan
            </button>
            <Decision
              label="Discard"
              title="Discard this plan?"
              confirm="Discard it"
              primary={false}
              run={async () => {
                await api.discard(id);
                location.hash = '';
              }}
            >
              <p>Nothing has been signed yet, so nothing else is affected.</p>
            </Decision>
          </div>
        )}
      </div>
      <ol className={styles.phases} aria-label="Phases of the event">
        {PHASES.map((phase) => (
          <li
            key={phase}
            data-past={PHASES.indexOf(phase) < PHASES.indexOf(event.phase)}
            aria-current={phase === event.phase ? 'step' : undefined}
          >
            {PHASE[phase]}
          </li>
        ))}
      </ol>
      <Problem text={problem} />
      {event.conclusion !== null && <Concluded conclusion={event.conclusion} />}
      <NextStep event={event} reload={reload} onEvidence={() => evidence.current?.showModal()} />
      {event.phase !== 'DRAFT' && <EvidenceDialog dialog={evidence} event={event} reload={reload} />}
      <nav className={styles.tabs} aria-label="Parts of the event">
        {sections.map(([name, label]) => (
          <a key={name} href={toEvent(id, name)} aria-current={name === section ? 'page' : undefined}>
            {label}
          </a>
        ))}
      </nav>
      {section === 'overview' && <OverviewSection event={event} />}
      {section === 'phones' && <PhonesSection event={event} reload={reload} />}
      {section === 'incidents' &&
        (route.incident === undefined ? (
          <IncidentsSection event={event} />
        ) : (
          <IncidentSection key={route.incident} event={event} name={route.incident} />
        ))}
      {section === 'codes' && <CodesSection event={event} />}
      {section === 'records' && <RecordsSection event={event} />}
    </>
  );
}

/** A conclusion that has lost its ground is never just gone. It says so until the event is concluded again. */
function Concluded({ conclusion }: { conclusion: Conclusion }) {
  const why = endedText(conclusion);
  return (
    <div role={why === null ? undefined : 'alert'}>
      <p className={styles.conclusion} data-ended={why !== null}>
        <strong>{why === null ? 'Concluded' : 'The conclusion no longer holds'}</strong>
        <span>
          {conclusion.by}, <Time at={conclusion.at} />
          {why === null && `, with ${count(conclusion.admitted, 'ticket')} admitted`}
        </span>
        {why !== null && conclusion.endedAt !== null && (
          <span>
            <Time at={conclusion.endedAt} />: {why}
          </span>
        )}
      </p>
    </div>
  );
}

function NextStep({
  event,
  reload,
  onEvidence,
}: {
  event: EventView;
  reload: () => Promise<void>;
  onEvidence: () => void;
}) {
  const next = nextStep(event);
  const { id } = event;
  const silent = event.phones.filter(({ joined }) => !joined);
  return (
    <section className={styles.next} aria-labelledby="next">
      <div>
        <h2 id="next">{next.title}</h2>
        <p>{next.text}</p>
      </div>
      <div className={styles.buttons}>
        {next.action === 'seal' && (
          <Decision
            label="Seal the event"
            title="Seal the event?"
            confirm="Seal it"
            run={async () => {
              await api.seal(id);
              await reload();
            }}
          >
            <p>
              {count(event.tickets, 'ticket')} in {count(event.lanes.length, 'lane')} are issued for these{' '}
              {count(event.phones.length, 'phone')}. Afterwards no phone, lane or ticket can be added or
              changed, by anybody.
            </p>
          </Decision>
        )}
        {event.phase === 'SEALED' && (
          <>
            {silent.length > 0 && (
              <button type="button" className="primary" onClick={onEvidence}>
                Read a phone's code
              </button>
            )}
            <Decision
              label={silent.length > 0 ? 'Open without them' : 'Open the doors'}
              title={
                silent.length > 0
                  ? `Open without ${sentence(silent.map(({ name }) => name))}?`
                  : 'Open the doors?'
              }
              confirm="Open"
              primary={silent.length === 0}
              run={async () => {
                await api.open(
                  id,
                  silent.map(({ device }) => device),
                );
                await reload();
              }}
            >
              {silent.length > 0 ? (
                <p>
                  Phone {sentence(silent.map(({ name }) => name))} has not shown that it is ready. If it never
                  joins, its lanes cannot be admitted by anybody, and the event can never be reconciled.
                </p>
              ) : (
                <p>Every phone then scans the opening code once. From there on they need no network.</p>
              )}
            </Decision>
          </>
        )}
        {next.action === 'close' && (
          <>
            <Decision
              label="Start collecting"
              title="Is the event over?"
              confirm="Start collecting"
              run={async () => {
                await api.close(id);
                await reload();
              }}
            >
              <p>
                This does not stop any phone. A phone that is offline goes on until somebody chooses "Finish
                the event" on it. From now on this page points out what is still missing.
              </p>
            </Decision>
            <button type="button" onClick={onEvidence}>
              Add evidence
            </button>
          </>
        )}
        {(event.phase === 'CLOSING' || event.phase === 'CONCLUDED') && (
          <>
            {next.action === 'investigate' && (
              <a href={toEvent(id, 'incidents')} className="primary">
                Go to the incidents
              </a>
            )}
            {next.action === 'conclude' && (
              <Decision
                label="Conclude the event"
                title="Conclude the event?"
                confirm="Conclude it"
                run={async () => {
                  await api.conclude(id);
                  await reload();
                }}
              >
                <p>
                  {count(event.report?.totals.admitted ?? 0, 'ticket')} admitted once each, by{' '}
                  {count(event.phones.length, 'phone')} with complete journals.
                </p>
              </Decision>
            )}
            <button
              type="button"
              className={next.action === 'evidence' ? 'primary' : ''}
              onClick={onEvidence}
            >
              Add evidence
            </button>
          </>
        )}
      </div>
    </section>
  );
}

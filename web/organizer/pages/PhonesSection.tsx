import { useRef, useState } from 'react';
import { Dialog } from '../../src/components/Dialog.tsx';
import type { IconName } from '../../src/components/Icon.tsx';
import { type EventView, type Phone, api } from '../api.ts';
import { CodeInput } from '../parts/CodeInput.tsx';
import { Decision, Letter, Tag, Time } from '../parts/Parts.tsx';
import styles from '../workspace.module.css';
import { journalText, phoneText, sentence } from '../words.ts';

export function PhonesSection({ event, reload }: { event: EventView; reload: () => Promise<void> }) {
  const isRunning = event.phase !== 'DRAFT' && event.phase !== 'SEALED';
  const dialog = useRef<HTMLDialogElement>(null);
  const [chosen, setChosen] = useState<number | null>(null);
  const registering = event.phones.find(({ device }) => device === chosen);
  return (
    <div className={styles.scroll}>
      <Dialog dialog={dialog} title={`Register phone ${registering?.name ?? ''}`}>
        {registering !== undefined && (
          <Register key={registering.device} event={event} phone={registering} reload={reload} />
        )}
      </Dialog>
      <table className={styles.table}>
        <caption className="visually-hidden">Phones of the event</caption>
        <thead>
          <tr>
            <th scope="col">Phone</th>
            <th scope="col">Lanes at the start</th>
            <th scope="col">State</th>
            {event.phase === 'DRAFT' ? (
              <th scope="col">Number of its key</th>
            ) : (
              <>
                <th scope="col">Journal</th>
                {isRunning && (
                  <th scope="col" className={styles.number}>
                    Admitted
                  </th>
                )}
                <th scope="col">Last heard of</th>
              </>
            )}
            {event.phase === 'DRAFT' && (
              <th scope="col">
                <span className="visually-hidden">Registration</span>
              </th>
            )}
          </tr>
        </thead>
        <tbody>
          {event.phones.map((phone) => (
            <tr key={phone.device}>
              <th scope="row">
                <span className={styles.phone}>
                  <Letter name={phone.name} />
                  {phone.role === 'SPARE' ? 'Spare' : 'Scanner'}
                </span>
              </th>
              <td>
                {sentence(
                  event.lanes.filter(({ owner }) => owner === phone.name).map(({ label }) => label),
                ) || 'None'}
              </td>
              <td>
                <Tag icon={stateIcon(phone, event)} tone={phone.closed ? 'good' : 'plain'}>
                  {phoneText(phone, event.phase)}
                </Tag>
                {phone.waitingFor.length > 0 && (
                  <small className={styles.under}>Waits for {sentence(phone.waitingFor)}</small>
                )}
              </td>
              {event.phase === 'DRAFT' ? (
                <td className={styles.code}>{phone.fingerprint ?? ''}</td>
              ) : (
                <>
                  <td>
                    <Tag
                      icon={
                        phone.journal === 'COMPLETE'
                          ? 'check'
                          : phone.journal === 'CONFLICTING'
                            ? 'cross'
                            : 'waiting'
                      }
                      tone={
                        phone.journal === 'COMPLETE'
                          ? 'good'
                          : phone.journal === 'CONFLICTING'
                            ? 'bad'
                            : 'plain'
                      }
                    >
                      {journalText(phone)}
                    </Tag>
                  </td>
                  {isRunning && <td className={styles.number}>{phone.admissions}</td>}
                  <td>{phone.heardAt === null ? 'Never' : <Time at={phone.heardAt} />}</td>
                </>
              )}
              {event.phase === 'DRAFT' && (
                <td>
                  {phone.registered ? (
                    <Decision
                      label="Remove"
                      title={`Remove phone ${phone.name}?`}
                      confirm="Remove it"
                      primary={false}
                      run={async () => {
                        await api.unregister(event.id, phone.device);
                        await reload();
                      }}
                    >
                      <p>Its place is free for another phone then.</p>
                    </Decision>
                  ) : (
                    <button
                      type="button"
                      onClick={() => {
                        setChosen(phone.device);
                        dialog.current?.showModal();
                      }}
                    >
                      Register<span className="visually-hidden"> phone {phone.name}</span>
                    </button>
                  )}
                </td>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function stateIcon(phone: Phone, event: EventView): IconName {
  if (!phone.registered) {
    return 'unknown';
  }
  if (event.phase === 'DRAFT') {
    return 'check';
  }
  return phone.closed ? 'closed' : phone.opened ? 'admits' : phone.joined ? 'check' : 'waiting';
}

function Register({ event, phone, reload }: { event: EventView; phone: Phone; reload: () => Promise<void> }) {
  return (
    <>
      <p>
        Open the scanner app on the phone that will be {phone.role === 'SPARE' ? 'spare' : 'scanner'}{' '}
        {phone.name}. It shows a code with its public key.
      </p>
      {phone.registered && (
        <p>
          Compare with the number on the phone:
          <strong className={styles.fingerprint}> {phone.fingerprint}</strong>
        </p>
      )}
      {!phone.registered && (
        <CodeInput
          what="A picture of the code on the phone"
          accept="image/*"
          send={async (content) => {
            await api.register(event.id, phone.device, content);
            await reload();
            return `Phone ${phone.name} is registered.`;
          }}
        />
      )}
    </>
  );
}

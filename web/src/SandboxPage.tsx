import { useRef, useSyncExternalStore } from 'react';
import styles from './SandboxPage.module.css';
import { Header } from './components/Header.tsx';
import { Help } from './components/Help.tsx';
import { History } from './components/History.tsx';
import { Icon } from './components/Icon.tsx';
import { Inspect } from './components/Inspect.tsx';
import { NoticeMessage, ProblemMessage } from './components/Messages.tsx';
import { ScanBoard } from './components/ScanBoard.tsx';
import { STORY } from './routes.ts';
import type { Sandbox } from './sandbox/store.ts';

export function SandboxPage({ sandbox }: { sandbox: Sandbox }) {
  const state = useSyncExternalStore(sandbox.subscribe, sandbox.getState);
  const help = useRef<HTMLDialogElement>(null);
  const inspect = useRef<HTMLDialogElement>(null);
  const explain = () => {
    help.current?.showModal();
  };
  const { now, past, problem, notice } = state;
  const battery = now?.view.scanners.find(({ name }) => name === 'A')?.simulatedBattery ?? null;
  return (
    <>
      <Header>
        <button type="button" onClick={explain}>
          How it works
          <Icon name="out" size={14} />
        </button>
      </Header>
      <main className={styles.main}>
        <div className={styles.top}>
          <h1 tabIndex={-1}>Scanner handover</h1>
          <button type="button" onClick={() => void sandbox.restart()}>
            <Icon name="restart" size={15} />
            Restart
          </button>
        </div>
        <p className={styles.intro}>
          Scanner A is {battery === null ? 'running low' : `at ${battery}%`}. Move its lane to E without
          letting a ticket through twice.
        </p>
        {problem !== null && (
          <ProblemMessage
            problem={problem}
            onRetry={() => void sandbox.retry()}
            onRestart={() => void sandbox.restart()}
          />
        )}
        {problem === null && notice !== null && (
          <NoticeMessage
            notice={notice}
            onDismiss={() => {
              sandbox.dismissNotice();
            }}
          />
        )}
        <ScanBoard
          state={state}
          onAct={(action) => void sandbox.act(action)}
          onExperiment={(point, failure) =>
            void sandbox.experiment({ point, failure: failure.make })
          }
          onRestart={() => void sandbox.restart()}
          onGoOn={() => void sandbox.goOnFromHere()}
          onLook={(step) => void sandbox.look(step)}
          onHelp={explain}
        />
        <History state={state} onLook={(step) => void sandbox.look(step)} />
        <footer className={styles.footer}>
          <span>Interactive preview · Simulated devices</span>
          <a href={`#${STORY}`}>Guided story</a>
          <button
            type="button"
            onClick={() => {
              inspect.current?.showModal();
            }}
          >
            Inspect
            <Icon name="out" size={14} />
          </button>
        </footer>
      </main>
      <Help dialog={help} />
      <Inspect
        dialog={inspect}
        moment={past ?? now}
        ownRun={state.run !== null}
        records={sandbox.records}
      />
    </>
  );
}

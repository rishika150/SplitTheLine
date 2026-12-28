import { useRef, useSyncExternalStore } from 'react';
import styles from './SandboxPage.module.css';
import { Header } from './components/Header.tsx';
import { Help } from './components/Help.tsx';
import { Icon } from './components/Icon.tsx';
import { Inspect } from './components/Inspect.tsx';
import { NoticeMessage, ProblemMessage } from './components/Messages.tsx';
import { ScanBoard } from './components/ScanBoard.tsx';
import { STORY } from './routes.ts';
import type { Sandbox } from './sandbox/store.ts';
import { boardText } from './text/scanBoard.ts';

export function SandboxPage({ sandbox }: { sandbox: Sandbox }) {
  const state = useSyncExternalStore(sandbox.subscribe, sandbox.getState);
  const help = useRef<HTMLDialogElement>(null);
  const inspect = useRef<HTMLDialogElement>(null);
  const explain = () => {
    help.current?.showModal();
  };
  const { shown, problem, notice } = state;
  const text = shown && boardText(shown);
  const battery = text?.lanes[0]?.battery ?? null;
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
          <h1 tabIndex={-1}>Two offline scanners</h1>
          <button type="button" onClick={() => void sandbox.restart()}>
            <Icon name="restart" size={15} />
            Restart
          </button>
        </div>
        <p className={styles.intro}>
          Scanner A is {battery === null ? 'running low' : `at ${battery}%`}, and E is the spare. Show them
          the same ticket and see what each one does.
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
          text={text}
          onScan={(scanner) => void sandbox.scan(scanner)}
          onHandover={() => {
            // The answer has only just come, so this press was meant for the button before.
            if (!sandbox.getState().settling) {
              location.hash = STORY;
            }
          }}
          onHelp={explain}
        />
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
      <Inspect dialog={inspect} shown={shown} ownRun={state.run !== null} />
    </>
  );
}

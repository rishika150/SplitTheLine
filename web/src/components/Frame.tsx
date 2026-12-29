import { type ReactNode, type RefObject, useEffect, useRef, useState } from 'react';
import styles from '../SandboxPage.module.css';
import { type PageName, linkTo } from '../routes.ts';
import type { Ending, Sandbox, SandboxState } from '../sandbox/store.ts';
import { Compare } from './Compare.tsx';
import { Header } from './Header.tsx';
import { Help } from './Help.tsx';
import { History } from './History.tsx';
import { Icon } from './Icon.tsx';
import { Inspect } from './Inspect.tsx';
import { NoticeMessage, ProblemMessage } from './Messages.tsx';

/** What the board and the whole entrance have in common: one run, its history and its records. */
export function Frame({
  sandbox,
  state,
  help,
  title,
  intro,
  everybody = false,
  links,
  children,
}: {
  sandbox: Sandbox;
  state: SandboxState;
  help: RefObject<HTMLDialogElement | null>;
  title: string;
  intro: ReactNode;
  /** Whether records of all scanners can be looked at, and not only of the two on the board. */
  everybody?: boolean;
  links: readonly { readonly page: PageName; readonly name: string }[];
  children: ReactNode;
}) {
  const inspect = useRef<HTMLDialogElement>(null);
  const compare = useRef<HTMLDialogElement>(null);
  const [mine, setMine] = useState<Ending | null>(null);
  const { now, past, problem, notice, other } = state;
  useEffect(() => {
    if (mine !== null) {
      compare.current?.showModal();
    }
  }, [mine]);
  return (
    <>
      <Header>
        <button
          type="button"
          onClick={() => {
            help.current?.showModal();
          }}
        >
          How it works
          <Icon name="out" size={14} />
        </button>
      </Header>
      <main className={styles.main}>
        <div className={styles.top}>
          <h1 tabIndex={-1}>{title}</h1>
          <button type="button" onClick={() => void sandbox.restart()}>
            <Icon name="restart" size={15} />
            Restart
          </button>
        </div>
        <p className={styles.intro}>{intro}</p>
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
        {children}
        <History state={state} onLook={(step) => void sandbox.look(step)}>
          {other !== null && (
            <button
              type="button"
              onClick={() => {
                void sandbox.done().then((done) => {
                  if (done !== null && now !== null) {
                    setMine({ done, moment: now });
                  }
                });
              }}
            >
              Compare endings
            </button>
          )}
        </History>
        <footer className={styles.footer}>
          <span>Interactive preview · Simulated devices</span>
          {links.map(({ page, name }) => (
            <a key={page} href={linkTo(page)}>
              {name}
            </a>
          ))}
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
      <Compare dialog={compare} other={other} now={mine} />
      <Inspect
        dialog={inspect}
        moment={past ?? now}
        ownRun={state.run !== null}
        everybody={everybody}
        sandbox={sandbox}
      />
    </>
  );
}

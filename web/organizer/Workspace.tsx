import { useCallback, useEffect, useRef, useState } from 'react';
import { Mark } from '../src/components/Mark.tsx';
import { type Session, api } from './api.ts';
import { EventPage } from './pages/EventPage.tsx';
import { EventsPage } from './pages/EventsPage.tsx';
import { PlanPage } from './pages/PlanPage.tsx';
import { SignInPage } from './pages/SignInPage.tsx';
import { Problem } from './parts/Parts.tsx';
import { parse, useHash } from './routes.ts';
import styles from './workspace.module.css';
import { problemText } from './words.ts';

export function Workspace() {
  const [session, setSession] = useState<Session | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const refresh = useCallback(async () => {
    try {
      setSession(await api.session());
      setProblem(null);
    } catch (error) {
      setProblem(problemText(error));
    }
  }, []);
  useEffect(() => {
    // The answer arrives later, so this does not make the page draw twice in a row.
    // eslint-disable-next-line react-hooks/set-state-in-effect
    void refresh();
  }, [refresh]);

  const hash = useHash();
  const route = parse(hash);
  const before = useRef(hash);
  useEffect(() => {
    if (before.current !== hash) {
      before.current = hash;
      scrollTo(0, 0);
      document.querySelector('h1')?.focus({ preventScroll: true });
    }
  }, [hash]);

  const signedIn = session?.name ?? null;
  return (
    <>
      <header className={styles.top}>
        <a href="#" className={styles.brand}>
          <Mark />
          <span>Split the Line</span>
        </a>
        <span className={styles.place}>Organizer</span>
        {signedIn !== null && (
          <div className={styles.account}>
            <span>{signedIn}</span>
            <button
              type="button"
              onClick={() => {
                void api.signOut().finally(refresh);
              }}
            >
              Sign out
            </button>
          </div>
        )}
      </header>
      <main className={styles.main}>
        <Problem text={problem} />
        {session !== null &&
          (signedIn === null ? (
            <SignInPage isSetUp={session.setUp} onDone={refresh} />
          ) : route.page === 'new' ? (
            <PlanPage event={null} />
          ) : route.page === 'event' ? (
            <EventPage key={route.id} route={route} onSignedOut={refresh} />
          ) : (
            <EventsPage />
          ))}
      </main>
    </>
  );
}

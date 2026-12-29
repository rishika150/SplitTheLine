import { Suspense, lazy, useCallback, useEffect, useRef } from 'react';
import { App } from './App.tsx';
import { SandboxPage } from './SandboxPage.tsx';
import { type PageName, usePage } from './routes.ts';
import type { Sandbox } from './sandbox/store.ts';
import type { Story } from './story/store.ts';

// Most visitors begin with the board, and should not have to wait for the rest.
const EntrancePage = lazy(() => import('./EntrancePage.tsx'));
const RecordedPage = lazy(() => import('./RecordedPage.tsx'));
const WalkthroughPage = lazy(() => import('./WalkthroughPage.tsx'));

const TITLES: Readonly<Record<PageName, string>> = {
  board: 'Admission simulator',
  story: 'The missing receipt',
  entrance: 'The whole entrance',
  recorded: 'Recorded demonstrations',
  walkthrough: 'The walkthrough',
};

export function Root({ story, sandbox }: { story: Story; sandbox: Sandbox }) {
  const page = usePage();
  const before = useRef(page);
  useEffect(() => {
    document.title = `Split the Line · ${TITLES[page]}`;
    if (page !== 'story') {
      // Nothing plays on where nobody can see it.
      story.rest();
    }
    if (page === 'board' || page === 'entrance') {
      void sandbox.open();
    }
  }, [page, story, sandbox]);
  const arrived = useCallback(() => {
    if (before.current !== page) {
      before.current = page;
      // As a new page would: from the top, and screen readers read its title.
      scrollTo(0, 0);
      document.querySelector('h1')?.focus({ preventScroll: true });
    }
  }, [page]);
  return (
    <Suspense key={page} fallback={<p className="loading">One moment.</p>}>
      {page === 'story' ? (
        <App story={story} />
      ) : page === 'entrance' ? (
        <EntrancePage sandbox={sandbox} />
      ) : page === 'recorded' ? (
        <RecordedPage />
      ) : page === 'walkthrough' ? (
        <WalkthroughPage />
      ) : (
        <SandboxPage sandbox={sandbox} />
      )}
      <Arrival onArrive={arrived} />
    </Suspense>
  );
}

/** Waits together with the page beside it, so there is a title once this has its turn. */
function Arrival({ onArrive }: { onArrive: () => void }) {
  useEffect(onArrive, [onArrive]);
  return null;
}

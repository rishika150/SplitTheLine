import { useEffect, useRef } from 'react';
import { App } from './App.tsx';
import { SandboxPage } from './SandboxPage.tsx';
import { type PageName, usePage } from './routes.ts';
import type { Sandbox } from './sandbox/store.ts';
import type { Story } from './story/store.ts';

const TITLES: Readonly<Record<PageName, string>> = {
  board: 'Admission simulator',
  story: 'The missing receipt',
};

export function Root({ story, sandbox }: { story: Story; sandbox: Sandbox }) {
  const page = usePage();
  const before = useRef(page);
  useEffect(() => {
    document.title = `Split the Line · ${TITLES[page]}`;
    if (page !== 'story') {
      // Nothing plays on where nobody can see it.
      story.rest();
      void sandbox.open();
    }
    if (before.current !== page) {
      before.current = page;
      // As a new page would: from the top, and screen readers read its title.
      scrollTo(0, 0);
      document.querySelector('h1')?.focus({ preventScroll: true });
    }
  }, [page, story, sandbox]);
  return page === 'story' ? <App story={story} /> : <SandboxPage sandbox={sandbox} />;
}

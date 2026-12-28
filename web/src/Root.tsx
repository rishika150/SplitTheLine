import { useEffect, useRef } from 'react';
import { App } from './App.tsx';
import { SandboxPage } from './SandboxPage.tsx';
import { useInStory } from './routes.ts';
import type { Sandbox } from './sandbox/store.ts';
import type { Story } from './story/store.ts';

export function Root({ story, sandbox }: { story: Story; sandbox: Sandbox }) {
  const inStory = useInStory();
  const before = useRef(inStory);
  useEffect(() => {
    document.title = `Split the Line · ${inStory ? 'The missing receipt' : 'Admission simulator'}`;
    if (!inStory) {
      // Nothing plays on where nobody can see it.
      story.rest();
      void sandbox.open();
    }
    if (before.current !== inStory) {
      before.current = inStory;
      // As a new page would: from the top, and screen readers read its title.
      scrollTo(0, 0);
      document.querySelector('h1')?.focus({ preventScroll: true });
    }
  }, [inStory, story, sandbox]);
  return inStory ? <App story={story} /> : <SandboxPage sandbox={sandbox} />;
}

import { simulatorApi } from '../api/client.ts';
import { type RunMemory, Story } from './store.ts';

const KEY = 'split-the-line.run';

/** Shared by all tabs, like the server's session cookie, so that they look at the same run. */
const memory: RunMemory = {
  read: () => {
    try {
      return localStorage.getItem(KEY);
    } catch {
      return null; // Storage can be switched off. Then a refresh starts a new run.
    }
  },
  write: (run) => {
    try {
      localStorage.setItem(KEY, run);
    } catch {
      // As above.
    }
  },
  // Browsers only have locks where the connection is secure or local.
  exclusively: (work) =>
    'locks' in navigator ? navigator.locks.request(KEY, work) : work(),
};

/** The one story of this page. */
export function openStory(): Story {
  const lessMotion = matchMedia('(prefers-reduced-motion: reduce)');
  const story = new Story(simulatorApi, memory, () => lessMotion.matches);
  lessMotion.addEventListener('change', () => {
    story.settle();
  });
  // Nobody should miss a milestone because another tab was in front.
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) {
      story.rest();
    }
  });
  window.addEventListener('storage', (event) => {
    if (event.key === KEY) {
      story.followOtherTab(event.newValue);
    }
  });
  void story.open();
  return story;
}

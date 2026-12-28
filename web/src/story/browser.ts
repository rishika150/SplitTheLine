import { simulatorApi } from '../api/client.ts';
import { type RunMemory, Story } from './store.ts';

const KEY = 'split-the-line.run';

/** Works without a secure connection too, unlike crypto.randomUUID. */
const randomId = () =>
  [...crypto.getRandomValues(new Uint8Array(16))]
    .map((byte) => byte.toString(16).padStart(2, '0'))
    .join('');

/** Shared by all tabs, like the server's session cookie, so that they look at the same run. */
export const remembered = (key: string): RunMemory & { forget(): void } => ({
  read: () => {
    try {
      return localStorage.getItem(key);
    } catch {
      return null; // Storage can be switched off. Then a refresh starts a new run.
    }
  },
  write: (run) => {
    try {
      localStorage.setItem(key, run);
    } catch {
      // As above.
    }
  },
  answered: () => {
    try {
      localStorage.removeItem(`${key}.request`);
    } catch {
      // As above.
    }
  },
  request: () => {
    const fresh = randomId();
    try {
      const pending = localStorage.getItem(`${key}.request`);
      if (pending === null) {
        localStorage.setItem(`${key}.request`, fresh);
      }
      return pending ?? fresh;
    } catch {
      return fresh;
    }
  },
  forget: () => {
    try {
      localStorage.removeItem(key);
    } catch {
      // As above.
    }
  },
  // Browsers only have locks where the connection is secure or local.
  exclusively: (work) => ('locks' in navigator ? navigator.locks.request(key, work) : work()),
});

/** The one story of this page. */
export function openStory(): Story {
  const lessMotion = matchMedia('(prefers-reduced-motion: reduce)');
  const story = new Story(simulatorApi, remembered(KEY), () => lessMotion.matches);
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

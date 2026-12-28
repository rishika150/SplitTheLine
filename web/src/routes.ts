import { useSyncExternalStore } from 'react';

/** What follows the # in the address of the guided story. Everything else is the scanner board. */
export const STORY = 'story';

const inStory = () => location.hash === `#${STORY}`;

const onChange = (listener: () => void) => {
  window.addEventListener('hashchange', listener);
  return () => {
    window.removeEventListener('hashchange', listener);
  };
};

/** Both pages are one document, so that going to the other one needs nothing from the network. */
export const useInStory = (): boolean => useSyncExternalStore(onChange, inStory);

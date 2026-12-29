import { useSyncExternalStore } from 'react';

/** What follows the # in the address of each page. Everything else is the scanner board. */
export const PAGES = ['board', 'story', 'entrance', 'recorded', 'walkthrough'] as const;
export type PageName = (typeof PAGES)[number];

export const linkTo = (page: PageName): string => (page === 'board' ? '#' : `#${page}`);

const present = (): PageName =>
  PAGES.find((page) => page !== 'board' && location.hash === `#${page}`) ?? 'board';

const onChange = (listener: () => void) => {
  window.addEventListener('hashchange', listener);
  return () => {
    window.removeEventListener('hashchange', listener);
  };
};

/** All pages are one document, so what the visitor has done stays when they go to another one. */
export const usePage = (): PageName => useSyncExternalStore(onChange, present);

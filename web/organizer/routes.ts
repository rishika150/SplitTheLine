import { useSyncExternalStore } from 'react';

export const SECTIONS = ['overview', 'phones', 'incidents', 'codes', 'records'] as const;
export type Section = (typeof SECTIONS)[number];

export type Route =
  | { readonly page: 'events' }
  | { readonly page: 'new' }
  | { readonly page: 'event'; readonly id: string; readonly section: Section; readonly incident?: string };

export function parse(hash: string): Route {
  const [first = '', id = '', section = '', ...rest] = hash.replace(/^#/, '').split('/');
  if (first === 'new') {
    return { page: 'new' };
  }
  if (first !== 'event' || id === '') {
    return { page: 'events' };
  }
  const known = SECTIONS.find((one) => one === section) ?? 'overview';
  const incident = rest.join('/');
  return known === 'incidents' && incident !== ''
    ? { page: 'event', id, section: known, incident: decodeURIComponent(incident) }
    : { page: 'event', id, section: known };
}

export const toEvent = (id: string, section: Section = 'overview'): string =>
  `#event/${id}${section === 'overview' ? '' : `/${section}`}`;
export const toIncident = (id: string, key: string): string =>
  `#event/${id}/incidents/${encodeURIComponent(key)}`;

const onChange = (listener: () => void) => {
  window.addEventListener('hashchange', listener);
  return () => {
    window.removeEventListener('hashchange', listener);
  };
};
const hash = () => location.hash;

export const useHash = (): string => useSyncExternalStore(onChange, hash);

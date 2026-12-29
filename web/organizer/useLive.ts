import { useCallback, useEffect, useRef, useState } from 'react';
import { problemText } from './words.ts';

/** How often a page that is being looked at asks for news. */
const PERIOD_MILLIS = 4_000;

export interface Live<T> {
  readonly value: T | null;
  /** Why the last attempt failed. The value from before stays. */
  readonly problem: string | null;
  readonly reload: () => Promise<void>;
}

/** @param load keeps its identity as long as it asks for the same thing */
export function useLive<T>(load: () => Promise<T>): Live<T> {
  const [state, setState] = useState<{ value: T | null; problem: string | null }>({
    value: null,
    problem: null,
  });
  const latest = useRef(0);
  const reload = useCallback(async () => {
    const mine = ++latest.current;
    try {
      const value = await load();
      if (mine === latest.current) {
        setState({ value, problem: null });
      }
    } catch (error) {
      if (mine === latest.current) {
        setState(({ value }) => ({ value, problem: problemText(error) }));
      }
    }
  }, [load]);
  useEffect(() => {
    const look = () => {
      if (document.visibilityState === 'visible') {
        void reload();
      }
    };
    look();
    const timer = setInterval(look, PERIOD_MILLIS);
    document.addEventListener('visibilitychange', look);
    const counter = latest;
    return () => {
      // An answer that is still on its way belongs to a page that is gone.
      counter.current++;
      clearInterval(timer);
      document.removeEventListener('visibilitychange', look);
    };
  }, [reload]);
  return { ...state, reload };
}

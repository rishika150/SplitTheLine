import { useEffect, useState } from 'react';

const MILLIS = 400;

/**
 * Whether something has only just become what it is. Somebody who presses twice means what was there the
 * first time, and not what has taken its place in between.
 */
export function useFresh(what: string | undefined, matters: boolean): boolean {
  const [known, setKnown] = useState(what);
  useEffect(() => {
    if (!matters || known === what) {
      return;
    }
    // Where nothing was before, nothing else can have been meant.
    const timer = setTimeout(
      () => {
        setKnown(what);
      },
      known === undefined ? 0 : MILLIS,
    );
    return () => {
      clearTimeout(timer);
    };
  }, [what, matters, known]);
  return matters && known !== what;
}

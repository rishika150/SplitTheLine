import { type RefObject, useEffect, useRef } from 'react';
import { SMALL } from './keepInView.ts';
import type { Shown } from '../story/store.ts';

/**
 * On a phone the results of the story are below the scanners. When playback has come to its end, and all
 * of it has been shown, they are brought into view. This never happens to somebody who goes through the
 * story by hand, or who has scrolled since. Focus stays where it is.
 */
export function useEndInView(
  within: RefObject<HTMLElement | null>,
  shown: Shown | null,
  last: number,
): void {
  const from = useRef<number | null>(null);
  useEffect(() => {
    if (shown === null || !shown.played || shown.milestone !== last || shown.scene.kind !== 'observer') {
      from.current = null;
      return;
    }
    if (shown.motion !== null) {
      from.current = scrollY;
      return;
    }
    const moved = from.current !== null && Math.abs(scrollY - from.current) > 4;
    if (!moved && matchMedia(SMALL).matches) {
      const still = matchMedia('(prefers-reduced-motion: reduce)').matches;
      within.current
        ?.querySelector('[data-panel]')
        ?.scrollIntoView({ block: 'nearest', behavior: still ? 'auto' : 'smooth' });
    }
  }, [within, shown, last]);
}

import { type RefObject, useLayoutEffect } from 'react';
import type { Motion } from './plan.ts';

/** Lets everything that belongs to a motion run at a rate, also if that changes on the way. */
export function useRate(
  within: RefObject<HTMLElement | null>,
  motion: Motion | null,
  rate: number,
): void {
  useLayoutEffect(() => {
    if (motion === null || typeof within.current?.getAnimations !== 'function') {
      return;
    }
    within.current.getAnimations({ subtree: true }).forEach((animation) => {
      if (animation instanceof CSSAnimation) {
        animation.updatePlaybackRate(rate);
      }
    });
  }, [within, motion, rate]);
}

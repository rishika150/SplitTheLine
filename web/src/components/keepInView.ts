/** Phones, where the controls stay at the bottom. The same condition is in the styles. */
export const SMALL = '(max-width: 620px), (max-height: 500px) and (max-width: 950px)';
const BAR = 61;

/**
 * Somebody who starts playback on a phone wants to see the scanners. The controls are in reach from
 * everywhere on the page, so the scanners may be somewhere else. Focus stays on the button.
 */
export function keepInView(picture: HTMLElement | null): void {
  if (picture === null || !matchMedia(SMALL).matches) {
    return;
  }
  const scanners = [...picture.querySelectorAll('[data-tint]')].map((one) =>
    one.getBoundingClientRect(),
  );
  const seen = scanners.every(({ top, bottom }) => top >= 0 && bottom <= innerHeight - BAR);
  if (!seen) {
    const still = matchMedia('(prefers-reduced-motion: reduce)').matches;
    picture.scrollIntoView({ block: 'start', behavior: still ? 'auto' : 'smooth' });
  }
}

/**
 * WebKit does not count the controls when it brings something with the focus into view, so it can be
 * behind them. Only for the keyboard: under a finger the page must not move.
 */
export function uncover({ target }: { target: EventTarget }): void {
  if (target instanceof Element && matchMedia(SMALL).matches && target.matches(':focus-visible')) {
    target.scrollIntoView({ block: 'nearest', behavior: 'instant' });
  }
}

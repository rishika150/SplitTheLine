import { type MouseEvent, type PointerEvent, useRef } from 'react';

/** Less than this is a press with a finger that was not quite still. */
const PIXELS_TO_START = 6;

interface Drag {
  readonly pointer: number;
  readonly x: number;
  readonly y: number;
}

const targetAt = ({ clientX, clientY }: PointerEvent): HTMLElement | null =>
  document
    .elementsFromPoint(clientX, clientY)
    .map((one) => one.closest<HTMLElement>('[data-drop]'))
    .find((one) => one !== null) ?? null;

const mark = (target: HTMLElement | null) => {
  document.querySelectorAll('[data-over]').forEach((one) => {
    if (one !== target) {
      one.removeAttribute('data-over');
    }
  });
  target?.setAttribute('data-over', '');
};

/**
 * Carries an element with a mouse, a finger or a pen. The element follows the pointer without a new
 * rendering of the page, and goes back to its place when it is let go. What happens then is up to the
 * page. Everything that this does can be done with a button as well.
 */
export function useTicketDrag(onDrop: (target: string) => void, onPress: () => void) {
  const drag = useRef<Drag | null>(null);
  const carried = useRef(false);

  const end = (element: HTMLElement) => {
    drag.current = null;
    element.removeAttribute('data-carried');
    element.style.translate = '';
    mark(null);
  };

  return {
    onPointerDown: (event: PointerEvent<HTMLElement>) => {
      if (!event.isPrimary || event.button !== 0) {
        return;
      }
      carried.current = false;
      drag.current = { pointer: event.pointerId, x: event.clientX, y: event.clientY };
      event.currentTarget.setPointerCapture(event.pointerId);
    },
    onPointerMove: (event: PointerEvent<HTMLElement>) => {
      const from = drag.current;
      if (from?.pointer !== event.pointerId) {
        return;
      }
      const x = event.clientX - from.x;
      const y = event.clientY - from.y;
      if (!carried.current && Math.hypot(x, y) < PIXELS_TO_START) {
        return;
      }
      carried.current = true;
      event.currentTarget.setAttribute('data-carried', '');
      event.currentTarget.style.translate = `${x}px ${y}px`;
      mark(targetAt(event));
    },
    onPointerUp: (event: PointerEvent<HTMLElement>) => {
      if (drag.current?.pointer !== event.pointerId) {
        return;
      }
      const target = carried.current ? targetAt(event)?.dataset['drop'] : undefined;
      end(event.currentTarget);
      if (target !== undefined) {
        onDrop(target);
      }
    },
    onPointerCancel: (event: PointerEvent<HTMLElement>) => {
      end(event.currentTarget);
    },
    onClick: (event: MouseEvent) => {
      // Browsers can report the end of a drag as a press as well. One with a key has no detail.
      if (event.detail === 0 || !carried.current) {
        onPress();
      }
      carried.current = false;
    },
  };
}

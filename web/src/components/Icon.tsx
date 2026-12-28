import type { ReactNode } from 'react';

const SHAPES = {
  admits: (
    <>
      <circle cx="10" cy="10" r="8" />
      <path d="M6 10l3 3 5-6" />
    </>
  ),
  locked: (
    <>
      <rect x="4" y="8" width="12" height="10" rx="2" />
      <path d="M6 8V6a4 4 0 0 1 8 0v2" />
    </>
  ),
  waiting: (
    <>
      <circle cx="10" cy="10" r="8" />
      <path d="M10 5.5V10l3 2" />
    </>
  ),
  closed: (
    <>
      <circle cx="10" cy="10" r="8" />
      <path d="M6.5 10h7" />
    </>
  ),
  away: (
    <>
      <path d="M10 2v7" />
      <path d="M5.5 5a7 7 0 1 0 9 0" />
    </>
  ),
  unknown: (
    <>
      <circle cx="10" cy="10" r="8" strokeDasharray="3 3" />
      <path d="M8 8a2 2 0 1 1 2.6 1.9c-.4.2-.6.5-.6 1.1M10 14v.1" />
    </>
  ),
  evidence: (
    <>
      <path d="M5 2h7l3 3v13H5z" />
      <path d="M7.5 10.5l2 2 3.5-4" />
    </>
  ),
  check: <path d="M4 10.5l4 4 8-9" />,
  cross: <path d="M5 5l10 10M15 5L5 15" />,
  forward: <path d="M3 10h13M11 5l5 5-5 5" />,
  backward: <path d="M17 10H4M9 5l-5 5 5 5" />,
  restart: <path d="M3.5 3v5h5M4 8.3a7 7 0 1 1-.5 4.7" />,
  play: <path d="M6 4l10 6-10 6z" fill="currentColor" />,
  offline: (
    <>
      <path d="M2.5 2.5l15 15" />
      <path d="M2 8q1.4-1.3 3.2-2.1M8.5 4.8Q14 4.2 18 8M5 11.3q1.6-1.4 3.7-1.7M12 9.9q1.6.5 3 1.5M8.2 14.5q1.8-1.200 3.600 0" />
    </>
  ),
  online: (
    <path d="M2 8q8-6.5 16 0M5 11.3q5-4 10 0M8.2 14.5q1.8-1.200 3.600 0" />
  ),
  out: <path d="M6 14L14 6M7 6h7v7" />,
  pause: <path d="M7 4.5v11M13 4.5v11" strokeWidth="2.6" />,
} satisfies Record<string, ReactNode>;

export type IconName = keyof typeof SHAPES;

/** Always next to a text that says the same. */
export function Icon({ name, size = 17 }: { name: IconName; size?: number }) {
  return (
    <svg
      aria-hidden="true"
      width={size}
      height={size}
      viewBox="0 0 20 20"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      {SHAPES[name]}
    </svg>
  );
}

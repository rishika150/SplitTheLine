import { linkTo } from '../routes.ts';
import type { Notice, Problem } from '../story/store.ts';
import styles from './Messages.module.css';

const PROBLEMS: Readonly<Record<Problem['kind'], { text: string; action: string; again: boolean }>> =
  {
    unreachable: {
      text: 'The simulator does not answer. Trying again is safe: a step that it has already carried out is not repeated.',
      action: 'Try again',
      again: true,
    },
    busy: {
      text: 'Too many simulations are running at the moment. One will be free again before long.',
      action: 'Try again',
      again: true,
    },
    full: {
      text: 'This simulation has used all of its steps. What is shown here is where it ended.',
      action: 'Start a new one',
      again: false,
    },
    ended: {
      text: 'This simulation is not there any more. They are removed after 20 minutes without use, or sooner while many people are here.',
      action: 'Start a new one',
      again: false,
    },
    broken: {
      text: 'The simulation has failed and cannot go on. What is shown here is what happened before.',
      action: 'Start a new one',
      again: false,
    },
  };

export function ProblemMessage({
  problem,
  onRetry,
  onRestart,
}: {
  problem: Problem;
  onRetry: () => void;
  onRestart: () => void;
}) {
  const { text, action, again } = PROBLEMS[problem.kind];
  return (
    <div className={styles.message} data-kind="problem" role="alert">
      <p>
        {text}
        {problem.kind === 'unreachable' && (
          <>
            {' '}
            <a href={linkTo('walkthrough')}>Read a recorded walkthrough</a> meanwhile.
          </>
        )}
      </p>
      <button type="button" onClick={again ? onRetry : onRestart}>
        {action}
      </button>
    </div>
  );
}

const NOTICES: Readonly<Record<Notice, string>> = {
  expired: 'Your earlier simulation had expired, so this is a new one.',
  replaced: 'The simulation was started again in another tab. This is the new one.',
  'moved-on': 'The simulation had moved on. This is where it is now.',
};

export function NoticeMessage({ notice, onDismiss }: { notice: Notice; onDismiss: () => void }) {
  return (
    <div className={styles.message} role="status">
      <p>{NOTICES[notice]}</p>
      <button type="button" onClick={onDismiss}>
        All right
      </button>
    </div>
  );
}

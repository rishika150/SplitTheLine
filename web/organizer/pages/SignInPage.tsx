import { type SyntheticEvent, useState } from 'react';
import { api } from '../api.ts';
import { Problem } from '../parts/Parts.tsx';
import styles from '../workspace.module.css';
import { problemText } from '../words.ts';

export function SignInPage({ isSetUp, onDone }: { isSetUp: boolean; onDone: () => Promise<void> }) {
  const [problem, setProblem] = useState<string | null>(null);
  const [isBusy, setBusy] = useState(false);
  const submit = async (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    const field = (name: string) => {
      const value = data.get(name);
      return typeof value === 'string' ? value : '';
    };
    setBusy(true);
    setProblem(null);
    try {
      if (!isSetUp) {
        await api.setUp(field('code'), field('name').trim(), field('password'));
      }
      await api.signIn(field('name').trim(), field('password'));
      await onDone();
    } catch (error) {
      setProblem(problemText(error));
      setBusy(false);
    }
  };
  return (
    <form className={styles.signIn} onSubmit={(event) => void submit(event)}>
      <h1 tabIndex={-1}>{isSetUp ? 'Sign in' : 'Make the first account'}</h1>
      {!isSetUp && (
        <>
          <p>
            The service has just been installed. It wrote a code into the file setup-code.txt, which only
            somebody with access to its computer can read.
          </p>
          <label>
            Setup code
            <input name="code" required autoComplete="off" spellCheck={false} />
          </label>
        </>
      )}
      <label>
        Name
        <input name="name" required maxLength={60} autoComplete="username" />
      </label>
      <label>
        Password
        <input
          name="password"
          type="password"
          required
          minLength={isSetUp ? undefined : 12}
          autoComplete={isSetUp ? 'current-password' : 'new-password'}
        />
      </label>
      <Problem text={problem} />
      <button type="submit" className="primary" disabled={isBusy}>
        {isSetUp ? 'Sign in' : 'Make the account'}
      </button>
    </form>
  );
}

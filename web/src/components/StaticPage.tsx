import type { ReactNode } from 'react';
import frame from '../SandboxPage.module.css';
import { type PageName, linkTo } from '../routes.ts';
import { Header } from './Header.tsx';
import styles from './StaticPage.module.css';

/** A page without a server. It always says so, before anything else. */
export function StaticPage({
  title,
  recorded,
  links,
  children,
}: {
  title: string;
  /** What it is a recording of, in one or two sentences. */
  recorded: string;
  links: readonly { readonly page: PageName; readonly name: string }[];
  children: ReactNode;
}) {
  return (
    <>
      <Header>
        <a href={linkTo('board')}>Try it yourself</a>
      </Header>
      <main className={`${frame.main ?? ''} ${styles.text ?? ''}`}>
        <h1 tabIndex={-1}>{title}</h1>
        <p className={styles.recorded}>
          <strong>Recorded, not live.</strong> {recorded}
        </p>
        {children}
        <footer className={frame.footer}>
          <span>Simulated devices · made-up event</span>
          {links.map(({ page, name }) => (
            <a key={page} href={linkTo(page)}>
              {name}
            </a>
          ))}
        </footer>
      </main>
    </>
  );
}

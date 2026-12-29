import '@fontsource-variable/plus-jakarta-sans';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import '../src/styles/tokens.css';
import '../src/styles/base.css';
import { Workspace } from './Workspace.tsx';

const root = document.getElementById('root');
if (root === null) {
  throw new Error('the page has no place for the application');
}
createRoot(root).render(
  <StrictMode>
    <Workspace />
  </StrictMode>,
);

import '@fontsource-variable/plus-jakarta-sans';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import './styles/tokens.css';
import './styles/base.css';

const root = document.getElementById('root');
if (root === null) {
  throw new Error('the page has no place for the application');
}
createRoot(root).render(
  <StrictMode>
    <main>
      <h1>The missing receipt</h1>
    </main>
  </StrictMode>,
);

import '@fontsource-variable/plus-jakarta-sans';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { Root } from './Root.tsx';
import { openSandbox } from './sandbox/browser.ts';
import { openStory } from './story/browser.ts';
import './styles/tokens.css';
import './styles/base.css';

const root = document.getElementById('root');
if (root === null) {
  throw new Error('the page has no place for the application');
}
// Made here and not in a component, which React may create twice.
const story = openStory();
const sandbox = openSandbox(story);
createRoot(root).render(
  <StrictMode>
    <Root story={story} sandbox={sandbox} />
  </StrictMode>,
);

import { simulatorApi } from '../api/client.ts';
import { remembered } from '../story/browser.ts';
import type { Story } from '../story/store.ts';
import { Sandbox } from './store.ts';

const KEY = 'split-the-line.sandbox';

/** The one sandbox of this page. All tabs share it, so a browser needs two runs and no more. */
export function openSandbox(story: Story): Sandbox {
  const sandbox = new Sandbox(simulatorApi, remembered(KEY), () => story.start());
  window.addEventListener('storage', (event) => {
    if (event.key === KEY) {
      sandbox.followOtherTab(event.newValue);
    }
  });
  return sandbox;
}

import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { defineConfig, devices } from '@playwright/test';

// Ports and storage of their own, so that a simulator that is in use is left alone.
const BACKEND = Number(process.env['E2E_BACKEND_PORT'] ?? 8085);
const PAGE = Number(process.env['E2E_PAGE_PORT'] ?? 4175);
const backend = [
  `--server.port=${BACKEND}`,
  `--demo.storage=${join(tmpdir(), `split-the-line-e2e-${BACKEND}`)}`,
  '--demo.creations-per-minute=1000',
  '--demo.runs=500',
].join(' ');

// The address of something that runs already, such as the containers of compose.demo.yaml.
const running = process.env['E2E_URL'];

/** Tests the production build against the real simulator. */
export default defineConfig({
  testDir: 'e2e',
  fullyParallel: true,
  forbidOnly: true,
  workers: 4,
  reporter: [['list']],
  use: { baseURL: running ?? `http://127.0.0.1:${PAGE}`, trace: 'retain-on-failure', actionTimeout: 5_000 },
  projects: [
    { name: 'chromium', use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } } },
    // Playwright's WebKit 27.2 on macOS 26.5 sends mouse events to the wrong place, on any page. Here
    // the tests use the keyboard, and Chromium covers the mouse.
    { name: 'webkit', use: { ...devices['Desktop Safari'], viewport: { width: 1440, height: 900 } } },
  ],
  webServer: running !== undefined ? [] : [
    {
      command: `./gradlew :server:bootRun --args='${backend}'`,
      cwd: '..',
      port: BACKEND,
      // On a new computer Gradle first downloads and compiles everything.
      timeout: 300_000,
      gracefulShutdown: { signal: 'SIGTERM', timeout: 10_000 },
    },
    {
      command: `npm run build && npm run preview -- --port ${PAGE}`,
      env: { SIMULATOR_URL: `http://127.0.0.1:${BACKEND}` },
      port: PAGE,
      timeout: 60_000,
    },
  ],
});

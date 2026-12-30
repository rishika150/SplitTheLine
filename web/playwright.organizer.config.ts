import { rmSync } from 'node:fs';
import { join } from 'node:path';
import { defineConfig, devices } from '@playwright/test';

// A service, a database and a page of their own, so that one that is in use is left alone.
const SERVICE = Number(process.env['E2E_ORGANIZER_PORT'] ?? 8095);
const PAGE = Number(process.env['E2E_ORGANIZER_PAGE'] ?? 4184);
export const DIRECTORY = join(import.meta.dirname, '..', 'build', 'organizer-e2e');

if (process.env['TEST_WORKER_INDEX'] === undefined && process.env['E2E_KEEP'] === undefined) {
  // Every run begins with a new installation.
  rmSync(DIRECTORY, { recursive: true, force: true });
}

// The address of something that runs already, such as the containers of compose.yaml. Its setup code has to be where the
// tests look for it, and E2E_KEEP leaves it there. See docs/testing.md.
const running = process.env['E2E_URL'];

/** Tests the production build of the workspace against the real service, with phones that run the real engine. */
export default defineConfig({
  testDir: 'e2e-organizer',
  outputDir: 'test-results/organizer',
  // Each file tells one story from beginning to end.
  workers: 1,
  forbidOnly: true,
  timeout: 90_000,
  reporter: [['list']],
  use: { baseURL: running ?? `http://127.0.0.1:${PAGE}`, trace: 'retain-on-failure', actionTimeout: 10_000 },
  projects: [
    { name: 'chromium', use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } } },
    { name: 'webkit', use: { ...devices['Desktop Safari'], viewport: { width: 1440, height: 900 } } },
  ],
  webServer: running !== undefined ? [] : [
    {
      command: `./gradlew :organizer-fixture:installDist :organizer:runLocally -Porganizer.local=${DIRECTORY} --args='--server.port=${SERVICE}'`,
      cwd: '..',
      port: SERVICE,
      // On a new computer Gradle first downloads and compiles everything.
      timeout: 300_000,
      gracefulShutdown: { signal: 'SIGTERM', timeout: 20_000 },
    },
    {
      command: `npm run organizer:build && npm run organizer:preview -- --port ${PAGE}`,
      env: { ORGANIZER_URL: `http://127.0.0.1:${SERVICE}` },
      port: PAGE,
      timeout: 60_000,
    },
  ],
});

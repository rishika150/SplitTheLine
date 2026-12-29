import type { Route } from '@playwright/test';
import { expect, test } from './page.ts';

const ADVANCE = '**/v1/demo/runs/*/guide/advance';
const refuse = (status: number, code: string) => (route: Route) =>
  route.fulfill({ status, json: { code, reason: null, message: 'internal details of a test' } });

test('continues the same run after a refresh', async ({ demo, page }) => {
  await demo.open();
  await demo.goTo(4);
  const run = await demo.run();
  await page.reload();
  await demo.at(4);
  await expect(demo.scanner('E')).toContainText('Lane active · Blue 02');
  expect(await demo.run()).toBe(run);
  expect(demo.created()).toBe(1);
  await demo.goTo(5);
});

test('shares one run between two tabs', async ({ demo, page, context }) => {
  await demo.open();
  const second = await context.newPage();
  await second.goto('/#story');
  await expect(second.getByText('Step 1 of 9', { exact: true })).toBeVisible();
  await Promise.all([
    demo.press('Next'),
    demo.press(second.getByRole('button', { name: 'Next', exact: true })),
  ]);
  await demo.at(2);
  await expect(second.getByText('Step 2 of 9', { exact: true })).toBeVisible();
  expect(await demo.ask('')).toMatchObject({ milestone: 2 });

  await demo.press(second.getByRole('button', { name: 'Restart' }));
  await expect(second.getByText('Step 1 of 9', { exact: true })).toBeVisible();
  await demo.at(1);
  await expect(page.getByText('started again in another tab')).toBeVisible();
  expect(demo.created()).toBe(1);
});

test('forgets the answer to a command when the run is replaced', async ({ demo, page }) => {
  await demo.open();
  await demo.goTo(3);
  let release: () => void = () => undefined;
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route(
    ADVANCE,
    async (route) => {
      const response = await route.fetch();
      await held;
      await route.fulfill({ response });
    },
    { times: 1 },
  );
  await demo.press('Next');
  await expect(demo.button('Show the code to E')).toHaveAttribute('aria-disabled', 'true');
  await demo.press('Restart');
  await demo.at(1);
  release();
  await page.waitForTimeout(500);
  await demo.at(1);
  await expect(demo.scanner('A')).toContainText('Lane active · Blue 02');
  await demo.goTo(2);
});

test('repeats the same command after an answer was lost', async ({ demo, page }) => {
  await demo.open();
  const sent: unknown[] = [];
  page.on('request', (request) => {
    if (request.url().endsWith('/advance')) {
      sent.push(request.postDataJSON());
    }
  });
  await page.route(
    ADVANCE,
    async (route) => {
      await route.fetch(); // The server has carried it out.
      await route.abort();
    },
    { times: 1 },
  );
  await demo.press('Next');
  await expect(page.getByRole('alert')).toContainText('does not answer');
  await demo.at(1);
  await demo.press('Try again');
  await demo.at(2);
  await expect(page.getByRole('alert')).toHaveCount(0);
  expect(sent).toHaveLength(2);
  expect(sent[1]).toEqual(sent[0]);
  expect(await demo.ask('')).toMatchObject({ milestone: 2 });
  demo.complaints.length = 0;
});

test('says so when there is no server, and shows no made-up result', async ({ demo, page }) => {
  await page.route('**/v1/**', (route) => route.abort());
  await page.goto('/#story');
  await expect(page.getByRole('alert')).toContainText('does not answer');
  await expect(demo.board).not.toContainText(/admit|used|lost/);
  await page.unroute('**/v1/**');
  await demo.press('Try again');
  await demo.at(1);
  demo.complaints.length = 0;
});

test('deals with a run that has really gone', async ({ demo, page }) => {
  await demo.open();
  await demo.goTo(2);
  const run = await demo.run();
  await page.evaluate((id) => fetch(`/v1/demo/runs/${id}`, { method: 'DELETE' }), run);
  await demo.press('Next');
  await expect(page.getByRole('alert')).toContainText('not there any more');
  await demo.press('Start a new one');
  await demo.at(1);
  await expect(page.getByRole('alert')).toHaveCount(0);
  demo.complaints.length = 0;
});

test('starts anew after a run has expired', async ({ demo, page }) => {
  await demo.open();
  const run = await demo.run();
  await page.route(`**/v1/demo/runs/${run}`, refuse(410, 'RUN_EXPIRED'));
  await page.reload();
  await demo.at(1);
  await expect(page.getByText('had expired')).toBeVisible();
  expect(await demo.run()).not.toBe(run);
  await demo.press('All right');
  await expect(page.getByText('had expired')).toHaveCount(0);
  demo.complaints.length = 0;
});

for (const [status, code, text] of [
  [429, 'LIMIT_REACHED', 'Too many simulations'],
  [500, 'INTERNAL_FAILURE', 'cannot go on'],
  [410, 'RUN_EXPIRED', 'not there any more'],
] as const) {
  test(`explains ${code} without internal details`, async ({ demo, page }) => {
    await demo.open();
    await page.route(ADVANCE, refuse(status, code));
    await demo.press('Next');
    await expect(page.getByRole('alert')).toContainText(text);
    await expect(page.locator('body')).not.toContainText(/internal details|_|Exception/);
    await demo.at(1);
    demo.complaints.length = 0;
  });
}

test('asks where the run is when a command came too late', async ({ demo, page }) => {
  await demo.open();
  await page.route(ADVANCE, refuse(409, 'STALE_COMMAND'), { times: 1 });
  await demo.press('Next');
  await expect(page.getByText('had moved on')).toBeVisible();
  await demo.at(1);
  await demo.goTo(2);
  demo.complaints.length = 0;
});

test('shows a milestone that did not go as expected as a failure', async ({ demo, page }) => {
  await demo.open();
  await page.route(ADVANCE, async (route) => {
    const response = await route.fetch();
    const body = (await response.json()) as { run: object };
    await route.fulfill({ json: { ...body, run: { ...body.run, status: 'SCENARIO_FAILED' } } });
  });
  await page.route('**/views/observer*', async (route) => {
    const response = await route.fetch();
    const body = (await response.json()) as {
      guide: { milestones: { number: number; results: { met: boolean; actual: string }[] }[] };
    };
    const result = body.guide.milestones.find(({ number }) => number === 2)?.results[0];
    if (result !== undefined) {
      Object.assign(result, { met: false, actual: 'SOMETHING ELSE' });
    }
    await route.fulfill({ json: body });
  });
  await demo.press('Next');
  await expect(demo.panel).toContainText('This did not go as expected');
  await expect(demo.panel).toContainText('got SOMETHING ELSE');
  await expect(demo.panel).not.toContainText('Ticket 145 is admitted');
  await page.unroute(ADVANCE);
  await demo.press('Next');
  expect(demo.advanced()).toBe(2);
});

import { expect, test } from './page.ts';

test('plays to the lost receipt and waits there', async ({ demo, page }) => {
  await demo.open();
  await page.getByLabel('Playback speed').selectOption('2');
  const started = Date.now();
  await demo.press('Play');
  await expect(demo.button('Pause')).toBeVisible();
  await expect(demo.panel).toContainText('Should A reopen Blue 02?', { timeout: 25_000 });
  // Four milestones of four seconds each. At normal speed they would take thirty-two.
  expect(Date.now() - started).toBeGreaterThan(15_000);
  expect(Date.now() - started).toBeLessThan(21_000);
  await expect(demo.button('Play')).toBeVisible();
  await page.waitForTimeout(3_000);
  await demo.at(5);
  expect(demo.advanced()).toBe(5);
});

test('pauses and goes on', async ({ demo, page }) => {
  await demo.open();
  await page.getByLabel('Playback speed').selectOption('2');
  await demo.press('Play');
  await expect(demo.panel).toContainText('Ticket 145 gets in', { timeout: 10_000 });
  await demo.press('Pause');
  await page.waitForTimeout(3_000);
  await demo.at(2);
  await demo.press('Play');
  await expect(demo.panel).toContainText('Nobody can scan Blue 02', { timeout: 10_000 });
});

test('looks at the past without repeating it', async ({ demo }) => {
  await demo.open();
  await demo.goTo(5);
  const steps = await demo.ask('/steps');
  await demo.press('Back');
  await demo.at(4, true);
  await demo.press('Step 1: Offline');
  await demo.at(1, true);
  await expect(demo.scanner('A')).toContainText('Can admit Blue 02');
  await demo.press('Next');
  await demo.at(2, true);
  await demo.press('Step 5: Receipt lost');
  await demo.at(5);
  expect(await demo.ask('/steps')).toEqual(steps);
  expect(demo.advanced()).toBe(5);
});

test('shows the finished story again from its recording', async ({ demo, page }) => {
  await demo.open();
  await demo.goTo(9);
  const run = await demo.run();
  await page.getByLabel('Playback speed').selectOption('2');
  await expect(demo.page.getByRole('button', { name: /watch|recording/i })).toHaveCount(1);
  await demo.press('Watch again');
  await expect(demo.replay).toContainText('Playing 1 of 9 · recorded');
  await expect(demo.replay).toContainText('Playing 2 of 9 · recorded', { timeout: 10_000 });
  await demo.press('Pause');
  expect(demo.advanced()).toBe(9);
  expect(await demo.run()).toBe(run);

  await demo.press('Step 9: Synced');
  await demo.press('Start a new run');
  await demo.at(1);
  expect(await demo.run()).not.toBe(run);
  expect(demo.advanced()).toBe(10);
});

test('takes many quick clicks for one', async ({ demo }) => {
  await demo.open();
  await demo.button('Next').evaluate((next: HTMLButtonElement) => {
    for (let i = 0; i < 8; i++) {
      next.click();
    }
  });
  await demo.at(2);
  expect(demo.advanced()).toBe(2);
  expect(await demo.ask('')).toMatchObject({ milestone: 2 });
});

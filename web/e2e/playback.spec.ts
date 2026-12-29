import type { Page } from '@playwright/test';
import { expect, test } from './page.ts';
import { contradictions, painted } from './painted.ts';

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
  await expect(demo.panel).toContainText('Ticket 145 is admitted', { timeout: 10_000 });
  await demo.press('Pause');
  await page.waitForTimeout(5_000);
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
  await expect(demo.scanner('A')).toContainText('Lane active · Blue 02');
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

/** How fast everything on the page moves at this moment, and what of it is still under way. */
const rates = (page: Page) =>
  page.evaluate(async () => {
    const moving = document
      .getAnimations()
      .filter((animation) => animation instanceof CSSAnimation);
    // Another rate takes effect with the next picture.
    await Promise.all(moving.map(({ ready }) => ready));
    return [...new Set(moving.map(({ playbackRate }) => Math.round(playbackRate * 100) / 100))];
  });

test.describe('with a clock that the test moves', () => {
  test.beforeEach(async ({ page }) => {
    await page.clock.install();
  });
  for (const [speed, wait, rate] of [
    ['0.5', 16_000, 0.67],
    ['1', 8_000, 1],
    ['2', 4_000, 2],
  ] as const) {
    test(`stays ${wait / 1_000} seconds with a milestone at ${speed}×`, async ({ demo, page }) => {
      await demo.open();
      await page.getByLabel('Playback speed').selectOption(speed);
      await demo.stopClock();
      await page.clock.runFor(20_000);
      // It has been there for long enough, so playback goes on at once, and waits from then on.
      await demo.press('Play');
      await page.clock.runFor(1);
      await demo.at(2, false);
      expect(await rates(page)).toEqual([rate]);
      for (const milestone of [3, 4, 5]) {
        await page.clock.runFor(wait - 50);
        await demo.at(milestone - 1);
        // Everything has been shown by then, and the next button is there.
        await expect(demo.button('Show the result')).toHaveCount(0);
        await page.clock.runFor(100);
        await demo.at(milestone);
        await expect(demo.button('Show the result')).toHaveCount(1);
      }
      await expect(demo.button('Play')).toBeVisible();
      await page.clock.runFor(100_000);
      await demo.at(5);
      await expect(demo.button('Keep A locked for Blue 02')).toBeVisible();
      expect(demo.advanced()).toBe(5);
    });
  }

  test('a pause shows the result at once, and playback goes on from there', async ({
    demo,
    page,
  }) => {
    await demo.open();
    await demo.stopClock();
    await page.clock.runFor(8_000);
    await demo.press('Play');
    await page.clock.runFor(1);
    await demo.at(2);
    await page.clock.runFor(200);
    expect(await rates(page)).toEqual([1]);
    await demo.press('Pause');
    await expect(demo.button('Play')).toBeFocused();
    expect(await rates(page)).toEqual([]);
    expect(contradictions(await painted(page))).toEqual([]);
    expect((await painted(page)).title).toBe('Ticket 145 is admitted');
    await expect(demo.button('Hand over Blue 02')).toBeVisible();
    await page.clock.runFor(60_000);
    await demo.at(2);
    await demo.press('Play');
    await page.clock.runFor(1);
    await demo.at(3);
    expect(demo.advanced()).toBe(3);
  });

  test('another speed takes effect in the middle of a movement', async ({ demo, page }) => {
    await demo.open();
    await demo.goTo(3);
    await demo.stopClock();
    await demo.press('Next');
    await demo.at(4);
    expect(await rates(page)).toEqual([1]);
    await page.getByLabel('Playback speed').selectOption('2');
    expect(await rates(page)).toEqual([2]);
    await page.getByLabel('Playback speed').selectOption('0.5');
    expect(await rates(page)).toEqual([0.67]);
    expect(contradictions(await painted(page))).toEqual([]);
    await page.clock.runFor(1_700);
    expect(await rates(page)).toEqual([]);
    await demo.at(4);
  });

  test('stands still while nobody sees the page', async ({ demo, page }) => {
    const see = (hidden: boolean) =>
      page.evaluate((now) => {
        Object.defineProperty(document, 'hidden', { configurable: true, value: now });
        document.dispatchEvent(new Event('visibilitychange'));
      }, hidden);
    await demo.open();
    await demo.stopClock();
    await demo.press('Play');
    await page.clock.runFor(8_100);
    await demo.at(2);
    await see(true);
    expect(await rates(page)).toEqual([]);
    await page.clock.runFor(600_000);
    await see(false);
    await demo.at(2);
    await expect(demo.button('Play')).toBeVisible();
    await page.clock.runFor(60_000);
    await demo.at(2);
    expect(demo.advanced()).toBe(2);
  });

  test('gives a scanner no sign at the milestone that it does not know about', async ({
    demo,
    page,
  }) => {
    await demo.open();
    await demo.stopClock();
    for (const view of ['Scanner A', 'Scanner E', 'Server'] as const) {
      await demo.look(view);
      await demo.press('Step 1');
      await demo.at(1, view !== 'Scanner A');
      await demo.press('Play');
      for (let milestone = 2; milestone <= 7; milestone++) {
        await page.clock.runFor(7_990);
        await expect(demo.replay.locator('[aria-current=step]')).toHaveAccessibleName(
          `Step ${milestone - 1}`,
        );
        await page.clock.runFor(20);
        await expect(demo.replay.locator('[aria-current=step]')).toHaveAccessibleName(
          `Step ${milestone}`,
        );
        await expect(demo.button('Pause')).toBeVisible();
      }
      await demo.press('Pause');
    }
  });

  test('tells a screen reader of each milestone once', async ({ demo, page }) => {
    await demo.open();
    await page.evaluate(() => {
      const said: (string | null)[] = [];
      Object.assign(window, { said });
      document.querySelectorAll('[role=status], [role=alert]').forEach((live) => {
        new MutationObserver(() => {
          if (said.at(-1) !== live.textContent) {
            said.push(live.textContent);
          }
        }).observe(live, { characterData: true, childList: true, subtree: true });
      });
    });
    await demo.stopClock();
    await demo.press('Play');
    for (let i = 0; i < 4; i++) {
      await page.clock.runFor(8_050);
      await demo.at(i + 2);
    }
    await page.clock.runFor(5_000);
    expect(await page.evaluate(() => (window as unknown as { said: string[] }).said)).toEqual([
      'Step 2 of 9. Ticket 145 is admitted',
      'Step 3 of 9. Nobody can scan Blue 02',
      'Step 4 of 9. E takes the lane',
      'Step 5 of 9. Should A reopen Blue 02?',
    ]);
  });
});

test('at double speed the longest milestone is seen to its end', async ({ demo, page }) => {
  await demo.open();
  await page.getByLabel('Playback speed').selectOption('2');
  await demo.goTo(6);
  await demo.press('Play');
  await demo.at(7);
  await expect(demo.button('Show the receipt again')).toBeVisible({ timeout: 3_000 });
  await demo.at(7);
  expect((await painted(page)).body).toContain('146 stays used.');
  await demo.at(8);
});

test('focus stays with the button that was used', async ({ demo, page }) => {
  await demo.open();
  await demo.button('Play').focus();
  await page.keyboard.press('Enter');
  await expect(demo.button('Pause')).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(demo.button('Play')).toBeFocused();
  await demo.button('Next').focus();
  for (let milestone = 2; milestone <= 9; milestone++) {
    await page.keyboard.press('Enter');
    await demo.at(milestone);
    await expect(demo.button('Next')).toBeFocused();
  }
  await expect(demo.button('Next')).toHaveAttribute('aria-disabled', 'true');
  await demo.button('Scanner A').focus();
  await page.keyboard.press('Enter');
  await expect(demo.button('Return to observer')).toBeVisible();
  await expect(demo.button('Scanner A')).toBeFocused();
  await (await demo.steady('Return to observer')).focus();
  await page.keyboard.press('Enter');
  await expect(demo.button('Start a new run')).toBeFocused();
  await demo.button('Restart').focus();
  await page.keyboard.press('Enter');
  await demo.at(1);
  await expect(demo.button('Restart')).toBeFocused();
});

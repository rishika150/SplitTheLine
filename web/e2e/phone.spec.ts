import type { Page } from '@playwright/test';
import { expect, test } from './page.ts';

const PHONES = [
  [320, 568],
  [360, 640],
  [375, 667],
  [390, 664],
  [390, 844],
  [430, 932],
  [667, 375],
  [844, 390],
  // What is left of 1280 by 800 when everything is twice as large.
  [640, 400],
] as const;

const bar = (page: Page) => page.getByRole('group', { name: 'Playback' });

/** The top of the controls. What is below it cannot be seen. */
const edge = async (page: Page) => (await bar(page).boundingBox())?.y ?? 0;

for (const [width, height] of PHONES) {
  test.describe(`on a screen of ${width} by ${height}`, () => {
    test.beforeEach(async ({ page }) => {
      await page.setViewportSize({ width, height });
    });

    test('the controls stay in reach, and the main button in its place', async ({ demo, page }) => {
      await page.emulateMedia({ reducedMotion: 'reduce' });
      await demo.open();
      const places: number[] = [];
      for (let milestone = 1; milestone <= 9; milestone++) {
        await demo.goTo(milestone);
        const main = await demo.panel.getByRole('button').first().boundingBox();
        if (milestone <= 8) {
          places.push((main?.y ?? 0) + (await page.evaluate(() => scrollY)));
        }
        if (milestone === 5) {
          // Nor does it move when the question has been answered.
          await demo.press('Keep A locked for Blue 02');
          await expect(demo.panel).toContainText('Right.');
          const next = await demo.button('Try the copied 145').boundingBox();
          places.push((next?.y ?? 0) + (await page.evaluate(() => scrollY)));
        }
        expect(main?.height).toBeGreaterThanOrEqual(44);
        const controls = await bar(page).boundingBox();
        expect(controls).toMatchObject({ x: 0, width });
        expect((controls?.y ?? 0) + (controls?.height ?? 0)).toBe(height);
        const wrong = await page.evaluate(() => ({
          small: [...document.querySelectorAll('[aria-label=Playback] button, select')]
            .map((element) => element.getBoundingClientRect())
            .filter((box) => box.width < 44 || box.height < 44).length,
          // Words that do not fit into their button.
          cut: [...document.querySelectorAll('[aria-label=Playback] button')].filter(
            (element) => element.scrollWidth > element.clientWidth,
          ).length,
          wide: document.documentElement.scrollWidth > innerWidth,
        }));
        expect(wrong, `at ${milestone}`).toEqual({ small: 0, cut: 0, wide: false });
      }
      expect(Math.max(...places) - Math.min(...places)).toBeLessThanOrEqual(2);
    });

    test('the scanners are in view when playback starts, from wherever it is started', async ({
      demo,
      page,
    }) => {
      await page.emulateMedia({ reducedMotion: 'reduce' });
      await demo.open();
      await page.evaluate(() => {
        scrollTo(0, document.documentElement.scrollHeight);
      });
      await demo.press('Play');
      await expect(demo.button('Pause')).toBeFocused();
      const limit = await edge(page);
      for (const name of ['A', 'E'] as const) {
        const scanner = await demo.scanner(name).boundingBox();
        expect(scanner?.y).toBeGreaterThanOrEqual(0);
        expect((scanner?.y ?? 0) + (scanner?.height ?? 0)).toBeLessThanOrEqual(limit);
      }
      await demo.press('Pause');
    });

    test('nothing ends up behind the controls', async ({ demo, page, browserName }) => {
      await page.emulateMedia({ reducedMotion: 'reduce' });
      await demo.open();
      await demo.goTo(5);
      const limit = await edge(page);
      // Whatever has the focus can be seen.
      await page.evaluate(() => {
        scrollTo(0, 0);
      });
      for (let i = 0; i < 24; i++) {
        await page.keyboard.press(browserName === 'webkit' ? 'Alt+Tab' : 'Tab');
        const hidden = await page.evaluate((top) => {
          const one = document.activeElement;
          if (one === null || one === document.body || one.closest('[aria-label=Playback]')) {
            return null;
          }
          return one.getBoundingClientRect().bottom > top ? one.textContent : null;
        }, limit);
        expect(hidden).toBeNull();
      }
      // Also if it was right behind them when it got the focus.
      const covered = await page.evaluate((top) => {
        const found: string[] = [];
        document.querySelectorAll<HTMLElement>('main button').forEach((one) => {
          if (one.closest('[aria-label=Playback]') !== null) {
            return;
          }
          (document.activeElement as HTMLElement | null)?.blur();
          scrollTo(0, 0);
          scrollTo(0, one.getBoundingClientRect().bottom - innerHeight + 4);
          one.focus();
          if (one.getBoundingClientRect().bottom > top) {
            found.push(`${one.textContent} ends at ${one.getBoundingClientRect().bottom}`);
          }
        });
        return found;
      }, limit);
      expect(covered).toEqual([]);
      // The end of the page can be scrolled to above them.
      await page.evaluate(() => {
        scrollTo(0, document.documentElement.scrollHeight);
      });
      const end = await page.locator('footer').boundingBox();
      expect((end?.y ?? 0) + (end?.height ?? 0)).toBeLessThanOrEqual(limit);
      // A dialog is on top of everything, and fits.
      await demo.press('What if I reopen A?');
      const dialog = page.getByRole('dialog');
      await expect(dialog).toBeVisible();
      const box = await dialog.boundingBox();
      expect(box?.y).toBeGreaterThanOrEqual(0);
      expect((box?.y ?? 0) + (box?.height ?? 0)).toBeLessThanOrEqual(height);
      expect(
        await page.evaluate(
          ([x, y]) => document.elementFromPoint(x ?? 0, y ?? 0)?.closest('dialog') !== null,
          [width / 2, height - 20],
        ),
      ).toBe(true);
      await dialog.getByRole('button').scrollIntoViewIfNeeded();
      await demo.press('Back to the decision');
      await expect(dialog).toBeHidden();
    });
  });
}

test('the controls follow the edge of the screen when the bars of the browser come and go', async ({
  demo,
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 664 });
  await demo.open();
  for (const height of [745, 664, 700, 664]) {
    await page.setViewportSize({ width: 390, height });
    const controls = await bar(page).boundingBox();
    expect((controls?.y ?? 0) + (controls?.height ?? 0)).toBe(height);
  }
});

test('leaves room for the edges of a phone', async ({ demo, page, browserName }) => {
  test.skip(browserName !== 'chromium', 'Only Chromium can pretend to have such edges.');
  await page.setViewportSize({ width: 390, height: 664 });
  await demo.open();
  const before = await edge(page);
  const session = await page.context().newCDPSession(page);
  await session.send('Emulation.setSafeAreaInsetsOverride', {
    insets: { bottom: 34, bottomMax: 34 },
  });
  await expect.poll(() => edge(page)).toBe(before - 34);
  const play = await demo.button('Play').boundingBox();
  expect((play?.y ?? 0) + (play?.height ?? 0)).toBeLessThanOrEqual(664 - 34);
  await page.evaluate(() => {
    scrollTo(0, document.documentElement.scrollHeight);
  });
  const end = await page.locator('footer').boundingBox();
  expect((end?.y ?? 0) + (end?.height ?? 0)).toBeLessThanOrEqual(await edge(page));
});

for (const width of [768, 1024, 1280, 1440]) {
  test(`the controls are part of the page at ${width}`, async ({ demo, page }) => {
    await page.setViewportSize({ width, height: 900 });
    await demo.open();
    await expect(bar(page)).toHaveCSS('position', 'static');
    const [title, controls] = await Promise.all([
      demo.replay.getByRole('heading').boundingBox(),
      bar(page).boundingBox(),
    ]);
    expect(Math.abs((title?.y ?? 0) - (controls?.y ?? 0))).toBeLessThan(20);
  });
}

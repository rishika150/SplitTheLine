import AxeBuilder from '@axe-core/playwright';
import { expect, test } from './page.ts';

const WIDTHS = [1440, 1280, 1024, 768, 390, 320];

test('the whole demonstration works with the keyboard alone', async ({ demo, page, browserName }) => {
  // Safari only goes to buttons with Tab if a system setting says so, and with Alt+Tab always.
  const tab = browserName === 'webkit' ? 'Alt+Tab' : 'Tab';
  const reach = async (name: string, key = 'Enter') => {
    await expect(demo.button(name)).toBeVisible();
    await expect(demo.button(name)).not.toHaveAttribute('data-fresh', 'true');
    for (let i = 0; i < 40; i++) {
      if (await demo.button(name).evaluate((button) => button === document.activeElement)) {
        await page.keyboard.press(key);
        return;
      }
      await page.keyboard.press(tab);
    }
    throw new Error(`${name} cannot be reached`);
  };
  await demo.open();
  await reach('Scan ticket 145');
  await demo.at(2);
  // The button for the next milestone is where the last one was, so focus stays on it.
  await expect(demo.button('Hand over Blue 02')).toBeFocused();
  await expect(demo.button('Show the result')).toHaveCount(0);
  for (const [name, milestone] of [
    ['Hand over Blue 02', 3],
    ['Show the code to E', 4],
    ['Lose the receipt', 5],
  ] as const) {
    await expect(await demo.steady(name)).toBeFocused();
    await page.keyboard.press('Enter');
    await demo.at(milestone);
  }
  await reach('Keep A locked for Blue 02');
  await reach('Try the copied 145');
  await demo.at(6);
  await reach('Scanner A', 'Space');
  await expect(demo.button('Scanner A')).toHaveAttribute('aria-pressed', 'true');
  await reach('Return to observer');
  await expect(demo.button('Observer')).toHaveAttribute('aria-pressed', 'true');
  await reach('Scan 146 at both');
  await demo.at(7);
  await reach('Show the receipt again');
  await demo.at(8);
  await reach('Reconnect and upload');
  await demo.at(9);
  await expect(demo.panel).toContainText('Two tickets admitted. No duplicates.');
});

test('has no accessibility violations that can be found automatically', async ({ demo, page }) => {
  const check = async () => {
    const { violations } = await new AxeBuilder({ page }).analyze();
    expect(violations.map(({ id, nodes }) => [id, nodes.map(({ html }) => html)])).toEqual([]);
  };
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await demo.open();
  await check();
  await demo.goTo(2);
  await check();
  await demo.goTo(5);
  await check();
  await demo.look('Scanner A');
  await check();
  await demo.look('Server');
  await check();
  await demo.look('Observer');
  await demo.press('What if I reopen A?');
  await check();
  await page.keyboard.press('Escape');
  await page.setViewportSize({ width: 320, height: 700 });
  await demo.goTo(9);
  await check();
});

test('tells screen readers what has changed, once', async ({ demo, page }) => {
  await demo.open();
  const live = page.locator('p[role=status]');
  await expect(live).toHaveText('Step 1 of 9. A’s battery is at 2%');
  await demo.goTo(5);
  await expect(live).toHaveText('Step 5 of 9. Should A reopen Blue 02?');
  await demo.look('Scanner A');
  await expect(live).toHaveText('Step 5 of 9, what scanner A knows. No receipt yet');
});

test('moves nothing when the visitor wants less motion', async ({ demo, page }) => {
  const moving = () =>
    page.evaluate(() => document.getAnimations().filter(({ playState }) => playState === 'running').length);
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await demo.open();
  await demo.press('Next');
  await demo.at(2);
  expect(await moving()).toBe(0);
  await demo.goTo(5);
  expect(await moving()).toBe(0);
  await expect(demo.board).toContainText('Receipt lost');
});

for (const width of WIDTHS) {
  test(`fits a page that is ${width} wide`, async ({ demo, page }) => {
    await page.setViewportSize({ width, height: 844 });
    await demo.open();
    for (const milestone of [1, 2, 5, 7, 9]) {
      await demo.goTo(milestone);
      for (const perspective of ['Scanner A', 'Scanner E', 'Server', 'Observer'] as const) {
        await demo.look(perspective);
        const wrong = await page.evaluate(() => {
          const found = [...document.querySelectorAll('main *')].filter(
            (element) =>
              element instanceof HTMLElement &&
              element.closest('.visually-hidden') === null &&
              getComputedStyle(element).position !== 'absolute' &&
              element.getBoundingClientRect().right > window.innerWidth,
          );
          return {
            scrolls: document.documentElement.scrollWidth > window.innerWidth,
            outside: found.map((element) => element.outerHTML.slice(0, 100)),
          };
        });
        expect(wrong, `${perspective} at ${milestone}`).toEqual({ scrolls: false, outside: [] });
      }
    }
  });
}

test('has targets that a finger can hit', async ({ demo, page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await demo.open();
  await demo.goTo(5);
  const small = await page.evaluate(() =>
    [...document.querySelectorAll('main button, main select')].flatMap((element) => {
      const { width, height } = element.getBoundingClientRect();
      // The perspective buttons are drawn slim, and extended with something that cannot be seen.
      const more = getComputedStyle(element, '::after');
      const extra = more.position === 'absolute' ? -parseFloat(more.top) - parseFloat(more.bottom) : 0;
      return width >= 44 && height + extra >= 44 ? [] : [`${element.textContent} ${width}×${height}`];
    }),
  );
  expect(small).toEqual([]);
});

import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';
import { Fair, press, signIn } from './field.ts';

const WIDTHS = [320, 390, 768, 1440];

test('every page fits every width and can be read by everybody', async ({ page, browserName }) => {
  await signIn(page);
  const fair = new Fair(page, `A fair with quite a long name, for small screens ${browserName}`);
  await fair.open();
  await fair.admit('A', 145);
  await fair.admit('A', 145);
  await fair.handOver(1, 'A', 'C');
  await fair.phones.run('A', 'finish');
  await fair.post('/close');
  await fair.handIn('A');

  const event = `#event/${fair.id}`;
  for (const address of [
    '#',
    '#new',
    event,
    `${event}/phones`,
    `${event}/incidents`,
    `${event}/incidents/NOT_CLOSED%3Aphone-3`,
    `${event}/codes`,
    `${event}/records`,
  ]) {
    await page.goto(`/${address}`);
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    await expect(page.getByText('One moment.')).toHaveCount(0);
    for (const width of WIDTHS) {
      await page.setViewportSize({ width, height: 800 });
      const beyond = await page.evaluate(
        () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
      );
      expect(beyond, `${address} at ${width}`).toBeLessThanOrEqual(0);
      const small = await page
        .locator('button:visible, .primary:visible, nav a:visible, select:visible, input:visible')
        .evaluateAll((elements) =>
          elements.filter((element) => element.getBoundingClientRect().height < 43.5).map((e) => e.outerHTML),
        );
      expect(small, `${address} at ${width}`).toEqual([]);
    }
    const { violations } = await new AxeBuilder({ page }).analyze();
    expect(
      violations.map(({ id, nodes }) => `${id} ${nodes[0]?.html ?? ''}`),
      address,
    ).toEqual([]);
  }
  fair.close();
});

test('decisions work with the keyboard alone and give the focus back', async ({ page, browserName }) => {
  test.skip(browserName === 'webkit', 'Safari only moves between all elements if a setting says so');
  await signIn(page);
  const fair = new Fair(page, 'Keyboard');
  await fair.open();
  await page.goto(`/#event/${fair.id}`);
  const collect = page.getByRole('button', { name: 'Start collecting' });
  await collect.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('dialog', { name: 'Is the event over?' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(collect).toBeFocused();
  await expect(page.getByText('The doors are open')).toBeVisible();
  fair.close();
});

test('somebody else sees nothing of it', async ({ page, browser, browserName }) => {
  await signIn(page);
  const fair = new Fair(page, `Private ${browserName}`);
  await fair.open();
  const other = await browser.newContext();
  const stranger = await other.newPage();
  await stranger.goto(`/#event/${fair.id}`);
  await expect(stranger.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  expect((await stranger.request.get(`/v1/events/${fair.id}/export`)).status()).toBe(401);
  await other.close();

  await press(page.getByRole('button', { name: 'Sign out' }));
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  fair.close();
});

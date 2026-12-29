import AxeBuilder from '@axe-core/playwright';
import { expect, test } from './page.ts';

test('without a simulator there is a walkthrough that says what it is', async ({ demo, page }) => {
  await page.route('**/v1/**', (route) => route.abort());
  await page.goto('/');
  const alert = page.getByRole('alert');
  await expect(alert).toContainText('does not answer');
  const board = page.getByRole('region', { name: 'Scanner board' });
  await expect(board.getByRole('status')).toContainText('Not ready');
  await expect(board).not.toContainText('Getting ready');
  await alert.getByRole('link', { name: 'Read a recorded walkthrough' }).press('Enter');
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('The missing receipt, in words');
  await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
  const main = page.getByRole('main');
  await expect(main).toContainText('Recorded, not live.');
  await expect(main.getByRole('heading', { level: 2 })).toHaveCount(9);
  await expect(main).toContainText('No. A stays locked, because silence cannot tell it');
  await expect(main).toContainText('Two tickets admitted. No duplicates.');
  await page.getByRole('link', { name: 'Recorded demonstrations' }).press('Enter');
  await expect(main.getByRole('table')).toHaveCount(12);
  demo.complaints.length = 0; // Every request was refused on purpose.
});

test('the walkthrough says the same as the guided story does live', async ({ demo, page }) => {
  await demo.open();
  const live: string[] = [];
  for (let milestone = 1; milestone <= 9; milestone++) {
    await demo.goTo(milestone);
    live.push((await demo.panel.getByRole('heading').innerText()).replaceAll('\u00a0', ' '));
  }
  await page.goto('/#walkthrough');
  await expect(page.getByRole('main').getByRole('heading', { level: 2 })).toHaveText(live);
});

test('recorded demonstrations offer nothing to carry out, and claim no more than they show', async ({
  demo,
  page,
}) => {
  const requests: string[] = [];
  page.on('request', (request) => {
    if (request.url().includes('/commands')) {
      requests.push(request.url());
    }
  });
  await page.goto('/#recorded');
  const main = page.getByRole('main');
  await expect(main).toContainText('Nothing on this page can be changed or carried out.');
  await expect(main.getByRole('button')).toHaveCount(0);
  const unsafe = main.getByRole('region', { name: 'Take the lane back if no receipt comes' });
  await expect(unsafe.getByRole('table').first()).toContainText('Admitted a second time');
  await expect(unsafe.getByRole('table').last()).not.toContainText('second time');
  await expect(unsafe).toContainText('No scanner here can be switched to it.');
  const reapply = main.getByRole('region', { name: 'Take in a handover code each time it is shown' });
  await expect(reapply).toContainText('146 is forgotten');
  await expect(reapply).not.toContainText('a second time');
  await expect(
    main.getByRole('region', { name: 'Stopped just before a release was saved' }),
  ).toContainText('That is not a loss of power.');
  expect(requests).toEqual([]);
  await demo.run();
});

for (const width of [320, 390, 768, 1440]) {
  for (const [hash, title] of [
    ['recorded', 'Recorded demonstrations'],
    ['walkthrough', 'The missing receipt, in words'],
  ] as const) {
    test(`${hash} fits ${width}, without accessibility violations`, async ({ page }) => {
      await page.setViewportSize({ width, height: 844 });
      await page.goto(`/#${hash}`);
      await expect(page.getByRole('heading', { level: 1 })).toHaveText(title);
      expect(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth)).toBe(false);
      const { violations } = await new AxeBuilder({ page }).analyze();
      expect(violations.map(({ id, nodes }) => [id, nodes.map(({ html }) => html)])).toEqual([]);
    });
  }
}

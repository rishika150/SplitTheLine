import AxeBuilder from '@axe-core/playwright';
import type { Page } from '@playwright/test';
import { expect, test } from './board.ts';

const section = (page: Page, name: string | RegExp) =>
  page.getByRole('dialog').locator('details', { has: page.locator('summary', { hasText: name }) });

const open = async (page: Page, name: string | RegExp) => {
  const found = section(page, name);
  await found.locator('summary').focus();
  await page.keyboard.press('Enter');
  await expect(found).toHaveAttribute('open', '');
  return found;
};

test('lists refused scans with their reasons, and which had been used before', async ({ board, demo, page }) => {
  await board.open();
  await board.tap('E', 'E refused 145.');
  await board.press('Scan 145 at A', '145 admitted at A.');
  await board.tap('A', '145 was already used.');
  await demo.press('Inspect');
  const refused = await open(page, 'Refused scans (2)');
  await expect(refused).toContainText('1 of 2 had been used before');
  await expect(refused).toContainText('No scanner writes these down');
  await expect(refused.getByRole('row')).toHaveText([
    /Step/,
    /1\s*145 at E\s*The ticket belongs to a lane that this scanner never had\.\s*no/,
    /3\s*145 at A\s*This ticket was used before\.\s*yes/,
  ]);
});

test('shows signed records in words, and only their own to each party', async ({ board, demo, page }) => {
  await board.open();
  await board.until('Show the handover code to E');
  await board.fail('The code', 'A forged one is shown instead');
  await expect(board.said).toContainText('E refused it: handover code with other used tickets.');
  await board.until('Show the receipt to A');
  await board.fail('The code', 'Nobody reads it');
  await demo.press('Inspect');
  const dialog = page.getByRole('dialog');
  const records = await open(page, 'Signed records');
  await expect(records.getByRole('listitem')).toHaveCount(4);
  const [, genuine, , forged] = await records.getByRole('listitem').all();
  await expect(genuine ?? records).toContainText(/Handover code m2.*Valid\..*Signed as\s*A.*Used tickets\s*145/s);
  await expect(forged ?? records).toContainText(
    /Handover code with other used tickets.*Not valid\. The signature does not belong.*Used tickets\s*none/s,
  );

  await demo.press(dialog.getByRole('button', { name: 'A', exact: true }));
  const own = await open(page, 'Signed records');
  await expect(own.getByRole('listitem')).toHaveCount(1);
  await expect(own).toContainText('Handover code, journal entry');
  await expect(own).not.toContainText(/Receipt|m[0-9]|Not valid/);

  await demo.press(dialog.getByRole('button', { name: 'E', exact: true }));
  await expect((await open(page, 'Signed records')).getByRole('listitem')).toHaveCount(3);
  await demo.press(dialog.getByRole('button', { name: 'Server', exact: true }));
  await expect(await open(page, 'Signed records')).toContainText('There are none here.');

  // Nothing that is secret is in the answers, whatever the page makes of them.
  const all = JSON.stringify(await board.ask('/records'));
  expect(all).not.toMatch(/private|secret|"key"|PKCS|BEGIN/i);
});

test('does all of it again and comes to the same result', async ({ board, demo, page }) => {
  await board.open();
  await board.until('Show the handover code to E');
  await board.fail('The code', 'A forged one is shown instead');
  await board.fail('Spare E', 'Restart');
  const before = await board.ask();
  await demo.press('Inspect');
  const done = await open(page, 'What was done');
  await expect(done.getByRole('listitem')).toHaveText([
    'Scan 145 at A',
    'E asks A for Blue 02',
    'A reads the request for Blue 02',
    'A releases Blue 02 to E',
    'E is shown: handover code with other used tickets',
    'Restart E',
  ]);
  await demo.press('Do all of it again');
  await expect(done.getByRole('status')).toContainText('everything came out the same');
  expect(await board.ask()).toEqual(before);
});

test('compares two endings that began alike', async ({ board, demo, page }) => {
  await board.open();
  await expect(demo.button('Compare endings')).toHaveCount(0);
  await board.until('Show the handover code to E');
  await board.fail('Spare E', 'Lose for good');
  await page.getByRole('slider').fill('7');
  await demo.press('Continue from here');
  await expect(page.getByText('Now 4/4')).toBeVisible();
  await board.press('Show the handover code to E', 'E took over Blue 02.');
  await demo.press('Compare endings');
  const dialog = page.getByRole('dialog', { name: 'Two endings' });
  await expect(dialog).toContainText('The first 4 actions were the same.');
  const row = (name: string) =>
    dialog.getByRole('row').filter({ has: page.getByRole('rowheader', { name, exact: true }) });
  await expect(row('Then').getByRole('cell')).toHaveText([
    'Lose E for good',
    'E reads the handover code for Blue 02',
  ]);
  await expect(row('Blue 02').getByRole('cell')).toHaveText(['Nobody, ever again', 'E admits Blue 02']);
  await expect(row('Safe').getByRole('cell')).toHaveText(['No ticket admitted twice', 'No ticket admitted twice']);
  const { violations } = await new AxeBuilder({ page }).analyze();
  expect(violations.map(({ id }) => id)).toEqual([]);
  await demo.press('Close');
  // Two runs are enough for that. The other one is only remembered.
  const { runs } = await page.evaluate(
    async () => (await fetch('/v1/demo/runs')).json() as Promise<{ runs: unknown[] }>,
  );
  expect(runs).toHaveLength(2);
});

for (const [width, height] of [
  [1440, 900],
  [320, 568],
] as const) {
  test(`every section can be read at ${width}, without accessibility violations`, async ({ board, demo, page }) => {
    await page.setViewportSize({ width, height });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await board.open();
    await board.until('Show the handover code to E');
    await board.fail('The code', 'A forged one is shown instead');
    await demo.press('Inspect');
    for (const name of ['Signed records', 'What was done']) {
      await open(page, name);
    }
    await expect(page.getByRole('dialog').getByRole('listitem').first()).toBeVisible();
    const { violations } = await new AxeBuilder({ page }).analyze();
    expect(violations.map(({ id, nodes }) => [id, nodes.map(({ html }) => html)])).toEqual([]);
    const cut = await page.evaluate(() => {
      const dialog = document.querySelector('dialog[open]');
      return dialog === null || dialog.scrollWidth > dialog.clientWidth;
    });
    expect(cut).toBe(false);
  });
}

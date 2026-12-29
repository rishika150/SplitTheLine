import { MILESTONES, expect, test } from './page.ts';

test('opens at the first milestone, stands still and makes one run', async ({ demo, page }) => {
  await demo.open();
  await expect(page).toHaveTitle(/Split the Line/);
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('The missing receipt');
  await expect(
    page.getByText('Two scanners. No internet. Can the same ticket get two people in?'),
  ).toBeVisible();
  await expect(demo.scanner('A')).toContainText('Lane active · Blue 02');
  await expect(demo.scanner('A')).toContainText('2% simulated');
  await expect(demo.scanner('E')).toContainText('86% simulated');
  await expect(demo.button('Play')).toBeVisible();
  await page.waitForTimeout(5_000);
  await demo.at(1);
  expect(demo.created()).toBe(1);
  expect(demo.advanced()).toBe(1);
});

test('tells the whole story with what the scanners really did', async ({ demo, page }) => {
  const a = demo.scanner('A');
  const e = demo.scanner('E');
  await demo.open();
  await expect(demo.board).toContainText('No exchange yet');

  await demo.press('Scan ticket 145');
  await demo.at(2);
  await expect(a).toContainText('145 admitted');
  await expect(e).toContainText('145 refused, not its group');
  await expect(e).toContainText('Asked for Blue 02');

  await demo.press('Hand over Blue 02');
  await demo.at(3);
  await expect(a).toContainText('Locked for Blue 02');
  await expect(a).toContainText('Still admits Blue 01');
  await expect(e).not.toContainText('Lane active');

  await demo.press('Show the code to E');
  await demo.at(4);
  await expect(demo.board).toContainText('Handover delivered');
  await expect(e).toContainText('Lane active · Blue 02');
  await expect(e).toContainText('Knows 145 as used');

  await demo.press('Lose the receipt');
  await demo.at(5);
  await expect(demo.board).toContainText('Receipt lost');
  await expect(a).toContainText('No receipt yet');
  await demo.press('Keep A locked for Blue 02');
  await expect(demo.panel).toContainText('Right.');

  await demo.press('Try the copied 145');
  await demo.at(6);
  await expect(e).toContainText('145 refused, already used');

  await demo.press('Scan 146 at both');
  await demo.at(7);
  await expect(a).toContainText('146 refused, group locked');
  await expect(e).toContainText('146 admitted');
  await expect(e).toContainText('146 refused, already used');

  await demo.press('Show the receipt again');
  await demo.at(8);
  await expect(a).toContainText('Receipt saved');
  await expect(a).toContainText('Locked for Blue 02');

  await demo.press('Reconnect and upload');
  await demo.at(9);
  await expect(demo.panel.getByRole('heading')).toHaveText('Two tickets admitted. No duplicates.');
  await expect(demo.panel).toContainText('What the observer saw');
  await expect(demo.panel).toContainText('What the server has');
  await expect(demo.panel).toContainText('All six journals, E’s first.');
  await expect(demo.panel).toContainText('the journals agree with each other');
  await expect(demo.panel.locator('dl')).toHaveText(
    /Admissions\s*2\s*Refused scans\s*4\s*Duplicate admissions\s*0\s*Handovers\s*1/,
  );
  await expect(demo.button('Next')).toHaveAttribute('aria-disabled', 'true');

  // The same numbers, from the server and past the page.
  expect(await demo.ask('/views/observer')).toMatchObject({
    totals: { admitted: 2, rejected: 4, duplicateAdmissions: 0, transfers: 1 },
    monitor: { status: 'VERIFIED' },
    server: { reconciliation: 'RECONCILED' },
  });
  expect(await demo.ask('')).toMatchObject({ status: 'COMPLETED', milestone: 9 });
  expect(demo.advanced()).toBe(9);
  for (const name of MILESTONES) {
    await expect(page.getByRole('button', { name: new RegExp(`: ${name}$`) })).toBeVisible();
  }
});

test('does not claim a success that the server does not report', async ({ demo, page }) => {
  await demo.open();
  await demo.goTo(8);
  await page.route('**/views/observer*', async (route) => {
    const response = await route.fetch();
    const body = (await response.json()) as { totals: object; monitor: object };
    await route.fulfill({
      json: {
        ...body,
        totals: { ...body.totals, duplicateAdmissions: 1 },
        monitor: { ...body.monitor, status: 'VIOLATED' },
      },
    });
  });
  await demo.goTo(9);
  await expect(demo.panel.getByRole('heading')).toHaveText(
    'Two tickets admitted. One duplicate admission.',
  );
  await expect(demo.panel).toContainText(/Admissions\s*3/);
  await expect(page.locator('body')).not.toContainText('No duplicates');
});

test('green is only for a committed admission', async ({ demo }) => {
  const green = 'rgb(126, 225, 178)';
  const colours = () =>
    demo.board.evaluate((board) =>
      [...board.querySelectorAll('p, li, span, strong')]
        // The words themselves, and not once more for everything around them.
        .filter(({ children }) => ![...children].some((child) => child.textContent !== ''))
        .map((element) => [element.textContent, getComputedStyle(element).color] as const),
    );
  await demo.open();
  expect((await colours()).filter(([, colour]) => colour === green)).toEqual([]);
  await demo.goTo(2);
  expect((await colours()).filter(([, colour]) => colour === green)).toEqual([
    ['145 admitted', green],
  ]);
  await demo.goTo(5);
  expect((await colours()).filter(([, colour]) => colour === green)).toEqual([]);
});

test('the counterexample changes nothing and gives focus back', async ({ demo, page }) => {
  await demo.open();
  await demo.goTo(5);
  const before = await demo.ask('');
  const opener = demo.button('What if I reopen A?');
  const dialog = page.getByRole('dialog', { name: 'One ticket, two green screens' });
  await expect(dialog).toBeHidden();
  await opener.focus();
  await page.keyboard.press('Enter');
  await expect(dialog).toBeVisible();
  await expect(dialog).toContainText('hypothetical, not simulated');
  await expect(dialog.getByRole('button')).toBeFocused();
  // A modal dialog keeps the focus away from everything behind it.
  for (let i = 0; i < 4; i++) {
    await page.keyboard.press('Tab');
    expect(
      await page.evaluate(
        () => document.activeElement === document.body || !!document.activeElement?.closest('dialog'),
      ),
    ).toBe(true);
  }
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(opener).toBeFocused();
  await demo.press(opener);
  await demo.press('Back to the decision');
  await expect(opener).toBeFocused();
  expect(await demo.ask('')).toMatchObject({ step: (before as { step: number }).step });
  expect(demo.advanced()).toBe(5);
  await demo.at(5);
});

test.describe('perspectives at the lost receipt', () => {
  /** Everything in the page, seen or not, apart from the dialog that is the same for everybody. */
  const everything = () => {
    const page = document.documentElement.cloneNode(true) as HTMLElement;
    page.querySelectorAll('dialog, script, style').forEach((element) => {
      element.remove();
    });
    // The coordinates of drawn lines contain all sorts of numbers.
    page.querySelectorAll('path').forEach((path) => {
      path.removeAttribute('d');
    });
    return page.outerHTML;
  };

  test('each one knows only its own records', async ({ demo, page }) => {
    await demo.open();
    await demo.goTo(5);

    await demo.look('Scanner A');
    await expect(demo.scanner('A')).toContainText('Locked for Blue 02');
    await expect(demo.scanner('A')).toContainText('Still admits Blue 01');
    await expect(demo.scanner('E')).toContainText('Unknown');
    await expect(demo.board).toContainText('No receipt so far');
    expect(await page.evaluate(everything)).not.toMatch(/lost|delivered|Lane active|86%/i);

    await demo.look('Scanner E');
    await expect(demo.scanner('E')).toContainText('Lane active · Blue 02');
    await expect(demo.scanner('A')).toContainText('Gave up Blue 02');
    await expect(demo.scanner('A')).toContainText('Unknown since then');
    expect(await page.evaluate(everything)).not.toMatch(/lost|delivered|locked|2% sim/i);

    await demo.look('Server');
    await expect(demo.board).toContainText('Usage unknown');
    await expect(demo.board).toContainText('0 of 6 journals');
    await expect(demo.scanner('A')).toContainText('Assigned Blue 01 and Blue 02 at first');
    expect(await page.evaluate(everything)).not.toMatch(/\b0 used|145|receipt lost|locked|admits/i);

    await demo.look('Observer');
    await expect(demo.board).toContainText('Receipt lost');
    await demo.at(5);
    expect(demo.advanced()).toBe(5);
  });

  test('keep the milestone and the focus', async ({ demo, page }) => {
    await demo.open();
    await demo.goTo(5);
    await demo.press('Step 3: In transit');
    await demo.at(3, true);
    await demo.button('Scanner E').focus();
    await page.keyboard.press('Space');
    await expect(demo.button('Scanner E')).toHaveAttribute('aria-pressed', 'true');
    await expect(demo.button('Scanner E')).toBeFocused();
    await expect(demo.board).toContainText('Usage unknown');
    await demo.at(3, true);
    expect(demo.advanced()).toBe(5);
  });

  test('the server learns from the journals in the end', async ({ demo }) => {
    await demo.open();
    await demo.goTo(9);
    await demo.look('Server');
    await expect(demo.board).toContainText('6 of 6 journals');
    await expect(demo.scanner('A')).toContainText('Reports 145 admitted');
    await expect(demo.scanner('E')).toContainText('Reports 146 admitted');
    await expect(demo.panel).toContainText('the journals agree with each other');
  });
});

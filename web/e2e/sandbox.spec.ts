import AxeBuilder from '@axe-core/playwright';
import type { Locator, Page, Route } from '@playwright/test';
import { expect, test } from './board.ts';

const SCAN = '**/v1/demo/runs/*/commands';

const refuse = (status: number, code: string, reason: string | null = null) => (route: Route) =>
  route.fulfill({ status, json: { code, reason, message: 'internal details of a test' } });

const middle = async (of: Locator) => {
  const box = await of.boundingBox();
  if (box === null) {
    throw new Error('not on the page');
  }
  return { x: box.x + box.width / 2, y: box.y + box.height / 2 };
};

test('opens on the scanner board, and makes no run of its own before a scan', async ({
  board,
  demo,
  page,
}) => {
  await board.open();
  await expect(page).toHaveTitle('Split the Line · Admission simulator');
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Scanner handover');
  await expect(board.region).toContainText('Both offline');
  await expect(demo.scanner('A')).toContainText('Lane active');
  await expect(demo.scanner('A')).toContainText('No tickets used');
  await expect(demo.scanner('A')).toContainText('2%');
  await expect(demo.scanner('E')).toContainText('Standby');
  await expect(demo.scanner('E')).toContainText('86%');
  await expect(board.main).toHaveText('Scan 145 at A');
  await page.waitForTimeout(1_000);
  expect(demo.created()).toBe(1);
  expect(demo.advanced()).toBe(1);
  expect(await demo.run('sandbox')).toBe('');
  await expect(page.locator('body')).not.toContainText(/fest/i);
});

test('tells a wrong group, a first admission and a repeat apart, as the scanners did', async ({
  board,
  demo,
}) => {
  const [a, e] = [demo.scanner('A'), demo.scanner('E')];
  await board.open();

  await board.tap('E', 'E refused 145.');
  await expect(board.said).toContainText('Wrong group. E cannot tell whether this ticket was used.');
  await expect(e).toContainText('Refused');
  await expect(e).toContainText('Standby');
  await expect(a).toContainText('No tickets used');
  await expect(a).not.toContainText(/Admitted|Refused/);
  expect(await board.ask()).toMatchObject({ step: 4, totals: { admitted: 0, rejected: 1 } });

  await board.press('Scan 145 at A', '145 admitted at A.');
  await expect(a).toContainText('Admitted');
  await expect(a).toContainText('1 used · 124 left');
  await expect(e).not.toContainText('Refused');
  expect(await board.ask()).toMatchObject({ step: 5, totals: { admitted: 1, rejected: 1 } });

  await board.tap('A', '145 was already used.');
  await expect(a).toContainText('Refused');
  await expect(a).toContainText('1 used · 124 left');

  await board.tap('E', 'E refused 145.');
  expect(await board.ask()).toMatchObject({
    step: 7,
    totals: { admitted: 1, rejected: 3, duplicateAdmissions: 0, transfers: 0 },
    monitor: { status: 'VERIFIED' },
  });
  const { events } = (await board.ask('/trace?perspective=observer&step=7')) as {
    events: { kind: string; scanner: string; outcome: string }[];
  };
  expect(
    events
      .filter(({ kind }) => kind.startsWith('SCAN_'))
      .map(({ scanner, outcome }) => `${scanner} ${outcome}`),
  ).toEqual(['E WRONG_GROUP', 'A ADMITTED', 'A ALREADY_ADMITTED', 'E WRONG_GROUP']);
  // Four presses, four commands, one run.
  expect(board.commands()).toBe(4);
  expect(demo.created()).toBe(2);
  // The same actions with new scanners and new keys come to the same result.
  const run = await demo.run('sandbox');
  const replay = await demo.page.evaluate(
    async (id) =>
      (await fetch(`/v1/demo/runs/${id}/replay`, { method: 'POST' })).json() as Promise<unknown>,
    run,
  );
  expect(replay).toMatchObject({ equivalent: true });
});

test('leaves the guided story exactly where it is', async ({ board, demo, page }) => {
  await demo.open();
  await demo.goTo(5);
  const guide = await demo.ask('/views/observer');
  await page.getByRole('link', { name: 'Try it yourself' }).press('Enter');
  await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
  // Not where the story is, but where nothing has been scanned yet.
  await expect(demo.scanner('A')).toContainText('No tickets used');
  await board.press('Scan 145 at A', '145 admitted at A.');
  expect(await board.ask('')).toMatchObject({ mode: 'SANDBOX', step: 4 });
  expect(await demo.ask('/views/observer')).toEqual(guide);
  await page.getByRole('link', { name: 'Guided story' }).press('Enter');
  await demo.at(5);
  await expect(page).toHaveTitle('Split the Line · The missing receipt');
  await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
  await demo.goTo(6);
  await expect(page.locator('body')).not.toContainText(/fest/i);
  // Both are still there with the button of the browser.
  await page.goBack();
  await expect(demo.scanner('A')).toContainText('1 used · 124 left');
  expect(demo.created()).toBe(2);
  expect(demo.advanced()).toBe(6);
});

test('playback does not go on where nobody can see it', async ({ demo, page }) => {
  await demo.open();
  await demo.press('Play');
  await page.getByRole('link', { name: 'Try it yourself' }).press('Enter');
  await expect(demo.scanner('A')).toContainText('No tickets used');
  await page.waitForTimeout(8_500);
  expect(demo.advanced()).toBe(1);
  await page.goBack();
  await demo.at(1);
  await expect(demo.button('Play')).toBeVisible();
});

test('a second press on the main button does not take the step after it', async ({
  board,
  page,
}) => {
  await board.open();
  await board.main.focus();
  await page.keyboard.press('Enter');
  await expect(board.said).toContainText('145 admitted at A.');
  await expect(board.main).toHaveText('Ask for Blue 02 at E');
  await page.keyboard.press('Enter');
  await board.ready();
  expect(board.commands()).toBe(1);
  await expect(board.main).toBeFocused();
});

test.describe('with a mouse', () => {
  test.skip(({ browserName }) => browserName === 'webkit', 'This WebKit gets the mouse wrong.');

  test('the ticket can be dragged to either scanner', async ({ board, demo, page }) => {
    await board.open();
    const home = await middle(board.ticket);
    for (const [name, text] of [
      ['E', 'E refused 145.'],
      ['A', '145 admitted at A.'],
    ] as const) {
      await board.ready();
      const to = await middle(demo.scanner(name));
      await page.mouse.move(home.x, home.y);
      await page.mouse.down();
      await page.mouse.move(to.x, to.y, { steps: 5 });
      // It is under the pointer, and the scanner shows that it is meant.
      expect(Math.abs((await middle(board.ticket)).x - to.x)).toBeLessThan(2);
      await expect(demo.scanner(name)).toHaveAttribute('data-over', '');
      await page.mouse.up();
      await expect(board.said).toContainText(text);
      await expect.poll(async () => (await middle(board.ticket)).x).toBeCloseTo(home.x, 0);
      await expect(page.locator('[data-over]')).toHaveCount(0);
      await expect(page.getByRole('dialog')).toHaveCount(0);
    }
    expect(board.commands()).toBe(2);
  });

  test('a ticket that is let go elsewhere is not scanned', async ({ board, demo, page }) => {
    await board.open();
    const home = await middle(board.ticket);
    const a = await middle(demo.scanner('A'));
    await page.mouse.move(home.x, home.y);
    await page.mouse.down();
    await page.mouse.move(a.x, a.y, { steps: 5 });
    await page.mouse.move(home.x, 5, { steps: 5 });
    await expect(page.locator('[data-over]')).toHaveCount(0);
    await page.mouse.up();
    await expect.poll(async () => (await middle(board.ticket)).y).toBeCloseTo(home.y, 0);
    await expect(page.getByRole('dialog')).toHaveCount(0);
    expect(board.commands()).toBe(0);
    // Pressed and not carried, it explains itself.
    await board.ticket.click();
    await expect(page.getByRole('dialog', { name: 'How it works' })).toBeVisible();
  });

  test('a double click is one scan, on the button and on a scanner', async ({ board, demo }) => {
    await board.open();
    await board.main.dblclick();
    await expect(board.said).toContainText('145 admitted at A.');
    await board.ready();
    expect(board.commands()).toBe(1);
    await demo.button('Scan ticket 145 at E').dblclick();
    await expect(board.said).toContainText('E refused 145.');
    await board.ready();
    expect(board.commands()).toBe(2);
    expect(await board.ask('')).toMatchObject({ step: 5 });
  });
});

test('a finger can carry the ticket down to a scanner, and the page does not scroll', async ({
  board,
  demo,
  page,
  browserName,
}) => {
  test.skip(browserName !== 'chromium', 'Only Chromium can pretend to be touched.');
  await page.setViewportSize({ width: 390, height: 664 });
  await board.open();
  const session = await page.context().newCDPSession(page);
  await session.send('Emulation.setTouchEmulationEnabled', { enabled: true });
  const touch = (type: 'touchStart' | 'touchMove' | 'touchEnd', points: { x: number; y: number }[]) =>
    session.send('Input.dispatchTouchEvent', { type, touchPoints: points });
  const [from, to] = [await middle(board.ticket), await middle(demo.scanner('A'))];
  // Above the scanners, so that the finger does not cover them.
  expect(from.y).toBeLessThan((await demo.scanner('A').boundingBox())?.y ?? 0);
  await touch('touchStart', [from]);
  for (let i = 1; i <= 5; i++) {
    await touch('touchMove', [
      { x: from.x + ((to.x - from.x) * i) / 5, y: from.y + ((to.y - from.y) * i) / 5 },
    ]);
  }
  await expect(demo.scanner('A')).toHaveAttribute('data-over', '');
  await touch('touchEnd', []);
  await expect(board.said).toContainText('145 admitted at A.');
  expect(await page.evaluate(() => scrollY)).toBe(0);
  expect(board.commands()).toBe(1);
  await board.ready();
  const e = await middle(demo.scanner('E'));
  await touch('touchStart', [e]);
  await touch('touchEnd', []);
  await expect(board.said).toContainText('E refused 145.');
  expect(board.commands()).toBe(2);
});

test.describe('on a phone', () => {
  test.skip(({ browserName }) => browserName !== 'chromium', 'This WebKit gets taps wrong too.');
  test.use({ viewport: { width: 390, height: 664 }, hasTouch: true, isMobile: true });

  test('a scanner that was tapped does not stay marked as a target', async ({ board, demo, page }) => {
    await board.open();
    await demo.button('Scan ticket 145 at E').tap();
    await expect(board.said).toContainText('E refused 145.');
    for (const name of ['A', 'E'] as const) {
      await expect(demo.scanner(name)).toHaveCSS('box-shadow', 'none');
    }
    await board.ready();
    await board.main.tap();
    await expect(board.said).toContainText('145 admitted at A.');
    await expect(board.main).toHaveCSS('background-color', 'rgb(195, 177, 255)');
    expect(await page.evaluate(() => scrollY)).toBe(0);
    expect(board.commands()).toBe(2);
  });
});

test('works with the keyboard alone', async ({ board, demo, page, browserName }) => {
  const tab = browserName === 'webkit' ? 'Alt+Tab' : 'Tab';
  const reach = async (target: Locator) => {
    for (let i = 0; i < 16; i++) {
      await page.keyboard.press(tab);
      if (await target.evaluate((one) => one === document.activeElement)) {
        await board.ready();
        return;
      }
    }
    throw new Error('cannot be reached');
  };
  await board.open();
  await reach(demo.button('Scan ticket 145 at E'));
  await page.keyboard.press('Space');
  await expect(board.said).toContainText('E refused 145.');
  await reach(board.main);
  // Held down it is one press.
  await page.keyboard.down('Enter');
  for (let i = 0; i < 12; i++) {
    await page.waitForTimeout(60);
    await page.keyboard.down('Enter');
  }
  await page.keyboard.up('Enter');
  await expect(board.said).toContainText('145 admitted at A.');
  expect(board.commands()).toBe(2);
  // The next thing to do is where the last one was.
  await expect(board.main).toBeFocused();
  await expect(board.main).toHaveText('Ask for Blue 02 at E');
  await board.ready();
  await page.keyboard.press('Enter');
  await expect(board.said).toContainText('E asks for Blue 02.');
  await expect(board.main).toBeFocused();
  await reach(demo.button('Inspect'));
  await page.keyboard.press('Enter');
  const dialog = page.getByRole('dialog');
  await expect(dialog).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(demo.button('Inspect')).toBeFocused();
});

test('shows and counts nothing before the server has answered', async ({ board, demo, page }) => {
  await board.open();
  let release: () => void = () => undefined;
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route(
    SCAN,
    async (route) => {
      const response = await route.fetch();
      await held;
      await route.fulfill({ response });
    },
    { times: 1 },
  );
  await demo.press('Scan 145 at A');
  await expect(board.region).toHaveAttribute('aria-busy', 'true');
  await expect(board.said).toContainText('Waiting for an answer');
  await expect(demo.scanner('A')).toContainText('No tickets used');
  await expect(demo.scanner('A')).not.toContainText('Admitted');
  // More presses meanwhile are no more scans.
  for (const name of ['Scan 145 at A', 'Scan ticket 145 at E', 'Scan ticket 145 at A']) {
    await expect(demo.button(name)).toHaveAttribute('aria-disabled', 'true');
    await demo.button(name).focus();
    await page.keyboard.press('Enter');
  }
  release();
  await expect(demo.scanner('A')).toContainText('1 used · 124 left');
  expect(board.commands()).toBe(1);
});

test('repeats the same command after an answer was lost', async ({ board, demo, page }) => {
  await board.open();
  const sent: unknown[] = [];
  page.on('request', (request) => {
    if (request.url().endsWith('/commands')) {
      sent.push(request.postDataJSON());
    }
  });
  await page.route(
    SCAN,
    async (route) => {
      await route.fetch(); // The scanner has admitted it.
      await route.abort();
    },
    { times: 1 },
  );
  await demo.press('Scan 145 at A');
  await expect(page.getByRole('alert')).toContainText('does not answer');
  await expect(demo.scanner('A')).toContainText('No tickets used');
  await demo.press('Try again');
  await expect(board.said).toContainText('145 admitted at A.');
  expect(sent).toHaveLength(2);
  expect(sent[1]).toEqual(sent[0]);
  expect(await board.ask()).toMatchObject({ step: 4, totals: { admitted: 1, rejected: 0 } });
  demo.complaints.length = 0;
});

test('an interrupted copy leaves no run behind', async ({ board, demo, page }) => {
  await board.open();
  const copies: string[] = [];
  await page.route('**/v1/demo/runs', async (route) => {
    const response = await route.fetch();
    copies.push(((await response.json()) as { id: string }).id);
    // The first answer gets lost, and so does the one to the second attempt.
    await (copies.length < 3 ? route.abort() : route.fulfill({ response }));
  });
  await demo.press('Scan 145 at A');
  await expect(page.getByRole('alert')).toContainText('does not answer');
  await demo.press('Try again');
  await expect(page.getByRole('alert')).toContainText('does not answer');
  // Even a refresh in between does not make it forget.
  await page.reload();
  await board.press('Scan 145 at A', '145 admitted at A.');
  expect(copies).toHaveLength(3);
  expect(new Set(copies).size).toBe(1);
  expect(await demo.run('sandbox')).toBe(copies[0]);
  // So two of the three places of this session are used, and there is one left.
  const statuses = await page.evaluate(async () => {
    const found: number[] = [];
    const made: string[] = [];
    for (let i = 0; i < 2; i++) {
      const response = await fetch('/v1/demo/runs', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ mode: 'SANDBOX' }),
      });
      found.push(response.status);
      made.push(((await response.json()) as { id: string }).id);
    }
    await fetch(`/v1/demo/runs/${made[0] ?? ''}`, { method: 'DELETE' });
    return found;
  });
  expect(statuses).toEqual([201, 429]);
  demo.complaints.length = 0;
});

test('starts again in the place of the old run, and without touching the story', async ({
  board,
  demo,
  page,
}) => {
  await board.open();
  const guide = await demo.run();
  // More often than a session may have runs at a time.
  for (let i = 0; i < 4; i++) {
    await board.press('Scan 145 at A', '145 admitted at A.');
    const old = await demo.run('sandbox');
    await demo.press('Restart');
    await expect(board.said).toContainText('Scan ticket 145');
    await expect(demo.scanner('A')).toContainText('No tickets used');
    await expect
      .poll(() => page.evaluate(async (id) => (await fetch(`/v1/demo/runs/${id}`)).status, old))
      .toBe(404);
  }
  expect(await demo.run()).toBe(guide);
  expect(await demo.ask('')).toMatchObject({ milestone: 1 });
  demo.complaints.length = 0; // The browser reports the four 404 that were asked for.
});

test('continues after a refresh, and says so when its run has expired', async ({
  board,
  demo,
  page,
}) => {
  await board.open();
  await board.press('Scan 145 at A', '145 admitted at A.');
  const run = await demo.run('sandbox');
  await page.reload();
  await expect(demo.scanner('A')).toContainText('1 used · 124 left');
  await expect(board.said).toContainText('145 admitted at A.');
  expect(await demo.run('sandbox')).toBe(run);
  await page.route(`**/v1/demo/runs/${run}`, refuse(410, 'RUN_EXPIRED'));
  await page.reload();
  await expect(page.getByText('had expired')).toBeVisible();
  await expect(demo.scanner('A')).toContainText('No tickets used');
  await board.press('Scan 145 at A', '145 admitted at A.');
  expect(await demo.run('sandbox')).not.toBe(run);
  await page.unroute(`**/v1/demo/runs/${run}`);
  await page.evaluate((id) => fetch(`/v1/demo/runs/${id}`, { method: 'DELETE' }), run);
  demo.complaints.length = 0;
});

test('a run that has gone is not continued in another one', async ({ board, demo, page }) => {
  await board.open();
  await board.press('Scan 145 at A', '145 admitted at A.');
  const run = await demo.run('sandbox');
  await page.evaluate((id) => fetch(`/v1/demo/runs/${id}`, { method: 'DELETE' }), run);
  await board.ready();
  await demo.press('Scan ticket 145 at A');
  await expect(page.getByRole('alert')).toContainText('not there any more');
  await demo.press('Start a new one');
  await expect(board.said).toContainText('Scan ticket 145');
  await board.press('Scan 145 at A', '145 admitted at A.');
  demo.complaints.length = 0;
});

test('copies a new guided run if the first one has gone in the meantime', async ({
  board,
  demo,
  page,
}) => {
  await board.open();
  const guide = await demo.run();
  await page.evaluate((id) => fetch(`/v1/demo/runs/${id}`, { method: 'DELETE' }), guide);
  await board.press('Scan 145 at A', '145 admitted at A.');
  expect(await demo.run()).not.toBe(guide);
  expect(await demo.ask('')).toMatchObject({ milestone: 1 });
  await expect(page.getByRole('alert')).toHaveCount(0);
  demo.complaints.length = 0;
});

/** Runs that a browser has and that no page shows, as an interrupted visit could leave them. */
const strayRuns = (page: Page, count: number) =>
  page.evaluate(async (n) => {
    const made: string[] = [];
    for (let i = 0; i < n; i++) {
      const response = await fetch('/v1/demo/runs', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ mode: 'SANDBOX' }),
      });
      made.push(((await response.json()) as { id: string }).id);
    }
    return made;
  }, count);

test('makes room for itself when the session is full of runs that nobody uses', async ({
  board,
  demo,
  page,
}) => {
  await board.open();
  const guide = await demo.run();
  const strays = await strayRuns(page, 2);
  await board.press('Scan 145 at A', '145 admitted at A.');
  const { runs } = await page.evaluate(
    async () => (await fetch('/v1/demo/runs')).json() as Promise<{ runs: { id: string }[] }>,
  );
  expect(runs.map(({ id }) => id).sort()).toEqual([guide, await demo.run('sandbox')].sort());
  expect(strays).not.toContain(await demo.run('sandbox'));
  demo.complaints.length = 0; // The first attempt was refused with 429.
});

test('says so when the server is full, and goes on when it is not', async ({ board, demo, page }) => {
  await board.open();
  await page.route('**/v1/demo/runs', refuse(429, 'LIMIT_REACHED', 'TOO_MANY_RUNS'), { times: 1 });
  await demo.press('Scan 145 at A');
  await expect(page.getByRole('alert')).toContainText('Too many simulations');
  await expect(page.locator('body')).not.toContainText(/TOO_MANY|LIMIT/);
  await expect(demo.scanner('A')).toContainText('No tickets used');
  await demo.press('Try again');
  await expect(board.said).toContainText('145 admitted at A.');
  demo.complaints.length = 0;
});

test('two tabs share one run', async ({ board, demo, page, context }) => {
  await board.open();
  const second = await context.newPage();
  await second.goto('/');
  const other = second.getByRole('region', { name: 'Scanner board' });
  await expect(other).toContainText('No tickets used');
  await board.press('Scan 145 at A', '145 admitted at A.');
  await second.reload();
  await expect(other).toContainText('1 used · 124 left');
  await expect(other).toHaveAttribute('data-settling', 'false');
  await demo.press(second.getByRole('button', { name: 'Scan ticket 145 at E' }));
  await expect(other).toContainText('E refused 145.');
  // The first tab has not heard of that, and must not act on what it still shows.
  await board.ready();
  await demo.press('Scan ticket 145 at A');
  await expect(page.getByText('had moved on')).toBeVisible();
  await expect(board.said).toContainText('E refused 145.');
  expect(await board.ask('')).toMatchObject({ step: 5 });
  await demo.press(second.getByRole('button', { name: 'Restart' }));
  await expect(demo.scanner('A')).toContainText('No tickets used');
  await expect(page.getByText('started again in another tab')).toBeVisible();
  expect(demo.created()).toBe(2);
  demo.complaints.length = 0; // A refused command is a 409.
});

test('shows no made-up result without a server', async ({ board, demo, page }) => {
  await page.route('**/v1/**', (route) => route.abort());
  await page.goto('/');
  await expect(page.getByRole('alert')).toContainText('does not answer');
  await expect(board.region).not.toContainText(/admit|used|refused|offline/i);
  await expect(demo.button('Scan 145 at A')).toHaveAttribute('aria-disabled', 'true');
  await page.unroute('**/v1/**');
  await demo.press('Try again');
  await expect(demo.scanner('A')).toContainText('No tickets used');
  demo.complaints.length = 0;
});

for (const [status, code, text] of [
  [500, 'INTERNAL_FAILURE', 'cannot go on'],
  [429, 'LIMIT_REACHED', 'used all of its steps'],
] as const) {
  test(`explains ${code} without internal details`, async ({ board, demo, page }) => {
    await board.open();
    await page.route(SCAN, refuse(status, code), { times: 1 });
    await demo.press('Scan 145 at A');
    await expect(page.getByRole('alert')).toContainText(text);
    await expect(page.locator('body')).not.toContainText(/internal details|_|Exception/);
    await demo.press('Start a new one');
    await board.press('Scan 145 at A', '145 admitted at A.');
    demo.complaints.length = 0;
  });
}

test('tells screen readers about each answer, also if it is the same again', async ({
  board,
  demo,
  page,
}) => {
  await board.open();
  await page.evaluate(() => {
    const heard: string[] = [];
    Object.assign(window, { heard });
    const status = document.querySelector('[role=status]');
    if (status !== null) {
      new MutationObserver(() => heard.push(status.textContent)).observe(status, {
        childList: true,
      });
    }
  });
  await board.tap('E', 'E refused 145.');
  await board.ready();
  await demo.press('Scan ticket 145 at E');
  await expect.poll(() => board.commands()).toBe(2);
  await board.ready();
  const heard = await page.evaluate(() => (window as unknown as { heard: string[] }).heard);
  expect(heard).toHaveLength(2);
  expect(heard[0]).toContain('E refused 145.');
  expect(heard[1]).toBe(heard[0]);
});

test('has no accessibility violations that can be found automatically', async ({
  board,
  demo,
  page,
}) => {
  const check = async (where: string) => {
    const { violations } = await new AxeBuilder({ page }).analyze();
    expect(violations.map(({ id, nodes }) => [where, id, nodes.map(({ html }) => html)])).toEqual([]);
  };
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await board.open();
  await check('start');
  await board.tap('E', 'E refused 145.');
  await check('refused');
  await board.press('Scan 145 at A', '145 admitted at A.');
  await check('admitted');
  for (const name of ['Inspect', 'How it works']) {
    await demo.press(name);
    await check(name);
    await demo.press('Close');
  }
  await page.setViewportSize({ width: 320, height: 568 });
  await check('narrow');
  await demo.press('Inspect');
  await check('Inspect, narrow');
});

test('moves nothing when the visitor wants less motion', async ({ board, page }) => {
  const running = () =>
    page.evaluate(() => document.getAnimations().filter((one) => one.playState === 'running').length);
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await board.open();
  await board.press('Scan 145 at A', '145 admitted at A.');
  expect(await running()).toBe(0);
  await expect(board.region.locator('[data-tone]')).toHaveText('Admitted');
});

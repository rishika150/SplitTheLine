import AxeBuilder from '@axe-core/playwright';
import type { Page } from '@playwright/test';
import { type Board, expect, test } from './board.ts';

interface View {
  groups: { label: string; availability: string; cause: string | null; holder: string | null }[];
  totals: { admitted: number; duplicateAdmissions: number };
  assessment: { safety: string; evidence: string };
  messages: { type: string }[];
}

const lane = (view: View) => view.groups.find(({ label }) => label === 'Blue 02');
const look = async (board: Board) => (await board.ask()) as View;

const FAILURES = [
  ['Scanner A', 'Restart'],
  ['Spare E', 'Restart'],
  ['Scanner A', 'Switch off'],
  ['Scanner A', 'Lose for good'],
  ['Spare E', 'Lose for good'],
] as const;

const OK = ['AVAILABLE', null] as const;
const LOST = ['STOPPED', 'HOLDER_LOST'] as const;
const OFF = ['PAUSED', 'HOLDER_OFF'] as const;
const SENT = ['PAUSED', 'GRANT_ON_ITS_WAY'] as const;

/** What the server has to say after each of these failures at each point of a handover. */
const EXPECTED = {
  Before: [OK, OK, OFF, LOST, OK],
  Asked: [OK, OK, OFF, LOST, OK],
  Read: [OK, OK, OFF, LOST, OK],
  Released: [SENT, SENT, ['PAUSED', 'SENDER_OFF'], ['STOPPED', 'GRANT_LOST'], ['STOPPED', 'RECIPIENT_LOST']],
  'Taken over': [OK, OK, OK, OK, LOST],
  Confirmed: [OK, OK, OK, OK, LOST],
} as const;

const WHO = {
  AVAILABLE: /^[AEF] admits Blue 02$/,
  PAUSED: /^Nobody until/,
  STOPPED: /^Nobody, ever again$/,
} as const;

test.describe('every failure at every point', () => {
  for (const [point, expected] of Object.entries(EXPECTED)) {
    test(point, async ({ board }) => {
      test.slow();
      await board.open();
      await board.next();
      for (const [index, [about, failure]] of FAILURES.entries()) {
        const what = `${failure} ${about}, ${point}`;
        // From the start again, with the first ticket admitted.
        if (index > 0) {
          await board.demo.press('Restart');
        }
        await board.until('Ask for Blue 02 at E');
        await board.fail(about, failure, point);
        const [availability, cause] = expected[index] ?? OK;
        const after = await look(board);
        expect(lane(after), what).toMatchObject({ availability, cause });
        expect(after.totals, what).toEqual(expect.objectContaining({ admitted: 1, duplicateAdmissions: 0 }));
        await expect(board.now('Safe'), what).toHaveText('No ticket admitted twice');
        await expect(board.now('Who can admit'), what).toHaveText(WHO[availability]);
        await expect(board.now('What can be seen'), what).toHaveText(
          failure === 'Restart' ? 'Every scanner' : new RegExp(`^${about.slice(-1)} `),
        );
        // Following the page's advice ends the handover, or shows that it cannot be ended.
        await board.until(/^(Start again|Ask for Blue 02 at F)$/);
        const end = await look(board);
        expect(end.totals, what).toMatchObject({
          admitted: availability === 'STOPPED' ? 1 : 2,
          duplicateAdmissions: 0,
        });
        expect(end.assessment.safety, what).toBe('NO_VIOLATION_SEEN');
        expect(lane(end)?.availability, what).toBe(availability === 'STOPPED' ? 'STOPPED' : 'AVAILABLE');
      }
    });
  }
});

test('hands the lane over, step by step, as the scanners really did it', async ({ board, demo }) => {
  await board.open();
  await expect(demo.button('What could go wrong?')).toHaveCount(0);
  const [a, e] = [demo.scanner('A'), demo.scanner('E')];
  await board.press('Scan 145 at A', '145 admitted at A.');
  await board.press('Ask for Blue 02 at E', 'E asks for Blue 02.');
  await expect(e).toContainText('Asked for Blue 02');
  await expect(a).toContainText('Lane active');
  await board.press('Show the request to A', 'A has read the request.');
  await expect(a).toContainText('Lane active');
  await board.next();
  await expect(board.said).toContainText('A released Blue 02.');
  await expect(a).toContainText('Blue 02 released');
  await expect(a).toContainText('still admits Blue 01');
  await expect(board.region).not.toContainText('Lane active');
  await board.press('Show the handover code to E', 'E took over Blue 02.');
  await expect(e).toContainText('1 used · 124 left');
  await board.press('Show the receipt to A', 'A has the receipt.');
  // The same ticket, the next one, and a copy of that.
  await board.press('Try 145 at E', '145 was already used.');
  await expect(board.said).toContainText('It knows that from the handover code');
  await board.press('Try 146 at E', '146 admitted at E.');
  await board.press('Try 146 at A', 'A refused 146.');
  await expect(board.said).toContainText('can never take it back');
  // A's other lane never had anything to do with it.
  await board.ready();
  await demo.press('Ticket 12');
  await demo.press('Scan ticket 12 at A');
  await expect(board.said).toContainText('12 admitted at A.');
  expect(await board.ask()).toMatchObject({
    totals: { admitted: 3, duplicateAdmissions: 0, rejected: 2, transfers: 1 },
    monitor: { status: 'VERIFIED' },
  });
  await expect(board.region.getByRole('table')).toHaveCount(0);
});

test('releases the lane only if somebody means it', async ({ board, demo, page }) => {
  await board.open();
  await board.until('Release Blue 02');
  const before = board.commands();
  const dialog = page.getByRole('dialog', { name: 'Release Blue 02 to E?' });
  await demo.press(board.main);
  await expect(dialog).toContainText('can never take it back');
  await expect(dialog).toContainText('124 unused tickets, 1 used');
  await expect(dialog).toContainText('handed over 1 more time');
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(board.main).toBeFocused();
  // Showing A the request that it has read asks the same question.
  await demo.press('Show the request to A');
  await expect(dialog).toBeVisible();
  await demo.press('Keep it at A');
  await expect(dialog).toBeHidden();
  expect(board.commands()).toBe(before);
  await expect(demo.scanner('A')).toContainText('Lane active');
  await board.next();
  await expect(board.said).toContainText('A released Blue 02.');
  expect(board.commands()).toBe(before + 1);
});

test('codes that nobody reads, are late, are repeated or read by the wrong one', async ({
  board,
  demo,
}) => {
  const [a, e] = [demo.scanner('A'), demo.scanner('E')];
  await board.open();
  await board.until('Show the handover code to E');
  await board.fail('The code', 'Nobody reads it');
  await expect(board.said).toContainText('Nobody read the handover code.');
  await expect(board.now('Who can admit')).toHaveText('Nobody until the code is read');
  await expect(board.main).toHaveText('Show the handover code to E again');

  await board.fail('The code', 'Another scanner reads it');
  await expect(board.said).toContainText('F refused the handover code.');
  await expect(board.said).toContainText('It is only for E.');

  await board.fail('The code', 'It is read 2 actions later');
  await expect(board.said).toContainText('By itself, after 2 more actions.');
  await board.press('Try 146 at A', 'A refused 146.');
  await expect(e).toContainText('Waiting');
  await board.press('Try 146 at E', 'E refused 146.');
  await expect(board.said).toContainText('Meanwhile: E took over Blue 02.');
  await expect(e).toContainText('Lane active');

  await board.fail('The code', 'Nobody reads it');
  await expect(board.said).toContainText('Nobody read the receipt.');
  await expect(a).toContainText('No receipt yet');
  await board.press('Try 145 at E', '145 was already used.');
  await board.press('Try 146 at E', '146 admitted at E.');
  await board.fail('The code', 'The old handover code is shown again');
  await expect(board.said).toContainText('E has read this code before.');
  await expect(e).toContainText('2 used · 123 left');
  await board.until('Show the receipt to A again');
  await board.next();
  await expect(a).toContainText('Receipt saved');
  expect((await look(board)).totals).toMatchObject({ admitted: 2, duplicateAdmissions: 0 });
});

test('a connection to the server changes nothing about a handover', async ({ board, demo }) => {
  await board.open();
  await board.until('Show the handover code to E');
  await board.fail('Scanner A', 'Connect to the server');
  await expect(board.region).toContainText('E offline');
  await expect(board.now('Who can admit')).toHaveText('Nobody until the code is read');
  await board.next();
  await expect(demo.scanner('E')).toContainText('Lane active');
  await board.fail('Scanner A', 'Disconnect from the server');
  await expect(board.region).toContainText('Both offline');
});

test('another spare can take the place of a lost one', async ({ board, demo }) => {
  await board.open();
  await board.until('Release Blue 02');
  await board.fail('Spare E', 'Lose for good');
  await expect(board.region).toContainText('Another spare can ask for it.');
  await board.press('Ask with spare F', 'F asks for Blue 02.');
  await expect(demo.scanner('F')).toContainText('Waiting');
  await board.until('Start again');
  expect(lane(await look(board))).toMatchObject({ holder: 'F', availability: 'AVAILABLE' });
});

test('says what it would mean to release the lane to a scanner that is lost', async ({
  board,
  demo,
  page,
}) => {
  await board.open();
  await board.until('Release Blue 02');
  await board.fail('Spare E', 'Lose for good');
  await demo.press('What could go wrong?');
  await demo.press('Release Blue 02 to E all the same');
  const dialog = page.getByRole('dialog', { name: 'Release Blue 02 to E?' });
  await expect(dialog).toContainText('nobody can ever admit it again');
  await demo.press(dialog.getByRole('button', { name: 'Release Blue 02' }));
  await expect(board.now('Who can admit')).toHaveText('Nobody, ever again');
  await expect(board.region).toContainText('send its tickets to a supervisor');
  await expect(board.region).toContainText('A still admits Blue 01.');
});

test('looks back without changing anything, and goes on differently from there', async ({
  board,
  demo,
  page,
}) => {
  await board.open();
  await board.until('Show the receipt to A');
  const slider = page.getByRole('slider', { name: 'Look back at each action' });
  await expect(page.getByText('Now 5/5')).toBeVisible();
  const commands = board.commands();
  await slider.focus();
  await page.keyboard.press('ArrowLeft');
  await expect(page.getByText('Past 4/5')).toBeVisible();
  await expect(slider).toHaveAttribute('aria-valuetext', '4 of 5. A released Blue 02.');
  await expect(demo.scanner('E')).toContainText('Waiting');
  await expect(demo.button('Show the handover code to E')).toHaveCount(0);
  await page.keyboard.press('ArrowLeft');
  await expect(demo.scanner('A')).toContainText('Lane active');
  await expect(board.ticket).toContainText('Request E → A');
  await demo.press('Back to now');
  await expect(demo.scanner('E')).toContainText('Lane active');
  expect(board.commands()).toBe(commands);
  expect(await board.ask('')).toMatchObject({ step: 8 });

  const old = await demo.run('sandbox');
  await slider.fill('6');
  await expect(page.getByText('Past 3/5')).toBeVisible();
  await demo.press('Continue from here');
  await expect(page.getByText('Now 3/3')).toBeVisible();
  expect(await demo.run('sandbox')).not.toBe(old);
  await board.fail('Scanner A', 'Lose for good');
  await expect(board.now('Who can admit')).toHaveText('Nobody, ever again');
  // Starting again still means from the start.
  await demo.press('Restart');
  await expect(board.said).toContainText('Scan ticket 145');
  await expect(demo.scanner('A')).toContainText('No tickets used');
  expect(await board.ask('')).toMatchObject({ step: 3 });
  const { runs } = await page.evaluate(
    async () => (await fetch('/v1/demo/runs')).json() as Promise<{ runs: unknown[] }>,
  );
  expect(runs).toHaveLength(2);
});

test('shows each party only what it has itself', async ({ board, demo, page }) => {
  await board.open();
  await board.until('Show the receipt to A');
  await board.fail('The code', 'Nobody reads it');
  await board.press('Try 145 at E', '145 was already used.');
  await board.press('Try 146 at E', '146 admitted at E.');
  await demo.press('Inspect');
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('MESSAGE_DROPPED');
  await expect(dialog).toContainText('This is one example and no proof.');
  await expect(dialog.locator('[data-used=true]')).toHaveCount(2);

  await demo.press(dialog.getByRole('button', { name: 'A', exact: true }));
  await expect(dialog).toContainText('SENT_UNCONFIRMED');
  await expect(dialog).toContainText('It cannot know whether its code has arrived');
  await expect(dialog).not.toContainText(/DROPPED|146|IMPORTED|Step/);

  await demo.press(dialog.getByRole('button', { name: 'E', exact: true }));
  await expect(dialog.getByRole('row').last()).toContainText('146');
  await expect(dialog).not.toContainText(/DROPPED|Step/);

  await demo.press(dialog.getByRole('button', { name: 'Server', exact: true }));
  await expect(dialog).toContainText('It has 0 of 6 journals');
  await expect(dialog).not.toContainText(/14[56]|DROPPED|GRANT/);
  await demo.press('Close');
  await demo.press('How it works');
  await expect(dialog).toContainText('battery levels are simulated');
});

test('a release whose answer is lost happens once', async ({ board, demo, page }) => {
  await board.open();
  await board.until('Release Blue 02');
  await page.route(
    '**/v1/demo/runs/*/commands',
    async (route) => {
      await route.fetch(); // A has released the lane.
      await route.abort();
    },
    { times: 1 },
  );
  await demo.press(board.main);
  await demo.press(page.getByRole('dialog').getByRole('button', { name: /^Release/ }));
  await expect(page.getByRole('alert')).toContainText('does not answer');
  // The page does not guess. It shows what it knows until it has asked again.
  await expect(demo.scanner('A')).toContainText('Lane active');
  await demo.press('Try again');
  await expect(board.said).toContainText('A released Blue 02.');
  expect((await look(board)).messages.map(({ type }) => type)).toEqual(['REQUEST', 'GRANT']);
  expect(await board.ask('')).toMatchObject({ step: 7 });
  demo.complaints.length = 0;
});

test('an experiment that is interrupted goes on where it was', async ({ board, demo, page }) => {
  await board.open();
  await board.next();
  let calls = 0;
  await page.route('**/v1/demo/runs/*/commands', async (route) => {
    calls++;
    if (calls === 3) {
      await route.fetch();
      await route.abort();
    } else {
      await route.continue();
    }
  });
  await demo.press('What could go wrong?');
  await demo.choose('Released');
  await demo.press(
    board.region.getByRole('group', { name: 'Spare E' }).getByRole('button', { name: 'Lose for good' }),
  );
  await expect(page.getByRole('alert')).toContainText('does not answer');
  await demo.press('Try again');
  await expect(board.now('Who can admit')).toHaveText('Nobody, ever again');
  const { events } = (await board.ask('/trace?perspective=observer')) as { events: { kind: string }[] };
  const kinds = events.map(({ kind }) => kind);
  for (const once of ['SCAN_ADMITTED', 'TRANSFER_REQUESTED', 'REQUEST_READ', 'GRANT_COMMITTED', 'SCANNER_LOST']) {
    expect(kinds.filter((kind) => kind === once), once).toHaveLength(1);
  }
  demo.complaints.length = 0;
});

test('two tabs that release the lane at once release it once', async ({ board, demo, page, context }) => {
  await board.open();
  await board.until('Release Blue 02');
  const second = await context.newPage();
  await second.goto('/');
  const other = second.getByRole('region', { name: 'Scanner board' });
  await expect(other).toContainText('A has read the request.');
  await expect(other).toHaveAttribute('data-settling', 'false');
  for (const tab of [page, second]) {
    await demo.press(tab.getByRole('region', { name: 'Scanner board' }).locator('.primary:not(dialog *)'));
  }
  await Promise.all(
    [page, second].map((tab) =>
      demo.press(tab.getByRole('dialog').getByRole('button', { name: /^Release/ })),
    ),
  );
  for (const tab of [page, second]) {
    await expect(tab.getByRole('status').first()).toContainText('A released Blue 02.');
  }
  expect((await look(board)).messages.map(({ type }) => type)).toEqual(['REQUEST', 'GRANT']);
  demo.complaints.length = 0;
});

test('codes can be carried to a scanner, and not back to the one that shows them', async ({
  board,
  demo,
  page,
  browserName,
}) => {
  test.skip(browserName === 'webkit', 'This WebKit gets the mouse wrong.');
  const carry = async (scanner: 'A' | 'E') => {
    await board.ready();
    const [from, to] = await Promise.all([board.ticket.boundingBox(), demo.scanner(scanner).boundingBox()]);
    await page.mouse.move((from?.x ?? 0) + 40, (from?.y ?? 0) + 40);
    await page.mouse.down();
    await page.mouse.move((to?.x ?? 0) + 60, (to?.y ?? 0) + 60, { steps: 6 });
    await page.mouse.up();
  };
  await board.open();
  await board.until('Show the request to A');
  await carry('E');
  await expect(board.said).toContainText('That is not possible');
  await expect(board.said).toContainText('own screen');
  expect(await board.ask('')).toMatchObject({ step: 5 });
  await carry('A');
  await expect(board.said).toContainText('A has read the request.');
  await carry('A');
  await demo.press(page.getByRole('dialog').getByRole('button', { name: /^Release/ }));
  await expect(board.said).toContainText('A released Blue 02.');
  await carry('E');
  await expect(board.said).toContainText('E took over Blue 02.');
  demo.complaints.length = 0; // An impossible action is a 409.
});

test('failures can be chosen with the keyboard alone', async ({ board, demo, page, browserName }) => {
  const tab = browserName === 'webkit' ? 'Alt+Tab' : 'Tab';
  await board.open();
  await board.next();
  const toggle = demo.button('What could go wrong?');
  await toggle.focus();
  await page.keyboard.press('Enter');
  await expect(toggle).toHaveAttribute('aria-expanded', 'true');
  for (let i = 0; i < 6 && !(await page.getByRole('radio', { name: 'Before' }).evaluate((one) => one === document.activeElement)); i++) {
    await page.keyboard.press(tab);
  }
  await page.keyboard.press('ArrowRight');
  await page.keyboard.press('ArrowRight');
  await page.keyboard.press('ArrowRight');
  await expect(page.getByRole('radio', { name: 'Released' })).toBeChecked();
  await expect(board.region).toContainText('This starts again and takes the ordinary steps');
  await page.keyboard.press(tab);
  await expect(board.region.getByRole('group', { name: 'Scanner A' }).getByRole('button').first()).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(board.said).toContainText('A was restarted.');
  // Its button has gone, so the focus is where the choices were opened.
  await expect(toggle).toBeFocused();
});

const states = async (board: Board, page: Page, check: (where: string) => Promise<void>) => {
  await board.open();
  await check('start');
  await board.until('Release Blue 02');
  await check('request read');
  await board.demo.press(board.main);
  await check('release');
  await page.keyboard.press('Escape');
  await board.demo.press('What could go wrong?');
  await check('choices');
  await board.fail('Spare E', 'Lose for good', 'Released');
  await check('stopped');
  await page.getByRole('slider').fill('5');
  await expect(board.demo.button('Continue from here')).toBeVisible();
  await check('past');
  await board.demo.press('Back to now');
  await board.demo.press('Inspect');
  for (const party of ['Observer', 'A', 'E', 'Server']) {
    await board.demo.press(page.getByRole('dialog').getByRole('button', { name: party, exact: true }));
    await expect(page.getByRole('dialog').getByRole('table').first()).toBeVisible();
    await check(`records of ${party}`);
  }
  await board.demo.press('Close');
};

for (const [width, height] of [
  [1440, 900],
  [390, 844],
] as const) {
  test(`no accessibility violations anywhere on the way, at ${width}`, async ({ board, page }) => {
    await page.setViewportSize({ width, height });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await states(board, page, async (where) => {
      const { violations } = await new AxeBuilder({ page }).analyze();
      expect(violations.map(({ id, nodes }) => [where, id, nodes.map(({ html }) => html)])).toEqual([]);
      expect(
        await page.evaluate(() => document.getAnimations().filter((one) => one.playState === 'running').length),
      ).toBe(0);
    });
  });
}

for (const [width, height, inView] of [
  [320, 568, false],
  [360, 640, false],
  [390, 664, true],
  [390, 844, true],
  [768, 1024, true],
  [1024, 768, true],
  [1280, 720, true],
  [1440, 900, true],
  // What is left of 1280 by 800 and of 1440 by 900 when everything is twice as large.
  [640, 400, false],
  [720, 450, false],
] as const) {
  test(`fits ${width} by ${height}, and the button stays in its place`, async ({ board, demo, page }) => {
    await page.setViewportSize({ width, height });
    const tops: number[] = [];
    await states(board, page, async (where) => {
      const wrong = await page.evaluate(() => {
        const open = document.querySelector('dialog[open]');
        const within = [...(open ?? document).querySelectorAll<HTMLElement>('*')].filter(
          (one) =>
            one.closest('.visually-hidden') === null &&
            one.closest('[tabindex="0"]') === null && // Tables may scroll by themselves.
            (open !== null || one.closest('dialog') === null),
        );
        const name = (one: Element) => one.outerHTML.slice(0, 90);
        return {
          wide: document.documentElement.scrollWidth > innerWidth,
          outside: within.filter((one) => one.getBoundingClientRect().right > innerWidth + 0.5).map(name),
          cut: within
            .filter((one) => one.matches('p, button, h1, h2, label, td') && one.scrollWidth > one.clientWidth + 1)
            .map(name),
          small: within
            .filter((one) => one.matches('button, a, input[type=range], label'))
            .filter((one) => one.getBoundingClientRect().width < 44 || one.getBoundingClientRect().height < 44)
            .map(name),
        };
      });
      expect(wrong, where).toEqual({ wide: false, outside: [], cut: [], small: [] });
      const dialog = page.locator('dialog[open]');
      if ((await dialog.count()) > 0) {
        const box = await dialog.boundingBox();
        expect((box?.y ?? 0) + (box?.height ?? 0), where).toBeLessThanOrEqual(height);
        return;
      }
      await page.evaluate(() => {
        scrollTo(0, 0);
      });
      const box = await board.main.boundingBox();
      tops.push(box?.y ?? 0);
      if (inView) {
        expect((box?.y ?? 0) + (box?.height ?? 0), where).toBeLessThanOrEqual(height);
      }
    });
    // Two lines more or less at the most, and only on the narrowest phones.
    expect(Math.max(...tops) - Math.min(...tops)).toBeLessThanOrEqual(width <= 360 ? 42 : 4);
    const [ticket, a, e] = await Promise.all(
      [board.ticket, demo.scanner('A'), demo.scanner('E')].map((one) => one.boundingBox()),
    );
    if (width <= 720) {
      // Above the scanners, so that no finger covers them.
      expect((ticket?.y ?? 0) + (ticket?.height ?? 0)).toBeLessThan(a?.y ?? 0);
      expect(a?.y).toBe(e?.y);
    } else {
      expect(ticket?.x).toBeGreaterThan((a?.x ?? 0) + (a?.width ?? 0));
      expect((ticket?.x ?? 0) + (ticket?.width ?? 0)).toBeLessThan(e?.x ?? 0);
    }
  });
}

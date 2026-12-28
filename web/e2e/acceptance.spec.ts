import AxeBuilder from '@axe-core/playwright';
import type { Locator, Page } from '@playwright/test';
import { expect, test } from './page.ts';
import { contradictions, painted } from './painted.ts';

/** Moves everything on the page to the middle of its way, and lets it stay there. */
const halfway = (page: Page) =>
  page.evaluate(() => {
    const moving = document.getAnimations().filter((one) => one instanceof CSSAnimation);
    const ends = moving.map((one) => Number(one.effect?.getComputedTiming().endTime));
    moving.forEach((one) => {
      one.pause();
      one.currentTime = Math.max(0, ...ends) / 2;
    });
    return moving.length;
  });

const stillMoving = (page: Page) =>
  page.evaluate(
    () => document.getAnimations().filter((one) => one instanceof CSSAnimation).length,
  );

test.describe('interruptions in the middle of every milestone', () => {
  test.beforeEach(async ({ page }) => {
    await page.clock.install();
  });

  for (const view of ['Observer', 'Scanner A', 'Scanner E', 'Server'] as const) {
    test(`a pause during playback shows the result, for ${view}`, async ({ demo, page }) => {
      await demo.open();
      await demo.stopClock();
      await demo.look(view);
      await page.clock.runFor(8_000);
      for (let milestone = 2; milestone <= 9; milestone++) {
        await demo.press('Play');
        await page.clock.runFor(1);
        await demo.at(milestone);
        const moving = await halfway(page);
        expect(contradictions(await painted(page)), `${milestone} halfway`).toEqual([]);
        if (await demo.button('Pause').isVisible()) {
          await demo.press('Pause');
        } else {
          // The question and the end stop playback by themselves, and show everything.
          expect(['Observer 5', `${view} 9`]).toContain(`${view} ${milestone}`);
          await page.clock.runFor(5_000);
        }
        await expect.poll(() => stillMoving(page)).toBe(0);
        const rest = await painted(page);
        expect(contradictions(rest), `${milestone} paused`).toEqual([]);
        // It is what somebody sees who comes here without any movement.
        if (moving > 0) {
          await demo.press('Back');
          await demo.at(milestone - 1, true);
          await demo.press(view === 'Observer' ? new RegExp(`^Step ${milestone}: `) : `Step ${milestone}`);
          await demo.at(milestone);
          await page.clock.runFor(5_000);
          await expect.poll(() => stillMoving(page)).toBe(0);
          expect(await painted(page)).toEqual(rest);
        }
        await page.clock.runFor(8_000);
      }
      expect(demo.advanced()).toBe(9);
    });
  }

  test('going on, going back and looking elsewhere never leave a mixture', async ({
    demo,
    page,
  }) => {
    await demo.open();
    await demo.stopClock();
    for (let milestone = 2; milestone <= 9; milestone++) {
      await demo.press('Next');
      await demo.at(milestone);
      await halfway(page);
      await demo.look('Scanner E');
      expect(await stillMoving(page)).toBe(0);
      expect(contradictions(await painted(page)), `E at ${milestone}`).toEqual([]);
      await demo.look('Server');
      expect(contradictions(await painted(page)), `server at ${milestone}`).toEqual([]);
      await demo.look('Observer');
      expect(await stillMoving(page)).toBe(0);
      await demo.press('Back');
      await demo.at(milestone - 1, true);
      expect(contradictions(await painted(page)), `back from ${milestone}`).toEqual([]);
      await demo.press('Next');
      await demo.at(milestone);
      await halfway(page);
      await page.reload();
      await demo.at(milestone);
      expect(await stillMoving(page)).toBe(0);
      expect(contradictions(await painted(page)), `reloaded at ${milestone}`).toEqual([]);
      await demo.stopClock();
    }
    expect(demo.created()).toBe(1);
    expect(demo.advanced()).toBe(9);
  });
});

test.describe('a second press', () => {
  test('on "Show the result" does nothing else, at any milestone', async ({
    demo,
    page,
    browserName,
  }) => {
    await demo.open();
    for (let milestone = 2; milestone <= 9; milestone++) {
      await demo.press('Next');
      await demo.at(milestone);
      const main = demo.button('Show the result');
      if (browserName === 'webkit') {
        await main.focus();
        await page.keyboard.press('Enter');
        await page.keyboard.press('Enter');
      } else {
        await main.dblclick({ delay: 10 });
      }
      await page.waitForTimeout(150);
      await expect(main).toHaveCount(0);
      await demo.at(milestone);
      expect(demo.advanced()).toBe(milestone);
      expect(demo.posts.filter((path) => path.endsWith('/reset'))).toEqual([]);
      await expect(demo.panel).not.toContainText('Right.');
    }
    // Later it is meant.
    await demo.press('Start a new run');
    await demo.at(1);
  });

  test('on the answer does not go on, and a key that is held down is one press', async ({
    demo,
    page,
  }) => {
    await demo.open();
    await demo.goTo(5);
    await demo.press('Show the result');
    const keep = demo.button('Keep A locked for Blue 02');
    await expect(keep).toHaveAttribute('data-fresh', 'false');
    await keep.focus();
    await page.keyboard.press('Enter');
    await page.keyboard.press('Enter');
    await expect(demo.panel).toContainText('Right.');
    await page.waitForTimeout(700);
    await demo.at(5);
    await page.keyboard.down('Enter');
    for (let i = 0; i < 40; i++) {
      await page.keyboard.down('Enter');
      await page.waitForTimeout(30);
    }
    await page.keyboard.up('Enter');
    await demo.at(6);
    expect(demo.advanced()).toBe(6);
  });

  test('on "Start a new run" or "Return to observer" does not go on in the next story', async ({
    demo,
    page,
    browserName,
  }) => {
    /** Presses twice as fast as somebody who is in a hurry. */
    const twice = async (name: string) => {
      const main = await demo.steady(name);
      if (browserName === 'webkit') {
        await main.focus();
        await page.keyboard.press('Enter');
        await page.keyboard.press('Enter');
      } else {
        await main.dblclick({ delay: 10 });
      }
    };
    await demo.open();
    await demo.goTo(3);
    await demo.look('Scanner A');
    await twice('Return to observer');
    await page.waitForTimeout(700);
    await expect(demo.button('Observer')).toHaveAttribute('aria-pressed', 'true');
    await demo.at(3);
    expect(demo.advanced()).toBe(3);
    await demo.goTo(9);
    await twice('Start a new run');
    await demo.at(1);
    await page.waitForTimeout(700);
    await demo.at(1);
    expect(demo.posts.filter((path) => path.endsWith('/reset'))).toHaveLength(1);
    expect(demo.created()).toBe(1);
    expect(demo.advanced()).toBe(10); // Nine, and the beginning of the new one.
  });

  test('does not stand in the way of somebody who means it', async ({ demo, page, browserName }) => {
    const press = async (name: string) => {
      const target = demo.button(name);
      if (browserName === 'webkit') {
        await target.press('Enter');
      } else {
        await target.click();
      }
    };
    await demo.open();
    // The main button, as soon as somebody can have read it.
    for (const [name, milestone] of [
      ['Scan ticket 145', 2],
      ['Hand over Blue 02', 3],
      ['Show the code to E', 4],
    ] as const) {
      await expect(demo.button(name)).toBeVisible();
      await page.waitForTimeout(450);
      await press(name);
      await demo.at(milestone);
    }
    // Completing the picture never waits.
    await press('Show the result');
    await expect(demo.button('Show the result')).toHaveCount(0);
    // Nor does anything else on the page: perspectives, the timeline and the controls.
    const before = Date.now();
    await press('Scanner E');
    await press('Server');
    await press('Observer');
    await press('Step 1: Offline');
    await press('Next');
    await press('Next');
    await press('Next');
    await demo.at(4);
    await press('Next');
    await demo.at(5);
    await press('Next');
    await demo.at(6);
    expect(Date.now() - before).toBeLessThan(3_000);
    expect(demo.advanced()).toBe(6);
  });

  test('on Restart makes one new run', async ({ demo, page }) => {
    await demo.open();
    await demo.goTo(3);
    await demo.button('Restart').evaluate((restart: HTMLButtonElement) => {
      restart.click();
      restart.click();
      restart.click();
    });
    await demo.at(1);
    await page.waitForTimeout(300);
    expect(demo.posts.filter((path) => path.endsWith('/reset'))).toHaveLength(1);
    expect(demo.created()).toBe(1);
  });
});

test('playback shows how the receipt is lost before it asks', async ({ demo, page }) => {
  await demo.open();
  await demo.goTo(4);
  await page.getByLabel('Playback speed').selectOption('2');
  await page.evaluate(() => {
    const seen: string[] = [];
    Object.assign(window, { seen });
    const look = () => {
      const code = document.querySelector('[data-way=lost]');
      const lost = document.querySelector('[data-row=lower] > [data-state=lost]');
      const shown = (one: Element | null) =>
        one !== null && Number(getComputedStyle(one).opacity) > 0.5;
      const now = [
        shown(code) && 'on its way',
        shown(lost) && 'lost',
        [...document.querySelectorAll('button')].some((one) => /^Keep/.test(one.textContent)) &&
          'asked',
      ]
        .filter(Boolean)
        .join(', ');
      if (seen.at(-1) !== now) {
        seen.push(now);
      }
      requestAnimationFrame(look);
    };
    look();
  });
  await demo.press('Play');
  await expect(demo.button('Keep A locked for Blue 02')).toBeVisible({ timeout: 10_000 });
  await expect(demo.button('Play')).toBeVisible();
  expect(await page.evaluate(() => (window as unknown as { seen: string[] }).seen)).toEqual([
    '',
    'on its way',
    'on its way, lost',
    'lost, asked',
  ]);
});

test('the observer knows the result while the server is still waiting', async ({ demo, page }) => {
  await page.clock.install();
  await demo.open();
  await demo.goTo(8);
  await demo.stopClock();
  await demo.press('Next');
  await demo.at(9);
  const trace = (await demo.ask('/trace?perspective=observer')) as {
    events: { kind: string; step: number }[];
  };
  const first = trace.events.find(({ kind }) => kind === 'EVIDENCE_UPLOADED')?.step ?? 0;
  const then = (await demo.ask(`/views/observer?step=${first}`)) as {
    totals: { admitted: number; duplicateAdmissions: number };
    server: { coverage: { missing: string[] }; reconciliation: string };
    monitor: { status: string };
  };
  // At that step the simulator itself says both things.
  expect(then).toMatchObject({
    totals: { admitted: 2, duplicateAdmissions: 0 },
    server: { coverage: { missing: ['A', 'B', 'C', 'D', 'F'] }, reconciliation: 'NOT_PERFORMED' },
    monitor: { status: 'VERIFIED' },
  });
  const seekTo = (time: number) =>
    page.evaluate((to) => {
      document.getAnimations().forEach((one) => {
        one.pause();
        one.currentTime = to;
      });
    }, time);
  for (const [time, server] of [
    [780, 'No journal yet.'],
    [1_500, '1 of 6 journals. The evidence is still incomplete.'],
    [2_900, '1 of 6 journals. The evidence is still incomplete.'],
    [
      3_300,
      'All six journals, E’s first. The evidence is complete now, but the journals have not been reconciled.',
    ],
  ] as const) {
    await seekTo(time);
    expect(await painted(page), `at ${time}`).toMatchObject({
      label: 'What the observer saw What the server has',
      title: 'Two tickets admitted. No duplicates.',
      results: 'Admissions 2 Refused scans 4 Duplicate admissions 0 Handovers 1',
      body: server,
    });
  }
});

test('everything that can be used has a name and shows the focus', async ({
  demo,
  page,
  browserName,
}) => {
  await demo.open();
  await demo.goTo(5);
  await expect(demo.button('What if I reopen A?')).toBeVisible();
  const seen: string[] = [];
  for (let i = 0; i < 24; i++) {
    await page.keyboard.press(browserName === 'webkit' ? 'Alt+Tab' : 'Tab');
    const one = await page.evaluate(() => {
      const element = document.activeElement;
      if (element === null || element === document.body) {
        return null;
      }
      const { outlineStyle, outlineWidth, outlineColor } = getComputedStyle(element);
      return {
        name: element.getAttribute('aria-label') ?? element.textContent,
        outline: `${outlineStyle} ${outlineWidth} ${outlineColor}`,
      };
    });
    if (one !== null) {
      expect(one.name.trim()).not.toBe('');
      expect(one.outline, one.name).toBe('solid 3px rgb(145, 116, 251)');
      seen.push(one.name.trim());
    }
  }
  for (const name of ['Restart', 'Scanner E', 'What if I reopen A?', 'Play', 'Playback speed']) {
    expect(seen).toContain(name);
  }
});

for (const [name, width, height] of [
  ['upright', 390, 664],
  ['on its side', 844, 390],
] as const) {
  test(`no accessibility violations on a phone that is ${name}`, async ({ demo, page }) => {
    await page.setViewportSize({ width, height });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    const check = async (where: string) => {
      const { violations } = await new AxeBuilder({ page }).analyze();
      expect(violations.map(({ id, nodes }) => [id, nodes.map(({ html }) => html)]), where).toEqual(
        [],
      );
    };
    await demo.open();
    await check('beginning');
    await demo.goTo(5);
    await check('question');
    await demo.press('Keep A locked for Blue 02');
    await check('answer');
    await demo.goTo(9);
    await check('end');
  });
}

test.describe('the end of the story on a phone', () => {
  const sizes = [
    [320, 568],
    [360, 640],
    [375, 667],
    [390, 664],
    [430, 932],
    [667, 375],
    [844, 390],
    [640, 400],
  ] as const;

  /** What of the results is above the controls and inside of the screen. */
  const visible = (page: Page) =>
    page.evaluate(() => {
      const edge = document.querySelector('[aria-label=Playback]')?.getBoundingClientRect().top ?? 0;
      const inside = (one: Element | null) => {
        const box = one?.getBoundingClientRect();
        return box !== undefined && box.top >= 0 && box.bottom <= edge;
      };
      return {
        title: inside(document.querySelector('[data-panel] h2')),
        metrics: [...document.querySelectorAll('[data-panel] dl > div')].filter(inside).length,
        button: inside(document.querySelector('[data-panel] button')),
      };
    });

  for (const [width, height] of sizes) {
    test(`comes into view after playback at ${width} by ${height}`, async ({ demo, page }) => {
      await page.setViewportSize({ width, height });
      await demo.open();
      await page.getByLabel('Playback speed').selectOption('2');
      await demo.goTo(8);
      await demo.press('Play');
      await demo.at(9);
      // Not while something is still being shown.
      const before = await page.evaluate(() => scrollY);
      await expect(demo.button('Show the result')).toBeVisible();
      expect(await page.evaluate(() => scrollY)).toBe(before);
      await expect(demo.button('Start a new run')).toBeVisible();
      await expect
        .poll(() => visible(page))
        .toEqual({ title: true, metrics: 4, button: true });
      await expect(demo.button('Watch again')).toBeFocused();
    });
  }

  test('does not move the page for somebody who goes there by hand', async ({ demo, page }) => {
    await page.setViewportSize({ width: 390, height: 664 });
    await demo.open();
    await demo.goTo(8);
    await page.evaluate(() => {
      scrollTo(0, 150);
    });
    await demo.press('Next');
    await expect(demo.button('Start a new run')).toBeVisible();
    await page.waitForTimeout(600);
    expect(await page.evaluate(() => scrollY)).toBe(150);
    // Everything can still be scrolled to.
    await page.evaluate(() => {
      document.querySelector('[data-panel]')?.scrollIntoView({ block: 'nearest' });
    });
    expect(await visible(page)).toEqual({ title: true, metrics: 4, button: true });
  });

  test('does not move the page for somebody who has scrolled in the meantime', async ({
    demo,
    page,
  }) => {
    await page.setViewportSize({ width: 390, height: 664 });
    await demo.open();
    await demo.goTo(8);
    await demo.press('Play');
    await demo.at(9);
    await page.evaluate(() => {
      scrollTo(0, 90);
    });
    await expect(demo.button('Start a new run')).toBeVisible();
    await page.waitForTimeout(600);
    expect(await page.evaluate(() => scrollY)).toBe(90);
  });
});

for (const [width, height] of [
  [1440, 900],
  [1280, 800],
  [1024, 768],
  [768, 1024],
] as const) {
  test(`the answer moves nothing at ${width} by ${height}`, async ({ demo, page }) => {
    await page.setViewportSize({ width, height });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await demo.open();
    await demo.goTo(5);
    /** To the pixel. Text of another size can make a difference of a few hundredths of one. */
    const place = async (of: Locator) =>
      Object.values((await of.boundingBox()) ?? {}).map((value) => Math.round(value));
    const places = async () => ({
      board: await place(demo.board),
      panel: await place(demo.panel),
      button: await place(demo.panel.getByRole('button').first()),
      timeline: await place(demo.replay),
    });
    const before = await places();
    await demo.press('Keep A locked for Blue 02');
    await expect(demo.panel).toContainText('Right.');
    expect(await places()).toEqual(before);
  });
}

import type { Locator, Page } from '@playwright/test';
import { contradictions, painted } from './painted.ts';
import { type Demo, expect, test } from './page.ts';

const VIEWS = ['Observer', 'Scanner A', 'Scanner E', 'Server'] as const;

/**
 * Stops the page's own timers and lets every movement wait at its beginning. The test then moves it to
 * the moment that it wants to see, however busy the machine is.
 */
async function freeze(demo: Demo): Promise<void> {
  await demo.stopClock();
  // Not in a <style>, which the content security policy of the built page forbids.
  await demo.page.evaluate(() => {
    const sheet = new CSSStyleSheet();
    sheet.replaceSync('*, *::before, *::after { animation-play-state: paused !important; }');
    document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
  });
}

/** Everything that moves: codes, tickets, and the moments at which texts turn. */
const movements = (page: Page) =>
  page.evaluate(() => {
    const all = document.getAnimations().flatMap((animation) => {
      if (!(animation instanceof CSSAnimation && animation.effect instanceof KeyframeEffect)) {
        return [];
      }
      const { delay = 0, duration } = animation.effect.getTiming();
      const at = Math.round(delay);
      const kind = animation.animationName.replace(/^_/, '').replace(/_.*$/, '');
      return [{ kind, at, end: at + Math.round(Number(duration)) }];
    });
    const once = <T>(list: T[]) => [...new Set(list)];
    const comes = /^(reveal|appear)$/;
    return {
      moves: once(
        all
          .filter(({ kind }) => !comes.test(kind) && kind !== 'leave')
          .sort((one, two) => one.at - two.at || one.end - two.end)
          .map(({ kind, at, end }) => `${at}-${end} ${kind}`),
      ),
      // What comes does so when what was there has gone, which takes 120 ms.
      turns: once(all.filter(({ kind }) => comes.test(kind)).map(({ at }) => at - 120)).sort(
        (one, two) => one - two,
      ),
      end: Math.max(0, ...all.map(({ end }) => end)),
    };
  });

const NOTHING = { moves: [], turns: [], end: 0 };

const seek = (page: Page, time: number) =>
  page.evaluate((to) => {
    document.getAnimations().forEach((animation) => {
      animation.pause();
      animation.currentTime = to;
    });
  }, time);

/** How far the code has come from its sender, from 0 to 1, or null if it is not to be seen. */
const codeAt = (page: Page) =>
  page.evaluate(() => {
    const code = document.querySelector('[data-way]');
    const line = code?.closest('svg')?.getBoundingClientRect();
    if (!code || !line || Number(getComputedStyle(code).opacity) === 0) {
      return null;
    }
    const { left, width } = code.getBoundingClientRect();
    const share = (left + width / 2 - line.left) / line.width;
    return code.closest('g[transform]') === null ? share : 1 - share;
  });

test.beforeEach(async ({ page }) => {
  await page.clock.install();
});

test('each perspective sees only movements that its own events explain', async ({ demo, page }) => {
  type Seen = readonly [moves: string[], turns: number[]];
  const showing: Seen = [['0-420 leaving'], [420]];
  const expected: Record<string, Partial<Record<number, Seen>>> = {
    Observer: {
      2: [['0-160 enter', '580-740 enter'], [160, 740, 1160]],
      3: [['0-700 whole'], [700, 1120]],
      4: [['0-700 whole'], [700]],
      5: [['0-420 half', '420-600 mark'], [420]],
      6: [['0-160 enter'], [160]],
      7: [
        ['0-160 enter', '580-740 enter', '1580-2280 whole', '2700-2860 enter'],
        [160, 740, 1160, 2280, 2860],
      ],
      8: [['0-700 whole'], [700]],
      9: [[], [0, 420, 840, 2940]],
    },
    'Scanner A': {
      2: [['0-160 enter'], [160]],
      3: [['0-420 arriving'], [420, 840]],
      4: showing,
      7: [['420-840 leaving'], [0]],
      8: [['0-420 arriving'], [420]],
      9: [[], [0, 420, 840]],
    },
    'Scanner E': {
      2: [['0-160 enter'], [160, 580]],
      3: showing,
      4: [['0-420 arriving'], [420]],
      5: showing,
      6: [['0-160 enter'], [160]],
      7: [['0-160 enter', '580-1000 arriving', '1420-1580 enter'], [160, 1000, 1580]],
      8: showing,
      9: [[], [0, 420, 840]],
    },
    Server: { 9: [[], [0, 2100]] },
  };
  await demo.open();
  await freeze(demo);
  for (const view of VIEWS) {
    await demo.look(view);
    for (let milestone = 2; milestone <= 9; milestone++) {
      await demo.press('Next');
      await demo.at(milestone, view !== 'Observer' && milestone < 9);
      const { moves, turns, end } = await movements(page);
      expect([moves, turns], `${view} at ${milestone}`).toEqual(
        expected[view]?.[milestone] ?? [[], []],
      );
      expect(end).toBeLessThan(4_000);
    }
    await demo.press(view === 'Observer' ? 'Step 1: Offline' : 'Step 1');
    await demo.at(1, true);
  }
});

for (const view of VIEWS) {
  test(`what is painted never contradicts itself, for ${view}`, async ({ demo, page }) => {
    await demo.open();
    await freeze(demo);
    await demo.look(view);
    for (let milestone = 2; milestone <= 9; milestone++) {
      const before = await painted(page);
      await demo.press('Next');
      await demo.at(milestone);
      const { end } = await movements(page);
      // At the beginning the story and the summary are as they were.
      await seek(page, 0);
      const first = await painted(page);
      if (end > 0) {
        expect([first.title, first.body, first.summary], `start of ${milestone}`).toEqual([
          before.title,
          before.body,
          before.summary,
        ]);
      }
      for (let time = 0; time <= end + 40; time += 40) {
        await seek(page, time);
        const seen = await painted(page);
        expect(contradictions(seen), `${milestone} at ${time}: ${JSON.stringify(seen)}`).toEqual([]);
      }
      // In the end what is painted is what the page says.
      const last = await painted(page);
      expect(last.title).toBe(
        (await demo.panel.getByRole('heading').innerText()).replaceAll('\u00a0', ' '),
      );
      await page.clock.runFor(5_000);
      await expect.poll(() => movements(page)).toEqual(NOTHING);
      expect(await painted(page)).toEqual(last);
    }
  });
}

test('incomplete evidence is shown as the server had it, and then as complete', async ({
  demo,
  page,
}) => {
  await demo.open();
  await demo.goTo(8);
  await demo.look('Server');
  await freeze(demo);
  await demo.press('Next');
  await demo.at(9);
  // The server has no step numbers, so this is taken from the observer.
  const trace = (await demo.ask('/trace?perspective=observer')) as {
    events: { kind: string; step: number; scanner: string }[];
  };
  const first = trace.events.find(({ kind }) => kind === 'EVIDENCE_UPLOADED');
  const had = (await demo.ask(`/views/server?step=${first?.step ?? 0}`)) as {
    coverage: { complete: boolean; missing: string[] };
    admissions: { ticket: number; scanner: string }[];
  };
  expect(had.coverage).toEqual({ complete: false, missing: ['A', 'B', 'C', 'D', 'F'] });
  await seek(page, 600);
  const early = await painted(page);
  expect(early.title).toBe('Some journals are missing');
  for (const { ticket, scanner } of had.admissions) {
    expect(early.body).toContain(`${ticket} at ${scanner}`);
  }
  expect(early.body).not.toContain('145');
  expect(early.summary).toContain('1 reported so far');
  expect(early.summary).toContain('1 of 6 journals');
  expect(early.a).toContain('Unknown');
  // Long enough to be read: it is there for almost two seconds.
  await seek(page, 2_050);
  expect(await painted(page)).toEqual(early);
  await seek(page, 2_500);
  const late = await painted(page);
  expect(late.title).toBe('All journals are here');
  expect(late.body).toContain('the journals agree with each other');
  expect(late.summary).toContain('6 of 6 journals');
});

test('the pixels of the story and of the scanners change together', async ({ demo, page }) => {
  const areas = async () => {
    const box = async (of: Locator) => {
      const { x, y, width, height } = (await of.boundingBox()) ?? { x: 0, y: 0, width: 1, height: 1 };
      return { x, y, width, height };
    };
    const panel = await box(demo.panel);
    const status = async (name: 'A' | 'E') => {
      const { x, y, width } = await box(demo.scanner(name));
      return { x: x + 12, y: y + 108, width: width - 24, height: 42 };
    };
    return {
      story: { x: panel.x + 20, y: panel.y + 50, width: panel.width - 40, height: 170 },
      A: await status('A'),
      E: await status('E'),
    };
  };
  const shoot = async (of: Awaited<ReturnType<typeof areas>>) => ({
    story: (await page.screenshot({ clip: of.story })).toString('base64'),
    A: (await page.screenshot({ clip: of.A })).toString('base64'),
    E: (await page.screenshot({ clip: of.E })).toString('base64'),
  });
  /** The share of pixels that clearly differ. Text on a layer of its own is smoothed a little differently. */
  const difference = (one: string, two: string) =>
    page.evaluate(
      async (images) => {
        const [first, second] = await Promise.all(
          images.map(async (image) => {
            const bytes = Uint8Array.from(atob(image), (one) => one.charCodeAt(0));
            const bitmap = await createImageBitmap(new Blob([bytes], { type: 'image/png' }));
            const canvas = new OffscreenCanvas(bitmap.width, bitmap.height);
            const context = canvas.getContext('2d');
            context?.drawImage(bitmap, 0, 0);
            return context?.getImageData(0, 0, bitmap.width, bitmap.height).data ?? [];
          }),
        );
        let differing = 0;
        for (let i = 0; i < (first?.length ?? 0); i += 4) {
          if (Math.abs((first?.[i] ?? 0) - (second?.[i] ?? 0)) > 90) {
            differing++;
          }
        }
        return differing / ((first?.length ?? 4) / 4);
      },
      [one, two],
    );
  await demo.open();
  await demo.goTo(2);
  await freeze(demo);
  await page.clock.runFor(5_000);
  const areaOf = await areas();
  for (const [milestone, turn, scanner] of [
    [3, 1_120, 'A'],
    [4, 700, 'E'],
  ] as const) {
    const before = await shoot(areaOf);
    await demo.press('Next');
    await demo.at(milestone);
    const frames = [];
    for (const time of [0, turn / 2, turn - 10, turn + 310]) {
      await seek(page, time);
      frames.push(await shoot(areaOf));
    }
    await page.clock.runFor(5_000);
    await expect.poll(() => movements(page)).toEqual(NOTHING);
    const after = await shoot(areaOf);
    // The two pictures do differ, or the comparison would say nothing.
    expect(await difference(before.story, after.story)).toBeGreaterThan(0.01);
    expect(await difference(before[scanner], after[scanner])).toBeGreaterThan(0.01);
    for (const [index, frame] of frames.entries()) {
      const wanted = index < 3 ? before : after;
      for (const part of ['story', scanner] as const) {
        expect(
          await difference(frame[part], wanted[part]),
          `${part} at ${milestone}, frame ${index}`,
        ).toBeLessThan(0.002);
      }
    }
  }
  // Playwright adds a style of its own for each picture, and the content security policy refuses it in WebKit.
  const own = demo.complaints.filter((text) => !text.startsWith('Refused to apply a stylesheet'));
  demo.complaints.splice(0, Infinity, ...own);
});

test('for E, a receipt that is lost looks like one that arrives', async ({ demo, page }) => {
  await demo.open();
  await demo.goTo(9);
  await demo.look('Scanner E');
  const row = async (milestone: number) => {
    await demo.press(`Step ${milestone - 1}`);
    await demo.at(milestone - 1, true);
    await demo.press('Next');
    await demo.at(milestone, true);
    const all = [await movements(page)];
    const frames: unknown[] = [];
    for (const time of [0, 100, 200, 300, 419, 480, 600, 720]) {
      await seek(page, time);
      frames.push(await codeAt(page));
      frames.push(await demo.board.locator('[data-row=lower]').evaluate((line) => line.innerHTML));
    }
    return { all, frames };
  };
  await freeze(demo);
  const lost = await row(5);
  const arrived = await row(8);
  expect(lost.all[0]?.moves).toEqual(['0-420 leaving']);
  expect(lost).toEqual(arrived);
});

test('authority goes with the code, and never before it', async ({ demo, page }) => {
  await demo.open();
  await demo.goTo(2);
  await freeze(demo);
  for (const milestone of [3, 4, 5]) {
    await demo.press('Next');
    await demo.at(milestone);
    const { end } = await movements(page);
    for (let time = 0; time <= end; time += 60) {
      await seek(page, time);
      const { a, e } = await painted(page);
      const where = `${milestone} at ${time}: ${a} | ${e}`;
      const code = await codeAt(page);
      if (code !== null && milestone === 3) {
        expect(a, where).toContain('Lane active · Blue 02');
      }
      if (code !== null && milestone === 4) {
        expect(a, where).toContain('Locked for Blue 02');
        expect(e, where).toContain('Asked for Blue 02');
      }
      if (milestone === 5) {
        expect(a, where).toContain('Locked for Blue 02');
        expect(e, where).toContain('Lane active · Blue 02');
        expect(code ?? 0, where).toBeLessThan(0.51);
      }
    }
  }
});

test('green is painted only with an answer that was written down', async ({ demo, page }) => {
  const green = () =>
    page.evaluate(() =>
      [...document.querySelectorAll('[data-tint] li')]
        .filter((row) => {
          const answer = row.querySelector(':scope > [data-line]');
          return (
            answer !== null &&
            Number(getComputedStyle(answer).opacity) > 0 &&
            getComputedStyle(answer).color === 'rgb(126, 225, 178)'
          );
        })
        .map((row) => row.textContent),
    );
  await demo.open();
  await freeze(demo);
  await demo.goTo(2);
  await seek(page, 200);
  expect(await green()).toEqual([]);
  expect((await painted(page)).a).toContain('145');
  await seek(page, 500);
  expect(await green()).toEqual(['145 admitted']);
  await demo.goTo(7);
  await seek(page, 500);
  expect(await green()).toEqual([]);
  await seek(page, 3_200);
  expect(await green()).toEqual(['146 admitted']);
});

test('the text of the page is true at every moment of a movement', async ({ demo, page }) => {
  // The buttons say what they do at this moment, and are looked at by themselves.
  const text = () =>
    page.locator('#root').evaluate((root) => {
      const copy = root.cloneNode(true) as HTMLElement;
      copy.querySelector('[class*=_actions_]')?.remove();
      return copy.textContent;
    });
  await demo.open();
  await demo.goTo(2);
  await freeze(demo);
  for (const milestone of [3, 4, 5, 6, 7, 8, 9]) {
    await demo.press('Next');
    await demo.at(milestone);
    const seen = new Set<string | null>();
    for (const time of [0, 300, 700, 1_300, 2_500, 3_300]) {
      await seek(page, time);
      seen.add(await text());
    }
    await page.clock.runFor(5_000);
    await expect.poll(() => movements(page)).toEqual(NOTHING);
    seen.add(await text());
    expect(seen.size, `different texts at ${milestone}`).toBe(1);
  }
});

test('nothing plays again after another perspective, going back or a refresh', async ({
  demo,
  page,
}) => {
  await demo.open();
  await demo.goTo(4);
  await freeze(demo);
  await demo.goTo(5);
  expect((await movements(page)).turns).not.toEqual([]);
  for (let i = 0; i < 10; i++) {
    await demo.look('Scanner A');
    expect(await movements(page)).toEqual(NOTHING);
    await demo.look('Observer');
    expect(await movements(page)).toEqual(NOTHING);
    expect(contradictions(await painted(page))).toEqual([]);
  }
  await demo.press('Back');
  await demo.at(4, true);
  expect(await movements(page)).toEqual(NOTHING);
  await demo.press('Step 5: Receipt lost');
  await demo.at(5);
  await page.reload();
  await demo.at(5);
  expect(await movements(page)).toEqual(NOTHING);
});

test('can be interrupted at any time', async ({ demo, page }) => {
  await demo.open();
  await demo.goTo(2);
  await freeze(demo);
  // Going on at once: the next milestone replaces the movement of the last one.
  await demo.goTo(3);
  await demo.goTo(4);
  expect((await movements(page)).moves).toEqual(['0-700 whole']);
  await seek(page, 100);
  expect(contradictions(await painted(page))).toEqual([]);
  await expect(demo.scanner('E')).toContainText('Lane active · Blue 02');
  // A button completes the picture at once. It takes no step, and does not decide anything.
  await demo.goTo(5);
  await demo.press('Show the result');
  expect(await movements(page)).toEqual(NOTHING);
  await expect(demo.panel).toContainText('Should A reopen Blue 02?');
  await expect(demo.panel).not.toContainText('Right.');
  await demo.press('Keep A locked for Blue 02');
  await expect(demo.panel).toContainText('Right.');
  // Going back, or somewhere else, ends it.
  await demo.press('Back');
  await demo.at(4, true);
  expect(await movements(page)).toEqual(NOTHING);
  // So does a new run, as often as one likes.
  for (let i = 0; i < 5; i++) {
    await demo.press('Restart');
    await demo.at(1);
    expect(await movements(page)).toEqual(NOTHING);
    await demo.goTo(3);
    expect((await movements(page)).turns).not.toEqual([]);
  }
  expect(await demo.ask('')).toMatchObject({ milestone: 3 });
});

test('waits for the server, and never moves for an answer that is too late', async ({
  demo,
  page,
}) => {
  const hold = async () => {
    let release: () => void = () => undefined;
    const held = new Promise<void>((resolve) => (release = resolve));
    await page.route(
      '**/guide/advance',
      async (route) => {
        const response = await route.fetch();
        await held;
        await route.fulfill({ response });
      },
      { times: 1 },
    );
    return () => {
      release();
    };
  };
  await demo.open();
  await demo.goTo(3);
  await freeze(demo);
  await expect.poll(() => movements(page)).toEqual(NOTHING);

  // Somewhere else by the time the answer comes: it is recorded, and nothing moves.
  let release = await hold();
  await demo.press('Next');
  await expect(demo.button('Show the code to E')).toHaveAttribute('aria-disabled', 'true');
  expect(await movements(page)).toEqual(NOTHING);
  await expect(demo.scanner('E')).not.toContainText('Lane active');
  await demo.press('Step 1: Offline');
  release();
  await expect(demo.button('Step 4: Delivered')).toHaveAttribute('aria-disabled', 'false');
  await demo.at(1, true);
  expect(await movements(page)).toEqual(NOTHING);

  // With another perspective by then, it goes on there, with what can be seen from there.
  await demo.press('Step 4: Delivered');
  await demo.at(4);
  release = await hold();
  await demo.press('Next');
  await demo.look('Scanner E');
  release();
  await demo.at(5);
  expect(await movements(page)).toEqual({ moves: ['0-420 leaving'], turns: [420], end: 720 });
});

test('says the same without any movement', async ({ demo, page }) => {
  const words = async () => (await demo.board.innerText()).replace(/\s+/g, ' ');
  await demo.open();
  await demo.goTo(2);
  const moving: string[] = [];
  for (const milestone of [3, 4, 5, 6, 7, 8, 9]) {
    await demo.goTo(milestone);
    await page.clock.runFor(5_000);
    await expect.poll(() => movements(page)).toEqual(NOTHING);
    moving.push(await words());
  }
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await demo.press('Restart');
  await demo.at(1);
  await demo.goTo(2);
  await freeze(demo);
  const still: string[] = [];
  for (const milestone of [3, 4, 5, 6, 7, 8, 9]) {
    await demo.goTo(milestone);
    expect(await movements(page)).toEqual(NOTHING);
    expect(contradictions(await painted(page))).toEqual([]);
    still.push(await words());
  }
  expect(still).toEqual(moving);
  // The wish is respected at once, also in the middle of a movement.
  await page.emulateMedia({ reducedMotion: 'no-preference' });
  await demo.press('Back');
  await demo.press('Back');
  await demo.at(7, true);
  await demo.press('Next');
  await demo.at(8, true);
  expect((await movements(page)).turns).not.toEqual([]);
  await page.emulateMedia({ reducedMotion: 'reduce' });
  expect(await movements(page)).toEqual(NOTHING);
  await expect(demo.scanner('A')).toContainText('Receipt saved');
});

test('gives nothing away in the middle of a movement', async ({ demo, page }) => {
  const source = () => page.locator('#root').evaluate((root) => root.innerHTML);
  await demo.open();
  await demo.goTo(8);
  await freeze(demo);
  for (const [view, secret] of [
    ['Scanner A', /lost|delivered|86%|dropped|whole/i],
    ['Scanner E', /lost|delivered|2% sim|dropped|whole|no receipt/i],
    ['Server', /lost|delivered|locked|dropped|data-way|\b0 used/i],
  ] as const) {
    await demo.look(view);
    await demo.press('Step 2');
    for (const milestone of [3, 4, 5, 6, 7, 8]) {
      await demo.press('Next');
      await demo.at(milestone, milestone < 8);
      await seek(page, 200);
      // The dialog tells everybody the same, and is not part of any perspective.
      expect((await source()).replace(/<dialog.*<\/dialog>/s, ''), view).not.toMatch(secret);
    }
  }
});

/** What the page had done by a frame, and how far the movement was, or null if nothing moved. */
interface Frame {
  readonly now: number;
  readonly time: number | null;
  /** How long everything that moves is meant to take. */
  readonly planned: number;
  readonly commits: number;
  /** When the last of them was. */
  readonly committed: number;
  readonly shift: number;
  readonly notices: number;
}

test('does nothing on the page while something moves', async ({ demo, page }) => {
  await page.addInitScript(() => {
    const counts = { commits: 0, committed: 0, shift: 0, notices: 0 };
    let isSaid = false;
    Object.assign(window, {
      counts,
      __REACT_DEVTOOLS_GLOBAL_HOOK__: {
        renderers: new Map(),
        supportsFiber: true,
        inject: () => 1,
        onScheduleFiberRoot: () => undefined,
        onCommitFiberUnmount: () => undefined,
        onPostCommitFiberRoot: () => undefined,
        onCommitFiberRoot: () => {
          counts.commits++;
          counts.committed = performance.now();
          // After 400 ms without an answer the page says that it is still asking.
          const says = document.querySelector('[data-panel] p')?.textContent === 'Asking the simulator';
          counts.notices += says && !isSaid ? 1 : 0;
          isSaid = says;
        },
      },
    });
    if (PerformanceObserver.supportedEntryTypes.includes('layout-shift')) {
      new PerformanceObserver((list) => {
        list.getEntries().forEach((entry) => {
          counts.shift += (entry as PerformanceEntry & { value: number }).value;
        });
      }).observe({ type: 'layout-shift' });
    }
  });
  await demo.open();
  await demo.goTo(3);
  // Every frame is written down in the page, with the time of the movement itself. However slow the computer
  // is, nobody has to guess from outside when it is in the middle, or when it is over.
  await page.evaluate(() => {
    const frames: Frame[] = [];
    const { counts } = window as unknown as { counts: Omit<Frame, 'now' | 'time' | 'planned'> };
    Object.assign(window, { frames });
    // The press itself, before the page has done anything about it.
    addEventListener(
      'click',
      () => {
        Object.assign(window, { pressed: { now: performance.now(), time: null, planned: 0, ...counts } });
      },
      { capture: true, once: true },
    );
    const look = (now: number) => {
      const all = document.getAnimations().filter((one) => one instanceof CSSAnimation);
      frames.push({
        now,
        time: all.length === 0 ? null : Math.max(...all.map(({ currentTime }) => Number(currentTime))),
        planned: Math.max(0, ...all.map(({ effect }) => Number(effect?.getComputedTiming().endTime))),
        ...counts,
      });
      requestAnimationFrame(look);
    };
    requestAnimationFrame(look);
  });
  /** Until nothing has moved, and the page has done nothing, for half a second. */
  const rest = (since: 'start' | 'press') =>
    page.waitForFunction((from) => {
      const { frames, pressed } = window as unknown as { frames: Frame[]; pressed?: Frame };
      const now = frames.at(-1);
      const quiet = frames.filter((one) => one.now >= (now?.now ?? 0) - 500);
      return (
        now !== undefined &&
        now.now - (frames[0]?.now ?? now.now) > 500 &&
        quiet.every(({ time, commits }) => time === null && commits === now.commits) &&
        (from === 'start' || frames.some((one) => one.now > (pressed?.now ?? Infinity) && one.time !== null))
      );
    }, since);
  await rest('start');
  await demo.press('Next');
  await demo.at(4);
  await rest('press');
  const { frames, pressed } = await page.evaluate(() => {
    const { frames, pressed } = window as unknown as { frames: Frame[]; pressed: Frame };
    return { frames, pressed };
  });
  const first = frames.findIndex(({ now, time }) => now > pressed.now && time !== null);
  const end = frames.findLastIndex(({ time }) => time !== null) + 1;
  const started = frames[first];
  expect(started, 'something moved').toBeDefined();
  // Showing a milestone takes three passes: at work, answered, shown. The notice that the server is slow is one more.
  const notices = (started?.notices ?? 0) - pressed.notices;
  expect((started?.commits ?? 0) - pressed.commits - notices).toBeLessThanOrEqual(3);
  // After that nothing happens on the page until the movement is over. Whatever happened in a frame that a slow
  // computer has left out would still be in the numbers of the next one.
  const taken = frames.findIndex(({ commits }, at) => at > first && commits !== started?.commits);
  expect(taken, 'the last pass comes after the movement').toBeGreaterThanOrEqual(end);
  expect(started?.planned, 'it is a movement of some length').toBeGreaterThanOrEqual(1_000);
  const lasted = (frames[taken]?.committed ?? 0) - (started?.committed ?? 0);
  expect(lasted, 'and nothing cuts it short').toBeGreaterThanOrEqual(started?.planned ?? Infinity);
  // The browser reports what the new texts have shifted a little later.
  const still = frames.slice(first, taken).filter(({ time }) => time === null || time >= 200);
  const shifted = still[0]?.shift ?? started?.shift ?? 0;
  expect(still.filter(({ shift }) => shift !== shifted)).toEqual([]);
  // One more pass takes the movement away. Only the words in the button are others then, and it is where it was.
  const over = frames.slice(taken).filter(({ now }) => now <= (frames[taken]?.now ?? 0) + 100);
  expect(over.filter(({ commits }) => commits !== (started?.commits ?? 0) + 1)).toEqual([]);
  expect((over.at(-1)?.shift ?? 0) - shifted).toBeLessThan(0.0005);
});

for (const width of [1440, 1280, 1024, 768, 390, 320]) {
  test(`the code stays on its line at ${width}`, async ({ demo, page }) => {
    await page.setViewportSize({ width, height: 844 });
    await demo.open();
    await demo.goTo(2);
    await freeze(demo);
    const button = demo.panel.getByRole('button').first();
    const tops: number[] = [];
    for (const [milestone, end] of [
      [3, 700],
      [4, 700],
      [5, 420],
    ] as const) {
      await demo.goTo(milestone);
      tops.push((await button.boundingBox())?.y ?? 0);
      await seek(page, 40);
      expect(await codeAt(page)).toBeLessThan(0.1);
      await seek(page, end - 1);
      expect(await codeAt(page)).toBeCloseTo(milestone === 5 ? 0.5 : 0.98, 1);
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth),
      ).toBe(false);
    }
    if (width > 360) {
      // On the narrowest pages the question has its two buttons one below the other.
      expect(Math.max(...tops) - Math.min(...tops)).toBeLessThanOrEqual(width > 920 ? 60 : 4);
    }
  });
}

const AFTERWARDS: Record<number, readonly string[]> = {
  2: ['Hand over Blue 02'],
  3: ['Show the code to E'],
  4: ['Lose the receipt'],
  5: ['Keep A locked for Blue 02', 'What if I reopen A?'],
  6: ['Scan 146 at both'],
  7: ['Show the receipt again'],
  8: ['Reconnect and upload'],
  9: ['Start a new run'],
};

test('no button tells of something before it can be seen', async ({ demo, page }) => {
  const buttons = () => demo.panel.getByRole('button').allInnerTexts();
  await demo.open();
  await freeze(demo);
  for (let milestone = 2; milestone <= 9; milestone++) {
    await demo.press('Next');
    await demo.at(milestone);
    const { end } = await movements(page);
    expect(end).toBeGreaterThan(0);
    const place = await demo.panel.getByRole('button').first().boundingBox();
    // Up to the last moment of the movement, in what is seen and in what is read out.
    await page.clock.runFor(end - 1);
    expect(await buttons(), `during ${milestone}`).toEqual(['Show the result']);
    await expect(demo.replay.locator('[aria-current=step]')).toHaveAttribute('data-presenting', 'true');
    await page.clock.runFor(200);
    const now = (await buttons()).map((text) => text.replaceAll('\u00a0', ' ').trim());
    expect(now, `after ${milestone}`).toEqual(AFTERWARDS[milestone]);
    await expect(demo.replay.locator('[aria-current=step]')).toHaveAttribute('data-presenting', 'false');
    // It is the same button in the same place.
    expect(await demo.panel.getByRole('button').first().boundingBox()).toEqual(place);
  }
});

test('the main button never traps anybody', async ({ demo, page }) => {
  await demo.open();
  await freeze(demo);
  await demo.button('Scan ticket 145').focus();
  // Enter goes on, and once more shows the result. Focus stays where it is.
  for (let milestone = 2; milestone <= 5; milestone++) {
    await page.keyboard.press('Enter');
    await demo.at(milestone);
    await expect(demo.button('Show the result')).toBeFocused();
    await page.keyboard.press('Enter');
    await expect(await demo.steady(AFTERWARDS[milestone]?.[0] ?? '')).toBeFocused();
    await expect(demo.button('Show the result')).toHaveCount(0);
    expect((await movements(page)).moves).toEqual([]);
    expect(contradictions(await painted(page))).toEqual([]);
  }
  expect(demo.advanced()).toBe(5);
  // And going on does not have to wait for any of it.
  await demo.goTo(6);
  await demo.goTo(7);
  await demo.goTo(8);
  expect(demo.advanced()).toBe(8);
});

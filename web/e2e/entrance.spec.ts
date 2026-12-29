import AxeBuilder from '@axe-core/playwright';
import type { Page } from '@playwright/test';
import type { Demo } from './page.ts';
import { expect, test } from './board.ts';

interface View {
  groups: {
    label: string;
    availability: string;
    holder: string | null;
    movesLeft: number;
    admittedTickets: number[];
  }[];
  totals: { admitted: number; duplicateAdmissions: number };
  assessment: { safety: string; stopped: string[] };
}

/** The whole entrance as a visitor uses it. */
class Entrance {
  constructor(
    readonly demo: Demo,
    readonly page: Page,
  ) {}

  readonly region = () => this.page.getByRole('region', { name: 'Whole entrance' });
  readonly said = () => this.region().getByRole('status');
  readonly what = () => this.page.getByRole('combobox', { name: 'Hold out' });
  readonly card = (name: string) =>
    this.page.getByRole('region', { name: `Scanner ${name}`, exact: true });

  async open(): Promise<void> {
    await this.page.goto('/#entrance');
    await this.ready();
  }

  async ready(): Promise<void> {
    await expect(this.what()).toBeVisible();
    await expect(this.region()).toHaveAttribute('aria-busy', 'false');
    await expect(this.region()).toHaveAttribute('data-settling', 'false');
  }

  async press(name: string | RegExp, then?: string): Promise<void> {
    await this.ready();
    await this.demo.press(this.region().getByRole('button', { name, exact: typeof name === 'string' }));
    if (then !== undefined) {
      await expect(this.said()).toContainText(then);
    }
  }

  async show(item: string, scanner: string, then: string, ticket?: number): Promise<void> {
    await this.ready();
    await this.what().selectOption({ label: item });
    if (ticket !== undefined) {
      await this.page.getByRole('spinbutton', { name: 'Number' }).fill(String(ticket));
    }
    await this.demo.press(this.card(scanner).getByRole('button'));
    await expect(this.said()).toContainText(then);
  }

  readonly scan = (ticket: number, scanner: string, then: string) =>
    this.show('A ticket', scanner, then, ticket);

  async ask(lane: string, asker: string, holder: string, then: string): Promise<void> {
    await this.press(new RegExp(`^${lane}`));
    await this.press('Handover');
    await this.page.getByRole('combobox', { name: 'Who asks' }).selectOption(asker);
    await this.page.getByRole('combobox', { name: 'Whom' }).selectOption(holder);
    await this.press(`Ask for ${lane}`, then);
  }

  async release(lane: string, to: string): Promise<void> {
    await this.press('Handover');
    await this.press(`Release ${lane} to ${to}`);
    const dialog = this.page.getByRole('dialog', { name: `Release ${lane} to ${to}?` });
    await this.demo.press(dialog.getByRole('button', { name: `Release ${lane}` }));
  }

  /** A whole handover. */
  async handOver(lane: string, from: string, to: string): Promise<void> {
    await this.ask(lane, to, from, `${to} asks for ${lane}.`);
    await this.show(`Request ${to} → ${from}, ${lane}`, from, `${from} has read the request.`);
    await this.release(lane, to);
    await this.show(`Handover code ${from} → ${to}, ${lane}`, to, `${to} took over ${lane}.`);
    await this.show(`Receipt ${to} → ${from}, ${lane}`, from, `${from} has the receipt.`);
  }

  async view(): Promise<View> {
    return (await this.demo.ask('/views/observer', 'sandbox')) as View;
  }

  async lane(label: string) {
    return (await this.view()).groups.find((group) => group.label === label);
  }
}

test('has all six scanners, every lane and any ticket', async ({ demo, page }) => {
  const entrance = new Entrance(demo, page);
  await entrance.open();
  await expect(entrance.said()).toContainText('Choose what to hold out, and tap a scanner.');
  for (const [ticket, scanner, lane] of [
    [1, 'A', 'Blue 01'],
    [125, 'A', 'Blue 01'],
    [126, 'A', 'Blue 02'],
    [300, 'B', 'Blue 03'],
    [625, 'C', 'Blue 05'],
    [1000, 'D', 'Blue 08'],
  ] as const) {
    await entrance.scan(ticket, scanner, `${ticket} admitted at ${scanner}.`);
    expect((await entrance.lane(lane))?.admittedTickets).toContain(ticket);
  }
  await entrance.scan(1000, 'A', 'A refused 1000.');
  await entrance.scan(1000, 'F', 'F refused 1000.');
  await entrance.scan(1000, 'D', '1000 was already used.');
  // A number that no ticket has is not sent at all.
  await page.getByRole('spinbutton', { name: 'Number' }).fill('1001');
  await expect(entrance.region()).toContainText('Tickets go from 1 to 1000.');
  await expect(entrance.card('A').getByRole('button')).toHaveAttribute('aria-disabled', 'true');
  expect((await entrance.view()).totals).toMatchObject({ admitted: 6, duplicateAdmissions: 0 });
});

test('hands any lane over twice, and says why there is no third time', async ({ demo, page }) => {
  test.slow();
  const entrance = new Entrance(demo, page);
  await entrance.open();
  await entrance.scan(700, 'C', '700 admitted at C.');
  await entrance.handOver('Blue 06', 'C', 'E');
  await entrance.handOver('Blue 06', 'E', 'F');
  expect(await entrance.lane('Blue 06')).toMatchObject({ holder: 'F', movesLeft: 0 });
  await expect(entrance.region()).toContainText('No handover left');
  await expect(entrance.region()).toContainText('handed over twice, and cannot go any further');
  await entrance.ask('Blue 06', 'E', 'F', 'E cannot ask for Blue 06.');
  await expect(entrance.said()).toContainText('a lane never comes back');
  await entrance.ask('Blue 06', 'B', 'F', 'B cannot ask for Blue 06.');
  await expect(entrance.said()).toContainText('Only a spare can ask');
  await entrance.scan(700, 'F', '700 was already used.');
  await entrance.scan(701, 'F', '701 admitted at F.');
});

test('two spares that want the same lane do not both get it', async ({ demo, page }) => {
  const entrance = new Entrance(demo, page);
  await entrance.open();
  await entrance.ask('Blue 03', 'E', 'B', 'E asks for Blue 03.');
  await entrance.ask('Blue 03', 'F', 'B', 'F asks for Blue 03.');
  await entrance.show('Request E → B, Blue 03', 'B', 'B has read the request.');
  await entrance.show('Request F → B, Blue 03', 'B', 'B has read the request.');
  await entrance.release('Blue 03', 'F');
  await expect(entrance.said()).toContainText('B released Blue 03.');
  await entrance.press('Release Blue 03 to E');
  await demo.press(
    page.getByRole('dialog', { name: 'Release Blue 03 to E?' }).getByRole('button', { name: 'Release Blue 03' }),
  );
  await expect(entrance.said()).toContainText('B did not release Blue 03.');
  await entrance.show('Handover code B → F, Blue 03', 'E', 'E refused the handover code.');
  await entrance.show('Handover code B → F, Blue 03', 'F', 'F took over Blue 03.');
  expect(await entrance.lane('Blue 03')).toMatchObject({ holder: 'F', availability: 'AVAILABLE' });
});

test('shows which lanes have stopped, and that the others go on', async ({ demo, page }) => {
  const entrance = new Entrance(demo, page);
  await entrance.open();
  await entrance.press('Scanners');
  await page.getByRole('combobox', { name: 'Scanner' }).selectOption('C');
  await entrance.press('Lose for good', 'C is lost for good.');
  await expect(entrance.region()).toContainText('C is lost for good. Nothing more can be done with it.');
  await expect(entrance.card('C').getByRole('button')).toHaveCount(0);
  for (const lane of ['Blue 05', 'Blue 06']) {
    await expect(entrance.region().getByRole('button', { name: `${lane} stopped` })).toBeVisible();
  }
  await expect(entrance.region()).toContainText('Blue 05 and Blue 06 stopped for good');
  await expect(entrance.region()).toContainText('No ticket admitted twice');
  await entrance.press(/^Blue 05/);
  await expect(entrance.region()).toContainText('send its tickets to a supervisor');
  await entrance.scan(800, 'D', '800 admitted at D.');
  expect((await entrance.view()).assessment).toMatchObject({
    safety: 'NO_VIOLATION_SEEN',
    stopped: ['Blue 05', 'Blue 06'],
  });
});

test('scanners can finish and send their journals, and the server sees what is missing', async ({ demo, page }) => {
  const entrance = new Entrance(demo, page);
  await entrance.open();
  await entrance.scan(251, 'B', '251 admitted at B.');
  await entrance.press('Scanners');
  await page.getByRole('combobox', { name: 'Scanner' }).selectOption('B');
  await entrance.press('Finish the event', 'B finished the event.');
  await expect(entrance.card('B')).toContainText('Finished');
  await entrance.press('Send its journal', 'B sent its journal to the server.');
  await entrance.scan(252, 'B', 'B refused 252.');
  await expect(entrance.said()).toContainText('has finished the event');
  await demo.press('Inspect');
  const dialog = page.getByRole('dialog');
  await demo.press(dialog.getByRole('button', { name: 'Server', exact: true }));
  await expect(dialog).toContainText('It has 1 of 6 journals');
  await expect(dialog).toContainText('It cannot say yet whether everything adds up.');
});

test('every forgery is refused by the real engine, in words', async ({ demo, page }) => {
  test.slow();
  const entrance = new Entrance(demo, page);
  await entrance.open();
  await entrance.scan(145, 'A', '145 admitted at A.');
  await entrance.ask('Blue 02', 'E', 'A', 'E asks for Blue 02.');
  await entrance.show('Request E → A, Blue 02', 'A', 'A has read the request.');
  await entrance.release('Blue 02', 'E');
  await expect(entrance.said()).toContainText('A released Blue 02.');
  const before = await entrance.view();
  for (const [item, scanner, why] of [
    ['Ticket with a changed number', 'A', 'The signature does not belong to what it says.'],
    ['Homemade ticket', 'A', 'not signed by the organizer'],
    ['Ticket of another event', 'A', 'It belongs to another event.'],
    ['Half a ticket', 'A', 'It is incomplete.'],
    ['Request in another spare’s name', 'A', 'The signature does not belong to what it says.'],
    ['Request of an unknown device', 'A', 'It names a device that was never enrolled.'],
    ['Request of an ordinary scanner', 'A', 'a scanner that is not a spare'],
    ['Request of another event', 'A', 'It belongs to another event.'],
    ['Handover code with other used tickets', 'E', 'The signature does not belong to what it says.'],
    ['Handover code signed by another scanner', 'E', 'The signature does not belong to what it says.'],
    ['Handover code that nobody asked for', 'E', 'It does not answer the request'],
    ['Handover code without its history', 'E', 'It does not come from the scanner that had the lane.'],
    ['Handover code of another event', 'E', 'It belongs to another event.'],
    ['Ticket instead of a handover code', 'E', 'It is another kind of record.'],
    ['Receipt signed by another scanner', 'A', 'The signature does not belong to what it says.'],
    ['Receipt for a handover that never was', 'A', 'It confirms a handover that this scanner never made.'],
    ['Receipt of another event', 'A', 'It belongs to another event.'],
  ] as const) {
    await entrance.show(item, scanner, `${scanner} refused it: ${item.charAt(0).toLowerCase()}${item.slice(1)}.`);
    await expect(entrance.said()).toContainText(why);
    await expect(entrance.said()).toContainText('Nothing changed.');
  }
  const after = await entrance.view();
  expect(after.groups).toEqual(before.groups);
  expect(after.assessment).toEqual(before.assessment);
  // The genuine code still works.
  await entrance.show('Handover code A → E, Blue 02', 'E', 'E took over Blue 02.');
  // One that contradicts it is not something to play with.
  await entrance.show('Handover code that nobody asked for', 'E', 'That is not possible');
  await expect(entrance.said()).toContainText('recorded demonstrations');
  demo.complaints.length = 0; // An impossible action is a 409.
});

test('is the same run as on the board, and leaves the story alone', async ({ board, demo, page }) => {
  await board.open();
  await expect(page.getByRole('link', { name: 'Whole entrance' })).toHaveCount(0);
  await board.next();
  const run = await demo.run('sandbox');
  await page.getByRole('main').getByRole('link', { name: 'Whole entrance' }).press('Enter');
  const entrance = new Entrance(demo, page);
  await entrance.ready();
  await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
  await expect(entrance.card('A')).toContainText('1 used · 124 left');
  await entrance.scan(146, 'A', '146 admitted at A.');
  await page.getByRole('main').getByRole('link', { name: 'Back to the board' }).press('Enter');
  await expect(demo.scanner('A')).toContainText('2 used · 123 left');
  expect(await demo.run('sandbox')).toBe(run);
  expect(await demo.ask('')).toMatchObject({ mode: 'GUIDED', milestone: 1 });
  expect(demo.created()).toBe(2);
});

test('works with the keyboard alone, and looks back', async ({ demo, page }) => {
  const entrance = new Entrance(demo, page);
  await entrance.open();
  await entrance.what().focus();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('spinbutton', { name: 'Number' })).toBeFocused();
  await page.keyboard.press('ControlOrMeta+a');
  await page.keyboard.type('300');
  await entrance.ready();
  await entrance.card('B').getByRole('button').focus();
  await page.keyboard.press('Enter');
  await expect(entrance.said()).toContainText('300 admitted at B.');
  await entrance.scan(301, 'B', '301 admitted at B.');
  await page.getByRole('slider').focus();
  await page.keyboard.press('ArrowLeft');
  await expect(page.getByText('Past 1/2')).toBeVisible();
  await expect(entrance.card('B').getByRole('button')).toHaveCount(0);
  await entrance.ready();
  await demo.press('Continue from here');
  await expect(page.getByText('Now 1/1')).toBeVisible();
  expect((await entrance.view()).totals.admitted).toBe(1);
});

for (const [width, height] of [
  [320, 568],
  [390, 844],
  [768, 1024],
  [1024, 768],
  [1440, 900],
  [640, 400],
] as const) {
  test(`fits ${width} by ${height}, without accessibility violations`, async ({ demo, page }) => {
    await page.setViewportSize({ width, height });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    const entrance = new Entrance(demo, page);
    const check = async (where: string) => {
      const wrong = await page.evaluate(() => {
        const all = [...document.querySelectorAll<HTMLElement>('header *, main *')].filter(
          (one) => one.closest('.visually-hidden, dialog, option, optgroup') === null,
        );
        const name = (one: Element) => one.outerHTML.slice(0, 90);
        return {
          wide: document.documentElement.scrollWidth > innerWidth,
          outside: all.filter((one) => one.getBoundingClientRect().right > innerWidth + 0.5).map(name),
          cut: all
            .filter((one) => one.matches('p, button, h1, h2, dd') && one.scrollWidth > one.clientWidth + 1)
            .map(name),
          small: all
            .filter((one) => one.matches('button, a, input, select'))
            .filter((one) => one.getBoundingClientRect().width < 44 || one.getBoundingClientRect().height < 44)
            .map(name),
        };
      });
      expect(wrong, where).toEqual({ wide: false, outside: [], cut: [], small: [] });
      const { violations } = await new AxeBuilder({ page }).analyze();
      expect(violations.map(({ id, nodes }) => [where, id, nodes.map(({ html }) => html)])).toEqual([]);
    };
    await entrance.open();
    await check('start');
    await entrance.ask('Blue 02', 'E', 'A', 'E asks for Blue 02.');
    await entrance.show('Request E → A, Blue 02', 'A', 'A has read the request.');
    await check('handover');
    await entrance.press('Codes');
    await check('codes');
    await entrance.press('Scanners');
    await entrance.press('Lose for good', 'A is lost for good.');
    await check('stopped');
  });
}

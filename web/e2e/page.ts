import { type Locator, type Page, type Request, test as base, expect } from '@playwright/test';

export const MILESTONES = [
  'Offline',
  'First scan',
  'In transit',
  'Delivered',
  'Receipt lost',
  'Copy refused',
  'Retry',
  'Confirmed',
  'Synced',
];

/** The guided run, or the one that the visitor's own scans have made. */
export type Kind = 'run' | 'sandbox';

/** The page as a visitor uses it, with a record of what it asked the server for. */
export class Demo {
  readonly posts: string[] = [];
  /** What the browser complained about. A test that causes failures on purpose empties it. */
  readonly complaints: string[] = [];

  constructor(
    readonly page: Page,
    private readonly mouse: boolean,
  ) {
    this.board = page.getByRole('region', { name: 'Handover view' });
    this.panel = page.getByRole('region', { name: 'What is happening' });
    this.replay = page.getByRole('region', { name: 'Event replay' });
    page.on('request', (request: Request) => {
      if (request.method() === 'POST') {
        this.posts.push(new URL(request.url()).pathname.replace(/runs\/[^/]+/, 'runs/RUN'));
      }
    });
    page.on('console', (message) => {
      if (['error', 'warning'].includes(message.type())) {
        this.complaints.push(message.text());
      }
    });
    page.on('pageerror', (error) => this.complaints.push(error.message));
    page.on('requestfailed', (request) =>
      this.complaints.push(`${request.method()} ${request.url()}: ${request.failure()?.errorText}`),
    );
  }

  readonly created = () => this.posts.filter((path) => path.endsWith('/runs')).length;
  readonly advanced = () => this.posts.filter((path) => path.endsWith('/advance')).length;

  readonly button = (name: string | RegExp) =>
    this.page.getByRole('button', { name, exact: typeof name === 'string' });
  readonly scanner = (name: 'A' | 'E' | 'F') =>
    this.page.getByRole('region', { name: `Scanner ${name}`, exact: true });
  readonly board: Locator;
  readonly panel: Locator;
  readonly replay: Locator;

  /** Whether the test moves the clock of the page. */
  private frozen = false;

  /** Stops the page's own timers. From here on the test says when time passes. */
  async stopClock(): Promise<void> {
    this.frozen = true;
    await this.page.clock.pauseAt(new Date(Date.now() + 3_600_000));
  }

  /** Waits until the main button takes a press, for tests that use the keyboard themselves. */
  async steady(name: string): Promise<Locator> {
    const target = this.button(name);
    await expect(target).toBeVisible();
    if (this.frozen) {
      await this.page.clock.runFor(400);
    }
    await expect(target).toHaveAttribute('data-fresh', 'false');
    return target;
  }

  /** Uses a button, with the mouse where that can be tested. */
  async press(button: string | RegExp | Locator): Promise<void> {
    const target =
      typeof button === 'string' || button instanceof RegExp ? this.button(button) : button;
    // A button that has just become another one waits for a moment. People are never that quick.
    if ((await target.getAttribute('data-fresh')) === 'true') {
      if (this.frozen) {
        await this.page.clock.runFor(400);
      }
      await expect(target).toHaveAttribute('data-fresh', 'false');
    }
    await (this.mouse ? target.click() : target.press('Enter'));
  }

  /** Chooses a radio button in the same way. */
  async choose(name: string): Promise<void> {
    const radio = this.page.getByRole('radio', { name });
    if (this.mouse) {
      await radio.check({ force: true });
    } else {
      await radio.focus();
      await this.page.keyboard.press('Space');
    }
    await expect(radio).toBeChecked();
  }

  /** Opens the guided story. */
  async open(): Promise<void> {
    await this.page.goto('/#story');
    await this.at(1);
  }

  async at(milestone: number, recorded = false): Promise<void> {
    await expect(this.replay.locator('[aria-current=step]')).toHaveAccessibleName(
      new RegExp(`^Step ${milestone}\\b`),
      { timeout: 10_000 },
    );
    await expect(
      this.replay.getByText(`${milestone} of 9${recorded ? ' · recorded' : ''}`),
    ).toBeVisible();
  }

  async goTo(milestone: number): Promise<void> {
    const now = Number((await this.replay.getByText(/ of 9/).innerText()).split(' ')[1]);
    for (let next = now + 1; next <= milestone; next++) {
      await this.press('Next');
      await this.at(next);
    }
  }

  async look(perspective: 'Observer' | 'Scanner A' | 'Scanner E' | 'Server'): Promise<void> {
    await this.press(perspective);
    await expect(this.button(perspective)).toHaveAttribute('aria-pressed', 'true');
  }

  /** Removes the runs of this test, so that no simulator fills up with them. */
  async leave(): Promise<void> {
    for (const run of [
      await this.run().catch(() => ''),
      await this.run('sandbox').catch(() => ''),
    ]) {
      if (run === '') {
        continue;
      }
      const response = await this.page.context().request.delete(`/v1/demo/runs/${run}`);
      // It may be gone already, if that was the test.
      expect([204, 404, 410]).toContain(response.status());
    }
  }

  /** Asks the server itself, with this browser's session. */
  async ask(path: string, of: Kind = 'run'): Promise<unknown> {
    const run = await this.run(of);
    return this.page.evaluate(
      async (url) => (await fetch(url)).json() as Promise<unknown>,
      `/v1/demo/runs/${run}${path}`,
    );
  }

  async run(of: Kind = 'run'): Promise<string> {
    const run = await this.page.evaluate((key) => localStorage.getItem(key), `split-the-line.${of}`);
    return run ?? '';
  }
}

export const test = base.extend<{ demo: Demo }>({
  demo: async ({ page, browserName }, use) => {
    const demo = new Demo(page, browserName !== 'webkit');
    await use(demo);
    await demo.leave();
    expect(demo.complaints, 'what the browser complained about').toEqual([]);
  },
});

export { expect };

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
  readonly scanner = (name: 'A' | 'E') =>
    this.page.getByRole('region', { name: `Scanner ${name}`, exact: true });
  readonly board: Locator;
  readonly panel: Locator;
  readonly replay: Locator;

  /** Uses a button, with the mouse where that can be tested. */
  async press(button: string | Locator): Promise<void> {
    const target = typeof button === 'string' ? this.button(button) : button;
    await (this.mouse ? target.click() : target.press('Enter'));
  }

  async open(): Promise<void> {
    await this.page.goto('/');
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

  /** Asks the server itself, with this browser's session. */
  async ask(path: string): Promise<unknown> {
    const run = await this.run();
    return this.page.evaluate(
      async (url) => (await fetch(url)).json() as Promise<unknown>,
      `/v1/demo/runs/${run}${path}`,
    );
  }

  async run(): Promise<string> {
    const run = await this.page.evaluate(() => localStorage.getItem('split-the-line.run'));
    return run ?? '';
  }
}

export const test = base.extend<{ demo: Demo }>({
  demo: async ({ page, browserName }, use) => {
    const demo = new Demo(page, browserName !== 'webkit');
    await use(demo);
    expect(demo.complaints, 'what the browser complained about').toEqual([]);
  },
});

export { expect };

import type { Locator, Page } from '@playwright/test';
import { type Demo, expect, test as base } from './page.ts';

/** The scanner board as a visitor uses it. */
export class Board {
  readonly region: Locator;
  readonly ticket: Locator;
  readonly said: Locator;
  readonly main: Locator;

  constructor(
    readonly demo: Demo,
    readonly page: Page,
  ) {
    this.region = page.getByRole('region', { name: 'Scanner board' });
    this.ticket = this.region.getByRole('button', { name: /how to use it$/ });
    this.said = this.region.getByRole('status');
    this.main = this.region.locator('.primary:not(dialog *)');
  }

  async open(): Promise<void> {
    await this.page.goto('/');
    await this.ready();
    await expect(this.said).toContainText('Scan ticket 145');
  }

  /** Until a press can only be meant for what is there now. */
  async ready(): Promise<void> {
    await expect(this.region).toHaveAttribute('aria-busy', 'false');
    await expect(this.region).toHaveAttribute('data-settling', 'false');
    await expect(this.region).not.toContainText(/(Getting|Not) ready/);
  }

  async press(button: string, then: string): Promise<void> {
    await this.ready();
    // A scanner can offer the same as the main button.
    const main = (await this.main.innerText()).trim() === button;
    await this.demo.press(main ? this.main : button);
    await expect(this.said).toContainText(then);
  }

  readonly tap = (scanner: 'A' | 'E', then: string) =>
    this.press(`Scan ticket 145 at ${scanner}`, then);

  /** Uses the main button, whatever it offers, and agrees if the page asks. Says what it was. */
  async next(): Promise<string> {
    await this.ready();
    const label = (await this.main.innerText()).trim();
    await this.demo.press(this.main);
    if (label.startsWith('Release')) {
      await this.demo.press(this.page.getByRole('dialog').getByRole('button', { name: /^Release/ }));
    }
    await this.ready();
    return label;
  }

  async until(label: string | RegExp): Promise<void> {
    const there = async () => {
      const text = (await this.main.innerText()).trim();
      return typeof label === 'string' ? text === label : label.test(text);
    };
    await this.ready();
    for (let i = 0; !(await there()); i++) {
      expect(i, `never came to ${label}`).toBeLessThan(24);
      await this.next();
    }
    await this.ready();
  }

  /** Opens the choices, and lets something go wrong at a point of the handover, or now. */
  async fail(about: string, failure: string, point?: string): Promise<void> {
    await this.ready();
    const toggle = this.demo.button('What could go wrong?');
    if ((await toggle.getAttribute('aria-expanded')) !== 'true') {
      await this.demo.press(toggle);
    }
    if (point !== undefined) {
      await this.demo.choose(point);
    }
    await this.demo.press(
      this.region.getByRole('group', { name: about }).getByRole('button', { name: failure }),
    );
    await expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await this.ready();
  }

  /** A row of what has changed, as it is now. */
  readonly now = (question: string) =>
    this.region.getByRole('row', { name: question }).getByRole('cell').last();

  readonly commands = () => this.demo.posts.filter((path) => path.endsWith('/commands')).length;

  /** The run of the visitor's own, from the server and past the page. */
  readonly ask = (path = '/views/observer') => this.demo.ask(path, 'sandbox');
}

export const test = base.extend<{ board: Board }>({
  board: async ({ demo, page }, use) => {
    await use(new Board(demo, page));
  },
});

export { expect };

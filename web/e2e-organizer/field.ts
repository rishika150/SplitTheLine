import { type ChildProcess, spawn } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, existsSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { createInterface } from 'node:readline';
import { type APIResponse, type Locator, type Page, expect } from '@playwright/test';
import { DIRECTORY } from '../playwright.organizer.config.ts';

/** Made up for these tests. The account exists only in their own database. */
export const NAME = 'Test organizer';
export const PASSWORD = 'only for these tests';

/** Playwright's WebKit sends mouse events to the wrong place here, so it uses the keyboard. */
export async function press(target: Locator) {
  if (target.page().context().browser()?.browserType().name() === 'webkit') {
    await target.press('Enter');
  } else {
    await target.click();
  }
}

/** Signs in through the page, and makes the first account if nobody has done that yet. */
export async function signIn(page: Page) {
  page.on('console', (message) => {
    // The page server of a deployment has a strict one. Whatever it stops is missing for the organizer.
    if (message.text().includes('Content Security Policy')) {
      throw new Error(message.text());
    }
  });
  await page.goto('/');
  const heading = page.getByRole('heading', { level: 1 });
  await expect(heading).toBeVisible();
  if ((await heading.textContent()) === 'Make the first account') {
    const file = join(DIRECTORY, 'keys', 'setup-code.txt');
    await page.getByLabel('Setup code').fill(readFileSync(file, 'utf8'));
  }
  if ((await heading.textContent()) !== 'Events') {
    await page.getByLabel('Name').fill(NAME);
    await page.getByLabel('Password').fill(PASSWORD);
    await press(page.getByRole('button', { name: /Sign in|Make the account/ }));
  }
  await expect(page.getByRole('heading', { level: 1, name: 'Events' })).toBeVisible();
}

/** Real engines without a phone around them. They deal in the same pictures and files. */
export class Phones {
  readonly directory: string;
  private readonly process: ChildProcess;
  private readonly answers: AsyncIterator<string>;

  constructor() {
    mkdirSync(join(DIRECTORY, 'phones'), { recursive: true });
    this.directory = mkdtempSync(join(DIRECTORY, 'phones', 'fair-'));
    const lib = join(import.meta.dirname, '../../organizer-fixture/build/install/organizer-fixture/lib/*');
    this.process = spawn(
      'java',
      ['-Djava.awt.headless=true', '-cp', lib, 'splittheline.organizer.VirtualPhones', this.directory],
      { stdio: ['pipe', 'pipe', 'inherit'] },
    );
    const { stdout } = this.process;
    if (stdout === null) {
      throw new Error('the phones do not answer');
    }
    this.answers = createInterface({ input: stdout })[Symbol.asyncIterator]();
  }

  file = (name: string) => join(this.directory, name);

  async say(command: string): Promise<string> {
    this.process.stdin?.write(`${command}\n`);
    const answer = await this.answers.next();
    return answer.value as string;
  }

  /** A command about files, which are named without their directory. */
  async run(phone: string, command: string, ...words: string[]): Promise<string> {
    return this.say(
      [phone, command, ...words.map((word) => (word.includes('.') ? this.file(word) : word))].join(' '),
    );
  }

  close() {
    this.process.kill();
  }
}

/** An event that is made by requests, for tests that begin later in its life. */
export class Fair {
  readonly phones = new Phones();
  id = '';
  private readonly page: Page;
  private readonly name: string;

  constructor(page: Page, name: string) {
    this.page = page;
    this.name = name;
  }

  private async headers() {
    const cookies = await this.page.context().cookies();
    return { 'X-XSRF-TOKEN': cookies.find(({ name }) => name === 'XSRF-TOKEN')?.value ?? '' };
  }

  private async good(answer: APIResponse): Promise<APIResponse> {
    expect(answer.ok(), `${answer.url()} ${await answer.text()}`).toBe(true);
    return answer;
  }

  private at = (path: string) => `/v1/events/${this.id}${path}`;

  async post(path: string, data: object = {}) {
    return this.good(await this.page.request.post(this.at(path), { data, headers: await this.headers() }));
  }

  async upload(path: string, file: string) {
    return this.good(
      await this.page.request.post(this.at(path), {
        data: readFileSync(this.phones.file(file)),
        headers: {
          ...(await this.headers()),
          'Content-Type': file.endsWith('.png') ? 'image/png' : 'application/octet-stream',
        },
      }),
    );
  }

  async fetch(path: string, file: string) {
    if (!existsSync(this.phones.file(file))) {
      const answer = await this.good(await this.page.request.get(this.at(path)));
      writeFileSync(this.phones.file(file), await answer.body());
    }
    return file;
  }

  /** Scanners A and B with two lanes each, spares C and D, all of them open. */
  async open() {
    const lanes = [0, 1, 2, 3].map((position) => ({
      position,
      label: `Blue 0${position + 1}`,
      owner: position < 2 ? 1 : 2,
    }));
    const created = await this.good(
      await this.page.request.post('/v1/events', {
        data: { name: this.name, tickets: 500, maxTransfers: 2, scanners: 2, spares: 2, lanes },
        headers: await this.headers(),
      }),
    );
    this.id = ((await created.json()) as { id: string }).id;
    for (const [i, phone] of ['A', 'B', 'C', 'D'].entries()) {
      await this.phones.run(phone, 'key', `${phone}-key.png`);
      await this.upload(`/phones/${i + 1}`, `${phone}-key.png`);
    }
    await this.post('/seal');
    await this.fetch('/codes/event.png', 'event.png');
    for (const phone of ['A', 'B', 'C', 'D']) {
      expect(await this.phones.run(phone, 'join', 'event.png')).toBe('ENROLLED');
      await this.handIn(phone);
    }
    await this.post('/open', { without: [] });
    await this.fetch('/codes/start.png', 'start.png');
    for (const phone of ['A', 'B', 'C', 'D']) {
      expect(await this.phones.run(phone, 'start', 'start.png')).toBe('OPENED');
    }
  }

  async admit(phone: string, ticket: number): Promise<string> {
    await this.fetch(`/tickets/${ticket}.png`, `ticket-${ticket}.png`);
    return this.phones.run(phone, 'admit', `ticket-${ticket}.png`);
  }

  async handOver(lane: number, from: string, to: string) {
    const run = this.phones.run.bind(this.phones);
    expect(await run(to, 'ask', from, `${lane}`, 'request.png')).toBe('REQUESTED');
    expect(await run(from, 'release', 'request.png', 'grant.png')).toBe('EXPORTED');
    expect(await run(to, 'take', 'grant.png', 'receipt.png')).toBe('IMPORTED');
    expect(await run(from, 'confirm', 'receipt.png')).toBe('ACKNOWLEDGED');
  }

  async handIn(phone: string) {
    await this.phones.run(phone, 'save', `${phone}.evidence`);
    await this.upload('/evidence/files', `${phone}.evidence`);
  }

  close() {
    this.phones.close();
  }
}

// The organizer's page in a real browser, for organizer.py. One JSON command per line, one answer per line.
import { createRequire } from 'node:module';
import { createInterface } from 'node:readline';
import { writeFileSync } from 'node:fs';

const require = createRequire(new URL('../../web/package.json', import.meta.url));
const { chromium } = require('@playwright/test');

const [address] = process.argv.slice(2);
const browser = await chromium.launch();
const context = await browser.newContext({ baseURL: address, viewport: { width: 1280, height: 860 } });
const page = await context.newPage();
page.setDefaultTimeout(20_000);

const actions = {
  go: ({ to }) => page.goto(to),
  click: ({ role = 'button', name, within }) =>
    (within ? page.getByRole('dialog') : page).getByRole(role, { name, exact: true }).click(),
  fill: ({ label, value }) => page.getByLabel(label, { exact: true }).fill(value),
  sees: ({ text }) => page.getByText(text).first().waitFor(),
  text: ({ selector }) => page.locator(selector).first().textContent(),
  files: ({ files }) => page.getByRole('dialog').locator('input[type=file]').setInputFiles(files),
  said: async ({ text }) => {
    await page.getByRole('dialog').getByText(text).first().waitFor();
    await page.keyboard.press('Escape');
  },
  // What a phone's camera would see on this screen.
  code: async ({ name, file }) => {
    const source = await page.getByRole('img', { name, exact: true }).getAttribute('src');
    writeFileSync(file, await (await page.request.get(source)).body());
  },
  shot: async ({ file }) => {
    await page.waitForTimeout(300);
    await page.screenshot({ path: file });
  },
  value: ({ script }) => page.evaluate(script),
};

for await (const line of createInterface({ input: process.stdin })) {
  const { action, ...rest } = JSON.parse(line);
  try {
    const value = await actions[action](rest);
    console.log(JSON.stringify({ ok: true, value: typeof value === 'object' ? null : (value ?? null) }));
  } catch (error) {
    await page.screenshot({ path: 'build/emulators/pictures/browser-unexpected.png' }).catch(() => {});
    console.log(JSON.stringify({ ok: false, value: String(error).slice(0, 600) }));
  }
}
await browser.close();

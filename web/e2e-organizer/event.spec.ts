import { type Page, expect, test } from '@playwright/test';
import { Phones, press, signIn } from './field.ts';

/** Downloads what a phone would scan from the page itself. */
async function scan(page: Page, image: string, phones: Phones, file: string) {
  const picture = page.getByRole('img', { name: image, exact: true });
  await expect(picture).toBeVisible();
  const { writeFileSync } = await import('node:fs');
  const source = await picture.getAttribute('src');
  writeFileSync(phones.file(file), await (await page.request.get(source ?? '')).body());
}

async function add(page: Page, files: string[]) {
  await press(page.getByRole('button', { name: /Add evidence|Read a phone's code/ }).first());
  const dialog = page.getByRole('dialog', { name: 'Add evidence' });
  await dialog.locator('input[type=file]').setInputFiles(files);
  return dialog;
}

test('from a new plan to a reconciled event', async ({ page, browserName }) => {
  const phones = new Phones();
  await signIn(page);

  // Plan
  await press(page.getByRole('link', { name: 'Plan an event' }));
  await page.getByLabel('Name of the event').fill(`North Lawn Fest ${browserName}`);
  await page.getByLabel('Tickets', { exact: true }).fill('500');
  await page.getByLabel('Scanners', { exact: true }).fill('2');
  await page.getByLabel('Spare phones').fill('1');
  await expect(page.getByRole('row', { name: /376 to 500/ })).toBeVisible();
  await expect(page.getByLabel('Name of lane 2')).toHaveValue('Blue 02');
  await press(page.getByRole('button', { name: 'Go on to the phones' }));

  // Phones
  await expect(page.getByRole('heading', { name: 'Register phone A, B and C' })).toBeVisible();
  for (const phone of ['A', 'B', 'C']) {
    await phones.run(phone, 'key', `${phone}-key.png`);
    await press(page.getByRole('button', { name: `Register phone ${phone}` }));
    const dialog = page.getByRole('dialog', { name: `Register phone ${phone}` });
    if (phone === 'B') {
      // The code of a phone that has a place already.
      await dialog.locator('input[type=file]').setInputFiles(phones.file('A-key.png'));
      await expect(dialog.getByRole('alert')).toHaveText(
        'This phone is registered for another place at this event.',
      );
    }
    await dialog.locator('input[type=file]').setInputFiles(phones.file(`${phone}-key.png`));
    await expect(page.getByRole('row', { name: new RegExp(`^${phone}`) })).toContainText('Registered');
    await expect(dialog).toContainText('Compare with the number on the phone');
    await page.keyboard.press('Escape');
  }

  // Seal
  await press(page.getByRole('button', { name: 'Seal the event' }));
  await press(page.getByRole('button', { name: 'Seal it' }));
  await expect(page.getByRole('heading', { name: 'Let phone A, B and C join' })).toBeVisible();
  await press(page.getByRole('link', { name: 'Codes and tickets' }));
  await scan(page, 'Event code', phones, 'event.png');
  for (const phone of ['A', 'B', 'C']) {
    expect(await phones.run(phone, 'join', 'event.png')).toBe('ENROLLED');
    await phones.run(phone, 'save', `${phone}.evidence`);
  }
  const ready = await add(
    page,
    ['A', 'B', 'C'].map((phone) => phones.file(`${phone}.evidence`)),
  );
  await expect(ready.getByRole('status')).toContainText('C.evidence: Phone C: 1 new entry.');
  await page.keyboard.press('Escape');

  // Open
  await expect(page.getByRole('heading', { name: 'Open the doors' })).toBeVisible();
  await press(page.getByRole('button', { name: 'Open the doors' }));
  await press(page.getByRole('button', { name: 'Open', exact: true }));
  await scan(page, 'Opening code', phones, 'start.png');
  await page.getByLabel('From').fill('145');
  await page.getByLabel('To', { exact: true }).fill('147');
  for (const ticket of [145, 146, 147]) {
    await scan(page, `Code of ticket ${ticket}`, phones, `ticket-${ticket}.png`);
  }
  for (const phone of ['A', 'B', 'C']) {
    expect(await phones.run(phone, 'start', 'start.png')).toBe('OPENED');
  }

  // At the door, without this page
  expect(await phones.run('A', 'admit', 'ticket-145.png')).toBe('ADMITTED 145 Blue 02');
  expect(await phones.run('A', 'admit', 'ticket-145.png')).toBe('ALREADY_ADMITTED 145 Blue 02');
  await phones.run('C', 'ask', 'A', '1', 'request.png');
  await phones.run('A', 'release', 'request.png', 'grant.png');
  await phones.run('C', 'take', 'grant.png', 'receipt.png');
  expect(await phones.run('C', 'admit', 'ticket-145.png')).toBe('ALREADY_ADMITTED 145 Blue 02');
  expect(await phones.run('C', 'admit', 'ticket-146.png')).toBe('ADMITTED 146 Blue 02');
  await press(page.getByRole('link', { name: 'Overview' }));
  await expect(page.getByText('The event is still running')).toBeVisible();

  // Collect, the spare first
  await press(page.getByRole('button', { name: 'Start collecting' }));
  await press(page.getByRole('dialog').getByRole('button', { name: 'Start collecting' }));
  await expect(page.getByText('Evidence is still missing')).toBeVisible();
  for (const phone of ['A', 'B', 'C']) {
    expect(await phones.run(phone, 'finish')).toBe('CLOSED');
    await phones.run(phone, 'save', `${phone}.evidence`);
  }
  const first = await add(page, [phones.file('C.evidence')]);
  await expect(first.getByRole('status')).toContainText('Phone C:');
  await page.keyboard.press('Escape');
  await expect(page.getByText('1 used ticket has no record of which phone admitted it.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Conclude the event' })).toBeHidden();
  await press(page.getByRole('link', { name: /1 used ticket of Blue 02 without a record/ }));
  await expect(page.getByRole('heading', { level: 2, name: /without a record/ })).toBeVisible();
  await expect(page.getByText('It is not a second admission.')).toBeVisible();
  await expect(page.getByRole('row', { name: /Took a lane over/ })).toContainText(
    'Blue 02, A to C, 1 ticket used',
  );

  // The rest, with something forged among it
  const rest = await add(page, [
    phones.file('B.evidence'),
    phones.file('A.evidence'),
    phones.file('ticket-145.png'),
  ]);
  await expect(rest.getByRole('status')).toContainText(
    'ticket-145.png: Turned away. It is damaged, or it is something else.',
  );
  await page.keyboard.press('Escape');
  await expect(page.getByText('Cleared up by later evidence')).toBeVisible();
  await press(page.getByRole('link', { name: 'Overview' }));
  await expect(page.getByText('Everything adds up')).toBeVisible();
  await expect(page.getByRole('row', { name: /^Blue 02/ })).toContainText('Finished at C');

  // Refused scans are there, and apart
  await press(page.getByRole('link', { name: 'Records' }));
  await press(page.getByRole('button', { name: 'Refused scans' }));
  await expect(page.getByText('2 refused scans')).toBeVisible();
  await press(page.getByRole('button', { name: 'Uploads' }));
  await expect(page.getByRole('row', { name: /Turned away/ })).toContainText('Unknown');

  await press(page.getByRole('button', { name: 'Conclude the event' }));
  await expect(page.getByRole('dialog')).toContainText('2 tickets admitted once each, by 3 phones');
  await press(page.getByRole('button', { name: 'Conclude it' }));
  await expect(page.getByRole('heading', { name: 'The event is concluded' })).toBeVisible();

  // Over, saved and removed. An export from before the last thing that happened is not enough.
  await press(page.getByRole('link', { name: 'Records' }));
  const remove = page.getByRole('button', { name: 'Remove the event' });
  await expect(remove).toBeDisabled();
  const saved = page.getByLabel('The saved file');
  await saved.setInputFiles({ name: 'old.json', mimeType: 'application/json', buffer: Buffer.from('{}') });
  await press(remove);
  await press(page.getByRole('button', { name: 'Remove it' }));
  await expect(page.getByRole('dialog')).toContainText('not everything that there is now');
  await press(page.getByRole('button', { name: 'Not now' }));
  const link = await page.getByRole('link', { name: 'Save everything as a file' }).getAttribute('href');
  const everything = await page.request.get(link ?? '');
  await saved.setInputFiles({
    name: 'event.json',
    mimeType: 'application/json',
    buffer: await everything.body(),
  });
  await press(remove);
  await press(page.getByRole('button', { name: 'Remove it' }));
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Events');
  await expect(page.getByRole('link', { name: new RegExp(browserName) })).toHaveCount(0);
  phones.close();
});

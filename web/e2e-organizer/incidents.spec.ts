import { expect, test } from '@playwright/test';
import { Fair, press, signIn } from './field.ts';

test('a phone that was restored from a backup', async ({ page, browserName }) => {
  await signIn(page);
  const fair = new Fair(page, `Two histories ${browserName}`);
  await fair.open();
  expect(await fair.admit('A', 145)).toBe('ADMITTED 145 Blue 02');
  await fair.phones.run('A', 'copy', 'X');
  expect(await fair.admit('A', 146)).toBe('ADMITTED 146 Blue 02');
  expect(await fair.admit('X', 147)).toBe('ADMITTED 147 Blue 02');
  expect(await fair.admit('X', 146)).toBe('ADMITTED 146 Blue 02');
  for (const phone of ['A', 'B', 'C', 'D']) {
    expect(await fair.phones.run(phone, 'finish')).toBe('CLOSED');
    await fair.handIn(phone);
  }
  await fair.post('/close');
  await page.goto(`/#event/${fair.id}`);
  await expect(page.getByRole('heading', { name: 'Conclude the event' })).toBeVisible();
  await press(page.getByRole('button', { name: 'Conclude the event' }));
  await press(page.getByRole('button', { name: 'Conclude it' }));
  await expect(page.getByText('with 2 tickets admitted')).toBeVisible();

  // The other history arrives.
  await fair.phones.run('X', 'save', 'X.evidence');
  await press(page.getByRole('button', { name: 'Add evidence' }));
  await page.getByRole('dialog').locator('input[type=file]').setInputFiles(fair.phones.file('X.evidence'));
  await expect(page.getByRole('dialog').getByRole('status')).toContainText('Both are kept.');
  await page.keyboard.press('Escape');

  // The conclusion is not just gone. The page says that it was there, and what became of it.
  const notice = page.getByRole('alert').filter({ hasText: 'The conclusion no longer holds' });
  await expect(notice).toContainText('concluded with 2 tickets admitted');
  await expect(notice).toContainText('new evidence arrived from phone A');
  await expect(page.getByText('The records contradict each other')).toBeVisible();
  await expect(page.getByText('1 admission too many is on record.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Conclude the event' })).toBeHidden();
  await press(page.getByRole('link', { name: 'Ticket 146 was admitted twice' }));
  await expect(page.getByRole('row', { name: /Admitted/ })).toHaveCount(2);
  await expect(page.getByText('It prevents a conclusion for good')).toBeVisible();

  await page.getByLabel('What have you found out?').fill('Phone A was set up again at noon.');
  await press(page.getByRole('button', { name: 'Add the note' }));
  await expect(
    page.getByRole('listitem').filter({ hasText: 'Phone A was set up again at noon.' }),
  ).toBeVisible();
  await press(page.getByRole('link', { name: 'Overview' }));
  await expect(page.getByText('The records contradict each other')).toBeVisible();
  await page.goto('/#');
  await expect(page.getByRole('link', { name: new RegExp(`Two histories ${browserName}`) })).toContainText(
    'The conclusion no longer holds',
  );
  fair.close();
});

test('a spare that waits for a lane that can never come', async ({ page, browserName }) => {
  await signIn(page);
  const fair = new Fair(page, `Unanswered ${browserName}`);
  await fair.open();
  await fair.phones.run('C', 'ask', 'A', '1', 'request.png');
  for (const phone of ['A', 'B', 'D']) {
    await fair.phones.run(phone, 'finish');
  }
  expect(await fair.phones.run('C', 'finish')).toBe('REQUEST_OUTSTANDING');
  await fair.post('/close');
  for (const phone of ['A', 'B', 'C', 'D']) {
    await fair.handIn(phone);
  }
  await page.goto(`/#event/${fair.id}/incidents`);
  await press(page.getByRole('link', { name: 'Phone C still waits for Blue 02' }));
  await expect(page.getByText(/no answer can come any more/)).toBeVisible();
  await expect(page.getByText(/The event stays incomplete/)).toBeVisible();
  fair.close();
});

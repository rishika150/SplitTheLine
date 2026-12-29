import { writeFileSync } from 'node:fs';
import { chromium, expect, test } from '@playwright/test';
import { Fair, signIn } from './field.ts';

/** Chromium can play a file as if it were a camera. A real camera and a real phone are something else. */
test('a code is read from this computer’s camera', async ({ page, browserName, baseURL }) => {
  test.skip(browserName !== 'chromium', 'Only Chromium can play a file as a camera');
  await signIn(page);
  const fair = new Fair(page, 'Camera');
  await fair.open();
  await fair.phones.run('C', 'key', 'new-key.png');
  const code = await (await page.request.get(`/v1/events/${fair.id}/codes/start.png`)).body();
  const film = await page.evaluate(async (png) => {
    const canvas = document.createElement('canvas');
    canvas.width = 1280;
    canvas.height = 720;
    const picture = new Image();
    picture.src = `data:image/png;base64,${png}`;
    await picture.decode();
    const context = canvas.getContext('2d');
    if (context === null) {
      throw new Error('there is no canvas');
    }
    context.fillStyle = '#9a9a9a';
    context.fillRect(0, 0, 1280, 720);
    context.drawImage(picture, 370, 90, 540, 540);
    return canvas.toDataURL('image/jpeg', 0.92).split(',')[1] ?? '';
  }, code.toString('base64'));
  writeFileSync(fair.phones.file('camera.mjpeg'), Buffer.from(film, 'base64'));

  const browser = await chromium.launch({
    args: [
      '--use-fake-ui-for-media-stream',
      '--use-fake-device-for-media-stream',
      `--use-file-for-fake-video-capture=${fair.phones.file('camera.mjpeg')}`,
    ],
  });
  const other = await (await browser.newContext(baseURL === undefined ? {} : { baseURL })).newPage();
  await signIn(other);
  await other.goto(`/#event/${fair.id}`);
  await other.getByRole('button', { name: 'Add evidence' }).click();
  const dialog = other.getByRole('dialog');
  await dialog.getByRole('button', { name: 'Use the camera' }).click();
  // The opening code is a genuine code, and no evidence. That it says so shows that it was read.
  await expect(dialog.getByRole('status')).toContainText(
    'Turned away. It is damaged, or it is something else.',
  );
  await expect(dialog.getByLabel('Camera')).toHaveCount(0);
  await browser.close();
  fair.close();
});

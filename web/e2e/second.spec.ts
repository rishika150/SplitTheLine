import { type Board, expect, test } from './board.ts';

interface View {
  groups: { label: string; availability: string; holder: string | null; movesLeft: number; path: string[] }[];
  totals: { admitted: number; duplicateAdmissions: number; transfers: number };
}
const lane = async (board: Board) =>
  ((await board.ask()) as View).groups.find(({ label }) => label === 'Blue 02');

test('a lane goes on from E to F, and no further', async ({ board, demo, page }) => {
  await board.open();
  await board.next();
  await expect(board.region).toContainText('2 handovers left');
  await board.until('Ask for Blue 02 at F');
  await expect(board.region).toContainText('1 handover left');
  await board.next();
  await expect(demo.scanner('E')).toContainText('Lane active');
  await expect(demo.scanner('F')).toContainText('Asked for Blue 02');
  await expect(demo.scanner('A')).toHaveCount(0);
  await board.until('Release Blue 02');
  await demo.press(board.main);
  await expect(page.getByRole('dialog')).toContainText('the lane cannot be handed over again');
  await demo.press('Keep it at E');
  await board.next();
  await board.until('Start again');
  await expect(board.region).toContainText('No handover left');
  await expect(demo.scanner('F')).toContainText('2 used · 123 left');
  expect(await lane(board)).toMatchObject({ holder: 'F', movesLeft: 0, path: ['A', 'E', 'F'] });
  expect(await board.ask()).toMatchObject({
    totals: { admitted: 2, duplicateAdmissions: 0, transfers: 2 },
    monitor: { status: 'VERIFIED' },
  });
});

test('failures in the second handover cost no more than in the first one', async ({ board, demo }) => {
  test.slow();
  await board.open();
  await board.until('Ask for Blue 02 at F');
  await board.next();
  // The lane is with E, so this starts again and takes it there first.
  await board.fail('Spare F', 'Lose for good', 'Released');
  await expect(board.now('Who can admit')).toHaveText('Nobody, ever again');
  await expect(board.region).toContainText('E had released the lane to F alone');
  expect(await lane(board)).toMatchObject({ availability: 'STOPPED', path: ['A', 'E', 'F'] });
  await board.until('Start again');

  await demo.press('Restart');
  await board.until('Release Blue 02');
  await board.next();
  await board.until('Release Blue 02');
  await board.fail('Spare F', 'Lose for good');
  await expect(board.region).toContainText('There is no other spare for it.');
  await expect(board.now('Who can admit')).toHaveText('E admits Blue 02');
});

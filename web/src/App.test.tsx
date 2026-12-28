import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { StrictMode } from 'react';
import { beforeEach, describe, expect, it } from 'vitest';
import { App } from './App.tsx';
import { Refusal } from './api/client.ts';
import { Story } from './story/store.ts';
import { FakeServer, sharedMemory } from './test/fakeApi.ts';

describe('the page', () => {
  let server: FakeServer;
  let story: Story;
  const user = userEvent.setup();
  const button = (name: string | RegExp) => screen.getByRole('button', { name });
  const open = async () => {
    void story.open();
    render(
      <StrictMode>
        <App story={story} />
      </StrictMode>,
    );
    await screen.findByText('Step 1 of 9');
  };

  beforeEach(() => {
    server = new FakeServer();
    story = new Story(server, sharedMemory());
  });

  it('makes one run in strict mode', async () => {
    await open();
    expect(server.count('create')).toBe(1);
    expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('The missing receipt');
  });

  it('shows no result before the server has given one', () => {
    render(<App story={story} />);
    const main = screen.getByRole('main');
    expect(within(main).getAllByText('Getting ready')).toHaveLength(2);
    expect(main.textContent).not.toMatch(/145|146|admitted|Can admit|used/);
  });

  it('asks at the decision, and goes on after the safe answer', async () => {
    await open();
    for (let i = 1; i < 5; i++) {
      await user.click(button('Next'));
    }
    await screen.findByText('Should A reopen Blue 02?');
    const keep = button(/Keep A locked/);
    await user.click(keep);
    expect(await screen.findByText(/^Right\./)).toBeTruthy();
    expect(document.activeElement).toBe(button('Try the copied 145'));
    expect(server.count('advance')).toBe(5);
    await user.click(button('Try the copied 145'));
    await screen.findByText('Ticket 145 is refused');
  });

  it('keeps names that would give something away out of the other perspectives', async () => {
    await open();
    for (let i = 1; i < 5; i++) {
      await user.click(button('Next'));
    }
    await user.click(button('Scanner A'));
    await screen.findByText('No receipt yet', { selector: 'h2' });
    expect(button('Scanner A').getAttribute('aria-pressed')).toBe('true');
    expect(document.activeElement).toBe(button('Scanner A'));
    expect(screen.queryByText('Receipt lost')).toBeNull();
    expect(button('Step 5').getAttribute('aria-current')).toBe('step');
    const text = document.body.textContent.replace(/Counterexample.*decision/s, '');
    expect(text).not.toMatch(/lost|delivered/i);
  });

  it('leaves the question open until it is answered, also when it is passed over', async () => {
    await open();
    for (let i = 1; i < 6; i++) {
      await user.click(button('Next'));
    }
    await user.click(button('Back'));
    await screen.findByText('Should A reopen Blue 02?');
    expect(screen.queryByText(/^Right\./)).toBeNull();
    await user.click(button(/Keep A locked/));
    expect(await screen.findByText(/^Right\./)).toBeTruthy();
    expect(server.count('advance')).toBe(6);
  });

  it('marks milestones that have not been reached, and does not open them', async () => {
    await open();
    const later = button(/^Step 9: ?Synced, not reached yet$/);
    expect(later.getAttribute('aria-disabled')).toBe('true');
    await user.click(later);
    expect(screen.getByText('Step 1 of 9')).toBeTruthy();
  });

  it('has one control that shows the recording again, and one that starts anew', async () => {
    await open();
    for (let i = 1; i < 9; i++) {
      await user.click(button('Next'));
    }
    await screen.findByRole('heading', { name: /^Two tickets admitted\. No\sduplicates\.$/ });
    expect(screen.getAllByRole('button', { name: /watch|recording|replay/i })).toEqual([
      button('Watch again'),
    ]);
    await user.click(button('Watch again'));
    await screen.findByText('Playing 1 of 9 · recorded');
    expect(server.count('advance')).toBe(9);
    await user.click(button(/^Step 9: ?Synced$/));
    await user.click(await screen.findByRole('button', { name: 'Start a new run' }));
    await screen.findByText('Step 1 of 9');
    expect(server.count('reset')).toBe(1);
  });

  it('shows what went wrong instead of the story', async () => {
    server.unmetAt = 2;
    await open();
    await user.click(button('Next'));
    await screen.findByText('This did not go as expected');
    expect(screen.queryByText('Ticket 145 gets in')).toBeNull();
    expect(screen.getAllByText(/expected ADMITTED, got x/).length).toBeGreaterThan(0);
    expect(button('Start a new run')).toBeTruthy();
  });

  it('offers a way on after a failure', async () => {
    server.fail('create', 'lost-request');
    void story.open();
    render(<App story={story} />);
    expect((await screen.findByRole('alert')).textContent).toMatch(/does not answer/);
    await user.click(button('Try again'));
    await screen.findByText('Step 1 of 9');
    expect(screen.queryByRole('alert')).toBeNull();

    server.fail('advance', new Refusal('RUN_EXPIRED', null));
    await user.click(button('Next'));
    expect((await screen.findByRole('alert')).textContent).toMatch(/not there any more/);
    await user.click(button('Start a new one'));
    await screen.findByText('Step 1 of 9');
  });
});

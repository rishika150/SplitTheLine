import { useRef, useSyncExternalStore } from 'react';
import styles from './App.module.css';
import { Board } from './components/Board.tsx';
import { Counterexample } from './components/Counterexample.tsx';
import { ExchangeLines } from './components/ExchangeLines.tsx';
import { Header } from './components/Header.tsx';
import { Icon } from './components/Icon.tsx';
import { NoticeMessage, ProblemMessage } from './components/Messages.tsx';
import { ScannerPanel } from './components/ScannerPanel.tsx';
import { StoryPanel } from './components/StoryPanel.tsx';
import { Timeline } from './components/Timeline.tsx';
import type { Shown, Story } from './story/store.ts';
import { type ScannerCard, scannerCard } from './text/cards.ts';
import { exchanges, nothingBetween } from './text/exchange.ts';
import { panelText } from './text/panel.ts';
import { summary } from './text/summary.ts';

export function App({ story }: { story: Story }) {
  const state = useSyncExternalStore(story.subscribe, story.getState);
  const dialog = useRef<HTMLDialogElement>(null);
  const { shown, wanted, milestones, ends, problem, notice } = state;

  return (
    <>
      <Header event={shown?.scene.view.event.name ?? null} />
      <main className={styles.main}>
        <div className={styles.top}>
          <h1>The missing receipt</h1>
          <button type="button" onClick={() => void story.restart()}>
            <Icon name="restart" size={16} />
            Restart
          </button>
        </div>
        <p className={styles.intro}>
          Two scanners. No internet. Can the same ticket get two people in?
        </p>
        {problem !== null && (
          <ProblemMessage
            problem={problem}
            onRetry={() => void story.retry()}
            onRestart={() => void story.restart()}
          />
        )}
        {problem === null && notice !== null && (
          <NoticeMessage
            notice={notice}
            onDismiss={() => {
              story.dismissNotice();
            }}
          />
        )}
        <div className={styles.grid}>
          <Board
            perspective={shown?.perspective ?? null}
            pending={wanted?.perspective ?? null}
            summary={shown && summary(shown.scene)}
            onLook={(perspective) => void story.look(perspective)}
          >
            <Scanners shown={shown} after={shown ? (ends[shown.milestone - 2] ?? 0) : 0} />
          </Board>
          <StoryPanel
            state={state}
            story={story}
            onAsk={() => {
              dialog.current?.showModal();
            }}
          />
        </div>
        <Timeline
          names={milestones.map(({ name }) =>
            shown === null || shown.perspective === 'observer' ? name : null,
          )}
          current={shown?.milestone ?? 0}
          recorded={ends.length}
          playing={state.playing}
          speed={state.speed}
          onPlay={() => {
            story.play();
          }}
          onPause={() => {
            story.pause();
          }}
          onSpeed={(speed) => {
            story.setSpeed(speed);
          }}
          onBack={() => void story.back()}
          onNext={() => void story.next()}
          onSelect={(milestone) => void story.select(milestone)}
        />
        <footer className={styles.footer}>
          A live simulation. Six scanner engines run on the server, and every result shown here is
          theirs. The event and its tickets are made up.
        </footer>
      </main>
      <Counterexample dialog={dialog} />
      <p className="visually-hidden" role="status">
        {shown && announcement(shown, milestones.length, panelText(state).title)}
      </p>
    </>
  );
}

function Scanners({ shown, after }: { shown: Shown | null; after: number }) {
  const card = (name: string) => (shown ? scannerCard(shown.scene, name) : gettingReady(name));
  return (
    <>
      <ScannerPanel card={card('A')} tint="lavender" />
      <ExchangeLines
        key={shown ? `${shown.milestone} ${shown.perspective}` : 'none'}
        lines={shown ? exchanges(shown.scene, after) : []}
        otherwise={shown ? nothingBetween(shown.scene) : ''}
      />
      <ScannerPanel card={card('E')} tint="apricot" />
    </>
  );
}

const gettingReady = (name: string): ScannerCard => ({
  name,
  battery: null,
  known: false,
  icon: 'waiting',
  status: 'Getting ready',
  note: 'Setting up its own records',
  scans: [],
  others: null,
});

/** One sentence for screen readers, and nothing that the chosen perspective does not know. */
function announcement({ milestone, perspective }: Shown, of: number, title: string): string {
  const where = `Step ${milestone} of ${of}`;
  switch (perspective) {
    case 'observer':
      return `${where}. ${title}`;
    case 'server':
      return `${where}, what the server knows. ${title}`;
    default:
      return `${where}, what scanner ${perspective} knows. ${title}`;
  }
}

import { useRef, useSyncExternalStore } from 'react';
import styles from './App.module.css';
import { Board } from './components/Board.tsx';
import { Counterexample } from './components/Counterexample.tsx';
import { ExchangeLines } from './components/ExchangeLines.tsx';
import { Header } from './components/Header.tsx';
import { Icon } from './components/Icon.tsx';
import { keepInView, uncover } from './components/keepInView.ts';
import { useEndInView } from './components/useEndInView.ts';
import { NoticeMessage, ProblemMessage } from './components/Messages.tsx';
import { ScannerPanel } from './components/ScannerPanel.tsx';
import { StoryPanel } from './components/StoryPanel.tsx';
import { Timeline } from './components/Timeline.tsx';
import { earlier } from './motion/layers.tsx';
import { turnOf } from './motion/plan.ts';
import { useRate } from './motion/useRate.ts';
import { linkTo } from './routes.ts';
import type { Scene } from './story/scenes.ts';
import { type Shown, type Story, motionRate } from './story/store.ts';
import { type ScannerCard, scannerCard } from './text/cards.ts';
import { type Exchange, exchanges, nothingBetween } from './text/exchange.ts';
import { panelText } from './text/panel.ts';
import { summary } from './text/summary.ts';

export function App({ story }: { story: Story }) {
  const state = useSyncExternalStore(story.subscribe, story.getState);
  const dialog = useRef<HTMLDialogElement>(null);
  const picture = useRef<HTMLDivElement>(null);
  const { shown, wanted, milestones, ends, problem, notice } = state;
  useRate(picture, shown?.motion ?? null, motionRate(state.speed));
  useEndInView(picture, shown, milestones.length);

  return (
    <>
      <Header>
        <a href={linkTo('board')}>Try it yourself</a>
      </Header>
      <main className={styles.main} onFocus={uncover}>
        <div className={styles.top}>
          <h1 tabIndex={-1}>The missing receipt</h1>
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
        <div className={styles.grid} ref={picture}>
          <Board
            perspective={shown?.perspective ?? null}
            pending={wanted?.perspective ?? null}
            summary={shown && summary(shown.scene)}
            before={summaryBefore(shown)}
            onLook={(perspective) => void story.look(perspective)}
          >
            <Scanners shown={shown} />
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
          presenting={(shown?.motion ?? null) !== null}
          playing={state.playing}
          speed={state.speed}
          onPlay={() => {
            keepInView(picture.current);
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

/** What the summary said until the event that changes it. */
function summaryBefore(shown: Shown | null) {
  const until = (...events: string[]) =>
    shown?.motion
      ? earlier(shown.scene, shown.motion, summary, turnOf(shown.motion, ...events))
      : [];
  return {
    used: until('SCAN_ADMITTED A', 'SCAN_ADMITTED E', 'GRANT_IMPORTED E'),
    connection: until('CONNECTION_RESTORED A', 'CONNECTION_RESTORED E'),
  };
}

function Scanners({ shown }: { shown: Shown | null }) {
  if (shown === null) {
    const waiting = { before: { status: [], note: [] }, answers: [], moment: 'none' };
    return (
      <>
        <ScannerPanel card={gettingReady('A')} {...waiting} tint="lavender" />
        <span />
        <ScannerPanel card={gettingReady('E')} {...waiting} tint="apricot" />
      </>
    );
  }
  const { scene, motion } = shown;
  const moment = `${shown.milestone} ${shown.perspective}`;
  const before = <T,>(make: (was: Scene) => T, at: number | null) =>
    earlier(scene, motion, make, at);
  const panel = (name: string) => {
    const card = (of: Scene) => scannerCard(of, name);
    const status = turnOf(motion, `scanner ${name}`);
    const answers = motion?.answers.filter(({ scanner }) => scanner === name) ?? [];
    return {
      moment,
      card: card(scene),
      answers,
      before: {
        status: before(card, status),
        note: before(card, turnOf(motion, `note ${name}`) ?? status ?? answers[0]?.at ?? null),
      },
    };
  };
  const lines = exchanges(scene);
  const [nothing = null] =
    motion !== null && lines.length > 0 && exchanges(motion.before).length === 0
      ? before((was) => ({ text: nothingBetween(was) }), turnOf(motion, 'row upper', 'row lower'))
      : [];
  return (
    <>
      <ScannerPanel {...panel('A')} tint="lavender" />
      <ExchangeLines
        key={moment}
        lines={lines}
        otherwise={nothingBetween(scene)}
        before={(row) =>
          before((was) => exchanges(was).find((line) => line.row === row) ?? blank(row), turnOf(motion, `row ${row}`))
        }
        nothing={nothing}
        travels={motion?.travels ?? []}
      />
      <ScannerPanel {...panel('E')} tint="apricot" />
    </>
  );
}

/** A row in which nothing was painted. */
const blank = (row: Exchange['row']): Exchange => ({ row, text: '', towards: null, state: 'open' });

const gettingReady = (name: string): ScannerCard => ({
  name,
  battery: null,
  known: false,
  icon: 'waiting',
  status: 'Getting ready',
  note: 'Setting up its own records',
  scans: [],
  because: null,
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

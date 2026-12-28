import { type Until, earlier } from '../motion/layers.tsx';
import { type Motion, lastTurn, turnOf } from '../motion/plan.ts';
import type { Scene } from '../story/scenes.ts';
import type { Story, StoryState } from '../story/store.ts';
import { serverHas } from '../text/narration.ts';
import { panelText, panelTextBefore } from '../text/panel.ts';
import { DecisionPanel, type PanelAction, Results, Unmet } from './DecisionPanel.tsx';
import { useFresh } from './useFresh.ts';

interface Props {
  readonly state: StoryState;
  readonly story: Story;
  readonly onAsk: () => void;
}

/** Connects the decision panel with the story. */
export function StoryPanel({ state, story, onAsk }: Props) {
  const text = panelText(state);
  const { kind, next } = text;
  const { shown } = state;
  const scene = shown?.scene;
  const motion = shown?.motion ?? null;
  const before =
    shown && motion
      ? earlier(
          shown.scene,
          motion,
          (was) => panelTextBefore(state, was),
          turnOf(motion, ...text.turns) ?? lastTurn(motion),
        )
      : [];
  const ask: PanelAction = { label: 'What if I reopen A?', onClick: onAsk };
  const goOn: PanelAction | null =
    next === null ? null : { label: next, forward: true, onClick: () => void story.next() };
  const startAgain: PanelAction = {
    label: 'Start a new run',
    onClick: () => void story.restart(),
  };

  /**
   * While something is still being shown, a button that names what comes next would tell it too early.
   * This one completes the picture. The other takes its place then, so nobody has to wait for it.
   */
  const showResult: PanelAction | null =
    motion !== null && kind !== 'elsewhere'
      ? {
          label: 'Show the result',
          onClick: () => {
            story.settle();
          },
        }
      : null;

  const [primary, secondary] = ((): [PanelAction | null, PanelAction | null] => {
    switch (kind) {
      case 'opening':
        return [null, null];
      case 'story':
        return [goOn, null];
      case 'question':
        return [
          {
            label: 'Keep A locked for Blue 02',
            onClick: () => {
              story.decide();
            },
          },
          ask,
        ];
      case 'answered':
        return [goOn, ask];
      case 'end':
      case 'failed':
        return [startAgain, null];
      case 'elsewhere':
        return [
          { label: 'Return to observer', forward: true, onClick: () => void story.look('observer') },
          null,
        ];
    }
  })();

  const main = showResult ?? primary;
  // Completing the picture is harmless. Everything else has to be meant.
  const fresh = useFresh(main?.label, showResult === null);

  return (
    <DecisionPanel
      text={text}
      before={before}
      motion={motion}
      primary={
        main && {
          ...main,
          onClick: () => {
            if (!fresh) {
              main.onClick();
            }
          },
        }
      }
      fresh={fresh}
      evidence={kind === 'end' && scene?.kind === 'observer' ? evidenceBefore(scene, motion) : null}
      secondary={showResult === null ? secondary : null}
      reserved={secondary !== null}
      working={state.working}
      slow={state.slow}
      results={
        kind === 'failed' ? (
          <Unmet results={state.unmet} />
        ) : kind === 'end' && scene?.kind === 'observer' ? (
          // The server counts a ticket once, and every further admission of it as a duplicate.
          <Results
            rows={[
              [
                'Admissions',
                scene.view.totals.admitted + scene.view.totals.duplicateAdmissions,
              ],
              ['Refused scans', scene.view.totals.rejected],
              ['Duplicate admissions', scene.view.totals.duplicateAdmissions],
              ['Handovers', scene.view.totals.transfers],
            ]}
          />
        ) : undefined
      }
    />
  );
}

/** What the server had, one after the other, until it had everything. */
function evidenceBefore(scene: Scene, motion: Motion | null): readonly Until<{ text: string }>[] {
  const first = turnOf(motion, 'first upload');
  const last = turnOf(motion, 'last upload');
  if (motion?.before.kind !== 'observer' || scene.kind !== 'observer' || first === null || last === null) {
    return [];
  }
  return [
    { text: serverHas(motion.before.view), until: first },
    ...(scene.partial === null ? [] : [{ text: serverHas(scene.partial), until: last }]),
  ];
}

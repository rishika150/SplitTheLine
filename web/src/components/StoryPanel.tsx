import type { Story, StoryState } from '../story/store.ts';
import { panelText } from '../text/panel.ts';
import { DecisionPanel, Feedback, type PanelAction, Results, Unmet } from './DecisionPanel.tsx';

interface Props {
  readonly state: StoryState;
  readonly story: Story;
  readonly onAsk: () => void;
}

/** Connects the decision panel with the story. */
export function StoryPanel({ state, story, onAsk }: Props) {
  const { kind, label, title, body, next } = panelText(state);
  const scene = state.shown?.scene;
  const ask: PanelAction = { label: 'What if I reopen A?', onClick: onAsk };
  const goOn: PanelAction | null =
    next === null ? null : { label: next, forward: true, onClick: () => void story.next() };
  const startAgain: PanelAction = {
    label: 'Start a new run',
    onClick: () => void story.restart(),
  };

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

  return (
    <DecisionPanel
      label={label}
      title={title}
      body={body}
      primary={primary}
      secondary={secondary}
      working={state.working}
    >
      {kind === 'answered' && (
        <Feedback>
          Right. Silence cannot tell A whether its code has arrived, and E is already at work.
        </Feedback>
      )}
      {kind === 'failed' && <Unmet results={state.unmet} />}
      {kind === 'end' && scene?.kind === 'observer' && (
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
      )}
    </DecisionPanel>
  );
}

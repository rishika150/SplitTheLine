import type { StoryState } from '../story/store.ts';
import { type Narration, scannerSays, serverSays, told } from './narration.ts';

export type PanelKind =
  | 'opening'
  | 'story'
  | 'question'
  | 'answered'
  | 'end'
  | 'failed'
  | 'elsewhere';

export interface PanelText extends Narration {
  readonly kind: PanelKind;
  readonly label: string;
  /** Goes on to the next milestone, if there is one. */
  readonly next: string | null;
}

/** Decides what the panel is about. What is true of the scanners is never decided here. */
export function panelText(state: StoryState): PanelText {
  const { shown, milestones, ends, unmet, decided } = state;
  if (shown === null) {
    return {
      kind: 'opening',
      label: 'One moment',
      title: 'Setting up the event',
      body: 'Six scanners are being enrolled, each with records and a key of its own.',
      next: null,
    };
  }
  const { scene, milestone } = shown;
  if (scene.kind !== 'observer') {
    const says = scene.kind === 'server' ? serverSays(scene.view) : scannerSays(scene.view);
    const who = scene.kind === 'server' ? 'the server' : `scanner ${scene.view.name}`;
    return { kind: 'elsewhere', label: `What ${who} knows`, ...says, next: null };
  }
  const info = milestones[milestone - 1];
  const reached = scene.view.guide?.milestones[milestone - 1];
  const story = info && told(info.id, scene.view);
  const recorded = milestone < ends.length;
  if (unmet.length > 0 && !recorded) {
    return {
      kind: 'failed',
      label: 'Stopped',
      title: 'This did not go as expected',
      body: 'A scanner did something else than the story needs. Nothing was changed to hide it. This is what happened:',
      next: null,
    };
  }
  if (story === undefined || reached?.results.every(({ met }) => met) !== true) {
    return {
      kind: 'story',
      label: 'Recorded step',
      title: info?.name ?? `Step ${milestone}`,
      body: 'There is no description that is known to fit what happened here.',
      next: 'Go on',
    };
  }
  const question = info?.decision === true;
  const last = milestone === milestones.length;
  return {
    kind: last ? 'end' : question ? (decided || recorded ? 'answered' : 'question') : 'story',
    label: question ? 'Decision point' : recorded ? 'Recorded step' : 'Guided story',
    title: story.title,
    body: story.body,
    next: last ? null : story.next,
  };
}

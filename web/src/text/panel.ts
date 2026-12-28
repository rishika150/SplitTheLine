import type { Scene } from '../story/scenes.ts';
import type { StoryState } from '../story/store.ts';
import {
  ANSWER,
  type Narration,
  type Sentence,
  scannerSays,
  serverHas,
  serverSays,
  told,
} from './narration.ts';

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
  /** Said in a line of its own. */
  readonly note?: string;
  /** Goes on to the next milestone, if there is one. */
  readonly next: string | null;
  /** The events that make this true, any of them. It is not painted before. */
  readonly turns: readonly string[];
  /** The body, if its sentences tell of different events. */
  readonly sentences?: readonly Sentence[];
}

type Told = Pick<StoryState, 'milestones' | 'ends' | 'unmet' | 'decided'>;

/** Decides what the panel is about. What is true of the scanners is never decided here. */
export function panelText(state: StoryState): PanelText {
  return state.shown === null
    ? {
        kind: 'opening',
        label: 'One moment',
        title: 'Setting up the event',
        body: 'Six scanners are being enrolled, each with records and a key of its own.',
        next: null,
        turns: [],
      }
    : describe(state.shown.scene, state.shown.milestone, state);
}

/** What the panel said about the milestone before, at the time when that was the latest one. */
export function panelTextBefore(state: StoryState, scene: Scene): PanelText {
  const milestone = (state.shown?.milestone ?? 1) - 1;
  const live = state.shown?.milestone === state.ends.length;
  return describe(scene, milestone, {
    ...state,
    unmet: [],
    ends: live ? state.ends.slice(0, milestone) : state.ends,
  });
}

/** What makes a scanner say something else about itself. */
const NEWS = [
  'TRANSFER_REQUESTED',
  'GRANT_COMMITTED',
  'GRANT_IMPORTED',
  'RECEIPT_RECEIVED',
  'SCAN_ADMITTED',
  'SCANNER_RESTARTED',
  'SCANNER_CLOSED',
];

export function describe(
  scene: Scene,
  milestone: number,
  { milestones, ends, unmet, decided }: Told,
): PanelText {
  if (scene.kind === 'server') {
    return {
      kind: 'elsewhere',
      label: 'What the server knows',
      ...serverSays(scene.view, scene.partial),
      next: null,
      turns: ['last upload'],
    };
  }
  if (scene.kind === 'scanner') {
    const { name } = scene.view;
    return {
      kind: 'elsewhere',
      label: `What scanner ${name} knows`,
      ...scannerSays(scene.view),
      ...(scene.events.length === 0 && { note: `Nothing new reached ${name} in this step.` }),
      next: null,
      turns: NEWS.map((kind) => `${kind} ${name}`),
    };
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
      turns: [],
    };
  }
  if (story === undefined || reached?.results.every(({ met }) => met) !== true) {
    return {
      kind: 'story',
      label: 'Recorded step',
      title: info?.name ?? `Step ${milestone}`,
      body: 'There is no description that is known to fit what happened here.',
      next: 'Go on',
      turns: [],
    };
  }
  const base = { title: story.title, turns: [story.turn] };
  if (milestone === milestones.length) {
    return {
      ...base,
      kind: 'end',
      label: 'What the observer saw',
      body: serverHas(scene.view, scene.partial),
      next: null,
    };
  }
  if (info?.decision === true) {
    return {
      ...base,
      label: 'Decision point',
      next: story.next,
      // The answer takes the place of the question that it answers.
      ...(decided ? { kind: 'answered', body: ANSWER } : { kind: 'question', body: story.body }),
    };
  }
  return {
    ...base,
    kind: 'story',
    label: recorded ? 'Recorded step' : 'Guided story',
    body: story.body,
    sentences: story.sentences,
    next: story.next,
  };
}

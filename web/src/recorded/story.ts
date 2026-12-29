import story from '../../../docs/recorded/guided-story.json';
import { list, object } from '../api/decode.ts';
import { observerView, traceView } from '../api/types.ts';

const scene = (value: unknown, path: string) => {
  const { view } = object({ view: observerView })(value, path);
  const { events } = traceView(
    { perspective: 'OBSERVER', step: view.step, events: (value as { events: unknown }).events },
    path,
  );
  return { view, events };
};

/** The end of each milestone of the guided story, as a real server had it when its tests ran. */
export const STORY = list(scene)(story, 'story');

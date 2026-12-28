import type { SimulatorApi } from '../api/client.ts';
import type { LocalEntry, ObserverView, ScannerView, ServerView, TraceEntry } from '../api/types.ts';

export type Perspective = 'observer' | 'A' | 'E' | 'server';

/**
 * What one perspective has at the end of one milestone, exactly as the server gives it. There is one
 * type for each kind, so nothing that belongs to the observer can be at hand in another one.
 */
export type Scene =
  | {
      kind: 'observer';
      view: ObserverView;
      events: readonly TraceEntry[];
      /** After the first upload of this milestone, if that did not give the server everything. */
      partial: ObserverView | null;
    }
  | { kind: 'scanner'; view: ScannerView; events: readonly LocalEntry[] }
  | {
      kind: 'server';
      view: ServerView;
      events: readonly LocalEntry[];
      /** What the server had after the first upload of this milestone, if that was not everything. */
      partial: ServerView | null;
    };

/** @param after the step at which the milestone before ended */
export async function loadScene(
  api: SimulatorApi,
  run: string,
  perspective: Perspective,
  step: number,
  after: number,
): Promise<Scene> {
  if (perspective === 'observer') {
    const [view, events] = await Promise.all([api.observer(run, step), api.trace(run, step)]);
    const now = events.filter((event) => event.step > after);
    const first = now.find(({ kind }) => kind === 'EVIDENCE_UPLOADED')?.step ?? step;
    return {
      kind: 'observer',
      view,
      events: now,
      partial: first < step ? await api.observer(run, first) : null,
    };
  }
  if (perspective === 'server') {
    const [view, events] = await Promise.all([
      api.server(run, step),
      api.serverEvents(run, step, after),
    ]);
    const first = events.some(({ kind }) => kind === 'EVIDENCE_UPLOADED')
      ? await firstUpload(api, run, after, step)
      : step;
    const partial = first < step ? await api.server(run, first) : null;
    return { kind: 'server', view, events, partial };
  }
  const view = await api.scanner(run, perspective, step, after);
  const { answers, recent } = view;
  return { kind: 'scanner', view, events: answers.slice(answers.length - recent) };
}

/**
 * The step at which the server got a first journal. The server does not count the steps of the run, so
 * this is taken from the controls. Nothing else of them goes into the scene.
 */
async function firstUpload(
  api: SimulatorApi,
  run: string,
  after: number,
  end: number,
): Promise<number> {
  const steps = await api.steps(run);
  return (
    steps.find(({ step, action }) => step > after && step <= end && action.type === 'UPLOAD')
      ?.step ?? end
  );
}

import type { SimulatorApi } from '../api/client.ts';
import type { ObserverView, ScannerView, ServerView, TraceEntry } from '../api/types.ts';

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
  | { kind: 'scanner'; view: ScannerView; events: readonly TraceEntry[] }
  | {
      kind: 'server';
      view: ServerView;
      events: readonly TraceEntry[];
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
  const recent = (events: readonly TraceEntry[]) => events.filter((event) => event.step > after);
  if (perspective === 'observer') {
    const [view, events] = await Promise.all([
      api.observer(run, step),
      api.trace(run, 'observer', step),
    ]);
    const now = recent(events);
    const first = firstUpload(now, step);
    return {
      kind: 'observer',
      view,
      events: now,
      partial: first === null ? null : await api.observer(run, first),
    };
  }
  if (perspective === 'server') {
    const [view, all] = await Promise.all([api.server(run, step), api.trace(run, 'server', step)]);
    const events = recent(all);
    const first = firstUpload(events, step);
    const partial = first === null ? null : await api.server(run, first);
    return { kind: 'server', view, events, partial };
  }
  const view = await api.scanner(run, perspective, step);
  return { kind: 'scanner', view, events: recent(view.answers) };
}

/** The step at which the server got a first journal, if there were more to come. */
function firstUpload(events: readonly TraceEntry[], end: number): number | null {
  const first = events.find(({ kind }) => kind === 'EVIDENCE_UPLOADED')?.step ?? end;
  return first < end ? first : null;
}
